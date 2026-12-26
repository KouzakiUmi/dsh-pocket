package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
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
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.NewChatModelSheet
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.serialization.json.*

internal fun newBotPayload(
    name: String, role: String, instructions: String, color: String, model: ModelSelection?,
): JsonObject = buildJsonObject {
    require(name.isNotBlank() && name.codePointCount(0, name.length) <= 40 &&
        role.codePointCount(0, role.length) <= 24 && color in botColors)
    put("name", name.trim())
    if (role.isNotBlank()) put("role", role.trim())
    if (instructions.isNotBlank()) put("instructions", instructions.trim())
    put("color", color)
    if (model != null) {
        put("model", model.botRef())
        model.reasoningEffort?.let { put("effort", it) }
    }
}

internal fun newRoomPayload(name: String, ids: List<String>): JsonObject = buildJsonObject {
    require(ids.size in 2..12 && ids.distinct().size == ids.size && ids.none(String::isBlank))
    require(name.codePointCount(0, name.length) <= 60)
    putJsonArray("members") { ids.forEach { add(it) } }
    if (name.isNotBlank()) put("name", name.trim())
    put("greet", true)
}

@Composable
internal fun NewBotPage(
    client: BotClient, team: JsonObject, directory: SessionDirectory, s: L10n, writable: Boolean,
    busy: Boolean, error: String?, close: () -> Unit, create: (JsonObject) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(botColors[5]) }
    var choice by remember { mutableStateOf<ModelSelection?>(null) }
    var modelPicker by remember { mutableStateOf(false) }
    var nameError by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val selected = choice ?: botModel(team.textValue("defaultModel"))
    fun back() {
        if (busy) return
        if (name.isNotEmpty() || role.isNotEmpty() || instructions.isNotEmpty() || color != botColors[5] || choice != null)
            discard = true
        else close()
    }
    BackHandler(onBack = ::back)
    SettingsFrame(s.botsNewBot, s, ::back, "new-bot-page") {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(64.dp), Alignment.Center) {
                if (name.isBlank()) Box(Modifier.fillMaxSize().background(botColor(color).copy(alpha = .16f), CircleShape), Alignment.Center) {
                    ChatGlyph(0xe0c4, size = 28, color = botColor(color))
                } else BotFace(client, buildJsonObject { put("name", name); put("color", color) }, 64, mascot = false)
            }
            DshSettingsSection(title = s.botsProfile) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, {
                        if (it.codePointCount(0, it.length) <= 40) { name = it; nameError = false }
                    }, Modifier.fillMaxWidth().testTag("bot-name"), enabled = writable,
                        singleLine = true, isError = nameError, label = { Text(s.botsBotName) },
                        placeholder = { Text(s.botsWriterExample) })
                    if (nameError) Text(s.botsNameRequired, color = MaterialTheme.colorScheme.error)
                    OutlinedTextField(role, { if (it.codePointCount(0, it.length) <= 24) role = it },
                        Modifier.fillMaxWidth().testTag("bot-role"), enabled = writable, singleLine = true,
                        label = { Text(s.botsRole) }, placeholder = { Text(s.botsRoleHint) })
                    OutlinedTextField(instructions, { instructions = it }, Modifier.fillMaxWidth().testTag("bot-instructions"),
                        enabled = writable, minLines = 3, maxLines = 8, label = { Text(s.botsInstructions) },
                        placeholder = { Text(s.botsNewInstructionsHint) })
                }
            }
            DshSettingsSection(title = s.botsAppearance) { BotSwatches(color) { if (writable) color = it } }
            DshSettingsSection(title = s.botsModel) {
                DshSettingsRow(s.botsModel, value = if (selected == null) s.botsChooseModel else team.botModelName(selected, s),
                    leading = { ChatGlyph(0xe077) }, enabled = writable, onClick = { modelPicker = true })
            }
        }
        if (error != null) Text(error, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
        Button({
            if (name.isBlank()) nameError = true
            else create(newBotPayload(name, role, instructions, color, selected))
        }, Modifier.fillMaxWidth().padding(16.dp).testTag("bot-create"), enabled = writable && !busy) {
            Text(if (busy) s.botsCreating else s.commonCreate)
        }
    }
    if (modelPicker) NewChatModelSheet(directory, selected, s, { modelPicker = false }) {
        if (client.current() && writable) choice = it
        modelPicker = false
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(s.botsDiscardTitle) },
        confirmButton = { TextButton(close) { Text(s.botsDiscard) } },
        dismissButton = { TextButton({ discard = false }) { Text(s.botsKeepEditing) } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewRoomSheet(
    client: BotClient, team: JsonObject, s: L10n, writable: Boolean, busy: Boolean, error: String?,
    close: () -> Unit, create: (JsonObject) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptyList<BotAddress>()) }
    val main = team.ids("mainBotIds")
    val members = picked.filter { team.addressFor(it.id, false) == it }
    LaunchedEffect(members) { if (picked != members) picked = members }
    DshBottomSheet({ if (!busy) close() }, title = s.botsNewGroup) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.85f).imePadding()) {
            OutlinedTextField(name, { if (it.codePointCount(0, it.length) <= 60) name = it },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("room-name"),
                label = { Text(s.botsGroupNameOptional) }, enabled = writable, singleLine = true)
            Text(if (members.isEmpty()) s.botsMembers else s.botsMembersSelected(members.size.toLong()), Modifier.padding(16.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                team.rows("bots").sortedBy { main.indexOf(it.textValue("id")).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE }.forEach { bot ->
                    val id = bot.textValue("id") ?: return@forEach
                    val address = team.addressFor(id, false) ?: return@forEach
                    val selected = address in members
                    DshSettingsRow(bot.textValue("name") ?: id, Modifier.testTag("member-$id"),
                        leading = { BotFace(client, bot, 32) }, subtitle = bot.textValue("role")?.ifBlank { null },
                        trailing = { Checkbox(selected, null) }, enabled = writable && (selected || members.size < 12),
                        onClick = { picked = if (selected) members - address else members + address })
                }
            }
            if (error != null) Text(error, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
            Button({ create(newRoomPayload(name, members.map { it.id })) },
                Modifier.fillMaxWidth().padding(16.dp).testTag("room-create"), enabled = writable && members.size >= 2) {
                Text(if (busy) s.botsCreating else s.commonCreate)
            }
        }
    }
}
