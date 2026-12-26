package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatSession
import kotlinx.coroutines.*

@Composable
internal fun BotRecord(client: BotClient, part: String, s: L10n, current: () -> Boolean) {
    val live by rememberUpdatedState(current)
    var attempt by remember { mutableIntStateOf(0) }
    var frame by remember { mutableStateOf<NativeChatFrame?>(null) }
    var session by remember { mutableStateOf<NativeChatSession?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(client, part, attempt) {
        failed = false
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
            NativeChatFrame.Phase.CHILD, NativeChatFrame.Phase.CLOSED) -> TextButton({ attempt++ }) {
            Text(s.botsMessagesReadFailed + " · " + s.commonRetry)
        }
        data == null || data.phase != NativeChatFrame.Phase.READY -> LinearProgressIndicator(Modifier.fillMaxWidth())
        data.hasMore && reader != null && actions != null && before != null -> TextButton({
            loading = true
            scope.launch {
                try { if (live()) check(reader.loadEarlier(actions, before)) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { failed = true }
                finally { loading = false }
            }
        }, enabled = !loading) { Text(s.hubSessionLoadEarlier) }
    }
    ChatTimeline(data?.items.orEmpty(), remember(s) { buildChatTimelineLabels(s) }, Modifier.fillMaxSize())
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
                val name = team.botRow(ticket.textValue("botId"))?.textValue("name")
                Text(listOfNotNull(name, ticket.textValue("tool"), ticket.textValue("reason")).joinToString(" · "))
                Row {
                    for (allow in listOf(false, true)) TextButton(onClick = {
                        perform { live ->
                            check(!answered && present && address.approvals(live).singleOrNull { it["id"] == ticket["id"] } == ticket)
                            client.call("approval-answer", kotlinx.serialization.json.buildJsonObject {
                                put("id", ticket.getValue("id"))
                                put("choice", kotlinx.serialization.json.JsonPrimitive(if (allow) "allow" else "reject"))
                            })
                            answered = true
                        }
                    }, enabled = enabled && !answered) { Text(if (allow) s.botsAllowOnce else s.botsDecline) }
                }
            }
        }
    }
}
