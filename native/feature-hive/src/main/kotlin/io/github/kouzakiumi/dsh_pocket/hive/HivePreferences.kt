package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import kotlin.time.Duration.Companion.seconds

private val preSessionModels = setOf("acp:pi", "acp:opencode", "codex", "acp:agy")

/** Mirrors readAgentChatDefaults. The saved option directory is never sent to another process. */
private fun peerDefaults(agent: String, value: String?): JsonObject {
    val saved = value?.let { Json.parseToJsonElement(it).jsonObject }
    val learned = saved?.get("learned") == JsonPrimitive(true)
    fun pick(key: String) = (saved?.get(key) as? JsonPrimitive)
        ?.takeIf { it.isString && it.content.length in 1..512 }?.content
    val model = pick("model")
    return buildJsonObject {
        if (learned || agent in preSessionModels) model?.let { put("model", it) }
        pick("mode")?.let { put("mode", it) }
        if (learned || agent == "acp:agy" || agent == "acp:pi" && model?.startsWith("dsh-go-") == true) {
            pick("effort")?.let { put("effort", it) }
        }
    }
}

/** Older hosts may support just one operation. A cancelled owner must never issue the next one. */
private suspend fun syncPart(block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // As in the Flutter host observers, a later connection will re-read preferences.
        currentCoroutineContext().ensureActive()
    }
}

/** hostKey comes from the authenticated direct HostRef, never a mesh id from a feed. */
internal suspend fun syncHivePreferences(
    store: PrefsStore,
    hostKey: String,
    channel: AgentChannel,
    agents: List<String>,
    current: () -> Boolean,
) {
    if (hostKey.isBlank() || !current()) return
    suspend fun send(op: String, args: JsonObject) {
        currentCoroutineContext().ensureActive()
        if (current()) channel.request(op, args, 12.seconds)
    }
    val ids = agents.distinct().filter { it.isNotBlank() && it.length <= 128 && '@' !in it && it != "acp:gemini" }
    if (ids.isNotEmpty()) syncPart {
        // Never issue an initial empty write while reads are pending. Missing values intentionally
        // clear the named agent, whereas a corrupt entry must not erase a valid host preference.
        val defaults = withContext(Dispatchers.IO) {
            ids.mapNotNull { agent ->
                currentCoroutineContext().ensureActive()
                try {
                    agent to peerDefaults(agent, store.string("agent_defaults.$hostKey.$agent"))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }
        for (group in defaults.chunked(64)) {
            if (!current()) break
            send("peer-defaults", buildJsonObject { put("defaults", JsonObject(group.toMap())) })
        }
    }
    if (!current()) return
    syncPart {
        val key = "agent_disabled.$hostKey"
        val saved = withContext(Dispatchers.IO) {
            if (store.contains(key)) store.stringList(key)?.distinct()?.sorted() else null
        } ?: return@syncPart
        // Unlike peer-defaults this is a whole policy. Sending a truncated prefix would enable agents.
        if (saved.size > 64 || saved.any { it.isBlank() || it.length > 128 }) return@syncPart
        send("hive-availability", buildJsonObject { putJsonArray("initial") { saved.forEach { add(it) } } })
    }
}
