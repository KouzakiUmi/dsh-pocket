package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionFollow
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionWire
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.*
import org.json.JSONObject

internal const val CHILD_PROMPT = "subagents/prompt"

internal fun childMode(entry: JsonObject?, identity: JsonObject?): String {
    val modes = listOfNotNull(entry, identity).filter { "mode" in it }.map { it.text("mode") }
    return when {
        "external" in modes -> "external"
        "one-shot" in modes -> "one-shot"
        modes.isNotEmpty() && modes.all { it == "continuable" } -> "continuable"
        else -> "unknown"
    }
}

/** Re-read both endpoints of the address. A catalog-only child is not sufficient authority to send. */
internal fun confirmedChild(parent: String, child: String, rows: List<SessionSummary>): Boolean {
    if (parent.isBlank() || child.isBlank() || child == parent) return false
    val owner = rows.singleOrNull { it.sessionId == parent } ?: return false
    val target = rows.singleOrNull { it.sessionId == child } ?: return false
    if (!target.isSubagent || target.parentSessionId != parent) return false
    val entries = (owner.projections.values["subagentCatalog"] as? JsonArray).orEmpty()
        .filterIsInstance<JsonObject>().filter { it.text("id") == child }
    if (entries.size > 1) return false
    val identity = target.projections.values["subagent"]
    if (identity != null && identity !is JsonObject) return false
    return childMode(entries.singleOrNull(), identity as? JsonObject) == "continuable"
}

private val release = Regex("""v?(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)\.(\d+))?""")

internal fun promptByChild(version: String?): Boolean {
    val parts = release.matchEntire(version?.trim()?.substringBefore('+') ?: return false)?.groupValues ?: return false
    val target = listOf(0, 2, 3)
    for (index in target.indices) {
        val number = parts[index + 1].toIntOrNull() ?: return false
        if (number != target[index]) return number > target[index]
    }
    return parts[4] != "alpha" || (parts[5].toIntOrNull() ?: 0) >= 4
}

internal data class ChildInput(
    val text: String, val images: List<PromptImage>, val mode: PromptMode,
    val requestId: String = UUID.randomUUID().toString(),
)

internal data class ChildScreenState(val items: List<ChatItem>, val running: Boolean, val eligible: Boolean)

/** One passive, explicitly addressed follow. This visit never activates a session, listens to Host
 * events or joins the parent's command path. Each fresh link starts without a grant. */
internal class ChildVisit(
    private val carrier: DshCarrier, private val parent: String, private val child: String,
    private val current: () -> Boolean,
) {
    private val disposed = AtomicBoolean()
    private val sending = AtomicBoolean()
    @Volatile private var synchronized = false
    @Volatile private var grant: Any? = null
    private val legacyStop = "subagents/interruptByParent"
    private val userStop = "subagents/interruptByUser"
    private val stopEndpoint get() = if (carrier.allowsEndpoint(legacyStop)) legacyStop else userStop
    val canStop get() = carrier.allowsEndpoint(stopEndpoint)
    fun retire() { disposed.set(true); grant = null }
    fun live() = !disposed.get() && synchronized && current() && carrier.allowsEndpoint("session/follow") &&
        carrier.allowsEndpoint("session/list") && carrier.allowsEndpoint(CHILD_PROMPT)

    fun toggle(previous: Any?): Any? {
        if (previous !== grant || !live()) return null
        grant = if (previous == null) Any() else null
        return grant
    }

    fun watch() = flow {
        require(parent.isNotBlank() && child.isNotBlank() && parent != child)
        check(!disposed.get() && carrier.allowsEndpoint("session/follow"))
        val id = UUID.randomUUID().toString()
        val address = JSONObject().put("kind", "subagent").put("parentSessionId", parent)
            .put("childSessionId", child).put("mode", "continuable")
        val payload = SessionWire.follow(id, address).getJSONObject("payload")
        val incoming = Channel<JsonObject>(128)
        val follow = SessionFollow(child)
        val epoch = follow.begin()
        val link = carrier.openLink()
        fun fail() { retire(); incoming.close() }
        try {
            link.start(onFrame = { frame ->
                if (frame.text("streamId") == id) {
                    val value = frame["value"] as? JsonObject
                    if (frame.text("type") != "item" || value == null || !incoming.trySend(value).isSuccess) fail()
                }
            }, onLost = { _, _ -> fail() })
            link.open(id, "session/follow", Json.parseToJsonElement(payload.toString()).jsonObject)
            val first = withTimeoutOrNull(20_000) { incoming.receive() } ?: error("Missing child snapshot")
            val snapshot = teamSnapshot(parent, child, first)
            val identity = snapshot.projections.values
            synchronized = !identity.has("subagent") ||
                identity.optJSONObject("subagent")?.opt("mode") == "continuable"
            var frame = first
            while (!disposed.get()) {
                val event = frame["event"] as? JsonObject
                if (event?.text("type") == "subagent/descriptor") {
                    synchronized = false
                    grant = null
                }
                when (epoch.accept(JSONObject(frame.toString()))) {
                    SessionFollow.Result.APPLIED -> emit(ChildScreenState(follow.transcript.items,
                        follow.transcript.running, synchronized))
                    SessionFollow.Result.DUPLICATE -> Unit
                    else -> error("Child session lost synchronization")
                }
                frame = incoming.receive()
            }
            error("Child session closed")
        } finally {
            retire()
            epoch.retire()
            incoming.cancel()
            runCatching { link.cancel(id) }
            withContext(NonCancellable) { runCatching { link.close() } }
        }
    }.flowOn(Dispatchers.Default)

    suspend fun submit(token: Any, input: ChildInput?, unchanged: () -> Boolean): Boolean {
        fun authorized() = token === grant && live() && unchanged()
        if (!authorized() || !sending.compareAndSet(false, true)) return false
        try {
            val version = if (input != null && carrier is HttpWsCarrier) carrier.sessionRelease() else carrier.hostVersion
            currentCoroutineContext().ensureActive()
            if (!authorized()) return false
            val sessions = SessionDirectory.from(carrier).listSessions()
            currentCoroutineContext().ensureActive()
            if (!authorized() || !confirmedChild(parent, child, sessions)) return false
            val endpoint = if (input == null) stopEndpoint else CHILD_PROMPT
            val args = buildJsonObject {
                fun JsonObjectBuilder.address(short: Boolean) {
                    put("childSessionId", child)
                    if (!short) {
                        put("parentSessionId", parent)
                        put("mode", "continuable")
                    }
                }
                if (input == null) address(endpoint == userStop)
                else putJsonObject("request") {
                    require(input.text.isNotBlank() || input.images.isNotEmpty())
                    address(promptByChild(version))
                    put("requestId", input.requestId)
                    put("delivery", input.mode.wire)
                    put("clientTimeZone", ZoneId.systemDefault().id)
                    putJsonArray("content") {
                        if (input.text.isNotEmpty()) addJsonObject { put("type", "text"); put("text", input.text) }
                        for (image in input.images) addJsonObject {
                            put("type", "image")
                            put("mediaType", image.mediaType.trim().lowercase())
                            put("data", image.base64Data)
                            image.name?.let { put("name", it) }
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (!authorized() || !carrier.allowsEndpoint(endpoint)) return false
            when (val reply = carrier.call(endpoint, args)) {
                is DshRpcResult.Error -> throw reply.error
                is DshRpcResult.Ok -> return token === grant && live()
            }
        } finally {
            sending.set(false)
        }
    }
}
