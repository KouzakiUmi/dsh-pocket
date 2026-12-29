package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

private const val ACTION = "actionCards/act"
private const val ENABLE = "enable_official_plugin"
private const val CREATE = "create_personalized_page"
private val slots = setOf("page", "sidebar-left", "sidebar-right")
private val openPhases = setOf(null, "failed", "unconfirmed", "cancelled", "interrupted")
private val denials = setOf("PERMISSION_DENIED", "METHOD_NOT_ALLOWED", "INVALID_MESSAGE")
private fun JsonElement?.asText() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.textAt(key: String) = get(key).asText()

internal val AssistantChatItem.actionCardId: String? get() = messageId?.takeIf {
    it.isNotBlank() && seq != null && !interrupted && !streaming && text.contains("action-card")
}

internal data class HostProposal(
    val id: String, val action: String, val target: String?, val slot: String?, val phase: String?,
    val pendingBuilds: List<String>, val code: String?,
) {
    val verbs: List<String> get() = buildList {
        if (phase in openPhases) {
            if (action == ENABLE && !target.isNullOrBlank()) {
                add(if (phase == "failed" && pendingBuilds.isNotEmpty()) "approve" else "enable")
            }
            if (action == CREATE && slot in slots) add("create")
            add("dismiss")
        } else if (phase == "creating" && action == CREATE) add("cancel")
    }

    fun allowed(verb: String, relay: Boolean): Boolean =
        verb in verbs && (!relay || action == ENABLE && verb in setOf("enable", "dismiss"))

    fun args(session: String, verb: String) = buildJsonObject {
        require(verb in verbs)
        put("agentId", session)
        put("cardId", id)
        put("verb", verb)
        if (verb == "create") putJsonObject("payload") { put("slot", checkNotNull(slot)) }
    }

    fun settled(receipt: JsonObject?): HostProposal? {
        if (receipt == null || receipt.textAt("cardId") != id || receipt.textAt("action") != action) return null
        val next = receipt.textAt("phase") ?: return null
        val data = receipt["data"] as? JsonObject
        return copy(phase = next, pendingBuilds = (data?.get("pendingBuilds") as? JsonArray).orEmpty()
            .mapNotNull { it.asText() }, code = data?.textAt("errorCode"))
    }

    companion object {
        fun read(view: JsonObject?, id: String): HostProposal? {
            val raw = ((view?.get("proposals") as? JsonObject)?.get(id) as? JsonObject) ?: return null
            if (raw.textAt("cardId") != id) return null
            val details = raw["details"] as? JsonObject
            val card = HostProposal(id, raw.textAt("action") ?: return null, details?.textAt("name"),
                details?.textAt("slot"), null, emptyList(), null)
            val decision = (view["decisions"] as? JsonObject)?.get(id) ?: return card
            return card.settled(decision as? JsonObject)
        }
    }
}

internal data class CardResponse(val phase: String?, val status: String, val receipt: HostProposal? = null)

