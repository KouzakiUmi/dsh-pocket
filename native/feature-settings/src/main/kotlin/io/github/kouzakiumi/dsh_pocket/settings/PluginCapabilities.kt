package io.github.kouzakiumi.dsh_pocket.settings

import kotlinx.serialization.json.*

internal const val pluginClipBytes = 16 * 1024 * 1024
internal val pluginClipTypes = setOf("audio/mpeg", "audio/wav", "audio/ogg", "audio/mp4", "audio/aac")
private val resourceId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,39}")
private val clipKey = Regex("[A-Za-z0-9_-]{1,128}")
internal val pluginTerminals = setOf("audio.ended", "audio.stopped", "audio.error", "voice.stopped", "voice.error",
    "overlay.closed")

internal fun pluginCapabilityEvent(
    negotiated: Set<String>, lease: String, seq: Int, kind: String, reason: String?,
): JsonObject? {
    if (lease.isEmpty() || lease.length > 256 || seq < 1 || kind.substringBefore('.') !in negotiated ||
        kind !in pluginTerminals && kind != "voice.speechStart" && kind != "voice.speechEnd") return null
    return buildJsonObject {
        put("t", "cap.event")
        put("lease", lease)
        put("seq", seq)
        put("event", kind)
        if (reason != null) put("reason", reason.pluginCut(120))
    }
}

/** The first pass can mark gated contributions unready until the platform capabilities are known. */
internal fun JsonObject.hasPluginTarget(backend: String?): Boolean {
    val contributions = nested("contributes")
    val entries = (extensionSurfaces + listOf("panels", TURN_NOTE)).flatMap { contributions.rows(it) }
    return if (entries.isEmpty()) backend.isNullOrEmpty() || backend == "dsh"
        else entries.any { it.supportsPluginBackend(backend) }
}

/** Discover on a v1.1 request first. A plugin must declare media before we even probe a microphone. */
internal fun pluginFeatures(
    native: JsonObject?, enabled: Set<String>, platform: PluginWebViews? = PluginWebHost.views,
    backend: String? = null,
): Set<String> = buildSet {
    if (native == null || platform == null || native["v"].presetNumber() != 1L) return@buildSet
    val declarations = native.rows("plugins").filter {
        it.field("pkg") in enabled && (it.field("state") ?: "ok") == "ok" &&
            it["native"].presetFlag() != false && it.hasPluginTarget(backend)
    }.flatMap { plugin -> (plugin["capabilities"] as? JsonArray).orEmpty().mapNotNull { it.presetString() } }
    if ("files" in declarations && platform.pluginFileBudget != null) add("files")
    if (declarations.none { it in setOf("micro", "overlay", "voice", "audio") }) return@buildSet
    add("micro")
    val media = platform.pluginMedia?.takeIf { it.available } ?: return@buildSet
    add("audio")
    add("overlay")
    if (media.microphone) add("voice")
}

internal data class PluginCaption(val channel: String?, val text: String?)

internal data class PluginCapabilities(
    val title: String, val features: Set<String>, val clips: Set<String>, val channels: Set<String>,
    val overlays: Map<String, PluginCaption>,
) {
    fun permits(effect: PluginMediaEffect, negotiated: Set<String>) =
        effect.type in features && effect.type in negotiated && when (effect.type) {
            "audio" -> effect.op != "play" || effect.resource in clips
            "overlay" -> effect.resource in overlays
            "voice" -> true
            else -> false
        }
}

private fun JsonObject.resource(key: String) = field(key)?.takeIf(resourceId::matches)
private fun String.captionFits() = length <= 480 && codePointCount(0, length) <= 240 && toByteArray().size <= 1024

internal fun JsonObject.pluginCapabilities(title: String, available: Set<String>): PluginCapabilities {
    val features = (get("capabilities") as? JsonArray).orEmpty().mapNotNull { it.presetString() }.intersect(available)
    val declarations = nested("contributes")
    fun ids(key: String) = declarations.rows(key).mapNotNull { it.resource("id") }.take(2).toSet()
    val captions = if ("overlay" !in features) emptyMap() else declarations.rows("overlays").mapNotNull {
        val id = it.resource("id") ?: return@mapNotNull null
        val text = it["text"].presetString()
        val channel = it.resource("channel")
        if (channel == null && ("channel" in it || text == null) || text?.captionFits() == false) return@mapNotNull null
        id to PluginCaption(channel, text)
    }.take(2).distinctBy { it.first }.toMap()
    return PluginCapabilities(title, features, if ("audio" in features) ids("media") else emptySet(),
        if ("micro" in features) ids("micro") else emptySet(), captions)
}

internal data class PluginMediaEffect(
    val type: String, val op: String, val instance: String, val lease: String,
    val resource: String?, val key: String?,
) {
    val starts get() = op == "play" || op == "start" || op == "show"
}

/** Accept host leases and declared resource names, never a path, URL or executable text. */
internal fun JsonObject.pluginMediaEffect(): PluginMediaEffect? {
    val type = field("type") ?: return null
    val op = field("op") ?: return null
    val instance = resource("instance") ?: return null
    val lease = field("lease")?.takeIf { it.length <= 256 } ?: return null
    val fields = mutableSetOf("type", "op", "instance", "lease")
    var key: String? = null
    var ref: String? = null
    when ("$type.$op") {
        "audio.play" -> {
            fields += listOf("src", "key")
            val src = field("src")?.takeIf { it.startsWith("media:") } ?: return null
            ref = src.drop(6).takeIf(resourceId::matches) ?: return null
            if ("key" in this) key = field("key")?.takeIf(clipKey::matches) ?: return null
        }
        "overlay.show", "overlay.hide" -> {
            fields += "id"
            ref = resource("id") ?: return null
        }
        "voice.start", "voice.stop", "audio.pause", "audio.resume", "audio.stop" -> Unit
        else -> return null
    }
    if (!fields.containsAll(keys)) return null
    return PluginMediaEffect(type, op, instance, lease, ref, key)
}

private val microRevision = Regex("([0-9a-f]{16})\\.([1-9][0-9]{0,15})")

/** A micro subscription is independent of the view model. Reconnect creates a new epoch. */
internal class PluginMicroChannel(val pkg: String, val id: String, val scope: JsonObject) {
    private var epoch: String? = null
    private var sequence = 0L
    fun subscribe(sid: String): JsonObject {
        require(resourceId.matches(id) && validPluginName(pkg))
        epoch = null
        sequence = 0L
        return buildJsonObject {
            put("t", "micro.sub")
            put("sub", sid)
            put("pkg", pkg)
            put("id", id)
            if (scope.isNotEmpty()) put("scope", scope)
        }
    }

    fun receive(frame: JsonObject): JsonObject? {
        if (frame.field("t") != "micro.data") return null
        val data = frame["data"] as? JsonObject ?: return null
        if (data.isEmpty() || data.keys.any { it != "text" && it != "progress" }) return null
        if ("text" in data && data["text"].presetString()?.captionFits() != true) return null
        data["progress"]?.takeUnless { it == JsonNull }?.let {
            val number = (it as? JsonPrimitive)?.takeUnless { value -> value.isString }?.doubleOrNull ?: return null
            if (number !in 0.0..1.0) return null
        }
        if (data.toString().toByteArray().size > 1024) return null
        val rev = microRevision.matchEntire(frame.field("rev") ?: return null) ?: return null
        val next = rev.groupValues[2].toLong()
        if (next <= sequence || next > 9_007_199_254_740_991L || epoch != null && epoch != rev.groupValues[1]) return null
        epoch = rev.groupValues[1]
        sequence = next
        return data
    }
}
