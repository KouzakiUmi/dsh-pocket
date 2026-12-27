package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderProtocol
import kotlinx.serialization.json.*

private val invocationId = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")

/** Only provider-issued counts are retained. Neither the request nor any response text enters the ledger. */
internal data class OperatorUsage(
    val input: Long?, val output: Long?, val cached: Long?, val cacheSource: String?,
) {
    companion object {
        fun from(protocol: ProviderProtocol, usage: JsonObject): OperatorUsage {
            fun count(raw: JsonElement?) = (raw as? JsonPrimitive)?.takeUnless { it.isString }
                ?.longOrNull?.takeIf { it >= 0 }
            val chat = protocol == ProviderProtocol.Completions
            val detailsKey = if (chat) "prompt_tokens_details" else "input_tokens_details"
            val detailed = count((usage[detailsKey] as? JsonObject)?.get("cached_tokens"))
            val (source, cached) = when {
                protocol == ProviderProtocol.Anthropic -> "cache_read_input_tokens" to count(usage["cache_read_input_tokens"])
                detailed != null -> "$detailsKey.cached_tokens" to detailed
                chat -> "prompt_cache_hit_tokens" to count(usage["prompt_cache_hit_tokens"])
                else -> null to null
            }
            return OperatorUsage(count(usage[if (chat) "prompt_tokens" else "input_tokens"]),
                count(usage[if (chat) "completion_tokens" else "output_tokens"]), cached, source?.takeIf { cached != null })
        }
    }
}

class OperatorReceipt internal constructor(
    private val request: String, private val elapsed: Long, private val outcome: String,
    private val usage: OperatorUsage?,
) {
    fun json(index: Int) = buildJsonObject {
        put("index", index)
        put("observation", "operator_request")
        put("request_id", request)
        put("duration_ms", elapsed)
        put("duration_scope", "request_stream_including_consumer_wait")
        put("outcome", outcome)
        put("usage_scope", "provider_reported")
        put("input_tokens", JsonPrimitive(usage?.input))
        put("output_tokens", JsonPrimitive(usage?.output))
        put("cached_input_tokens", JsonPrimitive(usage?.cached))
        put("cached_input_source", JsonPrimitive(usage?.cacheSource))
    }
}

/** One cancellation, failure or response wins. A late transport callback cannot add another receipt. */
class PhoneOperatorRequest internal constructor(
    private val id: String, private val clock: () -> Long, private val emit: (OperatorReceipt) -> Unit,
) {
    private var start: Long? = null
    private var closed = false
    private var usage: OperatorUsage? = null

    @Synchronized internal fun begin() {
        if (!closed && start == null) start = clock()
    }

    @Synchronized internal fun capture(protocol: ProviderProtocol, row: JsonObject) {
        if (!closed) (row["usage"] as? JsonObject)?.let { usage = OperatorUsage.from(protocol, it) }
    }

    @Synchronized internal fun finish(success: Boolean, cancelled: Boolean = false) {
        if (closed) return
        closed = true
        val began = start ?: return
        val outcome = if (cancelled) "cancelled" else if (success) "success" else "failure"
        runCatching { emit(OperatorReceipt(id, (clock() - began).coerceAtLeast(0), outcome, usage)) }
    }
}

/** One PhoneControl lifetime. The first receipt fixes eviction order. Reading never extends retention. */
class PhoneOperatorRequestLog(private val processId: String, private val clock: () -> Long) {
    private val tasks = linkedMapOf<Long, MutableList<OperatorReceipt>>()

    fun request(process: String?, task: Long, invocation: String, ordinal: Int): PhoneOperatorRequest? {
        if (process != processId || !invocationId.matches(processId) || !invocationId.matches(invocation) ||
            task <= 0L || ordinal !in 1..8) return null
        return PhoneOperatorRequest("$invocation/$ordinal", clock) { row ->
            synchronized(tasks) {
                tasks.getOrPut(task) { mutableListOf() }.add(row)
                if (tasks.size > 50) tasks.remove(tasks.keys.first())
            }
        }
    }

    fun peek(process: String, task: Long): List<OperatorReceipt> =
        if (process != processId) emptyList() else synchronized(tasks) { tasks[task]?.toList().orEmpty() }
}
