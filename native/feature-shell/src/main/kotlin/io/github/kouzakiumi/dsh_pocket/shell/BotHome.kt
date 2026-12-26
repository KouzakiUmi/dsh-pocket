package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.json.*

private fun JsonObject.millis(key: String) = (get(key) as? JsonPrimitive)?.longOrNull

internal fun botTime(millis: Long, s: L10n, now: Long = System.currentTimeMillis()): String {
    if (kotlin.math.abs(millis - now) < 60000L) return s.botsJustNow
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val time = Instant.ofEpochMilli(millis).atZone(zone)
    return when (val date = time.toLocalDate()) {
        today -> time.format(DateTimeFormatter.ofPattern("HH:mm"))
        today.minusDays(1) -> s.commonYesterday
        else -> {
            val locale = Locale.forLanguageTag(s.locale.tag)
            val pattern = if (date.year != today.year) "yyyy/M/d"
                else android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd")
            date.format(DateTimeFormatter.ofPattern(pattern, locale))
        }
    }
}

internal fun JsonObject.sortedConversations(room: Boolean, inbox: BotInbox): List<JsonObject> {
    val main = if (room) emptyList() else ids("mainBotIds")
    return rows(if (room) "rooms" else "bots").sortedWith(compareBy<JsonObject> {
        main.indexOf(it.textValue("id")).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE
    }.thenByDescending {
        inbox.last(it.textValue("id"))?.millis("time") ?: it.millis("createdAt") ?: 0
    })
}

private fun JsonObject.preview(address: BotAddress, row: JsonObject, notice: JsonObject?, s: L10n): String {
    if (!address.room) {
        val work = botWork(address.id)
        if (work != null) return listOfNotNull(work.workLabel(s),
            rows("rooms").firstOrNull { it["id"] == work["roomId"] }?.textValue("name")).joinToString(" · ")
        if ((get("activity") as? JsonObject)?.textValue(address.id) == "thinking") return s.botsThinking
        if (address.pending(this) != null) return s.commonWaitingAnswer
        if (row.flag("waiting")) return s.botsChooseModelStart
        return notice?.textValue("text")?.ifBlank { null } ?: row.textValue("role")?.ifBlank { null } ?: s.botsNoChats
    }
    if (address.approvals(this).isNotEmpty()) return s.botsMemberNeedsApproval
    val working = roomWork(address.id).map { botRow(it.textValue("botId"))?.textValue("name") ?: "Bot" }
    if (working.size == 1) return s.botsNamedWorking(working.first())
    if (working.size > 1) return s.botsNamesWorking(working.take(2).joinToString(s.botsNameSeparator))
    val text = row.textValue("preview").orEmpty().replace(Regex("\\s+"), " ").trim()
    if (text.isEmpty()) return s.botsMemberCount(address.members.size.toLong())
    for (id in address.members) {
        val name = botRow(id)?.textValue("name") ?: continue
        if (text.startsWith("$name：")) return s.botsSenderPreview(name, text.substring(name.length + 1))
    }
    return s.botsYourPreview(text)
}

@Composable
internal fun BotHome(
    client: BotClient, hostKind: String, team: JsonObject, inbox: BotInbox, s: L10n, busy: Boolean, writable: Boolean,
    open: (BotAddress) -> Unit, create: (Boolean) -> Unit,
) {
    val bots = team.sortedConversations(false, inbox)
    val rooms = team.sortedConversations(true, inbox)
    val host = when (hostKind) {
        "computer" -> s.remotePairComputer
        "relay" -> s.remotePathRelay
        "ssh" -> "SSH"
        else -> s.commonThisPhone
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(listOfNotNull(host, s.botsBotCount(bots.size.toLong()),
            if (rooms.isNotEmpty()) s.botsRoomCount(rooms.size.toLong()) else null).joinToString(" · "),
            Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        for ((room, rows) in listOf(false to bots, true to rooms)) {
            DshSettingsSection(title = if (room) s.botsGroupChat else "Bot") {
                for (row in rows) {
                    val id = row.textValue("id") ?: continue
                    val address = team.addressFor(id, room) ?: continue
                    val notice = inbox.last(id)
                    val unread = inbox.unread(id)
                    val time = notice?.millis("time")?.let { botTime(it, s) }
                    val main = !room && id in team.ids("mainBotIds")
                    DshSettingsRow(row.textValue("name")?.ifBlank { null } ?: id,
                        Modifier.testTag(if (room) "room-row-$id" else "bot-row-$id"),
                        leading = { if (room) RoomFace(client, row, team) else BotFace(client, row, working = team.botWork(id) != null) },
                        subtitle = team.preview(address, row, notice, s),
                        trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                if (main) Text(s.botsMainTag, style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary)
                                if (time != null) Text(time, style = MaterialTheme.typography.labelSmall)
                                if (unread > 0) Badge(Modifier.semantics { contentDescription = s.botsUnreadCount(unread.toLong()) }) {
                                    Text(unread.toString())
                                }
                            }
                        }, showChevron = false, enabled = !busy, onClick = { open(address) })
                }
                DshSettingsRow(if (room) s.botsNewGroup else s.botsNewBot,
                    modifier = Modifier.testTag(if (room) "new-room" else "new-bot"),
                    leading = { Box(Modifier.size(40.dp), Alignment.Center) { ChatGlyph(if (room) 0xe0c6 else 0xe030) } },
                    showChevron = false, enabled = writable && (!room || bots.size >= 2), onClick = { create(room) })
            }
        }
    }
}
