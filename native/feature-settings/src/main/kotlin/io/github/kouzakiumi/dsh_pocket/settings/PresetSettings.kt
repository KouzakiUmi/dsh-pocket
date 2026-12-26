package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*

@Composable
fun PresetSettings(
    carrier: DshCarrier,
    strings: L10n,
    cwd: String?,
    isCurrent: () -> Boolean,
    onSession: (String) -> Unit,
    onBack: () -> Unit,
) = key(PresetOwnerKey(carrier), cwd) {
    val current by rememberUpdatedState(isCurrent)
    val openChat by rememberUpdatedState(onSession)
    val host = remember { PresetHost(carrier) { current() } }
    val api = remember { PresetSettingsApi(host, cwd) }
    val scope = rememberCoroutineScope()
    val s = strings
    var catalog by remember { mutableStateOf<PresetCatalog?>(null) }
    var selected by remember { mutableStateOf<PresetEntry?>(null) }
    var owner by remember { mutableStateOf<PluginBundle?>(null) }
    var document by remember { mutableStateOf<PresetDocument?>(null) }
    var original by remember { mutableStateOf<PresetDraft?>(null) }
    var draft by remember { mutableStateOf<PresetDraft?>(null) }
    var preview by remember { mutableStateOf<PresetProposal?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var partial by remember { mutableStateOf<String?>(null) }
    val ready = !busy && host.live()

    fun closeEditor() {
        preview = null
        original = null
        draft = null
        errors = emptyMap()
        partial = null
        discard = false
        choosing = false
    }
    fun closeDetail() {
        owner = null
        document = null
        selected = null
        confirm = false
    }
    fun back() {
        notice = null
        when {
            !host.live() || busy -> { host.retire(); onBack() }
            preview != null -> preview = null
            choosing -> choosing = false
            draft != null && draft != original -> discard = true
            draft != null -> closeEditor()
            document != null -> document = null
            selected != null -> closeDetail()
            else -> onBack()
        }
    }

    fun runAction(fallback: String, block: suspend () -> Unit) {
        if (!host.live() || busy) return
        busy = true
        notice = null
        confirm = false
        scope.launch {
            try {
                host.verify()
                block()
            } catch (failure: Exception) {
                if (failure is PresetPartial) {
                    preview = null
                    partial = failure.sessionId
                }
                notice = when (if (failure is PresetPartial) failure.problem else failure.presetIssue()) {
                    PresetIssue.Changed -> s.engineSettingsHostChanged
                    PresetIssue.Conflict -> s.pluginsSettingsChanged
                    PresetIssue.Unconfirmed -> s.hostCardUnconfirmed
                    PresetIssue.Denied -> s.stateSettingsRejected
                    PresetIssue.Unavailable -> s.engineSettingsReadOnly
                    else -> fallback
                }
            } finally { busy = false }
        }
    }
    fun refresh() = runAction(s.featuresPresetsReadFailed) {
        closeDetail()
        catalog = null
        catalog = withContext(Dispatchers.IO) { api.read() }
    }

    DisposableEffect(host) { onDispose { host.retire() } }
    LaunchedEffect(host) { refresh() }
    BackHandler { back() }

    val list = catalog
    val entry = selected
    val bundle = owner
    val form = draft
    val review = preview
    val file = document
    val action = if (form?.mode == PresetEditMode.Edit) s.featuresPresetStartUpdate else s.featuresPresetStartCreate

    fun edit(base: PresetEntry, mode: PresetEditMode) = runAction(s.featuresPresetConfigReadFailed) {
        val initial = withContext(Dispatchers.IO) {
            PresetDraft.open(s, checkNotNull(list), api.document(base), mode,
                bundle.takeIf { mode == PresetEditMode.Edit })
        }
        original = initial
        draft = initial
    }

    val title = when {
        review != null -> s.chatPreview
        choosing -> s.featuresPresetBasedOn
        form?.mode == PresetEditMode.Edit -> s.featuresPresetEditTitle
        form?.mode == PresetEditMode.Duplicate -> s.featuresPresetDuplicateTitle
        form != null -> s.featuresPresetCreateTitle
        file != null -> s.featuresPresetViewConfig
        entry != null -> entry.title(s)
        else -> s.featuresAgentPresets
    }

    key(entry?.id, file, form?.mode, choosing, review) {
        DshSettingsScaffold(
            title = title, onNavigateBack = ::back, backContentDescription = s.commonBack,
            modifier = Modifier.testTag("preset-screen"),
            actions = {
                if (form == null && file == null) {
                    TextButton(onClick = ::refresh, enabled = ready, modifier = Modifier.testTag("preset-refresh")) {
                        Text(s.engineAccountRefresh)
                    }
                }
            },
            bottomBar = {
                if (form != null && list != null && host.live() && !choosing) {
                    val chat = partial
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp)) {
                        notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (chat != null) {
                            Button(onClick = { if (host.live()) openChat(chat) },
                                modifier = Modifier.fillMaxWidth().testTag("preset-open-chat")) {
                                Text(s.featuresScheduleOpenChat)
                            }
                        } else {
                            Button(onClick = {
                                if (review != null) confirm = true
                                else {
                                    errors = form.errors(list, s)
                                    notice = errors.values.firstOrNull()
                                    if (errors.isEmpty()) runAction(s.featuresPresetConfigReadFailed) {
                                        preview = withContext(Dispatchers.Default) { form.review(list, s) }
                                    }
                                }
                            }, enabled = ready, modifier = Modifier.fillMaxWidth().testTag("preset-continue")) {
                                Text(if (review == null) s.chatPreview else if (busy) s.featuresCreatorOpening else action)
                            }
                        }
                    }
                }
            },
        ) {
            if (!host.live()) {
                item { Text(s.engineSettingsHostChanged, Modifier.padding(16.dp)) }
                return@DshSettingsScaffold
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (form == null || choosing) notice?.let { item { Text(it, Modifier.padding(16.dp)) } }
            when {
                list == null -> if (!busy) item { TextButton(onClick = ::refresh) { Text(s.commonRetry) } }
                review != null -> presetText(review.request)
                form != null && choosing -> {
                    for (base in list.entries.filter { it.broken == null }) item {
                        DshSettingsSection {
                            DshSettingsRow(base.title(s), subtitle = base.summary(s), enabled = ready, onClick = {
                                if (base == form.source) choosing = false
                                else runAction(s.featuresPresetConfigReadFailed) {
                                    draft = withContext(Dispatchers.IO) { form.withBase(api.document(base)) }
                                    errors = emptyMap()
                                    choosing = false
                                }
                            })
                        }
                    }
                }
                form != null -> presetEditor(s, form, list, errors, ready && partial == null,
                    onBase = { choosing = true }, update = {
                        if (!busy && host.live()) {
                            draft = it
                            notice = null
                            errors = emptyMap()
                        }
                    })
                file != null -> presetText(file.content.ifBlank { s.featuresEmptyDocument })
                entry != null -> item {
                    DshSettingsSection(title = entry.id, footer = entry.broken ?: entry.summary(s)) {
                        DshSettingsRow(if (entry.isDefault) s.featuresPresetAlreadyDefault else s.featuresPresetSetDefault,
                            enabled = ready && list.canSetDefault(entry), modifier = Modifier.testTag("preset-default"),
                            onClick = {
                                runAction(s.featuresPresetDefaultFailed) {
                                    catalog = withContext(Dispatchers.IO) { api.setDefault(list, entry) }
                                    closeDetail()
                                    notice = s.featuresPresetDefaultSet(entry.title(s))
                                }
                            })
                        DshSettingsRow(s.featuresPresetViewConfig, enabled = ready && list.canRead,
                            onClick = { runAction(s.featuresPresetConfigReadFailed) {
                                document = withContext(Dispatchers.IO) { api.document(entry) }
                            } }, modifier = Modifier.testTag("preset-view"))
                        if (list.creator) DshSettingsRow(s.featuresPresetDuplicate, enabled = ready,
                            onClick = { edit(entry, PresetEditMode.Duplicate) }, modifier = Modifier.testTag("preset-copy"))
                    }
                    if (bundle != null) DshSettingsSection(title = bundle.name) {
                        if (list.creator && validPresetId(entry.id)) DshSettingsRow(s.commonEdit, enabled = ready,
                            onClick = { edit(entry, PresetEditMode.Edit) }, modifier = Modifier.testTag("preset-edit"))
                        if (list.canRemove) DshSettingsRow(s.commonDelete, danger = true,
                            subtitle = if (list.isProtected(entry)) s.featuresPresetDefaultDeleteHint else null,
                            enabled = ready && !list.isProtected(entry), onClick = { confirm = true },
                            modifier = Modifier.testTag("preset-remove"))
                    }
                }
                else -> {
                    item {
                        DshSettingsSection(title = s.featuresAgentPresetsSubtitle) {
                            DshSettingsRow(s.featuresNew, enabled = ready && list.creator,
                                subtitle = if (list.creator) null else s.featuresCreatorUnavailable,
                                onClick = { list.initialBase?.let { edit(it, PresetEditMode.New) } },
                                modifier = Modifier.testTag("preset-new"))
                        }
                    }
                    if (list.entries.isEmpty()) item { Text(s.commonNoResults, Modifier.padding(16.dp)) }
                    for (row in list.entries) item {
                        DshSettingsSection {
                            DshSettingsRow(row.title(s), enabled = ready, danger = row.broken != null,
                                subtitle = row.broken ?: row.summary(s),
                                value = if (row.isDefault) s.featuresNewChatDefault else null,
                                modifier = Modifier.testTag("preset-row-${row.id}"), onClick = {
                                    selected = row
                                    owner = null
                                    notice = null
                                    if (!row.builtIn) runAction(s.featuresPresetsReadFailed) {
                                        owner = withContext(Dispatchers.IO) { api.owner(row) }
                                    }
                                })
                        }
                    }
                }
            }
        }
    }

    if (discard && host.live()) DshConfirmDialog(s.botsDiscardTitle, s.pluginConfigUnsaved, s.botsDiscard,
        s.botsKeepEditing, onConfirm = ::closeEditor, onDismiss = { discard = false }, destructive = true)
    if (confirm && ready) {
        if (review != null) {
            DshHoldToConfirmDialog(action, s.pluginsPermissionRemoteTrusted + "\n\n" + s.phoneUnlockHoldHint,
                action, action, s.commonCancel, onConfirm = {
                    if (preview === review) runAction(s.featuresCreatorOpenFailed) {
                        preview = null
                        val id = withContext(Dispatchers.IO) { api.start(review) }
                        host.verify()
                        closeEditor()
                        openChat(id)
                    }
                }, onDismiss = { confirm = false }, holdDurationMs = 1500L, confirmButtonTag = "preset-hold")
        } else if (entry != null && list != null && bundle != null) {
            DshConfirmDialog(s.featuresPresetDeleteTitle(entry.title(s)),
                s.featuresPresetDeleteHint + "\n\n" + bundle.name, s.commonDelete, s.commonCancel,
                onConfirm = {
                    runAction(s.featuresDeleteFailed) {
                        val (newList, restart) = withContext(Dispatchers.IO) { api.remove(list, entry, bundle) }
                        catalog = newList
                        closeDetail()
                        notice = if (restart) s.pluginsAfterRestart else s.featuresDeleted
                    }
                }, onDismiss = { confirm = false }, destructive = true)
        }
    }
    Unit
}

