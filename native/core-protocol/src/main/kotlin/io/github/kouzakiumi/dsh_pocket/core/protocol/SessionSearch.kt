package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.*

/** Only the active chat can opt in to Forge. No generic public stream or automatic replay. */
fun DshCarrier.worktreeFrames(sessionId: String): Flow<JsonObject> {
    require(sessionId.isNotBlank())
    return observeSession("worktreeUi/follow", buildJsonObject { put("sessionId", sessionId) })
}

/** Finite read, tied to the observer. A reconnect never replays the previous stream. */
internal fun DshCarrier.observeSession(endpoint: String, args: JsonObject): Flow<JsonObject> = flow {
    if (!allowsEndpoint(endpoint)) throw DshCarrierRefusedException("unavailable", endpoint)
    val id = newRpcId()
    val frames = Channel<JsonObject>(Channel.UNLIMITED)
    val link = openLink()
    try {
        link.start(onFrame = { row ->
            if (row["streamId"] == JsonPrimitive(id)) frames.trySend(row)
        }, onLost = { cause, _ -> frames.close(cause) })
        currentCoroutineContext().ensureActive()
        link.open(id, endpoint, buildJsonObject { put("args", args) })
        for (row in frames) {
            currentCoroutineContext().ensureActive()
            when (row["type"]) {
                JsonPrimitive("item") -> emit(row["value"] as? JsonObject ?: throw DshProtocolException("Invalid $endpoint item"))
                JsonPrimitive("end") -> break
                JsonPrimitive("error") -> {
                    val error = row["error"] as? JsonObject
                    throw DshRemoteException(error?.stringValue("code") ?: "unknown",
                        error?.stringValue("message") ?: endpoint, error?.get("details") as? JsonObject)
                }
                else -> throw DshProtocolException("Unexpected $endpoint frame")
            }
        }
    } finally {
        frames.cancel()
        withContext(NonCancellable) {
            runCatching { link.cancel(id) }
            runCatching { link.close(1000, "observer closed") }
        }
    }
}

/** DSH uses numbered alpha/beta/rc releases. Unknown or malformed versions grant no write capability. */
fun sessionReleaseAtLeast(version: String?, minimum: String = "0.4.0-rc.1"): Boolean {
    fun parse(text: String?): List<Int>? {
        val parts = releasePattern.matchEntire(text ?: return null)?.groupValues ?: return null
        val build = when (parts[4]) { "alpha" -> 0; "beta" -> 1; "rc" -> 2; else -> 3 }
        return (1..3).map { parts[it].toIntOrNull() ?: return null } +
            listOf(build, parts[5].ifEmpty { "0" }.toIntOrNull() ?: return null)
    }
    val actual = parse(version) ?: return false
    val required = parse(minimum) ?: return false
    for (i in actual.indices) if (actual[i] != required[i]) return actual[i] > required[i]
    return true
}

private val releasePattern = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)\.(\d+))?(?:\+[A-Za-z0-9.-]+)?""")
private const val SEARCH_STREAM = "session/searchStream"
private const val SEARCH_UNARY = "session/search"

private fun JsonObject.arrayValue(key: String) = this[key] as? JsonArray
private fun JsonObject.stringValue(key: String) =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
private fun JsonObject.booleanValue(key: String) =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

suspend fun DshCarrier.searchSessionWindow(query: String, seen: List<String>? = null): SessionSearchPage {
    suspend fun read(endpoint: String): SessionSearchPage {
        currentCoroutineContext().ensureActive()
        if (!allowsEndpoint(endpoint)) throw DshCarrierRefusedException("unavailable", endpoint)
        if (endpoint == SEARCH_UNARY) return SessionDirectory.from(this).searchSessionsPage(query)
        val included = seen.orEmpty().toMutableSet()
        val args = buildJsonObject {
            putJsonObject("request") {
                put("query", query)
                put("archived", "include")
                if (seen != null) put("continuation", true)
                if (included.isNotEmpty()) {
                    put("expanded", true)
                    put("seen", JsonArray(included.map(::JsonPrimitive)))
                }
            }
        }
        val items = mutableListOf<SessionSearchHit>()
        val done = observeSession(endpoint, args).firstOrNull { frame ->
            if (frame.stringValue("type") == "matches") {
                for (raw in frame.arrayValue("items").orEmpty()) {
                    val hit = raw as? JsonObject ?: continue
                    val id = hit.stringValue("sessionId")?.takeIf { it.isNotBlank() } ?: continue
                    if (included.add(id)) items += SessionSearchHit(id, hit.stringValue("snippet").orEmpty())
                }
            }
            frame.stringValue("type") == "done"
        } ?: throw DshProtocolException("Search ended without a done frame")
        if (done.booleanValue("available") == false) throw DshRemoteException("session/search-disabled", "Search is disabled")
        val more = done.booleanValue("hasMore") == true && items.isNotEmpty()
        val indexing = done.booleanValue("complete") == false &&
            (done["progress"] as? JsonObject)?.stringValue("state") == "indexing"
        return SessionSearchPage(items, more, more || indexing && (seen == null || items.isNotEmpty()))
    }
    // A continuation must never replay a legacy first page.
    if (seen != null) return read(SEARCH_STREAM)
    val streamFirst = hostVersion == null || sessionReleaseAtLeast(hostVersion)
    val first = if (streamFirst) SEARCH_STREAM else SEARCH_UNARY
    val second = if (streamFirst) SEARCH_UNARY else SEARCH_STREAM
    if (allowsEndpoint(first)) try {
        return read(first)
    } catch (error: DshException) {
        if (!allowsEndpoint(second) || !optionalEndpointAbsent(first, error)) throw error
    }
    return read(second)
}
