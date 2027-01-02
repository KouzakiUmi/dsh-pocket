package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.serialization.json.*

private const val STATE = "execHostOption/state"
private const val LIST = "execHostOption/listDirectories"
private const val SET = "execHostOption/setSelection"
private const val CLEAR = "execHostOption/clearSelection"

internal data class ExecMachine(val handle: String, val displayName: String)
internal data class ExecSelection(val host: String, val cwd: String)
internal data class ExecHostState(val hosts: List<ExecMachine>, val selection: ExecSelection?) {
    fun label(s: L10n, phone: Boolean): String {
        val selected = selection ?: return if (phone) s.execHostLocalPhone else s.execHostLocal
        val name = hosts.firstOrNull { it.handle == selected.host }?.displayName ?: selected.host
        return name + " · " + (folderName(selected.cwd) ?: selected.cwd)
    }
}

private fun JsonObject.safeText(field: String) = this[field].presetString()?.takeIf {
    it.length in 1..4096 && it.isNotBlank() && it.none(Char::isISOControl)
} ?: presetFail(PresetIssue.Malformed)

private fun JsonObject.path(name: String) = safeText(name).takeIf(::isAbsoluteHostDirectory)
    ?: presetFail(PresetIssue.Malformed)

private fun JsonElement?.selection(): ExecSelection = presetObject().let { ExecSelection(it.safeText("host"), it.path("cwd")) }

internal fun execFailure(s: L10n, error: Throwable, write: Boolean = false): String {
    val fallback = if (write) s.execHostFailed else s.execHostListFailed
    if (error !is DshRemoteException) return fallback
    val message = error.message.lowercase()
    return when (error.code) {
        "execHostOption/not-a-directory" -> s.execHostErrNoFolder
        "execHostOption/unknown-host" -> s.execHostErrUnknownHost
        "execHostOption/refused" -> s.execHostErrRefused
        "execHostOption/unavailable" -> when {
            "host key" in message || "identification has changed" in message -> s.execHostErrHostKey
            "permission denied" in message || "authentication failed" in message ||
                "too many authentication" in message -> s.execHostErrAuth
            "could not resolve hostname" in message || "nodename nor servname" in message -> s.execHostErrNoHost
            "connection refused" in message -> s.execHostErrConnRefused
            "timed out" in message || "no route to host" in message || "network is unreachable" in message -> s.execHostErrNetwork
            Regex("""\b(curl|tar|sha256sum|shasum|download\w*|bootstrap\w*)\b""").containsMatchIn(message) -> s.execHostErrPrepare
            else -> s.execHostErrUnavailable
        }
        else -> fallback
    }
}

/** The phone never constructs an execution target. Only a directory returned for the selected
 * registration on the same mount can be committed, and no command is run via these endpoints. */
internal class ExecHostOption(
    private val owner: PresetHost, private val session: String, private val writable: () -> Boolean,
) {
    private val args = buildJsonObject {
        require(session.isNotBlank() && session.none(Char::isISOControl))
        put("sessionId", session)
    }
    private var latest: ExecHostState? = null
    private var listing: Pair<ExecMachine, DirectoryLevel>? = null
    private var generation = 0L
    private var saving = false

    val canChoose get() = writable() && owner.allows(STATE, LIST, SET)
    val canClear get() = writable() && owner.allows(STATE, CLEAR)

    suspend fun load(): ExecHostState? {
        check(!saving)
        val ticket = ++generation
        listing = null
        latest = null
        if (!owner.allows(STATE)) return null
        val body = try {
            owner.read(STATE, args, optionalRoute = true).presetObject()
        } catch (error: DshHttpException) {
            if (error.statusCode == 404) return null
            throw error
        } catch (error: DshRemoteException) {
            if (error.code == "gateway/invocation-unavailable" && error.details?.field("endpoint") == STATE) return null
            throw error
        }
        val rows = body["hosts"] as? JsonArray ?: presetFail(PresetIssue.Malformed)
        requirePreset(rows.size <= 2000 && "selection" in body)
        val hosts = rows.map {
            val item = it.presetObject()
            ExecMachine(item.safeText("handle"), item.safeText("displayName"))
        }
        requirePreset(hosts.distinctBy { it.handle }.size == hosts.size)
        val state = ExecHostState(hosts, if (body["selection"] == JsonNull) null else body["selection"].selection())
        check(ticket == generation)
        latest = state
        return state
    }

    fun leaveFolders() {
        listing = null
        generation++
    }

    suspend fun folders(host: ExecMachine, path: String?): DirectoryLevel {
        check(!saving && canChoose && latest?.hosts?.any { it === host } == true)
        require(path == null || path.length in 1..4096 && path.isNotBlank() && path.none(Char::isISOControl))
        val ticket = ++generation
        listing = null
        val body = owner.read(LIST, buildJsonObject {
            put("handle", host.handle)
            if (path != null) put("path", path)
        }).presetObject()
        fun entries(field: String): List<DirectoryEntry> {
            val rows = body[field] as? JsonArray ?: presetFail(PresetIssue.Malformed)
            return rows.take(2000).map {
                val row = it.presetObject()
                val name = row.safeText("name")
                DirectoryEntry(name, row.path("path"), name.startsWith('.') || row.flag("hidden"))
            }.distinctBy { it.path }
        }
        val current = body.path("path")
        body.path("root")
        val truncated = body["truncated"].presetFlag() ?: presetFail(PresetIssue.Malformed)
        val level = DirectoryLevel(current, body.path("home"), entries("crumbs").ifEmpty {
            listOf(DirectoryEntry(current, current))
        }, entries("directories"), truncated || body["directories"]!!.jsonArray.size > 2000)
        check(ticket == generation && canChoose)
        listing = host to level
        return level
    }

    suspend fun save(host: ExecMachine?, level: DirectoryLevel?): ExecHostState {
        val snapshot = checkNotNull(latest)
        check(!saving)
        if (host == null) check(canClear && level == null && snapshot.selection != null)
        else check(canChoose && level != null && listing?.first === host && listing?.second === level)
        saving = true
        try {
            val selected = if (host == null) {
                owner.request(CLEAR, args)
                null
            } else {
                owner.request(SET, buildJsonObject {
                    put("sessionId", session)
                    put("handle", host.handle)
                    put("cwd", checkNotNull(level).path)
                }).selection().also { requirePreset(it.host == host.handle) }
            }
            listing = null
            return snapshot.copy(selection = selected).also { latest = it }
        } finally {
            saving = false
        }
    }
}
