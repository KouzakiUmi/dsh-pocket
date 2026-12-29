package io.github.kouzakiumi.dsh_pocket.shell

import java.security.MessageDigest
import java.time.Instant
import kotlinx.serialization.json.*

internal const val DIAGNOSTIC_PRESET = "dsh-go-diagnostics"
internal val evidenceKinds = listOf("appErrors", "voiceStages", "processExits")

/** Independent allowlist for model input. The export ZIP, log buffer and IME evidence never enter here. */
internal class AutomaticDiagnosticFacts(
    info: Map<String, Any?>,
    now: Long,
) {
    private val app = fields(info["app"], "versionName", "versionCode", "abi")
    private val device = fields(info["device"], "manufacturer", "model", "android", "sdkInt", "platform", "osVersion", "apiVersion")
    private val runtime = buildJsonObject {
        val status = info["runtime"] as? Map<*, *>
        if (status?.get("phase") == "running") put("phase", "running")
        val mode = status?.get("mode") as? String
        if (mode == "normal" || mode == "safe") put("mode", mode)
        (status?.get("failure") as? Map<*, *>)?.let { failure ->
            val at = failure["at"].integer() ?: return@let
            val kind = failure["kind"] as? String ?: return@let
            if (kind !in failureKinds) return@let
            putJsonObject("failure") {
                put("at", Instant.ofEpochMilli(at).toString())
                put("kind", kind)
                put("exitCode", failure["exitCode"].integer())
            }
        }
    }
    private val evidence: JsonObject
    private val generatedAt = Instant.ofEpochMilli(now).toString()
    private val appVersion = (info["version"] as? String)?.takeIf(simple::matches)
    val recoverable: Boolean
    val running get() = runtime["phase"] == JsonPrimitive("running")

    init {
        val raw = info["evidence"] as? Map<*, *>
        val states = raw?.get("availability") as? Map<*, *>
        val availability = buildJsonObject {
            for (kind in evidenceKinds) {
                val state = states?.get(kind)
                put(kind, if (state == "available" || state == "unsupported") state as String else "unavailable")
            }
        }
        recoverable = evidenceKinds.all {
            raw?.get(it) is List<*> && availability[it] != JsonPrimitive("unavailable")
        }
        var budget = 60 * 1024
        evidence = buildJsonObject {
            for (kind in evidenceKinds) putJsonArray(kind) {
                val source = raw?.get(kind) as? List<*> ?: emptyList<Any>()
                for (item in source.takeLast(if (kind == "processExits") 8 else 40)) {
                    val row = sanitize(kind, item as? Map<*, *> ?: continue) ?: continue
                    val size = row.toString().toByteArray().size + 1
                    if (size > budget) break
                    budget -= size
                    add(row)
                }
            }
            put("availability", availability)
            putJsonObject("limits") { put("maxEntries", 40); put("maxBytes", 64 * 1024) }
        }
    }

    fun prompt(): String {
        val facts = buildJsonObject {
            put("generatedAt", generatedAt)
            put("app", app)
            put("device", device)
            put("runtime", runtime)
            put("evidence", evidence)
        }
        // l10n:keep same no-tools instruction as the bundled diagnostic persona
        return "请仅根据以下结构化 dsh-Go 故障事实进行分析，给出证据、不确定性和最小手动恢复步骤。" +
            "不要调用工具、执行命令、改权限、读取其他文件、创建计划或向 GitHub 外发；未授权进一步采集。\n" + facts
    }

    /** Only these timestamps and opaque identities survive collection; session errors cannot self-trigger. */
    fun failures(): List<Failure> = buildList {
        val last = evidence.getValue("voiceStages").jsonArray.lastOrNull()?.jsonObject
        val version = buildJsonArray {
            add(JsonPrimitive(appVersion))
            add(app["versionName"] ?: JsonNull)
            add(app["versionCode"] ?: JsonNull)
        }
        for (kind in evidenceKinds) for (entry in evidence.getValue(kind).jsonArray) {
            val row = entry.jsonObject
            val at = row.getValue("at").jsonPrimitive.long
            val identity = when (kind) {
                "appErrors" -> {
                    if (row["source"]?.jsonPrimitive?.content !in setOf("flutter", "platform")) continue
                    listOf(row["source"], row["errorType"], row["stack"])
                }
                "voiceStages" -> {
                    if (row["stage"]?.jsonPrimitive?.content !in setOf("error", "failed")) continue
                    listOf(row["stage"], row["backend"], row["code"])
                }
                else -> {
                    if (row["reason"]?.jsonPrimitive?.longOrNull !in setOf(3L, 4L, 5L, 6L)) continue
                    listOf(row["reason"], row["status"], last?.get("stage"), last?.get("backend"))
                }
            }
            val content = JsonArray(listOf(version, JsonPrimitive(kind), JsonArray(identity.map { it ?: JsonNull })))
            val hash = MessageDigest.getInstance("SHA-256").digest(content.toString().toByteArray())
                .joinToString("") { "%02x".format(it) }
            add(Failure(kind, at, hash))
        }
    }

    data class Failure(val kind: String, val at: Long, val fingerprint: String)

    private companion object {
        val simple = Regex("[A-Za-z0-9 ._+()-]{1,128}")
        val location = Regex(
            """(?:package:(?:dsh_app|flutter)/[A-Za-z0-9_/.-]{1,120}\.dart:[0-9]{1,7}:[0-9]{1,7}|""" +
                """(?:io\.github\.kouzakiumi\.dsh_pocket|io\.flutter)\.[A-Za-z0-9_.$]+\([A-Za-z0-9_.-]{1,120}\.(?:kt|java):[0-9]{1,7}\))"""
        )
        val failureKinds = setOf("launchFailed", "startupFailed", "crashedEarly", "crashedLate", "killed", "noSpace")
        val errors = setOf(
            "StateError", "ArgumentError", "RangeError", "TypeError", "FormatException", "TimeoutException",
            "PlatformException", "MissingPluginException", "FlutterError", "AssertionError", "SocketException",
            "HttpException", "FileSystemException", "UnsupportedError", "OtherError", "OutOfMemoryError",
            "StackOverflowError", "IllegalStateException", "IllegalArgumentException",
            "NullPointerException", "IndexOutOfBoundsException",
        )
        val stages = setOf(
            "preparing", "listening", "stopping", "transcribing", "completed", "cancelled", "error",
            "call_started", "capture_started", "utterance_ready", "recognizing", "recognized",
            "reply_received", "synthesis_requested", "playback_opening", "playback_started", "interrupted",
            "call_ended", "failed",
        )
        val backends = setOf("deepseek", "cloud", "system", "local", "unknown")

        fun Any?.integer(): Long? = when (this) {
            is Int -> toLong()
            is Long -> this
            else -> null
        }

        fun fields(raw: Any?, vararg keys: String): JsonObject = buildJsonObject {
            val source = raw as? Map<*, *> ?: return@buildJsonObject
            for (key in keys) when (val value = source[key]) {
                is String -> if (simple.matches(value)) put(key, value)
                is Boolean -> put(key, value)
                else -> value.integer()?.let { put(key, it) }
            }
        }

        fun sanitize(kind: String, raw: Map<*, *>): JsonObject? {
            val at = raw["at"].integer()?.takeIf { it >= 0 } ?: return null
            val source = raw["source"] as? String
            val stage = raw["stage"] as? String
            val backend = raw["backend"] as? String
            if (kind == "appErrors" && source !in setOf("flutter", "platform", "session")) return null
            if (kind == "voiceStages" && (stage !in stages || backend !in backends)) return null
            return buildJsonObject {
                put("at", at)
                when (kind) {
                    "appErrors" -> {
                        put("source", source)
                        put("errorType", (raw["errorType"] as? String)?.takeIf { it in errors } ?: "OtherError")
                        val stack = (raw["stack"] as? String)?.takeIf { it.length <= 2048 }.orEmpty()
                        put("stack", stack.split('\n').filter { it.length <= 160 && location.matches(it) }
                            .take(6).joinToString("\n"))
                    }
                    "voiceStages" -> {
                        put("stage", stage)
                        put("backend", backend)
                        raw["code"].integer()?.let { put("code", it) }
                    }
                    else -> for (key in listOf("reason", "status", "importance", "pssKb", "rssKb")) {
                        raw[key].integer()?.let { put(key, it) }
                    }
                }
            }
        }
    }
}
