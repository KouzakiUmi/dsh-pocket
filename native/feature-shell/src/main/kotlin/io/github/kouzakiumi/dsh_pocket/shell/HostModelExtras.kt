package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.agent.setTeamMode
import io.github.kouzakiumi.dsh_pocket.chat.ChatModelExtras
import io.github.kouzakiumi.dsh_pocket.chat.ModelTeamMode
import io.github.kouzakiumi.dsh_pocket.chat.PersonalWindow
import io.github.kouzakiumi.dsh_pocket.chat.TeamDefault
import io.github.kouzakiumi.dsh_pocket.settings.teamModeDefault
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrierRefusedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.HttpWsCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val READ_WINDOW = "appAuth/modelWindow"
private const val WRITE_WINDOW = "appAuth/selectModelWindow"

/** The caller binds these actions to one login and one visit, even when a session ID is reused. */
internal class HostModelExtras(
    private val carrier: DshCarrier,
    override val local: Boolean,
    private val active: () -> Boolean,
    private val root: (String) -> Boolean,
) : ChatModelExtras {
    private val directory = SessionDirectory.from(carrier)

    private suspend fun checkVisit() {
        currentCoroutineContext().ensureActive()
        check(active()) { "Model picker retired" }
    }

    override suspend fun readTeam(sessionId: String): ModelTeamMode? = readTeam(sessionId, retryStartup = true)

    private suspend fun readTeam(sessionId: String, retryStartup: Boolean): ModelTeamMode? {
        checkVisit()
        if (!root(sessionId) || !carrier.allowsEndpoint("agentTeams/setEnabled") ||
            !carrier.allowsEndpoint(SessionDirectory.ENDPOINT_SESSION_PROJECTIONS)) return null
        val snapshot = optionalEndpoint(SessionDirectory.ENDPOINT_SESSION_PROJECTIONS) {
            if (retryStartup) readWhenReady(active, optionalRoute = true) { directory.projections(sessionId) }
            else directory.projections(sessionId)
        }
        checkVisit()
        if (snapshot == null || !root(sessionId) || snapshot.kind != null && snapshot.kind != "sequenced" ||
            snapshot.values["subagent"] is JsonObject) return null
        val team = snapshot.values["agentTeam"] as? JsonObject ?: return null
        val enabled = (team["enabled"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return null
        val history = snapshot.values["modelSelection"] as? JsonObject
        return ModelTeamMode(enabled, history?.get("lastUsed")?.let { it !is JsonNull })
    }

    override suspend fun setTeam(sessionId: String, shown: ModelTeamMode, enabled: Boolean): ModelTeamMode {
        // A first request may have arrived while the user was reading the disable prompt.
        check(shown.enabled != enabled && shown.hasRequests != null && readTeam(sessionId, retryStartup = false) == shown)
        checkVisit()
        check(root(sessionId) && setTeamMode(carrier, sessionId, enabled))
        return checkNotNull(readTeam(sessionId, retryStartup = false)).also { check(it.enabled == enabled) }
    }

    override suspend fun readTeamDefault(sessionId: String): TeamDefault? {
        checkVisit()
        if (!root(sessionId)) return null
        return optionalEndpoint("settings/describe") { teamModeDefault(carrier) { active() && root(sessionId) } }
    }

    override suspend fun setTeamDefault(sessionId: String, shown: TeamDefault, enabled: Boolean): TeamDefault {
        check(shown.writable && shown.enabled != enabled && readTeam(sessionId, retryStartup = false) != null)
        return checkNotNull(teamModeDefault(carrier, shown, enabled) { active() && root(sessionId) })
    }

    private suspend fun bridge(provider: String, model: String, shown: PersonalWindow? = null, id: String? = null): PersonalWindow {
        checkVisit()
        val method = if (shown == null) READ_WINDOW else WRITE_WINDOW
        check(carrier.allowsEndpoint(method))
        val result = carrier.call(method, buildJsonObject {
            put("provider", provider)
            put("model", model)
            if (shown != null) {
                put("revision", checkNotNull(shown.revision))
                put("choice", checkNotNull(id))
            }
        }, if (shown == null) 9.seconds else 12.seconds)
        checkVisit()
        return when (result) {
            is DshRpcResult.Error -> throw result.error
            is DshRpcResult.Ok -> parseModelWindow(result.value, provider, model)
        }
    }

    private suspend fun router(method: String, payload: JsonObject): JsonObject {
        checkVisit()
        val result = (carrier as HttpWsCarrier).modelWindowRequest(method, payload)
        checkVisit()
        check("provider" !in result || result["provider"] == payload.getValue("provider"))
        return result
    }

    override suspend fun readWindow(provider: String, model: String): PersonalWindow =
        readWindow(provider, model, retryStartup = true)

    private suspend fun readWindow(provider: String, model: String, retryStartup: Boolean): PersonalWindow {
        checkVisit()
        require(validModelKey(provider) && validModelKey(model))
        val base = if (carrier.allowsEndpoint(READ_WINDOW)) optionalEndpoint(READ_WINDOW) {
            if (retryStartup) readWhenReady(active, optionalRoute = true) { bridge(provider, model) }
            else bridge(provider, model)
        } else null
        checkVisit()
        val route = RouterModelRoute.forProvider(provider)
        if (route == null) {
            val view = base ?: return PersonalWindow()
            return if (carrier.allowsEndpoint(WRITE_WINDOW)) view else view.copy(choices = emptyList(), revision = null)
        }
        val info = PersonalWindow(base?.tokens, base?.image)
        // SSH can only display the window. A confirmed size needs no second plugin
        // lookup for write capabilities, which may be unavailable on that host.
        if (carrier !is HttpWsCarrier || !local && info.tokens != null) return info
        val view = optionalEndpoint("unified-router") {
            if (retryStartup) readWhenReady(active, optionalRoute = true) { route.read(provider, model, info, ::router) }
            else route.read(provider, model, info, ::router)
        }
        checkVisit()
        return view ?: info
    }

    override suspend fun chooseWindow(provider: String, model: String, shown: PersonalWindow, id: String): PersonalWindow {
        checkVisit()
        check(local && validModelKey(provider) && validModelKey(model) && shown.revision != null &&
            shown.capacities.size > 1 && (shown.current != id || shown.inherited))
        val choice = checkNotNull(shown.choices.singleOrNull { it.id == id })
        val route = RouterModelRoute.forProvider(provider)
        val next = if (route == null) {
            // selectModelWindow verifies the revision, updates and rereads the effective route on the host.
            bridge(provider, model, shown, id)
        } else {
            // The router does not implement a conditional write. Recheck the snapshot and write capability.
            val fresh = readWindow(provider, model, retryStartup = false)
            check(fresh.revision == shown.revision && choice in fresh.choices && fresh.scope == shown.scope)
            router(route.write, route.patch(provider, model, fresh, id))
            readWindow(provider, model, retryStartup = false)
        }
        checkVisit()
        check(next.revision != null && !next.inherited && next.current == id &&
            choice in next.choices && next.tokens == choice.tokens) { "Unconfirmed model window" }
        return next
    }
}

/** Optional services can be absent on earlier hosts. Do not hide auth or transport failures. */
private suspend fun <T> optionalEndpoint(endpoint: String, read: suspend () -> T): T? = try {
    read()
} catch (e: DshHttpException) {
    if (e.statusCode == 404 || e.statusCode == 405) null else throw e
} catch (e: DshCarrierRefusedException) {
    if (e.code == "METHOD_NOT_ALLOWED") null else throw e
} catch (e: DshRemoteException) {
    when (e.code) {
        "METHOD_NOT_FOUND", "METHOD_NOT_ALLOWED", "FEATURE_NOT_SUPPORTED",
        "gateway/method-not-found", "gateway/not-found", "remote/method-not-found", "remote/unknown-method" -> null
        "gateway/invocation-unavailable" -> if (e.details?.get("endpoint") == JsonPrimitive(endpoint)) null else throw e
        else -> throw e
    }
}
