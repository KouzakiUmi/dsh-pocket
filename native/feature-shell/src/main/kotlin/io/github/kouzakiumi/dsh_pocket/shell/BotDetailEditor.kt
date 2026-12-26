package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal class BotEdit(val owner: BotProfile, val field: String, val title: String, val member: JsonObject? = null)

@Composable
internal fun BotConfirm(
    title: String, body: String, action: String, tag: String, s: L10n, enabled: Boolean,
    close: () -> Unit, confirm: () -> Unit,
) {
    AlertDialog(onDismissRequest = close, title = { Text(title) },
        text = { Text(body, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            Button(confirm, enabled = enabled, modifier = Modifier.testTag(tag)) { Text(action) }
        }, dismissButton = { TextButton(close) { Text(s.commonCancel) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotEditSheet(
    editor: BotEdit, s: L10n, client: BotClient, team: JsonObject, enabled: Boolean, close: () -> Unit,
    openChat: (BotAddress) -> Unit, save: (String, JsonElement) -> Unit,
) {
    val profile = editor.owner
    val field = editor.field
    val row = profile.item
    val current = profile.matches(team, if (field == "member") "admin" else field)
    val writable = current && enabled
    DshBottomSheet(close, title = editor.title) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            if (!current) Text(if (field == "workDir") s.botsFolderUnavailable else s.botsFullTextChanged, Modifier.padding(16.dp))
            when (field) {
                "workDir" -> FolderList(client, profile, s, writable) { save(field, JsonPrimitive(it)) }
                "member" -> {
                    val member = checkNotNull(editor.member)
                    val id = checkNotNull(member.textValue("id"))
                    val address = profile.state.addressFor(id, false)
                    val same = address != null && team.addressFor(id, false) == address
                    DshSettingsRow(s.botsPrivateChat, leading = { ChatGlyph(0xe0ca) }, enabled = same && current,
                        onClick = { if (same && address != null) openChat(address) })
                    if (row.textValue("admin") != id) DshSettingsRow(s.botsSetAdmin, leading = { ChatGlyph(0xe0c8) },
                        showChevron = false, enabled = writable && same, onClick = { save("admin", JsonPrimitive(id)) })
                    if (profile.address.members.size > 2) DshSettingsRow(s.botsRemoveMember, danger = true,
                        leading = { ChatGlyph(0xe0c7) }, enabled = writable && same, showChevron = false,
                        onClick = { save("remove", JsonArray(listOf(JsonPrimitive(id)))) })
                }
                "add" -> {
                    var picked by remember { mutableStateOf(emptyList<String>()) }
                    profile.state.rows("bots").forEach { candidate ->
                        val id = candidate.textValue("id") ?: return@forEach
                        if (id in profile.address.members) return@forEach
                        val valid = team.addressFor(id, false) == profile.state.addressFor(id, false)
                        DshSettingsRow(candidate.textValue("name") ?: id, leading = { BotFace(client, candidate, 32) },
                            trailing = { Checkbox(id in picked, null) }, enabled = writable && valid,
                            onClick = { picked = if (id in picked) picked - id else picked + id })
                    }
                    Button({ save("add", JsonArray(picked.map { JsonPrimitive(it) })) },
                        enabled = writable && picked.isNotEmpty(), modifier = Modifier.padding(16.dp)) { Text(s.commonAdd) }
                }
                "color" -> BotSwatches(row.botInk()) { if (writable) save(field, JsonPrimitive(it)) }
                "relayLimit" -> {
                    var input by remember { mutableStateOf(row.intField(field)?.toString().orEmpty()) }
                    val value = runCatching { relayValue(input) }.getOrNull()
                    Text(s.botsRelayLimitHint, Modifier.padding(horizontal = 16.dp))
                    OutlinedTextField(input, { input = it }, modifier = Modifier.fillMaxWidth().padding(16.dp)
                        .testTag("relay-limit-input"), enabled = writable, singleLine = true, isError = value == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        supportingText = {
                            if (value == null) Text(s.botsRelayLimitInvalid)
                            else row.intField("relayLimitDefault")?.let { Text(s.botsRelayLimitDefault(it.toLong())) }
                        })
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        TextButton({ save(field, JsonNull) }, enabled = writable) { Text(s.botsRelayLimitRestore) }
                        Button({ if (value != null) save(field, value) }, enabled = writable && value != null) { Text(s.commonSave) }
                    }
                }
                else -> {
                    val initial = row.textValue(field).orEmpty()
                    var text by remember { mutableStateOf(initial) }
                    val limit = when (field) {
                        "name" -> if (profile.address.room) 60 else 40
                        "role" -> 24
                        "notice" -> 2000
                        else -> Int.MAX_VALUE
                    }
                    val next = text.trim()
                    val multi = field == "instructions" || field == "notice"
                    OutlinedTextField(text, { if (it.codePointCount(0, it.length) <= limit) text = it },
                        modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("bot-edit-input"),
                        label = { Text(editor.title) }, enabled = writable, singleLine = !multi, minLines = if (multi) 4 else 1)
                    Button({ save(field, JsonPrimitive(next)) }, modifier = Modifier.padding(horizontal = 16.dp).testTag("bot-edit-save"),
                        enabled = writable && next != initial && (field != "name" || next.isNotEmpty())) { Text(s.commonSave) }
                }
            }
        }
    }
}

@Composable
private fun FolderList(client: BotClient, profile: BotProfile, s: L10n, enabled: Boolean, save: (String) -> Unit) {
    val initial = profile.item.textValue("workDir").orEmpty()
    var folder by remember { mutableStateOf(initial) }
    var result by remember { mutableStateOf<JsonObject?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        failed = false
        try { result = client.call("folders") as JsonObject }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    val folders = result?.folders().orEmpty()
    val default = if (profile.address.room) s.botsFolderRoomDefault else s.botsFolderTeamDefault
    val canApply = enabled && result != null && initial != folder &&
        (folder.isEmpty() || folders.any { it.textValue("path") == folder })
    Text(s.botsFolderHint, Modifier.padding(horizontal = 16.dp))
    DshSettingsRow(s.botsFolderCurrent, subtitle = initial.ifEmpty { default })
    if (failed) DshSettingsRow(s.botsFolderReadFailed, value = s.commonRetry, onClick = { retry++ })
    else if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else {
        DshSettingsRow(default, subtitle = result?.textValue("team")?.takeUnless { profile.address.room },
            enabled = enabled, trailing = { RadioButton(folder.isEmpty(), null) }, onClick = { folder = "" })
        folders.forEach { item ->
            val path = checkNotNull(item.textValue("path"))
            DshSettingsRow(item.textValue("title") ?: path, subtitle = path, enabled = enabled,
                trailing = { RadioButton(folder == path, null) }, onClick = { folder = path })
        }
        if (folders.isEmpty()) Text(s.botsFolderNoChoices, Modifier.padding(16.dp))
        Button({ confirm = true }, Modifier.padding(16.dp).testTag("folder-save"), enabled = canApply) { Text(s.commonSave) }
    }
    if (confirm) BotConfirm(s.botsFolderConfirm, folder.ifEmpty { default }, s.commonSave, "folder-confirm", s,
        canApply, { confirm = false }) { save(folder) }
}
