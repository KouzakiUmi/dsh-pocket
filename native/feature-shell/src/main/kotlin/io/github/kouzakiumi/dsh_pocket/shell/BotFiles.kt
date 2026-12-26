package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal data class BotPost(val text: String, val complete: Boolean?)

internal fun botPost(value: JsonElement?): BotPost {
    if (value is JsonPrimitive && value.isString) return BotPost(value.content, null)
    val item = value as? JsonObject ?: error("Missing DS Bot file text")
    val flag = (item["whole"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
    return BotPost(checkNotNull(item.textValue("text")), flag)
}

internal fun JsonObject.botFile() = (this["whole"] as? JsonObject)?.get("file") as? JsonObject

/** Reads the opaque file reference bound to this room post. Never treat it as a workspace path. */
internal suspend fun BotClient.readPost(address: BotAddress, row: JsonObject, live: () -> Boolean): BotPost {
    check(address.room && row.textValue("kind") == "bot" && live())
    val file = checkNotNull(row.botFile()).also { check(it.isNotEmpty()) }
    val result = call("file-text", buildJsonObject { put("file", file) })
    check(live())
    return botPost(result)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotPostSheet(
    client: BotClient, feed: BotFeed, row: JsonObject, s: L10n, current: () -> Boolean, close: () -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    var post by remember { mutableStateOf<BotPost?>(null) }
    var failed by remember { mutableStateOf(false) }
    val valid by rememberUpdatedState(current)
    val active = current() && row in feed.messages
    LaunchedEffect(client, row, retry, active) {
        if (!active) return@LaunchedEffect
        failed = false
        try {
            post = client.readPost(feed.address, row) { valid() && row in feed.messages }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    DshBottomSheet(close, title = if (active) row.textValue("name") ?: s.botsFullText else s.botsFullText) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val item = post
            when {
                !active -> {
                    Text(s.botsFullTextChanged, Modifier.testTag("room-full-text-retired"))
                    Text(s.botsFullTextReopen)
                }
                failed -> {
                    Text(s.botsFullTextReadFailed)
                    TextButton({ retry++ }) { Text(s.commonRetry) }
                }
                item == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    if (item.complete != true) {
                        val count = NumberFormat.getIntegerInstance(Locale.forLanguageTag(s.locale.tag)).format(item.text.length)
                        Text(if (item.complete == false) s.botsTextPartial(count) else s.botsTextCompletenessUnknown,
                            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("bot-file-text-completeness"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChatMarkdown(item.text, Modifier.fillMaxWidth(), labels = ChatMarkdownLabels.fromL10n(s))
                }
            }
        }
    }
}

internal fun JsonObject.botEvent(room: Boolean, team: JsonObject, s: L10n): String {
    val name = textValue("name") ?: if (room) "Bot" else s.botsOtherBot
    val text = textValue("text").orEmpty()
    if (!room) return when (textValue("role")) {
        "request" -> s.botsMessageFrom(name)
        "reply" -> s.botsEventReplied(name)
        "report" -> team.rows("rooms").firstOrNull { it["id"] == get("roomId") }?.textValue("name")
            ?.let { s.botsNamedGroupReplied(it) } ?: s.botsGroupReplied
        "stopped" -> s.botsEventCalledStop(name)
        else -> text
    }
    return when (textValue("event")) {
        "working" -> s.botsEventWorking(name)
        "approval" -> s.botsEventApproval(name)
        "done" -> s.botsEventDone(name)
        "stopped" -> s.botsEventStopped(name)
        "paused" -> s.commonPaused
        "failed" -> s.botsEventFailed(name)
        "missed" -> s.botsEventMissed(name)
        "lookup" -> if (text.isEmpty()) s.botsEventLookup(name) else s.botsEventLookupQuery(name, text)
        "resumed" -> s.botsEventResumed(name)
        "cut" -> s.botsEventCut(name)
        "schedule" -> if (text.isEmpty()) s.botsAutomation else s.botsAutomationText(text)
        else -> text
    }
}
