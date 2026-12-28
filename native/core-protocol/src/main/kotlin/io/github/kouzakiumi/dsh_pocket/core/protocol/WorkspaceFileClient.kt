package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

const val WORKSPACE_PREVIEW_BYTES = 8 * 1024 * 1024
const val WORKSPACE_FILE_TRANSFER_LIMIT = 1024L * 1024 * 1024
private const val WINDOW = 1024 * 1024
private const val LINES = 500
private const val MAX_ENTRIES = 2000
private val drive = Regex("^[a-zA-Z]:")

/** Only host-relative names are accepted from a listing, a search, or a UI action. */
fun validWorkspaceFilePath(path: String): Boolean =
    path.length in 1..4096 && !drive.containsMatchIn(path) &&
        path.split('/').all { segment ->
            segment.isNotBlank() && segment != "." && segment != ".." &&
                segment.none { it == '\\' || it.isISOControl() }
        }

data class WorkspaceFileEntry(val path: String, val directory: Boolean, val bytes: Long?) {
    val name get() = path.substringAfterLast('/')
}
data class WorkspaceDirectory(val children: List<WorkspaceFileEntry>, val truncated: Boolean)
data class WorkspaceFileStat(val absolutePath: String?, val version: String?, val bytes: Long?)
data class WorkspaceFileText(
    val text: String,
    val stat: WorkspaceFileStat,
    val lines: Int,
    val next: Int?,
)
data class WorkspaceFilePayload(val data: ByteArray, val stat: WorkspaceFileStat, val missingFonts: List<String> = emptyList())

/** Bound to the selected session. All reads are unary on its authenticated carrier. */
class WorkspaceFileClient(private val carrier: DshCarrier, private val sessionId: String) {
    init { require(sessionId.isNotBlank()) }

    private val targets = WorkspaceFileTarget(carrier, sessionId)
    val canSearch get() = carrier.allowsEndpoint("workspaceFiles/search") || carrier.allowsEndpoint("fileReferences/list")
    val canDownload get() = carrier.allowsEndpoint("workspaceFiles/readBytes") && carrier.allowsEndpoint("workspaceFiles/stat")
    val canConvertOffice get() = carrier.allowsEndpoint("workspaceFiles/stat") &&
        (carrier.allowsEndpoint("officeKit/render") || carrier.allowsEndpoint("officeToPdf/render"))

    private suspend fun call(endpoint: String, args: JsonObject, timeout: Duration? = null): JsonElement {
        currentCoroutineContext().ensureActive()
        if (!carrier.allowsEndpoint(endpoint)) {
            throw DshRemoteException("workspace-file/unsupported", "Endpoint unavailable")
        }
        val result = carrier.call(endpoint, args, timeout)
        currentCoroutineContext().ensureActive()
        return when (result) {
            is DshRpcResult.Error -> throw result.error
            is DshRpcResult.Ok -> result.value ?: invalid()
        }
    }

    suspend fun watchArguments(folder: String): JsonObject = targets.resolve(folder)

    fun retryWatch(target: JsonObject, frame: JsonObject): Boolean {
        val error = frame["error"] as? JsonObject ?: return false
        return targets.retry("workspaceFiles/changes", target, DshRemoteException(
            error.string("code") ?: return false, error.string("message") ?: return false,
            error["details"] as? JsonObject,
        ))
    }

    private suspend fun read(
        endpoint: String,
        path: String,
        options: JsonObjectBuilder.() -> Unit = {},
    ): Pair<JsonObject, JsonObject> {
        val search = endpoint == "workspaceFiles/search"
        require((path.isEmpty() && (endpoint == "workspaceFiles/list" || search)) || validWorkspaceFilePath(path))
        if (!carrier.allowsEndpoint(endpoint)) throw DshRemoteException("workspace-file/unsupported", "Endpoint unavailable")
        val target = targets.resolve(path, search)
        suspend fun fetch(args: JsonObject): Pair<JsonObject, JsonObject> {
            val result = call(endpoint, buildJsonObject {
                args.forEach { (name, value) -> put(name, value) }
                options()
            })
            return args to (result as? JsonObject ?: invalid())
        }
        return try {
            fetch(target)
        } catch (failure: DshRemoteException) {
            if (!targets.retry(endpoint, target, failure)) throw failure
            fetch(targets.resolve(path, search))
        }
    }

