package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

private class MemoryEditor(val source: BotMemoryView, val entry: JsonObject?, val editing: Boolean)

private fun JsonObject.memoryMeta(s: L10n) = listOfNotNull(
    when (textValue("scope")) {
        "team" -> s.botsTeam
        "group" -> s.botsGroupChat
        else -> s.botsSelf
    },
    textValue("by")?.takeIf { it.isNotBlank() }?.let { if (it == "user") s.botsWrittenByYou else it },
    textValue("added"),
).joinToString(" · ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotMemory(
    client: BotClient, address: BotAddress, s: L10n, hello: JsonObject, revision: Int, readOnly: Boolean,
    ready: Boolean, current: () -> Boolean, refresh: () -> Unit, count: (Int) -> Unit,
) {
    val live by rememberUpdatedState(current)
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<BotMemoryView?>(null) }
    var failed by remember { mutableStateOf(false) }
    var writeError by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var editor by remember { mutableStateOf<MemoryEditor?>(null) }
    val latestRevision by rememberUpdatedState(revision)
    LaunchedEffect(client, address) {
        snapshotFlow { latestRevision to retry }.collect {
            loading = true
            failed = false
            try {
                val fresh = client.readBotMemory(address)
                if (live()) {
                    if (editor?.source?.let { it != fresh } == true) editor = null
                    count(fresh.entries.size)
                    view = fresh
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }
    val last = view
    val canEdit = !readOnly && hello.canEditBotMemory()
    val enabled = ready && !readOnly && !loading && !failed && !saving
    val canWrite by rememberUpdatedState(enabled)
    val available by rememberUpdatedState(ready && !readOnly)
    val suffix = when {
        failed || !ready -> s.readListFailed
        loading -> s.readListUpdating
        else -> null
    }
    val title = if (last == null) s.botsMemory else
        listOfNotNull(s.botsMemoryCount(last.entries.size.toLong()), suffix).joinToString(" · ")
    val modal = editor
    fun save(change: BotMemoryChange) {
        if (modal == null || editor !== modal || !canWrite || saving || !live() || view != modal.source) return
        saving = true
        writeError = false
        scope.launch {
            try {
                client.changeBotMemory(address, hello, modal.source, change, s.locale.tag) {
                    live() && available && !loading && !failed && editor === modal && view == modal.source
                }
                if (live()) editor = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (live()) writeError = true
            } finally {
                saving = false
                if (live()) {
                    loading = true
                    retry++
                    refresh()
                }
            }
        }
    }

    DshSettingsSection(title = title) {
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) DshSettingsRow(s.botsMemoryReadFailed, value = s.commonRetry,
            modifier = Modifier.testTag("bot-memory-retry"), onClick = { retry++ })
        if (last != null) {
            last.summary?.let {
                Text(s.botsSummary, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            last.entries.forEachIndexed { index, entry ->
                DshSettingsRow(entry.textValue("text").orEmpty(), Modifier.testTag("bot-memory-$index"),
                    subtitle = entry.memoryMeta(s), showChevron = false, enabled = readOnly || enabled,
                    onClick = if (readOnly) null else ({
                        if (live() && canWrite && view == last) editor = MemoryEditor(last, entry, false)
                    }))
            }
            if (last.entries.isEmpty()) DshSettingsRow(s.botsNoMemory)
            if (canEdit) DshSettingsRow(s.botsAddMemory, Modifier.testTag("bot-memory-add"), enabled = enabled,
                showChevron = false, onClick = {
                    if (live() && canWrite && view == last) editor = MemoryEditor(last, null, true)
                })
        }
    }
    if (modal != null && !readOnly) DshBottomSheet(
        onDismissRequest = { if (!saving) { editor = null; writeError = false } }, title = s.botsMemory,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())) {
            if (loading || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (writeError) Text(s.commonSaveFailedRetry, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            if (failed) DshSettingsRow(s.botsMemoryReadFailed, value = s.commonRetry, onClick = { retry++ })
            val entry = modal.entry
            if (modal.editing && canEdit) {
                val before = entry?.textValue("text").orEmpty()
                var text by remember(modal) { mutableStateOf(before) }
                val length = text.codePointCount(0, text.length)
                OutlinedTextField(text, { next ->
                    if (next.codePointCount(0, next.length) <= 300) text = next
                }, modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("bot-memory-input"), enabled = !saving,
                    label = { Text(if (entry == null) s.botsAddMemory else s.botsEditMemory) },
                    placeholder = { Text(if (address.room) s.botsMemoryDraftExample else s.botsMemoryReplyExample) },
                    supportingText = { Text("$length / 300") }, minLines = 3)
                val after = text.trim()
                Button(onClick = { save(BotMemoryChange(entry, after)) },
                    modifier = Modifier.padding(horizontal = 16.dp).testTag("bot-memory-save"),
                    enabled = enabled && after.isNotEmpty() && after != before && length <= 300) {
                    Text(if (entry == null) s.commonAdd else s.commonSave)
                }
            } else if (entry != null) {
                Text(entry.textValue("text").orEmpty(), Modifier.padding(16.dp))
                if (canEdit) DshSettingsRow(s.commonEdit, modifier = Modifier.testTag("bot-memory-edit"),
                    enabled = enabled, onClick = { if (live() && canWrite) editor = MemoryEditor(modal.source, entry, true) })
                DshSettingsRow(s.commonDelete, modifier = Modifier.testTag("bot-memory-delete"), danger = true,
                    showChevron = false, enabled = enabled, onClick = { save(BotMemoryChange(entry, null)) })
            }
            TextButton({ editor = null; writeError = false }, enabled = !saving, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(s.commonCancel)
            }

        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BotViewCard(
    raw: JsonObject, s: L10n, enabled: Boolean, openWeb: (() -> Unit)? = null, respond: (JsonObject?) -> Unit,
) {
    val view = remember(raw) { parseBotView(raw) }
    val picks = remember(raw) { mutableStateMapOf<String, JsonPrimitive>() }
    val fields = remember(raw) { mutableStateMapOf<String, String>() }
    var selected by remember(raw) { mutableStateOf(emptyList<String>()) }
    fun answer(payload: JsonObject) {
        if (view?.control == null || !enabled) return
        respond(buildJsonObject {
            payload.forEach { (name, value) -> put(name, value) }
            if (view.choices.isNotEmpty()) putJsonObject("inputs") {
                view.choices.forEach { choice ->
                    val id = checkNotNull(choice.textValue("id"))
                    put(id, picks[id] ?: checkNotNull(choice.choiceDefault()))
                }
            }
        })
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("bot-view")) {
        Column(Modifier.fillMaxWidth().heightIn(max = 248.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(raw.textValue("title").orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton({ respond(null) }, enabled = enabled, modifier = Modifier.testTag("bot-view-skip")) {
                    Text(s.botsSkipAnswer)
                }
            }
            if (view == null) {
                if (openWeb != null) Button(openWeb, modifier = Modifier.testTag("bot-view-open-web")) {
                    Text(s.commonOpenInWeb)
                } else Text(s.plugslotsCodeUnknownSurface)
            }
            view?.lines?.forEach { line ->
                val text = when (line.textValue("type")) {
                    "metric" -> s.botsViewMetric(line.textValue("label").orEmpty(), line.getValue("value").jsonPrimitive.content)
                    "progress" -> line.textValue("label")?.let { "$it " }.orEmpty() + line["percent"].toString() + "%"
                    else -> line.textValue("text").orEmpty().trim()
                }
                if (text.isNotBlank()) Text(text)
            }
            view?.choices?.forEach { node ->
                val id = checkNotNull(node.textValue("id"))
                Text(node.textValue("label").orEmpty())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    node.rows("options").forEach { option ->
                        val value = checkNotNull(option.botChoiceValue())
                        FilterChip((picks[id] ?: node.choiceDefault()) == value,
                            onClick = { picks[id] = value }, enabled = enabled,
                            label = { Text(option.textValue("label").orEmpty()) })
                    }
                }
            }
            val control = view?.control ?: return@Column
            when (control.textValue("type")) {
                "submit" -> Button({ answer(buildJsonObject {}) }, enabled = enabled,
                    modifier = Modifier.testTag("bot-view-submit")) { Text(control.textValue("label") ?: s.commonSend) }
                "confirm" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ answer(buildJsonObject { put("confirmed", false) }) }, enabled = enabled) {
                        Text(control.textValue("cancelLabel") ?: s.commonCancel)
                    }
                    Button({ answer(buildJsonObject { put("confirmed", true) }) }, enabled = enabled) {
                        Text(control.textValue("confirmLabel") ?: s.commonConfirm)
                    }
                }
                "options" -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        control.rows("options").forEach { option ->
                            val label = option.textValue("label") ?: return@forEach
                            FilterChip(label in selected, onClick = {
                                selected = when {
                                    !control.flag("multi") -> listOf(label)
                                    label in selected -> selected - label
                                    else -> selected + label
                                }
                            }, enabled = enabled, label = { Text(label) })
                        }
                    }
                    Button({ answer(buildJsonObject { putJsonArray("selected") { selected.forEach { add(it) } } }) },
                        enabled = enabled && selected.isNotEmpty()) { Text(s.commonSend) }
                }
                "form" -> {
                    val inputs = control.rows("fields")
                    inputs.forEach { field ->
                        val id = checkNotNull(field.textValue("id"))
                        OutlinedTextField(fields[id].orEmpty(), { fields[id] = it }, enabled = enabled,
                            modifier = Modifier.fillMaxWidth().testTag("bot-view-field-$id"),
                            label = { Text(field.textValue("label").orEmpty()) },
                            placeholder = { Text(field.textValue("placeholder").orEmpty()) })
                    }
                    Button({
                        answer(buildJsonObject {
                            putJsonObject("fields") {
                                inputs.forEach { field ->
                                    val id = checkNotNull(field.textValue("id"))
                                    put(id, fields[id].orEmpty())
                                }
                            }
                        })
                    }, enabled = enabled, modifier = Modifier.testTag("bot-view-submit")) {
                        Text(control.textValue("submitLabel") ?: s.botsSubmit)
                    }
                }
            }
        }
    }
}
