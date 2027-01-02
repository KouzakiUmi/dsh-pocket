package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendsSnapshot
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

private val unsupportedOperations = setOf("agent-backends/unknown-op", "agent-backends/unsupported")

/** 2.3.25 allowHiveCellForRoom. Only an explicit unsupported reply permits a narrower operation. */
internal suspend fun HiveWatchClient.allowHiveAsk(
    owner: HiveConnection,
    session: HiveHostSession,
    ask: HiveHostAsk,
    target: HiveSeatTarget?,
    isLocalHost: Boolean,
    disabled: Set<String>,
) {
    val key = session.key
    val agent = session.agent
    require(ask.kind == "permission" && agent != "acp:perch" && !skipsHiveApproval(session.mode))
    require(key.startsWith("$agent/") && key.substringAfter('/').isNotBlank())
    fun pending(): Boolean {
        val host = current(owner)
        val live = host.sessions.single { it.key == key }
        check(host.allowsAgent(agent, disabled) && live.agent == agent)
        check(live.room == session.room && live.seat == session.seat)
        if (target == null) check(live.room == null)
        else check(target.key == key && host.seatTarget(target.room, target.seat) == target)
        return live.asks.singleOrNull { it.id == ask.id } == ask
    }
    val mode = if (agent == "codex") "full-access" else "bypassPermissions"
    check(pending())
    if (target != null) {
        try {
            member(owner, target, isLocalHost).setMode(mode, riskAccepted = true)
            return
        } catch (error: DshRemoteException) {
            if (error.code !in unsupportedOperations) throw error
        }
    }
    if (!pending()) return
    try {
        check(sessionOperations().setMode(key, mode).mode == mode)
    } catch (error: DshRemoteException) {
        if (error.code !in unsupportedOperations && error.code != "agent-backends/not-live") throw error
        if (ask.allowOnce == null) throw error
    }
    val once = ask.allowOnce ?: return
    if (pending()) answerAsk(key, ask.id, once.id)
}

internal sealed interface HiveSeatChoice {
    data class Model(val id: String) : HiveSeatChoice
    data class Effort(val id: String?) : HiveSeatChoice
}

internal data class HiveSeatCatalog(
    val source: HiveSeatClient,
    val caps: AgentSessionCapabilities,
    val channelId: String? = null,
    val channelName: String? = null,
    val restart: Boolean = false,
    val choices: List<AgentOption> = caps.models,
    val unavailable: List<AgentOption> = emptyList(),
)

internal enum class HiveSeatIssue { Refused, ModelUnconfirmed, EffortUnconfirmed }

internal data class HiveSeatResult(val catalog: HiveSeatCatalog?, val issue: HiveSeatIssue? = null)

internal class HiveMemberStop(val target: HiveSeatTarget, val send: suspend () -> Unit)

/**
 * One direct room owner and one seat binding. Room modes are persisted by the room owner,
 * whereas session capabilities and writes require the member's own direct Agent channel.
 * Never attach to a chat, modify peer-defaults or retry a lost write.
 */