    suspend fun list(path: String): WorkspaceDirectory {
        val value = read("workspaceFiles/list", path).second
        val rows = value["entries"] as? JsonArray ?: invalid()
        val children = rows.take(MAX_ENTRIES).mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val name = row.string("name")?.takeIf { '/' !in it } ?: return@mapNotNull null
            val child = if (path.isEmpty()) name else "$path/$name"
            if (!validWorkspaceFilePath(child)) return@mapNotNull null
            val directory = when (row.string("type")) {
                "directory" -> true
                "file" -> false
                else -> return@mapNotNull null
            }
            WorkspaceFileEntry(child, directory, (row["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 })
        }.distinctBy { it.path }
        return WorkspaceDirectory(children, rows.size > MAX_ENTRIES || value["truncated"] == JsonPrimitive(true))
    }

    suspend fun search(query: String): WorkspaceDirectory {
        require(query.isNotBlank() && query.length <= 512 && query.none { it.isISOControl() })
        val endpoint = "workspaceFiles/search"
        if (carrier.allowsEndpoint(endpoint)) {
            val result = try {
                read(endpoint, "") {
                    putJsonObject("request") {
                        put("query", query.trim())
                        putJsonArray("excludedPaths") {}
                        put("includeHidden", false)
                        put("respectGitignore", true)
                    }
                }.second
            } catch (failure: DshException) {
                if (!carrier.allowsEndpoint("fileReferences/list") ||
                    !carrier.optionalEndpointAbsent(endpoint, failure)) throw failure
                null
            }
            if (result != null) return candidates(result["matches"] as? JsonArray ?: invalid(), "type",
                result["incomplete"] == JsonPrimitive(true) || result["truncated"] == JsonPrimitive(true))
        }
        val rows = call("fileReferences/list", buildJsonObject {
            put("agentId", sessionId)
            put("query", query.trim())
        }) as? JsonArray ?: invalid()
        return candidates(rows, "kind", false)
    }

    private fun candidates(rows: JsonArray, kind: String, truncated: Boolean): WorkspaceDirectory {
        val hits = rows.take(MAX_ENTRIES).mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val path = row.string("path")?.takeIf(::validWorkspaceFilePath) ?: return@mapNotNull null
            val directory = when (row.string(kind)) {
                "directory" -> true
                "file" -> false
                null -> if (kind == "kind") false else return@mapNotNull null
                else -> return@mapNotNull null
            }
            WorkspaceFileEntry(path, directory, null)
        }.distinctBy { it.path }
        return WorkspaceDirectory(hits, truncated || rows.size > MAX_ENTRIES)
    }

    suspend fun stat(path: String) = read("workspaceFiles/stat", path).second.identity()

    private suspend fun stat(target: JsonObject): WorkspaceFileStat =
        (call("workspaceFiles/stat", target) as? JsonObject ?: invalid()).identity()

    /** 1-based, advancing by the actual number returned. Reduce the read-only
     * request on an explicit page-size refusal, never on an ambiguous failure. */
    suspend fun text(path: String, offset: Int = 1, expected: WorkspaceFileStat? = null): WorkspaceFileText {
        require(offset > 0)
        var limit = LINES
        while (true) {
            val response = try {
                read("workspaceFiles/read", path) {
                    putJsonObject("range") { put("offset", offset); put("limit", limit) }
                }.second
            } catch (e: DshRemoteException) {
                if (e.code != "workspace-file/too-large" || limit == 1) throw e
                limit = (limit / 2).coerceAtLeast(1)
                continue
            }
            val identity = response.identity()
            expected?.checkRevision(identity)
            if ((response.number("offset") ?: offset.toLong()) != offset.toLong()) invalid()
            val count = response.number("lines")?.takeIf { it in 0..limit.toLong() }?.toInt() ?: invalid()
            val eof = response.eof()
            val text = response.string("text") ?: invalid()
            if (count == 0 && (!eof || text.isNotEmpty()) || offset > Int.MAX_VALUE - count ||
                '\u0000' in text || text.length > 2 * WINDOW || text.encodeToByteArray().size > 2 * WINDOW
            ) invalid()
            return WorkspaceFileText(text, identity, count, if (eof) null else offset + count)
        }
    }

    suspend fun preview(path: String, expected: WorkspaceFileStat? = null): WorkspaceFilePayload {
        val sink = ByteArrayOutputStream()
        val stat = copyTo(path, sink, expected, WORKSPACE_PREVIEW_BYTES.toLong())
        return WorkspaceFilePayload(sink.toByteArray(), stat)
    }

    private suspend fun window(target: JsonObject, offset: Long, length: Int): JsonObject {
        require(offset >= 0 && length in 1..WINDOW)
        val part = call("workspaceFiles/readBytes", buildJsonObject {
            target.forEach { (name, value) -> put(name, value) }
            putJsonObject("options") {
                putJsonObject("range") { put("offset", offset); put("length", length) }
            }
        }) as? JsonObject ?: invalid()
        if ((part.number("offset") ?: offset) != offset) invalid()
        return part
    }

    /** A large archive needs only its footer and directory, never the entries themselves. */
    suspend fun archive(path: String, expected: WorkspaceFileStat? = null): WorkspaceFileArchive {
        val (target, first) = read("workspaceFiles/stat", path)
        var identity = first.identity()
        expected?.checkRevision(identity)
        val size = identity.bytes ?: invalid()
        var windows = 0
        val entries = readWorkspaceZip(size) { start, count ->
            if (start < 0 || count !in 0..WORKSPACE_PREVIEW_BYTES || start > size - count) invalid()
            val result = ByteArray(count)
            var index = 0
            while (index < count) {
                if (++windows > 128) invalid()
                val length = minOf(WINDOW, count - index)
                val part = window(target, start + index, length)
                val info = part.identity()
                identity = identity.mergeWindow(info)
                val bytes = part.binary(length)
                if (bytes.isEmpty() || part.eof() && start + index + bytes.size != size) invalid()
                bytes.copyInto(result, index)
                index += bytes.size
            }
            result
        }
        identity.checkRevision(stat(target))
        return WorkspaceFileArchive(entries, identity)
    }

    private fun WorkspaceFileStat.mergeWindow(other: WorkspaceFileStat): WorkspaceFileStat {
        if (version != null && other.version != null && version != other.version ||
            absolutePath != null && other.absolutePath != null && absolutePath != other.absolutePath ||
            bytes != null && other.bytes != null && bytes != other.bytes
        ) changed()
        return WorkspaceFileStat(absolutePath ?: other.absolutePath, version ?: other.version, bytes ?: other.bytes)
    }

    /**
     * Write into a private staging file. The caller can publish it only after the
     * final stat has confirmed the source. Never switch to another download route
     * or append to a previous partial result following a transport failure.
     */
    suspend fun copyTo(
        path: String,
        sink: OutputStream,
        expected: WorkspaceFileStat? = null,
        limit: Long = WORKSPACE_FILE_TRANSFER_LIMIT,
        progress: (Long, Long?) -> Unit = { _, _ -> },
    ): WorkspaceFileStat {
        require(limit in 0..WORKSPACE_FILE_TRANSFER_LIMIT)
        val (target, first) = read("workspaceFiles/stat", path)
        val before = first.identity()
        expected?.checkRevision(before)
        var identity = before
        if ((before.bytes ?: 0) > limit) tooLarge()
        var delivered = 0L
        var windows = 0
        progress(0, before.bytes)
        while (true) {
            if (++windows > 16_384) invalid()
            val part = window(target, delivered, WINDOW)
            identity = identity.mergeWindow(part.identity())
            val total = identity.bytes
            if ((total ?: 0) > limit) tooLarge()
            val bytes = part.binary(WINDOW)
            val eof = part.eof()
            val end = delivered + bytes.size
            if (end > limit) tooLarge()
            if (bytes.isEmpty() && !eof) invalid()
            if (total != null && (end > total || (eof && end != total))) changed()
            currentCoroutineContext().ensureActive()
            if (bytes.isNotEmpty()) sink.write(bytes)
            delivered = end
            progress(delivered, total)
            if (eof) break
        }
        val after = stat(target)
        before.checkRevision(after)
        identity = identity.mergeWindow(after)
        if (after.bytes != null && after.bytes != delivered) changed()
        return identity.copy(bytes = delivered)
    }

    suspend fun office(path: String, expected: WorkspaceFileStat? = null): WorkspaceFilePayload {
        val before = stat(path)
        expected?.checkRevision(before)
        // OfficeKit has its own session-scoped contract, including on 0.4.
        suspend fun render(endpoint: String) = call(endpoint, buildJsonObject {
            put("workspaceFileScopeId", sessionId)
            put("path", path)
            put("priority", "foreground")
        }, 3.minutes) as? JsonObject ?: invalid()
        val primary = "officeKit/render"
        val legacy = "officeToPdf/render"
        val response = if (!carrier.allowsEndpoint(primary)) render(legacy) else try {
            render(primary)
        } catch (e: DshException) {
            val absent = (e is DshHttpException && e.statusCode == 404) ||
                (e is DshRemoteException && e.code == "gateway/invocation-unavailable" &&
                    e.details?.get("endpoint") == JsonPrimitive(primary))
            if (!absent || !carrier.allowsEndpoint(legacy)) throw e
            render(legacy)
        }
        val pdf = response.binary(WORKSPACE_PREVIEW_BYTES)
        before.checkRevision(stat(path))
        val fonts = (response["missingFonts"] as? JsonArray)?.take(32)?.mapNotNull {
            (it as? JsonPrimitive)?.takeIf { font -> font.isString }?.content?.take(128)
        }.orEmpty()
        return WorkspaceFilePayload(pdf, before, fonts)
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.number(key: String): Long? = when (val field = this[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> field.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 } ?: invalid()
        else -> invalid()
    }

    private fun JsonObject.eof() = when (this["eof"]) {
        JsonPrimitive(true) -> true
        JsonPrimitive(false) -> false
        else -> invalid()
    }

    private fun JsonObject.identity(): WorkspaceFileStat {
        fun token(key: String): String? {
            if (this[key] == null || this[key] == JsonNull) return null
            val value = string(key) ?: invalid()
            if (value.length > 8192 || value.any { it.isISOControl() }) invalid()
            return value.ifEmpty { null }
        }
        return WorkspaceFileStat(token("absolutePath"), token("version"), number("bytes"))
    }

    private fun WorkspaceFileStat.checkRevision(other: WorkspaceFileStat) {
        if (version != null && version != other.version ||
            absolutePath != null && absolutePath != other.absolutePath ||
            bytes != null && other.bytes != null && bytes != other.bytes
        ) changed()
    }

    private fun JsonObject.binary(limit: Int): ByteArray = when (val data = this["data"]) {
        is JsonArray -> {
            if (data.size > limit) tooLarge()
            ByteArray(data.size) { index ->
                (data[index] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                    ?.takeIf { it in 0..255 }?.toByte() ?: invalid()
            }
        }
        is JsonPrimitive -> {
            if (!data.isString) invalid()
            if (data.content.length > ((limit + 2) / 3) * 4) tooLarge()
            val bytes = try {
                Base64.getDecoder().decode(data.content)
            } catch (_: IllegalArgumentException) { invalid() }
            if (bytes.size > limit) tooLarge()
            bytes
        }
        else -> invalid()
    }

    private fun changed(): Nothing = throw DshRemoteException("workspace-file/changed", "File changed while reading")
    private fun tooLarge(): Nothing = throw DshRemoteException("workspace-file/too-large", "File exceeds limit")
    private fun invalid(): Nothing = throw DshProtocolException("Invalid workspace file response")
}
