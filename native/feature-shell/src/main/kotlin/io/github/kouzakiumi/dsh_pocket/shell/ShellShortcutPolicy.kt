package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatVoiceInput
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal sealed interface ShellShortcut {
    data object NewChat : ShellShortcut
    data object Voice : ShellShortcut
    data class Recent(val host: String, val sessionId: String) : ShellShortcut
}

/** [host] is the stable preferences namespace, never a live connection ID or credential. */
internal data class ShellRecent(val host: String, val sessionId: String, val title: String)

internal data class ShellShortcutSpec(
    val id: String,
    val shortcut: ShellShortcut,
    val shortLabel: String,
    val longLabel: String,
)

internal object ShellShortcutPolicy {
    const val RecentPrefix = "shell:chat:"
    private val whitespace = Regex("\\s+")

    /** Same limits as the existing ShortcutLabels, including the ellipsis in the code point count. */
    private fun clip(text: String, count: Int): String =
        if (text.codePointCount(0, text.length) <= count) text
        else text.substring(0, text.offsetByCodePoints(0, count - 1)).trimEnd() + "…"

    fun validatedRecent(host: String?, sessionId: String?): ShellShortcut.Recent? {
        fun valid(value: String) = value.isNotBlank() && value.length <= 1024 &&
            value == value.trim() && value.none { it.isISOControl() }
        if (host == null || sessionId == null || !valid(host) || !valid(sessionId)) return null
        return ShellShortcut.Recent(host, sessionId)
    }

    fun timerRecent(host: String?, sessionId: String?): ShellShortcut.Recent? =
        if (host?.startsWith("{") == true) legacyRecent(host, sessionId) else validatedRecent(host, sessionId)

    /** Older chat shortcuts stored HostRef.encode() JSON. A missing host never implies local. */
    fun legacyRecent(encoded: String?, sessionId: String?): ShellShortcut.Recent? {
        if (encoded == null || encoded.length > 4096) return null
        val row = runCatching { Json.parseToJsonElement(encoded) }.getOrNull() as? JsonObject ?: return null
        if (row.keys.any { it != "kind" && it != "id" && it != "name" }) return null
        fun text(key: String) = (row[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val kind = text("kind") ?: return null
        val id = text("id") ?: return null
        if (id.isBlank() || id != id.trim() || id.any { it in "/\\?#@=" }) return null
        when (kind) {
            "local" -> if (id != "local") return null
            "computer" -> if (id == "this") return null
            "ssh", "relay" -> Unit
            else -> return null
        }
        return validatedRecent("$kind:$id", sessionId)
    }

    // The delimiter cannot occur in a validated key. Retitles keep the same pinned shortcut,
    // and two machines with the same session ID never overwrite one another's shortcuts.
    private fun recentId(key: ShellShortcut.Recent): String {
        val identity = (key.host + '\u0000' + key.sessionId).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(identity)
        return RecentPrefix + Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun specs(strings: L10n, recent: List<ShellRecent>, capacity: Int): List<ShellShortcutSpec> = buildList {
        if (capacity <= 0) return@buildList
        add(ShellShortcutSpec("shell:new", ShellShortcut.NewChat, strings.commonNewChat, strings.commonNewChat))
        if (capacity == 1) return@buildList
        add(ShellShortcutSpec("shell:voice", ShellShortcut.Voice, strings.chatVoiceInput, strings.chatVoiceInput))
        val seen = mutableSetOf<ShellShortcut.Recent>()
        for (item in recent) {
            if (size >= minOf(capacity, 5)) break
            val key = validatedRecent(item.host, item.sessionId) ?: continue
            val title = item.title.replace(whitespace, " ").trim()
            if (title.isEmpty() || !seen.add(key)) continue
            add(ShellShortcutSpec(recentId(key), key, clip(title, 10), clip(title, 25)))
        }
    }
}

/** The public launcher activity receives only a nonce. The action never comes from its extras. */
internal class ShellShortcutTickets(private val now: () -> Long) {
    private data class Ticket(val shortcut: ShellShortcut, val createdAt: Long)

    private val pending = linkedMapOf<String, Ticket>()

    @Synchronized
    fun issue(shortcut: ShellShortcut): String {
        val time = now()
        pending.values.removeAll { time - it.createdAt !in 0L..30_000L }
        if (pending.size >= 16) pending.remove(pending.keys.first())
        val nonce = UUID.randomUUID().toString()
        pending[nonce] = Ticket(shortcut, time)
        return nonce
    }

    @Synchronized
    fun take(nonce: String): ShellShortcut? {
        val ticket = pending.remove(nonce) ?: return null
        return ticket.shortcut.takeIf { now() - ticket.createdAt in 0L..30_000L }
    }
}

/** Reserve before dispatching to IO. Refreshing labels must not discard a pending recent list. */
internal class ShellShortcutUpdates {
    data class Request(val version: Long, val defaultsOnly: Boolean)

    private val writes = Mutex()
    private var latest = 0L
    private var latestFull = 0L
    private lateinit var strings: L10n

    @Synchronized
    fun reserve(labels: L10n, defaultsOnly: Boolean): Request {
        strings = labels
        latest++
        if (!defaultsOnly) latestFull = latest
        return Request(latest, defaultsOnly)
    }

    @Synchronized
    private fun current(request: Request): L10n? {
        val version = if (request.defaultsOnly) latest else latestFull
        return if (request.version == version) strings else null
    }

    /** Alias migration is a serialized write, not a new snapshot or logout. */
    suspend fun <T> changeLauncher(change: () -> T): T = writes.withLock { change() }

    suspend fun applyIfCurrent(request: Request, write: (L10n) -> Boolean): Boolean = writes.withLock {
        val labels = current(request) ?: return@withLock false
        write(labels) && current(request) != null
    }
}