private fun LazyListScope.presetText(text: String) {
    // Keep the largest Host documents out of a single unbounded Text layout.
    for (part in text.chunked(4096)) item {
        SelectionContainer {
            Text(part, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
    }
}

private fun LazyListScope.presetEditor(
    s: L10n, form: PresetDraft, list: PresetCatalog, errors: Map<String, String>, ready: Boolean,
    onBase: () -> Unit, update: (PresetDraft) -> Unit,
) {
    fun field(key: String, label: String, value: String, hint: String, lines: Int, change: (String) -> Unit) {
        item {
            val problem = errors[key]
            OutlinedTextField(
                value, { if (it.length <= PRESET_YAML_LIMIT) change(it) },
                label = { Text(label) }, placeholder = { Text(hint) }, isError = problem != null,
                enabled = ready && !(key == "id" && form.mode == PresetEditMode.Edit),
                singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 10,
                modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("preset-$key"),
            )
            if (problem != null) Text(problem, Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error)
        }
    }
    field("name", s.commonName, form.name, s.featuresPresetNameHint, 1) { update(form.renamed(it, list.ids)) }
    field("id", s.featuresPresetId, form.id, s.featuresPresetIdHint, 1) { update(form.copy(id = it, idTouched = true)) }
    field("description", s.featuresPresetDescription, form.description, s.featuresPresetDescriptionHint, 2) {
        update(form.copy(description = it))
    }
    if (form.mode == PresetEditMode.New) item {
        DshSettingsSection {
            DshSettingsRow(s.featuresPresetBasedOn, value = form.source.title(s), enabled = ready,
                onClick = onBase, modifier = Modifier.testTag("preset-base"))
        }
    }
    if (form.composition.hasPersona) {
        field("prompt", s.featuresPresetSystemPrompt, form.prompt, s.featuresPresetSystemPromptHint, 4) {
            update(form.copy(prompt = it))
        }
        item {
            DshSettingsSection {
                DshSettingsSwitchRow(s.featuresPresetReplaceSystemPrompt, form.complete,
                    { update(form.copy(complete = it)) }, enabled = ready, modifier = Modifier.testTag("preset-complete"))
            }
        }
    }
    for (kind in PresetRowKind.entries) {
        val rows = form.composition.switchable.filter { it.kind == kind }
        if (rows.isEmpty()) continue
        val label = when (kind) {
            PresetRowKind.Tool -> s.featuresPresetTools
            PresetRowKind.Skill -> s.featuresSkills
            PresetRowKind.Context -> s.featuresPresetContextModes
        }
        item {
            DshSettingsSection(title = "$label · ${rows.count { it.id in form.enabled }}/${rows.size}") {
                for (row in rows) DshSettingsSwitchRow(row.label(s), row.id in form.enabled, { checked ->
                    update(form.copy(enabled = if (checked) form.enabled + row.id else form.enabled - row.id))
                }, enabled = ready, modifier = Modifier.testTag("preset-toggle-${row.id}"))
            }
        }
    }
}
