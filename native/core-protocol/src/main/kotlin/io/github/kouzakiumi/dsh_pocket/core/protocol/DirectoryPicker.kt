package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val LIST = "directoryPicker/list"
private const val CREATE = "directoryPicker/createDirectory"
private const val MAX_ENTRIES = 2000

fun isHostFolderName(name: String): Boolean = name.isNotBlank() && name == name.trim() &&
    name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.isISOControl() }

/** The Host may run on Windows. Keep the original path, including its separators. */
fun isAbsoluteHostDirectory(path: String): Boolean =
    (path.startsWith('/') || (path.length >= 3 &&
        (path[0] in 'A'..'Z' || path[0] in 'a'..'z') &&
        path[1] == ':' && (path[2] == '/' || path[2] == '\\'))) &&
        path.none { it.isISOControl() }

data class DirectoryEntry(val name: String, val path: String, val hidden: Boolean = false)

data class DirectoryLevel(
    val path: String,
    val home: String?,
    val crumbs: List<DirectoryEntry>,
    val entries: List<DirectoryEntry>,
    val truncated: Boolean,
    val canCreateDirectory: Boolean = false,
)

/** A single Host directory listing. This call has no session scope and opens no streams. */
class DirectoryPicker(private val carrier: DshCarrier) {
    private var listed: DirectoryLevel? = null
    val canBrowse: Boolean get() = carrier.allowsEndpoint(LIST)

    /** Relay lists advertise directory creation per level, independently of the transport allow-list. */
    fun canCreate(level: DirectoryLevel): Boolean = listed === level && canBrowse && carrier.allowsEndpoint(CREATE) &&
        (carrier.kind != "remote-relay" || level.canCreateDirectory)

    suspend fun create(level: DirectoryLevel, name: String): String {
        require(isAbsoluteHostDirectory(level.path) && isHostFolderName(name))
        if (!canCreate(level)) throw DshRemoteException("directory-picker/unavailable", "Creation unavailable")
        val args = buildJsonObject { put("path", level.path); put("name", name) }
        return when (val result = carrier.call(CREATE, args)) {
            is DshRpcResult.Error -> throw result.error
            is DshRpcResult.Ok -> result.value.text()?.takeIf(::isAbsoluteHostDirectory) ?: invalidListing()
        }
    }

    suspend fun list(path: String? = null): DirectoryLevel {
        require(path == null || isAbsoluteHostDirectory(path)) { "Expected an absolute Host directory" }
        if (!canBrowse) {
            throw DshRemoteException("directory-picker/unavailable", "Host directory browsing unavailable")
        }
        // Omitting path asks the Host for its home. Paths are never joined on the phone.
        val args = buildJsonObject { if (path != null) put("path", path) }
        val level = readWhenReady({ true }) {
            when (val result = carrier.call(LIST, args)) {
                is DshRpcResult.Error -> throw result.error
                is DshRpcResult.Ok -> result.value as? JsonObject ?: invalidListing()
            }
        }
        val current = level["path"].text()?.takeIf(::isAbsoluteHostDirectory) ?: invalidListing()
        val crumbs = level.rows("crumbs").mapNotNull(::entry)
        val entries = level.rows("entries")
        return DirectoryLevel(
            path = current,
            home = level["home"].text()?.takeIf(::isAbsoluteHostDirectory),
            crumbs = crumbs.ifEmpty { listOf(DirectoryEntry(current, current)) },
            entries = entries.take(MAX_ENTRIES).mapNotNull(::entry).distinctBy { it.path },
            truncated = entries.size > MAX_ENTRIES || level["truncated"] == JsonPrimitive(true),
            canCreateDirectory = level["canCreateDirectory"] == JsonPrimitive(true),
        ).also { listed = it }
    }

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.rows(key: String): List<JsonElement> = when (val rows = this[key]) {
        null -> emptyList()
        is JsonArray -> rows
        else -> invalidListing()
    }

    private fun entry(value: JsonElement): DirectoryEntry? {
        val row = value as? JsonObject ?: return null
        val name = row["name"].text()?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return null
        val path = row["path"].text()?.takeIf(::isAbsoluteHostDirectory) ?: return null
        return DirectoryEntry(name, path, hidden = row["hidden"] == JsonPrimitive(true) || name.startsWith('.'))
    }

    private fun invalidListing(): Nothing = throw DshProtocolException("Invalid Host directory listing")
}
