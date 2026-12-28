package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderProtocol
import io.github.kouzakiumi.dsh_pocket.core.protocol.providerEfforts
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Use the lowest supported tier. Don't silently change routing or thinking
 * on a provider whose declared encoding we cannot represent. */
internal fun operatorOptions(target: OperatorTarget, row: ModelInfo, spec: JsonObject): JsonObject? {
    val protocol = target.protocol
    val host = URI(target.endpoint).host.lowercase()
    val compat = JsonObject((target.profile["compat"] as? JsonObject).orEmpty() + (spec["compat"] as? JsonObject).orEmpty())
    if ("openRouterRouting" in compat || "vercelGatewayRouting" in compat) return null
    val effortIds = row.efforts.map { it.id }
    val minimum = if (effortIds.isEmpty() || "off" in effortIds) null else
        providerEfforts.firstOrNull { it in effortIds } ?: return null
    val map = spec["reasoningEfforts"] as? JsonObject
    val mapped = if (minimum == null) map?.opText("off") else row.minimumReasoning?.effort ?: map?.opText(minimum)
    val effort = mapped ?: minimum
    val limit = spec["maxTokens"] ?: target.profile["defaultMaxTokens"]
    val declared = if (limit == null) 128_000 else (limit as? JsonPrimitive)?.intOrNull ?: return null
    val max = minOf(declared, row.minimumReasoning?.maxTokens ?: declared)
    if (max <= 0) return null
    val options = mutableMapOf<String, JsonElement>()
    fun thinking(type: String) = buildJsonObject { put("type", type) }
    when (protocol) {
        ProviderProtocol.Gemini -> return null
        ProviderProtocol.Anthropic -> {
            var total = minOf(2000, max)
            if (minimum == null) options["thinking"] = thinking("disabled")
            else when {
                row.provider == "deepseek-official" || (row.minimumReasoning?.adaptive ?:
                    (compat["forceAdaptiveThinking"] == JsonPrimitive(true))) -> {
                    val official = row.provider == "deepseek-official"
                    options["thinking"] = thinking(if (official) "enabled" else "adaptive")
                    options["output_config"] = buildJsonObject {
                        put("effort", if (official) minimum else mapped ?: if (minimum == "minimal") "low" else minimum)
                    }
                }
                max > 1024 -> {
                    val budget = when (minimum) { "minimal" -> 1024; "low" -> 2048; "medium" -> 8192; else -> 16384 }
                    total = minOf(2000 + budget, max)
                    options["thinking"] = buildJsonObject {
                        put("type", "enabled")
                        put("budget_tokens", maxOf(1024, minOf(total - 1024, budget)))
                    }
                }
                else -> return null
            }
            options["max_tokens"] = JsonPrimitive(total)
        }
        ProviderProtocol.Responses -> {
            if (minimum == null && map != null && "off" !in map) return null
            if (effort != null) options["reasoning"] = buildJsonObject { put("effort", effort) }
            options["max_output_tokens"] = JsonPrimitive(minOf(2000, max))
            options["store"] = JsonPrimitive(false)
        }
        ProviderProtocol.Completions -> {
            val defaultFormat = when (host) {
                "api.deepseek.com" -> "deepseek"
                "api.z.ai", "open.bigmodel.cn" -> "zai"
                "api.together.ai", "api.together.xyz" -> "together"
                "openrouter.ai" -> "openrouter"
                "api.ant-ling.com" -> "ant-ling"
                else -> "openai"
            }
            val format = compat.opText("thinkingFormat") ?: defaultFormat
            val legacy = defaultFormat !in setOf("openai", "openrouter") ||
                host in setOf("api.moonshot.ai", "api.moonshot.cn", "integrate.api.nvidia.com",
                    "gateway.ai.cloudflare.com", "chutes.ai", "api.chutes.ai")
            val field = compat.opText("maxTokensField") ?: if (legacy) "max_tokens" else "max_completion_tokens"
            if (field !in setOf("max_tokens", "max_completion_tokens")) return null
            options[field] = JsonPrimitive(minOf(2000, max))
            if (compat["supportsStore"] == JsonPrimitive(true) ||
                "supportsStore" !in compat && !legacy && host !in setOf("api.x.ai", "api.mistral.ai", "api.cloudflare.com",
                    "api.cerebras.ai", "generativelanguage.googleapis.com")) {
                options["store"] = JsonPrimitive(false)
            }
            val enabled = minimum != null
            val supports = (compat["supportsReasoningEffort"] as? JsonPrimitive)?.booleanOrNull ?:
                (defaultFormat !in setOf("zai", "together") && host !in setOf("api.moonshot.ai", "api.moonshot.cn",
                    "integrate.api.nvidia.com", "gateway.ai.cloudflare.com", "api.x.ai"))
            if (enabled || map != null || defaultFormat == "deepseek") {
                when (format) {
                    "openai" -> if (!enabled && map?.containsKey("off") != true || !supports && effort != null) return null
                    "deepseek" -> if (enabled || defaultFormat == "deepseek" || map?.get("off") != JsonNull) {
                        options["thinking"] = thinking(if (enabled) "enabled" else "disabled")
                    }
                    "zai" -> options["thinking"] = buildJsonObject {
                        put("type", if (enabled) "enabled" else "disabled")
                        if (enabled) put("clear_thinking", false)
                    }
                    "qwen" -> options["enable_thinking"] = JsonPrimitive(enabled)
                    "qwen-chat-template" -> options["chat_template_kwargs"] = buildJsonObject {
                        put("enable_thinking", enabled); put("preserve_thinking", true)
                    }
                    "together" -> options["reasoning"] = buildJsonObject { put("enabled", enabled) }
                    "openrouter", "ant-ling" -> if (enabled || map?.get("off") != JsonNull) {
                        if (!enabled && format == "ant-ling") return null
                        options["reasoning"] = buildJsonObject { put("effort", effort ?: "none") }
                    }
                    "string-thinking" -> if (enabled || map?.get("off") != JsonNull) {
                        options["thinking"] = JsonPrimitive(effort ?: "none")
                    }
                    else -> return null
                }
                if (supports && effort != null && (format == "openai" ||
                    enabled && format in setOf("qwen", "deepseek", "zai", "together"))) {
                    options["reasoning_effort"] = JsonPrimitive(effort)
                }
            }
        }
    }
    return JsonObject(options)
}

