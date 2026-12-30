package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

internal val pluginActionName = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}")
internal val extensionSurfaces = listOf(
    "composer.actions", "composer.tools", "message.actions", "session.actions", "composer.strip",
)
internal const val TURN_NOTE = "turn.note"

/** Keep protocol codes, never render arbitrary bridge exception messages or request data. */
internal class PluginFailure(val code: String) : Exception()

internal fun Throwable.panelFailureCode() = when (pluginLoadFailure()) {
    PluginLoadFailure.SignIn -> "unauthorized"
    PluginLoadFailure.Forbidden -> "forbidden"
    PluginLoadFailure.Unverified -> "unverified"
    PluginLoadFailure.Other -> if (revokesPluginAccess()) "unverified" else (this as? PluginFailure)?.code ?: "offline"
}

internal fun JsonObject.pluginIssues() = rows("issues").mapNotNull { it.field("code")?.take(64) }.distinct().take(8)

internal fun L10n.pluginIssue(code: String) = when (code) {
    "invalid-manifest" -> plugslotsCodeInvalidManifest
    "invalid-field" -> plugslotsCodeInvalidField
    "missing-field" -> plugslotsIssueMissing
    "duplicate-id" -> plugslotsIssueDuplicate
    "unknown-field" -> plugslotsCodeUnknownField
    "unknown-surface" -> plugslotsCodeUnknownSurface
    "unsupported-version", "needs-app" -> plugslotsIssueNewerProtocol
    "too-many" -> plugslotsCodeTooMany
    "too-long" -> plugslotsCodeTooLong
    "no-handler" -> plugslotsCodeNoHandler
    "undeclared" -> plugslotsCodeUndeclared
    "view-file" -> plugslotsCodeViewFile
    "bad-effect" -> plugslotsCodeBadEffect
    "unknown-effect" -> plugslotsCodeUnknownEffect
    "degraded" -> plugslotsCodeDegraded
    "timeout" -> plugslotsCodeTimeout
    "rate-limited" -> plugslotsCodeRateLimited
    "not-found", "not-native" -> plugslotsCodeNotFound
    "plugin-error", "error" -> plugslotsCodePluginError
    "invalid-view" -> plugslotsCodeInvalidView
    "limit" -> plugslotsCodeLimit
    "too-many-pending" -> plugslotsCodeTooManyPending
    "no-stream", "disconnected" -> plugslotsCodeNoStream
    "cancelled" -> commonCancelled
    else -> plugslotsCodeOther
}

internal data class PluginDocument(
    val view: JsonObject,
    val data: JsonElement,
    val rev: String?,
    val live: Boolean,
    val issues: List<String> = emptyList(),
)

internal enum class PanelFeed { Static, Refresh, Live }

/** A view read before registration has no usable live revision. Re-read once,
 * even if a legacy host advertises live only on its declaration. */
internal fun PluginDocument.panelFeed(declaredLive: Boolean, requestedLive: Boolean) = when {
    live -> PanelFeed.Live
    !declaredLive -> PanelFeed.Static
    !requestedLive -> PanelFeed.Refresh
    else -> PanelFeed.Live
}

internal fun ConversationPanelEntry.document(response: JsonObject): PluginDocument {
    check(response["v"].presetNumber() == 1L &&
        ("pkg" !in response || response.field("pkg") == pkg) && ("id" !in response || response.field("id") == id))
    val view = response.getValue("view").jsonObject
    check(view.toString().toByteArray().size <= 32_768)
    return PluginDocument(view, response["data"] ?: JsonNull, response.field("rev"), response.flag("live"), response.pluginIssues())
}

private val pluginBackendId = Regex("[a-z0-9][a-z0-9_.:-]{0,63}")

internal fun validPluginSession(session: String?, backend: String?) =
    (session == null || validPluginScopeField("sessionId", session)) &&
        (backend.isNullOrEmpty() || pluginBackendId.matches(backend))

/** An omitted declaration belongs to DSH. A malformed one must never become a default. */
internal fun JsonObject.supportsPluginBackend(backend: String?): Boolean {
    val target = backend?.takeIf { it.isNotEmpty() } ?: "dsh"
    if (!pluginBackendId.matches(target)) return false
    val raw = get("backends") ?: return target == "dsh"
    if (raw !is JsonArray || raw.size !in 1..16) return false
    return raw.any {
        val name = it.presetString()
        name == "*" || name == target || name == "external" && target != "dsh"
    }
}

private fun validPluginScopeField(key: String, value: String): Boolean {
    val limit = when (key) {
        "sessionId", "messageId", "turnId", "callId" -> 256
        "path", "artifactId", "cwd" -> 512
        "hunk" -> 64
        "backend" -> return pluginBackendId.matches(value)
        else -> return false
    }
    return value.length in 1..limit && value.isNotBlank() && value.none(Char::isISOControl)
}

internal fun JsonObject.checkPluginScope() {
    require(all { (name, value) -> validPluginScopeField(name, value.presetString().orEmpty()) })
}

