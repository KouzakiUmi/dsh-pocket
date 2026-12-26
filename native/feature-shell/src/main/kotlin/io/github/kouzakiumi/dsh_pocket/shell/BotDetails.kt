package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*

internal typealias BotPerform = (suspend (JsonObject) -> Unit) -> Unit

@Composable
internal fun BotDetails(
    client: BotClient, directory: SessionDirectory, s: L10n, profile: BotProfile, hello: JsonObject,
    revision: Int, writable: Boolean, ready: Boolean, perform: BotPerform, current: () -> Boolean,
    refresh: () -> Unit, open: (BotAddress) -> Unit, created: suspend (String) -> Unit,
    deleted: () -> Unit, record: () -> Unit,
) {
    val team = profile.state
    val address = profile.address
    val row = profile.item
    val room = address.room
    val readOnly = hello.textValue("readOnly") != null || team.textValue("readOnly") != null
    var editor by remember { mutableStateOf<BotEdit?>(null) }
    var count by remember { mutableStateOf<Int?>(null) }
    var usage by remember { mutableStateOf<JsonObject?>(null) }
    var usageError by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val latestRevision by rememberUpdatedState(revision)
    val active by rememberUpdatedState(current)
    if (!room && "usage-summary" in hello.ids("capabilities")) LaunchedEffect(client, address) {
        snapshotFlow { latestRevision to retry }.collect {
            try {
                scanning = true
                val next = client.call("usage-summary", buildJsonObject { put("botId", address.id) }) as JsonObject
                if (active()) { usage = next; usageError = false }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { usageError = true }
            finally { scanning = false }
        }
    }

    fun show(field: String, title: String, member: JsonObject? = null) {
        if (current() && editor == null) editor = BotEdit(profile, field, title, member)
    }
    fun save(owner: BotProfile, field: String, value: JsonElement) {
        val source = editor
        perform { live ->
            check(current() && editor === source)
            val (endpoint, payload) = owner.update(live, field, value)
            client.call(endpoint, payload)
            if (editor === source) editor = null
        }
    }
    Column(Modifier.fillMaxSize().testTag("bot-details-page").verticalScroll(rememberScrollState())
        .padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        BotHero(client, profile, s, count, usage)
        if (room) {
            RoomProfile(client, profile, s, writable, perform, ::show) { save(profile, "mode", JsonPrimitive(it)) }
        } else DshSettingsSection(title = s.botsProfile) {
            DshSettingsRow(s.botsModel, Modifier.testTag("bot-model"), value = team.botModelName(row.botModel(), s),
                leading = { ChatGlyph(0xe077) }, enabled = readOnly || writable,
                onClick = if (readOnly) null else ({ show("model", s.botsModel) }))
            FolderRow(profile, s) { show("workDir", s.botsWorkingFolder) }
            DshSettingsRow(s.botsBotName, Modifier.testTag("bot-name"), value = profile.name,
                leading = { ChatGlyph(0xe0cc) }, onClick = if (writable) ({ show("name", s.botsBotName) }) else null)
            DshSettingsRow(s.botsRole, value = row.textValue("role")?.ifBlank { null } ?: s.commonNotSet,
                leading = { ChatGlyph(0xe0cd) }, onClick = if (writable) ({ show("role", s.botsRole) }) else null)
            DshSettingsRow(s.botsInstructions, subtitle = row.textValue("instructions")?.ifBlank { null } ?: s.commonNotSet,
                leading = { ChatGlyph(0xe04c) }, onClick = if (writable) ({ show("instructions", s.botsInstructions) }) else null)
            DshSettingsRow(s.botsColor, leading = { ChatGlyph(0xe0ce) },
                trailing = { Box(Modifier.size(20.dp).background(botColor(row.botInk()), CircleShape)) },
                showChevron = writable, onClick = if (writable) ({ show("color", s.botsColor) }) else null)
        }
        if (hello.memoryEnabled() && team.memoryEnabled()) BotMemory(
            client, address, s, hello, revision, readOnly, ready && (readOnly || writable), current, refresh, count = { count = it },
        )
        if (!room) {
            if (usage != null || usageError) BotUsage(usage, usageError, ready && !scanning, s) { retry++ }
            DshSettingsSection(title = s.commonMore) {
                DshSettingsRow(s.botsFullRecord, Modifier.testTag("bot-full-record"), subtitle = s.botsEveryToolCall,
                    leading = { ChatGlyph(0xe0d2) }, onClick = record)
                DshSettingsRow(s.botsDuplicate, Modifier.testTag("duplicate-bot-row"), subtitle = s.botsDuplicateHint,
                    leading = { ChatGlyph(0xe01e) }, enabled = writable, showChevron = false,
                    onClick = { show("duplicate", s.botsDuplicateNamed(profile.name)) })
                if (!readOnly) DshSettingsRow(if (profile.main) s.botsUnsetMain else s.botsSetMain,
                    leading = { ChatGlyph(if (profile.main) 0xe058 else 0xe057) }, enabled = writable, showChevron = false,
                    onClick = {
                        perform { live ->
                            check(current() && profile.matches(live) && profile.main == (address.id in live.ids("mainBotIds")))
                            client.call("set-main", buildJsonObject { put("id", address.id); put("main", !profile.main) })
                        }
                    })
            }
        }
        if (!readOnly) TextButton(
            { show("delete", s.botsDeleteNamed(profile.name)) }, Modifier.align(Alignment.CenterHorizontally).testTag("bot-delete"),
            enabled = writable, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(if (room) s.botsDeleteGroup else s.botsDeleteBot) }
    }
    val modal = editor ?: return
    val owner = modal.owner
    fun close() { if (editor === modal) editor = null }
    when (modal.field) {
        "model" -> NewChatModelSheet(directory, owner.item.botModel(), s, ::close) { next ->
            perform { live ->
                check(current() && editor === modal)
                client.call("update-bot", owner.model(live, next))
                close()
            }
        }
        "delete", "duplicate" -> {
            val copy = modal.field == "duplicate"
            BotConfirm(modal.title, when {
                copy -> s.botsDuplicateBody
                room -> s.botsDeleteRoomBody
                else -> s.botsDeleteBotBody
            }, if (copy) s.botsDuplicate else s.commonDelete,
                if (copy) "duplicate-bot-confirm" else "bot-delete-confirm", s,
                writable && owner.matches(team, "name"), ::close) {
                perform { live ->
                    check(current() && editor === modal && owner.matches(live, "name"))
                    val endpoint = if (copy) "duplicate-bot" else if (room) "delete-room" else "delete-bot"
                    val result = client.call(endpoint, buildJsonObject { put("id", address.id) })
                    close()
                    if (current()) {
                        if (copy) {
                            val id = (result as? JsonObject)?.textValue("id")
                            check(!id.isNullOrBlank() && live.botRow(id) == null)
                            created(id)
                        } else deleted()
                    }
                }
            }
        }
        else -> BotEditSheet(modal, s, client, team, writable, ::close, {
            close()
            if (current()) open(it)
        }) { field, value -> save(owner, field, value) }
    }
}

@Composable
private fun BotHero(client: BotClient, profile: BotProfile, s: L10n, count: Int?, usage: JsonObject?) {
    val address = profile.address
    val team = profile.state
    val row = profile.item
    val working = team.roomWork(address.id)
    val subtitle = if (address.room) listOfNotNull(
        team.botRow(row.textValue("admin"))?.textValue("name")?.let { s.botsNamedAdmin(it) },
        if (working.isEmpty()) null else s.botsRoomWorkingCount(working.size.toLong()),
    ).joinToString(" · ").ifBlank { s.botsGroupChat } else listOfNotNull(
        if (profile.main) s.botsMainBot else null, row.textValue("role")?.ifBlank { null }, team.botWork(address.id)?.workLabel(s),
    ).joinToString(" · ").ifBlank { "Bot" }
    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        if (address.room) RoomFace(client, row, team, 56) else BotFace(client, row, 56, team.botWork(address.id) != null)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(profile.name, style = MaterialTheme.typography.headlineSmall)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        val stats = buildList {
            if (address.room) add(address.members.size.toString() to s.botsMembers) else {
                val day = usage?.takeUnless { it.flag("scanning") }?.get("day") as? JsonObject
                add((day?.let { botCount(it.totals(), s) } ?: "—") to s.botsTokensToday)
            }
            add((count?.toString() ?: "—") to s.botsMemoryUnit)
            if (!address.room) add(team.rows("rooms").count { address.id in it.ids("members") }.toString() to s.botsRoomUnit)
        }
        stats.forEach { (value, title) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, style = MaterialTheme.typography.titleLarge)
                Text(title, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun FolderRow(profile: BotProfile, s: L10n, click: () -> Unit) {
    val room = profile.address.room
    DshSettingsRow(s.botsWorkingFolder, Modifier.testTag(if (room) "room-working-folder" else "bot-working-folder"),
        subtitle = profile.item.textValue("workDir")?.ifBlank { null } ?: if (room) s.botsFolderRoomDefault else s.botsFolderTeamDefault,
        leading = { ChatGlyph(0xe089) }, onClick = click)
}

@Composable
private fun RoomProfile(
    client: BotClient, profile: BotProfile, s: L10n, writable: Boolean, perform: BotPerform,
    show: (String, String, JsonObject?) -> Unit, mode: (String) -> Unit,
) {
    val team = profile.state
    val row = profile.item
    val address = profile.address
    val members = row.orderedMembers(team)
    val working = team.roomWork(address.id)
    BotApprovals(client, address, team, s, writable, perform)
    DshSettingsSection(title = s.botsMembersCountTitle(members.size.toLong())) {
        members.forEach { bot ->
            val id = bot.textValue("id") ?: return@forEach
            val job = working.singleOrNull { it.textValue("botId") == id }
            val name = bot.textValue("name") ?: id
            DshSettingsRow(name, Modifier.testTag("room-member-$id"), leading = { BotFace(client, bot, 32, job != null) },
                value = if (row.textValue("admin") == id) s.botsAdmin else null,
                subtitle = job?.workLabel(s) ?: bot.textValue("role")?.ifBlank { null },
                trailing = if (job != null && writable) ({
                    TextButton({
                        perform { live ->
                            check(job in live.roomWork(address.id) && live.addressFor(id, false) == team.addressFor(id, false))
                            client.call("stop-member-work", buildJsonObject { put("roomId", address.id); put("botId", id) })
                        }
                    }) { Text(s.botsStopMember) }
                }) else null, onClick = if (writable) ({ show("member", name, bot) }) else null)
        }
        if (writable && members.size < team.rows("bots").size)
            DshSettingsRow(s.botsAddMember, leading = { ChatGlyph(0xe0c6) }, showChevron = false,
                onClick = { show("add", s.botsAddMember, null) })
    }
    DshSettingsSection(title = s.commonSettings) {
        Text(s.botsWhoAnswers, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((key, title) in listOf("admin" to s.botsAdminFirst, "everyone" to s.botsEveryoneInTurn)) {
                val selected = (row.textValue("mode") ?: "admin") == key
                FilterChip(selected, { if (!selected) mode(key) }, label = { Text(title) }, enabled = writable, modifier = Modifier.weight(1f))
            }
        }
        row.intField("relayLimitDefault")?.let { default ->
            DshSettingsRow(s.botsRelayLimit, Modifier.testTag("room-relay-limit"), leading = { ChatGlyph(0xe0e6) },
                value = row.intField("relayLimit")?.toString() ?: s.botsRelayLimitDefault(default.toLong()),
                onClick = if (writable) ({ show("relayLimit", s.botsRelayLimit, null) }) else null)
        }
        FolderRow(profile, s) { show("workDir", s.botsWorkingFolder, null) }
        DshSettingsRow(s.botsGroupName, value = profile.name, leading = { ChatGlyph(0xe034) },
            onClick = if (writable) ({ show("name", s.botsGroupName, null) }) else null)
        DshSettingsRow(s.botsGroupNotice, subtitle = row.textValue("notice")?.ifBlank { null } ?: s.commonNotSet,
            leading = { ChatGlyph(0xe0cb) }, onClick = if (writable) ({ show("notice", s.botsGroupNotice, null) }) else null)
    }
}

@Composable
private fun BotUsage(value: JsonObject?, failed: Boolean, enabled: Boolean, s: L10n, refresh: () -> Unit) {
    DshSettingsSection(title = s.botsUsage) {
        if (value?.flag("scanning") == true) Text(s.botsUsageScanning, Modifier.padding(16.dp).testTag("usage-scanning"))
        if (failed) Text(s.readListFailed, Modifier.padding(16.dp))
        if (failed || value?.flag("scanning") == true) TextButton(refresh, Modifier.testTag("usage-refresh"), enabled) {
            Text(s.botsUsageRefresh)
        }
        if (value != null) {
            for ((key, label, code) in listOf(Triple("day", s.botsToday, 0xe0cf), Triple("week", s.botsLastWeek, 0xe0d0),
                Triple("month", s.botsLastMonth, 0xe0d1))) {
                val amount = (value[key] as? JsonObject)?.totals() ?: 0L
                DshSettingsRow(label, leading = { ChatGlyph(code) }, value = "${botCount(amount, s)} tokens")
            }
            value.rows("models").forEach { model ->
                val name = model.textValue("name").orEmpty().replaceFirst(Regex("(?i)^deepseek[-_ ]?"), "")
                    .split(Regex("[-_ ]+")).joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
                DshSettingsRow(name, leading = { ChatGlyph(0xe077) }, subtitle = s.botsMonthCalls(model.intField("calls")?.toLong() ?: 0L),
                    value = "${botCount(model.totals(), s)} tokens")
            }
        }
    }
}