/** One session projection shared by visible rows. A markdown fence alone never provides a target or verb. */
internal class HostActionCards(
    private val carrier: DshCarrier, private val session: String, val relay: Boolean,
    private val live: () -> Boolean,
) {
    private val lock = Mutex()
    private var view by mutableStateOf<JsonObject?>(null)
    private var through = -1
    var failed by mutableStateOf(false)
        private set
    val busy = mutableStateMapOf<String, Boolean>()
    val responses = mutableStateMapOf<String, CardResponse>()
    val supported get() = carrier.allowsEndpoint(ACTION)

    fun proposal(id: String): HostProposal? {
        val card = HostProposal.read(view, id) ?: return null
        val response = responses[id]
        return response?.receipt?.takeIf { response.phase == card.phase } ?: card
    }

    suspend fun refresh(seq: Int, force: Boolean = false) = lock.withLock {
        if (!live() || !carrier.allowsEndpoint("session/projections") || !force && (through >= seq || failed)) return@withLock
        try {
            val snapshot = SessionDirectory.from(carrier).projections(session)
            if (!live()) return@withLock
            val next = snapshot?.values?.get("actionCards") as? JsonObject
            for ((id, response) in responses.toMap()) {
                val card = HostProposal.read(next, id)
                if (card == null || card.phase != response.phase) responses.remove(id)
            }
            view = next
            through = maxOf(seq, snapshot?.asOfSeq ?: -1)
            failed = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (live()) failed = true
        }
    }

    suspend fun act(card: HostProposal, verb: String, reply: AssistantChatItem, owned: () -> Boolean) {
        if (!live() || !owned() || !supported || failed || reply.actionCardId != card.id ||
            card != proposal(card.id) || !card.allowed(verb, relay) || card.id in busy ||
            responses[card.id]?.status in setOf("accepted", "unconfirmed")) return
        val id = card.id
        busy[id] = true
        // Even cancellation after dispatch must not re-enable the same operation.
        responses[id] = CardResponse(card.phase, "unconfirmed")
        try {
            val result = when (val rpc = carrier.call(ACTION, card.args(session, verb))) {
                is DshRpcResult.Ok -> rpc.value as? JsonObject
                is DshRpcResult.Error -> throw rpc.error
            }
            if (live() && owned()) {
                val receipt = card.settled(result?.get("decision") as? JsonObject)
                val status = when (result?.textAt("status")) {
                    "accepted" -> "accepted"
                    "refused" -> "refused"
                    "settled" -> if (receipt == null) "unconfirmed" else "settled"
                    else -> "unconfirmed"
                }
                responses[id] = CardResponse(card.phase, status, receipt.takeIf { status == "settled" })
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (remote: DshRemoteException) {
            if (live() && remote.code in denials) responses[id] = CardResponse(card.phase, "refused")
        } catch (_: Exception) {
            // Unknown delivery is reconciled by a projected decision, never an automatic replay.
        } finally {
            busy.remove(id)
        }
        if (live()) refresh(checkNotNull(reply.seq), force = true)
    }
}

@Composable
internal fun HostActionCard(
    s: L10n, cards: HostActionCards, reply: AssistantChatItem, decisionSeq: Int = -1,
    interactive: Boolean = true, owned: () -> Boolean,
) {
    val id = reply.actionCardId ?: return
    val seq = reply.seq ?: return
    val scope = rememberCoroutineScope()
    val owner by rememberUpdatedState(owned)
    val active by rememberUpdatedState(interactive)
    LaunchedEffect(cards, id, seq, decisionSeq, interactive) {
        if (active && owner()) cards.refresh(maxOf(seq, decisionSeq))
    }
    if (cards.failed) {
        TextButton({ scope.launch { if (active && owner()) cards.refresh(maxOf(seq, decisionSeq), force = true) } },
            enabled = interactive) { Text(s.hostCardReadFailed) }
        return
    }
    val card = cards.proposal(id) ?: return
    val busy = id in cards.busy
    val response = cards.responses[id]?.status
    val surfaces = DshThemeTokens.surfaces
    val style = DshThemeTokens.style
    Surface(
        Modifier.fillMaxWidth().testTag("host-card-$id"),
        shape = style.cardShape(),
        color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(when (card.phase) {
                null -> s.hostCardProposed
                "enabled", "already-enabled" -> s.hostCardEnabled
                "installed", "kept" -> s.hostCardInstalled
                "dismissed" -> s.hostCardDismissed
                "removed" -> s.hostCardRemoved
                "failed" -> s.commonFailed
                "creating" -> s.hostCardCreating
                "installing" -> s.hostCardInstalling
                "interrupted", "cancelled" -> s.hostCardInterrupted
                else -> s.hostCardUnconfirmed
            })
            card.target?.let { Text(it) }
            when (card.slot) {
                "page" -> Text(s.hostCardPage)
                "sidebar-left" -> Text(s.hostCardLeft)
                "sidebar-right" -> Text(s.hostCardRight)
            }
            if (card.pendingBuilds.isNotEmpty()) Text(s.hostCardBuilds(card.pendingBuilds.joinToString(", ")))
            card.code?.takeIf { it.matches(Regex("[A-Z0-9_./-]{1,64}")) }?.let { Text(it) }
            if (busy) LinearProgressIndicator() else when (response) {
                "accepted" -> Text(s.hostCardAccepted)
                "unconfirmed" -> Text(s.hostCardUnconfirmed)
                "refused" -> Text(s.hostCardRefused)
            }
            if (card.verbs.isNotEmpty() && !cards.supported) Text(s.hostCardRemoteUnsupported)
            else if (card.verbs.any { !card.allowed(it, cards.relay) }) Text(s.hostCardLocalOnly)
            FlowRow {
                for (verb in card.verbs) {
                    TextButton(
                        onClick = { scope.launch { if (active) cards.act(card, verb, reply) { owner() } } },
                        enabled = interactive && cards.supported && !busy && response !in setOf("accepted", "unconfirmed") &&
                            card.allowed(verb, cards.relay), modifier = Modifier.testTag("host-card-$verb"),
                    ) {
                        Text(when (verb) {
                            "approve" -> s.hostCardApproveBuild
                            "enable" -> s.commonEnable
                            "create" -> s.hostCardCreate
                            "cancel" -> s.commonCancel
                            else -> s.hostCardDismiss
                        })
                    }
                }
            }
        }
    }
}
