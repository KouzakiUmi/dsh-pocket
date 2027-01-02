package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequestedEvent
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

@Composable
internal fun BotRecord(client: BotClient, part: String, s: L10n, current: () -> Boolean) {
    BotReader(client, part, s, current, record = true) { _, data ->
        ChatTimeline(data?.items.orEmpty(), remember(s) { buildChatTimelineLabels(s) }, Modifier.fillMaxSize())
    }
}

@Composable
private fun BotReader(
    client: BotClient, part: String, s: L10n, current: () -> Boolean, record: Boolean,
    content: @Composable (NativeChatSession?, NativeChatFrame?) -> Unit,
) {
    val live by rememberUpdatedState(current)
    var attempt by remember { mutableIntStateOf(0) }
    var frame by remember { mutableStateOf<NativeChatFrame?>(null) }
    var session by remember { mutableStateOf<NativeChatSession?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(client, part, attempt) {
        failed = false
        frame = null
        try {
            NativeChatSession(part, client.carrier) { it == part && client.current() && live() }.use { reader ->
                session = reader
                reader.state.collect { next ->
                    if (live() && next.session == part) frame = next
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
        finally { session = null }
    }
    val data = frame
    val actions = data?.actions
    val before = data?.oldestSeq
    val reader = session
    when {
        failed || data?.phase in listOf(NativeChatFrame.Phase.SIGN_IN_REQUIRED, NativeChatFrame.Phase.REFUSED,
            NativeChatFrame.Phase.CHILD, NativeChatFrame.Phase.CLOSED) -> Surface(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            shape = DshThemeTokens.style.cardShape(),
            color = MaterialTheme.colorScheme.errorContainer,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatGlyph(0xe060, size = 18, color = MaterialTheme.colorScheme.error)
                Text(
                    s.botsMessagesReadFailed,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                TextButton({ attempt++ }) { Text(s.commonRetry) }
            }
        }
        data == null || data.phase != NativeChatFrame.Phase.READY -> LinearProgressIndicator(Modifier.fillMaxWidth())
        record && data.hasMore && reader != null && actions != null && before != null -> TextButton({
            loading = true
            scope.launch {
                try { if (live()) check(reader.loadEarlier(actions, before)) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { failed = true }
                finally { loading = false }
            }
        }, enabled = !loading) { Text(s.hubSessionLoadEarlier) }
    }
    content(reader, data)
}

/** Only mount an extra Host registration while the plugin advertises an own-chat approval.
 * The actual decision belongs to the live DSH request, never to the plugin's mirror. */
@Composable
internal fun BotHostApprovals(
    client: BotClient, address: BotAddress, mirrored: List<JsonObject>, s: L10n, enabled: Boolean,
    current: () -> Boolean, perform: BotPerform,
) {
    val part = checkNotNull(address.part)
    BotReader(client, part, s, current, record = false) { reader, frame ->
        val actions = frame?.actions
        if (reader != null && frame?.phase == NativeChatFrame.Phase.READY && actions != null && actions.sessionId == part) {
            val pending by actions.pending.collectAsState()
            for (ticket in pending) {
                val approval = (ticket.event as? ApprovalRequestedEvent)?.request ?: continue
                if (ticket.sessionId != part || approval.sessionId != part) continue
                ChatRequestCard(ticket, s, enabled = enabled, onRespond = { outcome ->
                    perform { fresh ->
                        check(current() && address.hostApprovals(fresh) == mirrored &&
                            reader.state.value.actions === actions && ticket in actions.pending.value)
                        actions.respond(ticket, outcome)
                    }
                }, modifier = Modifier.padding(horizontal = 12.dp))
            }
        }
    }
}

@Composable
internal fun BotApprovals(
    client: BotClient, address: BotAddress, team: kotlinx.serialization.json.JsonObject, s: L10n,
    enabled: Boolean, perform: BotPerform,
) {
    val tickets = address.approvals(team)
    for (ticket in tickets) key(ticket) {
        var answered by remember { mutableStateOf(false) }
        var present by remember { mutableStateOf(true) }
        DisposableEffect(Unit) { onDispose { present = false } }
        Card(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().testTag("bot-approval")) {
            Column(Modifier.padding(12.dp)) {
                val name = team.botRow(ticket.textValue("botId"))?.textValue("name") ?: "Bot"
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChatGlyph(0xe082, color = DshThemeTokens.colors.warning)
                    Text(botToolLabel(ticket.textValue("tool"), s, name), style = MaterialTheme.typography.titleSmall)
                }
                ticket.textValue("reason")?.trim()?.takeIf { it.isNotEmpty() }?.let { reason ->
                    Text(reason, Modifier.padding(vertical = 4.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                        color = DshThemeTokens.colors.textTertiary, style = MaterialTheme.typography.bodySmall)
                }
                fun answer(allow: Boolean) {
                    if (answered || !present || !enabled) return
                    perform { live ->
                        check(!answered && present && live.addressFor(address.id, address.room) == address &&
                            address.approvals(live).singleOrNull { it["id"] == ticket["id"] } == ticket)
                        client.call("approval-answer", kotlinx.serialization.json.buildJsonObject {
                            put("id", ticket.getValue("id"))
                            put("choice", kotlinx.serialization.json.JsonPrimitive(if (allow) "allow" else "reject"))
                        })
                        answered = true
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val button = Modifier.weight(1f).heightIn(min = 44.dp)
                    OutlinedButton({ answer(false) }, button.testTag("bot-approval-reject"), enabled = enabled && !answered) {
                        Text(s.botsDecline)
                    }
                    Button({ answer(true) }, button.testTag("bot-approval-allow"), enabled = enabled && !answered) {
                        Text(s.botsAllowOnce)
                    }
                }
            }
        }
    }
}
