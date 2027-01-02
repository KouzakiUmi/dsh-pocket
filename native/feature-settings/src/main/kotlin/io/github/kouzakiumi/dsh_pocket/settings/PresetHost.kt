package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

/** Compose compares keys by equals. A replacement connection can have the same
 * logical host, port, session ID and even a carrier that implements value equality. */
internal class PresetOwnerKey(val carrier: DshCarrier, val local: PermissionLocalHost? = null) {
    override fun equals(other: Any?): Boolean =
        other is PresetOwnerKey && other.carrier === carrier && other.local === local
    override fun hashCode() = System.identityHashCode(carrier) * 31 + System.identityHashCode(local)
}

internal enum class PresetIssue {
    Unavailable, Changed, Conflict, Unconfirmed, Denied, Malformed, Failed, Cancelled,
}
internal class PresetFailure(val issue: PresetIssue) : Exception(issue.name)
internal fun presetFail(issue: PresetIssue): Nothing = throw PresetFailure(issue)
internal fun requirePreset(condition: Boolean) { if (!condition) presetFail(PresetIssue.Malformed) }
internal fun JsonElement?.presetString() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.presetFlag() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
internal fun JsonElement?.presetNumber() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
internal fun JsonElement?.presetObject() = this as? JsonObject ?: presetFail(PresetIssue.Malformed)

internal fun Throwable.presetIssue(): PresetIssue = when (this) {
    is CancellationException -> throw this
    is PresetFailure -> issue
    is DshRemoteException -> when (code) {
        "settings/conflict", "settings/revision-conflict" -> PresetIssue.Conflict
        "METHOD_NOT_ALLOWED", "settings/read-only", "gateway/invocation-unavailable" -> PresetIssue.Unavailable
        else -> PresetIssue.Denied
    }
    is DshClosedException, is DshCarrierLostException -> PresetIssue.Changed
    is DshCarrierRefusedException -> PresetIssue.Unavailable
    else -> PresetIssue.Failed
}

internal data class PresetNamespace(val revision: Long?, val selected: String?)

internal class PresetHost(val carrier: DshCarrier, private val current: () -> Boolean) {
    private val retired = AtomicBoolean()
    fun live(): Boolean {
        if (!current()) retire()
        return !retired.get()
    }
    fun retire() { retired.set(true) }
    fun allows(vararg names: String) = names.all(carrier::allowsEndpoint)

    suspend fun verify() {
        currentCoroutineContext().ensureActive()
        if (!live()) presetFail(PresetIssue.Changed)
    }

    suspend fun request(
        endpoint: String, args: JsonObject = JsonObject(emptyMap()), timeout: Duration? = null,
    ): JsonElement? {
        val reply = carrier.callWithReadRecovery(endpoint, args, timeout) {
            verify()
            if (!allows(endpoint)) presetFail(PresetIssue.Unavailable)
        }
        verify()
        return when (reply) {
            is DshRpcResult.Ok -> reply.value
            is DshRpcResult.Error -> throw reply.error
        }
    }

    suspend fun read(
        endpoint: String, args: JsonObject = JsonObject(emptyMap()), timeout: Duration? = null,
        optionalRoute: Boolean = false,
    ): JsonElement? = readWhenReady(::live, optionalRoute) { request(endpoint, args, timeout) }

    suspend fun namespace(ns: String, field: String, retryStartup: Boolean = false): PresetNamespace {
        if (!allows("settings/describe")) return PresetNamespace(null, null)
        val description = (if (retryStartup) read("settings/describe") else request("settings/describe")).presetObject()
        val rows = description["namespaces"] as? JsonArray ?: presetFail(PresetIssue.Malformed)
        val section = rows.mapNotNull { it as? JsonObject }.singleOrNull { it["ns"].presetString() == ns }
            ?: return PresetNamespace(null, null)
        val value = section["value"].presetObject()
        val writable = ("writable" !in description || description["writable"].presetFlag() == true) &&
            ("writable" !in section || section["writable"].presetFlag() == true)
        val revision = section["revision"].presetNumber()?.takeIf { writable && it >= 0L }
        return PresetNamespace(revision, value[field].presetString())
    }

    /** Read-only failures can degrade one group of controls. Losing the login always
     * retires the full operation, even if another feature was successfully read. */
    suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (error: Exception) {
        if (error.presetIssue() == PresetIssue.Changed) throw error
        verify()
        null
    }
}
