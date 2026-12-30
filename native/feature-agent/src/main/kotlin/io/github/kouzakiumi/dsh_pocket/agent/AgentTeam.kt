package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatTranscript
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionSnapshotEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.TextPart
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserMessageEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.parseFollowFrame
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal data class TeamMember(
    val id: String,
    val name: String,
    val lead: Boolean,
    val phase: String,
    val error: String?,
    val running: Boolean,
    val model: String?,
    val duty: String?,
    val mode: String = "unknown",
    val updatedAt: Instant? = null,
    val selectedModel: io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection? = null,
)

internal data class TeamTask(
    val id: String,
    val subject: String,
    val status: String,
    val description: String?,
    val owner: String?,
    val ready: Boolean,
    val dependencies: List<String>,
    val scopes: List<String>,
    val warnings: List<String>,
)

internal data class TeamBoard(
    val lead: String,
    val title: String?,
    val enabled: Boolean?,
    val members: List<TeamMember>,
    val tasks: List<TeamTask>,
    val failure: String?,
)

private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun JsonObject.strings(key: String) = (get(key) as? JsonArray).orEmpty()
    .mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }

/** The 0.2 roster carries lifecycle phases. In 0.3 only direct continuable children are teammates. */
internal fun teamBoard(lead: String, values: JsonObject, sessions: Map<String, SessionSummary> = emptyMap()): TeamBoard? {
    val team = values["agentTeam"] as? JsonObject ?: return null
    val enabled = team.flag("enabled")
    val roster = team.rows("members").filter { !it.text("id").isNullOrBlank() }
    val catalog = if (values.containsKey("subagentCatalog")) values else sessions[lead]?.projections?.values
    val seen = mutableSetOf<String>()
    val members = buildList<TeamMember> {
        fun member(id: String, name: String, phase: String, error: String?) {
            if (!seen.add(id)) return
            val row = sessions[id]
            if (row != null && id != lead && (!row.isSubagent || row.parentSessionId != lead)) return
            val identity = row?.projections?.values?.get("subagent") as? JsonObject
            val entry = catalog?.rows("subagentCatalog")?.singleOrNull { it.text("id") == id }
            val mode = if (row?.isSubagent == true && row.parentSessionId == lead)
                childModelMode(entry, identity) else "unknown"
            val selected = row?.projections?.nextModel
            add(TeamMember(id, name, id == lead, phase, error, row?.running == true,
                selected?.model, identity?.text("label"), mode, row?.updatedAt, selected))
        }
        if (roster.isNotEmpty() || enabled != true) {
            for (row in roster) {
                val id = row.text("id") ?: continue
                member(id, row.text("name") ?: id, row.text("phase") ?: "active", row.text("error"))
            }
        } else {
            member(lead, "lead", "active", null)
            for (entry in catalog?.rows("subagentCatalog").orEmpty()) {
                val id = entry.text("id")?.takeIf { it.isNotBlank() } ?: continue
                val identity = sessions[id]?.projections?.values?.get("subagent") as? JsonObject
                if (childModelMode(entry, identity) != "continuable") continue
                val name = entry.text("name")?.trim()?.ifEmpty { null } ?: entry.text("label")?.trim()?.ifEmpty { null }
                member(id, name ?: id, "active", null)
            }
        }
    }
    val tasks = team.rows("tasks").mapNotNull { row ->
        val id = row.text("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val status = row.text("status") ?: "pending"
        if (status == "deleted") return@mapNotNull null
        TeamTask(id, row.text("subject") ?: id, status, row.text("description"), row.text("ownerName"),
            row.flag("ready") == true, row.strings("blockedBy"), row.strings("writeScopes"), row.strings("writeScopeWarnings"))
    }
    return TeamBoard(lead, values.text("title") ?: sessions[lead]?.title, enabled, members, tasks, team.text("failure"))
}

internal fun TeamBoard.address(member: TeamMember): SubagentNode? {
    if (enabled == false || member.lead || member.id == lead || member.phase != "active" ||
        member.mode == "external" || members.singleOrNull { it.id == member.id } !== member) return null
    return SubagentNode(lead, member.id, member.name, member.duty, member.mode, 0, member.running, member.model,
        teamMember = true, provider = member.selectedModel?.provider)
}

internal fun TeamBoard.visited(node: SubagentNode): TeamMember? {
    if (!node.teamMember || node.parent != lead || node.depth != 0) return null
    val member = members.singleOrNull { it.id == node.id } ?: return null
    return member.takeIf { address(it)?.mode == node.mode }
}

/** Only membership and turn activity can invalidate the set of recent inbox snapshots. */
internal data class TeamMailbox(val id: String, val mode: String, val running: Boolean, val updatedAt: Instant?)

internal fun TeamBoard.mailboxes() = members.map { TeamMailbox(it.id, it.mode, it.running, it.updatedAt) }

/** The Host validates root ownership. A refused switch never changes the local projection. */
suspend fun setTeamMode(carrier: DshCarrier, lead: String, enabled: Boolean): Boolean {
    val endpoint = "agentTeams/setEnabled"
    if (!carrier.allowsEndpoint(endpoint)) return false
    try {
        val response = carrier.call(endpoint, buildJsonObject { put("agentId", lead); put("enabled", enabled) })
        if (response is DshRpcResult.Error) {
            if (response.error.code == "METHOD_NOT_ALLOWED" || response.error.code == "METHOD_NOT_FOUND") return false
            throw response.error
        }
        return true
    } catch (error: DshHttpException) {
        if (error.statusCode == 404 || error.statusCode == 405) return false
        throw error
    }
}

internal data class TeamMessage(val to: String, val from: String?, val name: String?, val time: Long, val body: String)
internal data class TeamInbox(val messages: List<TeamMessage>, val incomplete: Boolean)
private val teamPrefix = Regex("""^Team message from (.+?):\s*$""")

internal fun teamSnapshot(lead: String, recipient: String, frame: JsonObject): SessionSnapshotEvent {
    require(frame["records"] is JsonArray)
    val snapshot = parseFollowFrame(recipient, frame.toString()) as SessionSnapshotEvent
    require(snapshot.header.id == recipient)
    if (recipient == lead) require(snapshot.header.origin != "subagent")
    else require(snapshot.header.parentSession == lead && snapshot.header.origin == "subagent")
    return snapshot
}

/** Ordinary user and adjacent-agent inputs do not belong in the team's message view. */
internal fun teamMessages(snapshot: SessionSnapshotEvent): List<TeamMessage> {
    return snapshot.events.filterIsInstance<UserMessageEvent>().mapNotNull { event ->
        val source = event.message.source
        if (source.kind != "agent-message" && source.kind != "team-message") return@mapNotNull null
        val parts = event.message.parts.filterIsInstance<TextPart>().map { it.text }
        val prefix = teamPrefix.matchEntire(parts.firstOrNull().orEmpty().trim())
        val name = (source.raw.opt("senderName") as? String) ?: prefix?.groupValues?.get(1)
        if (name == null && source.kind == "agent-message") return@mapNotNull null
        val body = parts.drop(if (prefix == null) 0 else 1).joinToString("\n").trim()
        if (body.isBlank()) return@mapNotNull null
        val sender = (source.raw.opt("senderSessionId") ?: source.raw.opt("senderId")) as? String
        TeamMessage(snapshot.sessionId, sender, name, event.time, body)
    }
}

internal fun teamInboxPayload(lead: String, member: TeamMember) = buildJsonObject {
    putJsonObject("args") {
        putJsonObject("request") {
            put("maxMessages", 200)
            putJsonObject("address") {
                if (member.id == lead) {
                    put("kind", "session")
                    put("sessionId", lead)
                } else {
                    put("kind", "subagent")
                    put("parentSessionId", lead)
                    put("childSessionId", member.id)
                    put("mode", member.mode)
                }
            }
        }
    }
}

internal suspend fun readTeamInbox(carrier: DshCarrier, board: TeamBoard): TeamInbox {
    val results = teamSnapshots(carrier, board.lead, board.members, ::teamMessages)
    return TeamInbox(results.filterNotNull().flatten().sortedByDescending { it.time }, results.any { it == null })
}

internal suspend fun readTeamMember(carrier: DshCarrier, board: TeamBoard, member: TeamMember): ChatTranscript? {
    if (member.id == board.lead || member.phase != "active" || board.members.none { it === member }) return null
    return childTranscript(carrier, board.lead, member)
}

internal suspend fun childTranscript(carrier: DshCarrier, parent: String, member: TeamMember): ChatTranscript? {
    if (parent.isBlank() || member.lead || member.id == parent || member.id.isBlank() ||
        member.mode !in setOf("one-shot", "continuable", "unknown")) return null
    return teamSnapshots(carrier, parent, listOf(member)) { snapshot ->
        val transcript = ChatTranscript()
        transcript.apply(snapshot)
        transcript
    }.singleOrNull()
}

/** One passive snapshot per requested member. Never subscribe to Host events or change the active chat. */
private suspend fun <T : Any> teamSnapshots(
    carrier: DshCarrier, lead: String, members: List<TeamMember>, consume: (SessionSnapshotEvent) -> T,
): List<T?> = withContext(Dispatchers.Default) {
    val requests = members.associateBy { UUID.randomUUID().toString() }
    if (requests.isEmpty()) return@withContext emptyList()
    check(carrier.allowsEndpoint("session/follow"))
    val pending = requests.mapValues { CompletableDeferred<JsonObject?>() }
    val link = carrier.openLink()
    try {
        link.start(onFrame = { frame ->
            val id = frame.text("streamId") ?: return@start
            val result = pending[id] ?: return@start
            when (frame.text("type")) {
                "item" -> result.complete(frame["value"] as? JsonObject)
                "end", "error" -> result.complete(null)
            }
        }, onLost = { _, _ -> pending.values.forEach { it.complete(null) } })
        requests.map { (id, member) ->
            async {
                try {
                    currentCoroutineContext().ensureActive()
                    link.open(id, "session/follow", teamInboxPayload(lead, member))
                    val frame = withTimeoutOrNull(20_000) { pending.getValue(id).await() } ?: return@async null
                    consume(teamSnapshot(lead, member.id, frame))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                } finally {
                    runCatching { link.cancel(id) }
                }
            }
        }.awaitAll()
    } finally {
        withContext(NonCancellable) { runCatching { link.close() } }
    }
}