internal class HiveSeatClient(
    private val transport: HiveTransport,
    val target: HiveSeatTarget,
    private val isLocalHost: Boolean,
    private val current: () -> HiveHostView,
) {
    private fun checkSeat(): HiveHostView {
        val host = current()
        if (host.seatTarget(target.room, target.seat) != target) throw DshClosedException("Hive seat changed")
        return host
    }

    private val bound = object : AgentChannel {
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement? {
            currentCoroutineContext().ensureActive()
            checkSeat()
            val result = transport.request(op, args, timeout)
            currentCoroutineContext().ensureActive()
            checkSeat()
            if (op == "capabilities" && result !is JsonObject) {
                throw DshProtocolException("Missing session capabilities")
            }
            return result
        }
    }
    private val operations = AgentOperations(bound)

    val localDsh: Boolean get() = isLocalHost && target.node == target.host && target.agent == "dsh"

    suspend fun setMode(mode: String, riskAccepted: Boolean = false, catalog: HiveSeatCatalog? = null) {
        require(catalog == null || catalog.source === this)
        require(mode in hiveModes(target.agent, localDsh, catalog?.caps?.modes.orEmpty()))
        require(!skipsHiveApproval(mode) || riskAccepted)
        bound.request("room-seat-mode", buildJsonObject {
            put("room", target.room)
            put("seat", target.seat)
            put("mode", mode)
        })
    }

    private suspend fun liveSession() = AgentBackendsSnapshot.fromJson(
        bound.request("list", buildJsonObject { putJsonArray("only") {} }, 12.seconds),
    ).live.singleOrNull { it.key == target.key && it.backendId == target.agent }
        ?: throw DshRemoteException("agent-backends/not-live", "No matching live seat")

    /** Pin the turn before asking for confirmation. A later turn must survive the old dialog. */
    suspend fun prepareStop(): HiveMemberStop {
        val key = checkNotNull(target.key)
        check(checkSeat().directSession(target)?.busy == true)
        val turn = if (target.agent == "dsh") null else checkNotNull(liveSession().turn)
        check(turn == null || turn.instanceId.isNotBlank() && turn.turnToken > 0)
        check(checkSeat().directSession(target)?.busy == true)
        return HiveMemberStop(target) {
            currentCoroutineContext().ensureActive()
            check(checkSeat().directSession(target)?.busy == true)
            if (turn == null) transport.stopDsh(key.removePrefix("dsh/"))
            else operations.cancel(key, turn)
            checkSeat()
        }
    }

    suspend fun stop() = prepareStop().send()

    suspend fun read(retryStartup: Boolean = true): HiveSeatCatalog {
        val caps = (if (retryStartup) readWhenReady({ true }) { operations.capabilities(checkNotNull(target.key)) }
            else operations.capabilities(checkNotNull(target.key))).let {
            it.copy(models = it.models.validOptions(), efforts = it.efforts.validOptions())
        }
        if (target.agent != AGY) return HiveSeatCatalog(this, caps)
        val channels = optional("channels", 12.seconds, retryStartup) ?: return HiveSeatCatalog(this, caps)
        val active = channels.rows("targets").singleOrNull {
            (it.field("backend") ?: it.field("id")) == AGY
        }?.field("active")
        val routes = channels.rows("channels").filter {
            if (active != null) it.field("id") == active else AGY in it.strings("uses")
        }
        if (routes.size > 1 || active != null && routes.isEmpty()) {
            throw DshProtocolException("Ambiguous or missing active AGY channel")
        }
        val route = routes.singleOrNull()
        val routeId = route?.field("id")
        if (route != null && routeId.isNullOrBlank()) throw DshProtocolException("Missing AGY channel id")
        val ids = listOfNotNull((route?.get("modelSlots") as? JsonObject)?.field("default")) +
            route?.strings("models").orEmpty()
        val directory = ids.filter { it.isNotBlank() }.distinct().map { AgentOption(it, it) }
            .ifEmpty { agyDirectory(caps, retryStartup) }
        val session = if (retryStartup) readWhenReady({ true }) { liveSession() } else liveSession()
        val restart = session.viaGateway != null && (session.activeChannel?.field("id") != routeId ||
            route != null && session.viaGateway != (route.field("transport") == "gateway"))
        val offered = caps.models.associateBy { it.id }
        return HiveSeatCatalog(
            this, caps, routeId, route?.field("name"), restart,
            choices = if (restart) emptyList() else directory.mapNotNull { offered[it.id] },
            unavailable = directory.filter { restart || it.id !in offered },
        )
    }

    // AGY may advertise a new route while a live session still offers the old channel's models.
    // A CLI model and effort become one id only on sessions actually advertising that combination.
    private suspend fun agyDirectory(caps: AgentSessionCapabilities, retryStartup: Boolean): List<AgentOption> {
        val data = optional("agy-models", 15.seconds, retryStartup) ?: return caps.models
        val offered = caps.models.mapTo(mutableSetOf()) { it.id }
        val options = data.rows("models").flatMap { row ->
            val option = AgentOption.fromJson(row)
            if (option.id.isBlank()) return@flatMap emptyList()
            val combined = row.strings("efforts").map { "${option.id}-$it" }.filter { it in offered }
            if (option.id !in offered && combined.isNotEmpty()) combined.map { AgentOption(it, it) }
            else listOf(option)
        }.validOptions()
        if (options.isEmpty()) throw DshProtocolException("Missing AGY models")
        return options
    }

    private suspend fun optional(op: String, timeout: Duration, retryStartup: Boolean): JsonObject? = try {
        val call: suspend () -> Any? = { bound.request(op, buildJsonObject {}, timeout) }
        (if (retryStartup) readWhenReady({ true }, optionalRoute = true) { call() } else call()) as? JsonObject
            ?: throw DshProtocolException("Missing $op response")
    } catch (error: DshRemoteException) {
        if (error.code !in unsupportedOperations) throw error
        null
    }

    suspend fun change(previous: HiveSeatCatalog, pick: HiveSeatChoice): HiveSeatResult {
        val key = checkNotNull(target.key)
        require(previous.source === this && previous.canPick(pick))
        val fresh = read(retryStartup = false)
        if (fresh.restart || fresh.channelId != previous.channelId) {
            return HiveSeatResult(fresh, HiveSeatIssue.Refused)
        }
        // Another view may have just applied this same choice. Never replay a write or report
        // a false refusal for a confirmed current option, including an AGY preflight refresh.
        if (pick is HiveSeatChoice.Model && pick.id == fresh.caps.model && fresh.choices.any { it.id == pick.id }) {
            return HiveSeatResult(fresh)
        }
        if (fresh.caps.model != previous.caps.model) return HiveSeatResult(fresh, HiveSeatIssue.Refused)
        if (pick is HiveSeatChoice.Effort && pick.id == fresh.caps.effort) return HiveSeatResult(fresh)
        if (!fresh.canPick(pick)) return HiveSeatResult(fresh, HiveSeatIssue.Refused)

        val accepted = when (pick) {
            is HiveSeatChoice.Model -> operations.setModel(key, pick.id)
            is HiveSeatChoice.Effort -> {
                operations.setEffort(key, pick.id)
                true
            }
        }
        val latest = try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            checkSeat()
            null
        }
        val issue = when {
            !accepted -> HiveSeatIssue.Refused
            pick is HiveSeatChoice.Model -> HiveSeatIssue.ModelUnconfirmed.takeIf {
                latest == null || latest.channelId != fresh.channelId || latest.restart || latest.caps.model != pick.id
            }
            pick is HiveSeatChoice.Effort -> HiveSeatIssue.EffortUnconfirmed.takeIf {
                latest == null || latest.channelId != fresh.channelId || latest.restart ||
                    latest.caps.effort != pick.id || latest.caps.model != fresh.caps.model
            }
            else -> error("Unknown choice")
        }
        return HiveSeatResult(latest, issue)
    }

    private fun HiveSeatCatalog.canPick(pick: HiveSeatChoice): Boolean = !restart && when (pick) {
        is HiveSeatChoice.Model -> caps.model != pick.id && choices.any { it.id == pick.id }
        is HiveSeatChoice.Effort -> caps.efforts.isNotEmpty() && caps.effort != pick.id &&
            (pick.id == null || caps.efforts.any { it.id == pick.id })
    }

    private companion object {
        const val AGY = "acp:agy"
    }
}

private fun List<AgentOption>.validOptions() = filter { it.id.isNotBlank() && it.id.length <= 256 }.distinctBy { it.id }

private fun JsonObject.field(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.rows(name: String) = (this[name] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.strings(name: String) = (this[name] as? JsonArray).orEmpty().mapNotNull {
    (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
}