internal fun pluginScope(
    session: String?, message: String? = null, turn: String? = null, backend: String? = null,
    callId: String? = null, path: String? = null, artifactId: String? = null, hunk: String? = null, cwd: String? = null,
) = buildJsonObject {
    fun id(name: String, value: String?) {
        if (value.isNullOrEmpty()) return
        require(validPluginScopeField(name, value))
        put(name, value)
    }
    id("sessionId", session)
    id("turnId", turn)
    id("messageId", message)
    id("callId", callId)
    id("path", path)
    id("artifactId", artifactId)
    id("hunk", hunk)
    id("cwd", cwd)
    id("backend", backend)
}

/** Every context field has a separate opt-in, scoped to the plugin, host and surface.
 * Truncate in UTF-8 bytes without breaking a Unicode scalar. */
internal fun pluginContext(surface: String, wants: Set<String>, draft: String?, clipboard: String?, message: String?) =
    buildJsonObject {
        fun fieldIfGranted(name: String, value: String?) {
            if (name !in wants || value.isNullOrEmpty()) return
            var end = 0
            var bytes = 0
            while (end < value.length) {
                val code = value.codePointAt(end)
                bytes += when {
                    code < 128 -> 1
                    code < 2048 -> 2
                    code < 65536 -> 3
                    else -> 4
                }
                if (bytes > 16_384) break
                end += Character.charCount(code)
            }
            put(name, value.substring(0, end))
        }
        when (surface) {
            "composer.actions", "composer.tools" -> {
                fieldIfGranted("draft", draft)
                fieldIfGranted("clipboard", clipboard)
            }
            "message.actions" -> fieldIfGranted("message", message)
            else -> Unit
        }
    }

internal data class PluginInvocation(
    val pkg: String, val id: String, val surface: String, val scope: JsonObject, val locale: String,
    val action: String? = null, val value: JsonObject? = null, val context: JsonObject? = null,
    val stream: String? = null, val gesture: Boolean = false,
) {
    fun body() = buildJsonObject {
        require(validPluginName(pkg) && pluginActionName.matches(id))
        require(surface == "panel" || surface in extensionSurfaces)
        scope.checkPluginScope()
        put("v", 1)
        put("pkg", pkg)
        put("id", id)
        put("surface", surface)
        put("scope", scope)
        if (surface == "panel") {
            require(action != null && pluginActionName.matches(action))
            put("action", action)
            if (value != null) {
                require(value.toString().toByteArray().size <= 4096)
                put("value", value)
            }
        }
        if (context != null && context.isNotEmpty()) {
            val allowed = when (surface) {
                "composer.actions", "composer.tools" -> setOf("draft", "clipboard")
                "message.actions" -> setOf("message")
                else -> emptySet()
            }
            require(context.keys.all { it in allowed })
            put("context", context)
        }
        put("locale", locale)
        if (stream != null) put("stream", stream)
        put("userGesture", gesture)
    }
}

internal fun mergePluginData(previous: JsonElement?, patch: JsonElement, depth: Int = 0): JsonElement {
    require(depth <= 32)
    if (patch !is JsonObject) return patch
    val result = (previous as? JsonObject).orEmpty().toMutableMap()
    for ((key, value) in patch) {
        if (value == JsonNull) result.remove(key)
        else result[key] = mergePluginData(result[key], value, depth + 1)
    }
    return JsonObject(result)
}

/** Keep the server's data and its opaque revision together for one mounted target.
 * A foreground return uses a fresh subscription id, never the edited form as a patch base. */
internal class PluginFeed(
    val pkg: String, val id: String, val scope: JsonObject,
    var data: JsonElement = JsonNull, var rev: String? = null,
)

/** One stream subscription. A patch based on another revision requests a complete snapshot. */
internal class PluginSubscription(val sid: String, private val feed: PluginFeed) {
    constructor(
        sid: String, pkg: String, id: String, scope: JsonObject, data: JsonElement = JsonNull, rev: String? = null,
    ) : this(sid, PluginFeed(pkg, id, scope, data, rev))

    val data get() = feed.data
    private val rev get() = feed.rev?.takeIf { it.isNotBlank() && it.length <= 64 }

    fun subscribe() = buildJsonObject {
        feed.scope.checkPluginScope()
        put("t", "sub")
        put("sub", sid)
        put("pkg", feed.pkg)
        put("id", feed.id)
        if (feed.scope.isNotEmpty()) put("scope", feed.scope)
        rev?.let { put("rev", it) }
    }

    enum class Update { Ignore, Data, Sync, Resubscribe, Stale, End }

    fun end() {
        // A terminated subscription has no display value to acknowledge on resume.
        feed.data = JsonNull
        feed.rev = null
    }

    fun receive(frame: JsonObject): Update {
        if (frame.field("sub") != sid) return Update.Ignore
        val next = when (frame.field("t")) {
            "sync" -> return if (rev != null && rev == frame.field("rev")) Update.Sync else Update.Ignore
            "data" -> frame["data"] ?: JsonNull
            "patch" -> {
                if (rev == null || rev != frame.field("base") || "merge" !in frame) return Update.Resubscribe
                mergePluginData(data, frame.getValue("merge"))
            }
            "stale" -> return Update.Stale
            "end" -> {
                end()
                return Update.End
            }
            else -> return Update.Ignore
        }
        check(next.toString().toByteArray().size <= 4 * 1024 * 1024)
        feed.data = next
        feed.rev = frame.field("rev")
        return Update.Data
    }
}