/** A complete text answer is mandatory. No partial stream, tool invocation,
 * truncated JSON or provider error is ever dispatched to the phone. */
internal fun operatorAnswer(protocol: ProviderProtocol, data: JsonObject): String {
    fun JsonObject.items(key: String) = (getValue(key) as JsonArray).map { it.jsonObject }
    check("error" !in data || data["error"] == JsonNull)
    val text = when (protocol) {
        ProviderProtocol.Gemini -> error("Unsupported operator protocol")
        ProviderProtocol.Anthropic -> {
            check(data.opText("stop_reason") == "end_turn" && data.opText("role") == "assistant")
            val content = data.items("content")
            check(content.all { it.opText("type") in setOf("text", "thinking", "redacted_thinking") })
            content.single { it.opText("type") == "text" }.opText("text")
        }
        ProviderProtocol.Completions -> {
            val choice = data.items("choices").single()
            check(choice.opText("finish_reason") == "stop")
            val message = choice.getValue("message").jsonObject
            check(message.opText("role") == "assistant" && "tool_calls" !in message && "function_call" !in message)
            message.opText("content")
        }
        ProviderProtocol.Responses -> {
            check(data.opText("status") == "completed")
            val message = data.items("output").filterNot { it.opText("type") == "reasoning" }.single()
            check(message.opText("type") == "message" && message.opText("role") == "assistant" &&
                message.opText("status") == "completed")
            message.items("content").single().takeIf { it.opText("type") == "output_text" }?.opText("text")
        }
    }
    return checkNotNull(text?.takeIf { it.length in 1..8192 })
}

private class OperatorSendGuard(val current: () -> Boolean) {
    val sent = AtomicBoolean()
}

private val operatorHttp by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(40, TimeUnit.SECONDS).addNetworkInterceptor { chain ->
            val guard = chain.request().tag(OperatorSendGuard::class.java)
            if (guard == null || !guard.sent.compareAndSet(false, true) ||
                !runCatching { guard.current() }.getOrDefault(false)) throw IOException()
            chain.proceed(chain.request())
        }.build()
}

class PhoneOperatorModel internal constructor(
    val choice: PhoneOperatorChoice,
    private val target: OperatorTarget,
    private val options: JsonObject,
) {
    /** Text only. Main model supplies the goal, this client can only nominate a
     * single existing plan step. All decisions still go through PhonePlanParser. */
    suspend fun suggest(instructions: String, context: String, current: () -> Boolean,
                        receipt: PhoneOperatorRequest? = null): String {
        require(context.length in 1..128_000)
        val protocol = target.protocol
        require(protocol != ProviderProtocol.Gemini)
        val body = buildJsonObject {
            put("model", choice.model)
            put("stream", false)
            for ((key, value) in options) put(key, value)
            if (protocol == ProviderProtocol.Responses) put("instructions", instructions)
            if (protocol == ProviderProtocol.Anthropic) put("system", instructions)
            putJsonArray(if (protocol == ProviderProtocol.Responses) "input" else "messages") {
                if (protocol == ProviderProtocol.Completions) addJsonObject {
                    put("role", "system"); put("content", instructions)
                }
                addJsonObject { put("role", "user"); put("content", context) }
            }
        }
        val builder = Request.Builder().url(target.endpoint).header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .tag(OperatorSendGuard::class.java, OperatorSendGuard(current))
        if (protocol == ProviderProtocol.Anthropic) {
            builder.header("x-api-key", target.key).header("anthropic-version", "2023-06-01")
        } else builder.header("Authorization", "Bearer ${target.key}")
        for ((name, value) in target.headers) builder.header(name, value)
        val request = builder.build()
        check(request.url.isHttps && request.url.toString() == target.endpoint && current())
        return suspendCancellableCoroutine { waiter ->
            val call = operatorHttp.newCall(request)
            waiter.invokeOnCancellation {
                receipt?.finish(success = false, cancelled = true)
                call.cancel()
            }
            if (!waiter.isActive) return@suspendCancellableCoroutine
            receipt?.begin()
            val callback = object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    receipt?.finish(success = false)
                    waiter.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    val answer = runCatching {
                        response.use {
                            check(it.code == 200)
                            val source = checkNotNull(it.body).source()
                            check(!source.request(1024L * 1024L + 1))
                            val raw = source.readByteArray().decodeToString(throwOnInvalidSequence = true)
                            val decoded = Json.parseToJsonElement(raw).jsonObject
                            receipt?.capture(protocol, decoded)
                            operatorAnswer(protocol, decoded)
                        }
                    }
                    receipt?.finish(answer.isSuccess)
                    waiter.resumeWith(answer)
                }
            }
            try {
                call.enqueue(callback)
            } catch (error: Exception) {
                receipt?.finish(success = false)
                throw error
            }
        }
    }
}
