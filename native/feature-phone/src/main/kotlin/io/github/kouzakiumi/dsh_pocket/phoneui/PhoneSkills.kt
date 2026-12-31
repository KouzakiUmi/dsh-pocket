package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private class Approval(val title: String, val message: String, val action: String, val confirm: () -> Unit)

@Composable
internal fun PhoneSkills(scope: PhoneScope, use: ((String) -> Unit)?, source: ((String) -> Unit)?): Unit = with(scope) {
    val gateway = model.host.skills
    val jobs = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<SkillCatalog?>(null) }
    var selected by remember { mutableStateOf<SkillRecord?>(null) }
    var editor by remember { mutableStateOf<SkillEdit?>(null) }
    var fingerprint by remember { mutableStateOf<String?>(null) }
    var baseline by remember { mutableStateOf<SkillEdit?>(null) }
    var discardEdit by remember(state.resumed) { mutableStateOf(false) }
    var scriptOpen by remember { mutableStateOf(false) }
    var drafts by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var approval by remember(state.resumed, state.skillsRevision) { mutableStateOf<Approval?>(null) }
    var preview by remember { mutableStateOf<SkillImport?>(null) }
    val skill = selected
    val script = skill?.script
    val editing = editor
    val canEdit = idle && !saving
    fun close() {
        if (saving) return
        when {
            editor != null && editor != baseline -> discardEdit = true
            editor != null -> editor = null
            scriptOpen -> scriptOpen = false
            selected != null -> selected = null
            else -> back()
        }
    }
    BackHandler { close() }
    LaunchedEffect(gateway, revision, state.skillsRevision, state.resumed) {
        if (!state.resumed) return@LaunchedEffect
        try {
            val value = gateway.catalog()
            if (catalog == null && value.skills.isEmpty() && value.drafts.isNotEmpty()) drafts = true
            catalog = value
            failed = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }

    fun perform(readScript: String? = null, action: suspend () -> Unit) {
        if (saving || !model.state.value.idle) return
        saving = true
        model.notice(null)
        jobs.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val problem = failure as? SkillProblem
                problem?.acceptedFingerprint?.let { fingerprint = it }
                // Recover the current script first. A successful readback cannot erase the write error.
                if (readScript != null) {
                    try {
                        selected = gateway.read(readScript)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        selected = null
                        scriptOpen = false
                    }
                }
                model.notice(strings.skillFailure(problem?.code))
            } finally {
                saving = false
                revision++
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !saving) jobs.launch {
            saving = true
            try {
                preview = gateway.preview(uri.toString())
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val code = (failure as? SkillProblem)?.code
                model.notice(if (code == "invalid") strings.phoneSkillImportInvalid else strings.skillFailure(code))
            } finally {
                saving = false
            }
        }
    }

    fun delete(name: String, display: String) {
        approval = Approval(strings.phoneSkillDeleteTitle(display), strings.phoneSkillDeleteBody, strings.commonDelete) {
            perform {
                gateway.delete(name)
                selected = null
            }
        }
    }
    fun save(record: SkillRecord, value: SkillEdit) {
        val original = baseline ?: return
        val submitted = value.normalized()
        perform {
            val result = if (record.id != null) gateway.accept(record.id, submitted.sections, fingerprint)
                else gateway.save(record.name, submitted.delta(original))
            selected = result
            baseline = submitted
            fingerprint = null
            // A later keystroke belongs to a new edit, including one typed during draft acceptance.
            if (editor?.normalized() == submitted) editor = null
            model.notice(strings.phoneSkillSaved)
        }
    }

    val title = when {
        editing != null -> strings.phoneSkillEditDraft
        scriptOpen -> strings.phoneSkillScriptTitle
        skill != null -> skill.display
        else -> strings.phoneSkillsTitle
    }
    key(skill?.id, skill?.name, scriptOpen, editing != null) {
        DshSettingsScaffold(title, Modifier.imePadding().testTag("phone-skills"), ::close, strings.commonBack,
            actions = {
                StopAction()
                if (editing != null && skill != null) {
                    TextButton(onClick = { save(skill, editing) }, enabled = canEdit, modifier = Modifier.testTag("skill-save")) {
                        Text(if (skill.id == null) strings.commonSave else strings.phoneSkillAccept)
                    }
                }
            }, bottomBar = { Notice() }) {
            if (saving) item("pending") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (failed || state.failed || state.streamFailed) item("error") {
                DshSettingsSection {
                    DshSettingsRow(strings.phoneSkillErrorUnavailable, subtitle = strings.commonRetry, onClick = {
                        revision++
                        model.resume(activity)
                    })
                }
            }
            when {
                editing != null && skill != null -> item("editor") {
                    SkillEditor(strings, editing, skill.id == null) { editor = it }
                }
                scriptOpen && skill != null -> {
                    if (script == null) item("gone") { DshSettingsSection { Paragraph(strings.phoneSkillScriptGone) } }
                    else {
                        item("parameters") {
                            DshSettingsSection(title = strings.phoneSkillScriptParameters,
                                footer = if (skill.needsRelearn) strings.phoneSkillScriptRelearn else strings.phoneSkillScriptNote) {
                                script.parameters.forEach { parameter ->
                                    key(parameter.name, script, state.resumed) {
                                        var rename by remember { mutableStateOf(false) }
                                        DshSettingsRow(parameter.name, subtitle = parameter.label.takeIf { it.isNotEmpty() }
                                            ?.let { strings.phoneSkillScriptParamFrom(it) },
                                            enabled = canEdit && skill.id == null, onClick = { rename = true })
                                        if (rename) {
                                            var next by remember { mutableStateOf(parameter.name) }
                                            PhoneDialog(strings.phoneSkillScriptRenameTitle, strings.commonCancel, { rename = false },
                                                strings.commonSave, enabled = next.isNotBlank() && next != parameter.name,
                                                unsaved = strings.takeIf { next != parameter.name },
                                                onConfirm = {
                                                    rename = false
                                                    perform(skill.name) {
                                                        selected = gateway.rename(skill.name, script, parameter, next.trim())
                                                        model.notice(strings.phoneSkillScriptRenamed)
                                                    }
                                                }) {
                                                OutlinedTextField(next, { next = it }, singleLine = true,
                                                    supportingText = { Text(strings.phoneSkillScriptRenameHint) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        itemsIndexed(script.steps, key = { i, _ -> "step-$i" }, contentType = { _, _ -> "step" }) { i, step ->
                            DshSettingsSection(title = "${strings.phoneSkillScriptStepsTitle} ${i + 1}") {
                                Paragraph(strings.describeStep(step))
                            }
                        }
                        if (skill.id == null) item("remove-script") {
                            DshSettingsSection {
                                DshSettingsRow(strings.phoneSkillScriptRemove, danger = true, enabled = canEdit, onClick = {
                                    approval = Approval(strings.phoneSkillScriptRemoveTitle, strings.phoneSkillScriptRemoveBody,
                                        strings.phoneSkillScriptRemoveConfirm) {
                                        perform(skill.name) {
                                            if (gateway.read(skill.name).script != script) throw SkillProblem("changed")
                                            selected = gateway.removeScript(skill.name)
                                            scriptOpen = false
                                            model.notice(strings.phoneSkillScriptRemoved)
                                        }
                                    }
                                })
                            }
                        }
                    }
                }
                skill != null -> {
                    item("detail") { DshSettingsSection { SkillContent(strings, skill) } }
                    item("actions") {
                        DshSettingsSection {
                            if (script != null) DshSettingsRow(strings.phoneSkillScriptTitle,
                                subtitle = strings.phoneSkillScriptStepCount(script.steps.size.toLong()),
                                enabled = canEdit, onClick = { scriptOpen = true })
                            DshSettingsRow(strings.phoneSkillEditDraft, Modifier.testTag("skill-edit"),
                                enabled = canEdit, onClick = {
                                    baseline = SkillEdit(skill)
                                    editor = baseline
                                    fingerprint = null
                                })
                            val origin = skill.from ?: skill.learnedFrom
                            if (source != null && origin != null) DshSettingsRow(strings.phoneSkillOpenSource,
                                enabled = canEdit, onClick = { source(origin.sessionId) })
                            if (skill.id != null) {
                                DshSettingsRow(if (skill.kind == "update") strings.phoneSkillAcceptUpdate else strings.phoneSkillAccept,
                                    enabled = canEdit, onClick = {
                                        perform {
                                            selected = gateway.accept(skill.id, null, null)
                                            model.notice(strings.phoneSkillAccepted(skill.display))
                                        }
                                    })
                                DshSettingsRow(strings.phoneSkillDiscard, enabled = canEdit, danger = true, onClick = {
                                    approval = Approval(strings.phoneSkillDiscard, skill.display, strings.phoneSkillDiscard) {
                                        perform {
                                            gateway.discardDraft(skill.id)
                                            selected = null
                                            model.notice(strings.phoneSkillDiscarded)
                                        }
                                    }
                                })
                            } else {
                                if (use != null && skill.summary().enabled) DshSettingsRow(strings.phoneSkillUseInChat,
                                    enabled = canEdit, onClick = { use(skill.name) })
                                DshSettingsSwitchRow(strings.commonEnable, skill.summary().enabled, { on ->
                                    approval = Approval(if (on) strings.commonEnable else strings.phoneDisabled,
                                        skill.display, strings.commonConfirm) {
                                        perform {
                                            gateway.setEnabled(skill.name, on)
                                            selected = gateway.read(skill.name)
                                        }
                                    }
                                }, enabled = canEdit)
                                if (skill.history.isNotEmpty()) DshSettingsRow(strings.phoneSkillRestore,
                                    enabled = canEdit, onClick = {
                                        approval = Approval(strings.phoneSkillRestore, skill.display, strings.commonConfirm) {
                                            perform {
                                                gateway.restore(skill.name, skill.history.first())
                                                selected = gateway.read(skill.name)
                                                model.notice(strings.phoneSkillRestored)
                                            }
                                        }
                                    })
                                DshSettingsRow(strings.phoneSkillDelete, enabled = canEdit, danger = true,
                                    onClick = { delete(skill.name, skill.display) })
                            }
                        }
                    }
                }
                else -> {
                    val data = catalog
                    if (data == null) {
                        if (!failed) item("loading") { DshSettingsSection { Paragraph(strings.phoneControlReadingEllipsis) } }
                    } else {
                        item("learn") {
                            DshSettingsSection(footer = strings.phoneSkillsFootnote) {
                                DshSettingsSwitchRow(strings.phoneSkillsLearn, data.learn, { value ->
                                    approval = Approval(strings.phoneSkillsLearn,
                                        if (value) strings.phoneSkillsLearnHint else strings.phoneSkillsLearnOffHint,
                                        strings.commonConfirm) { perform { gateway.setLearn(value) } }
                                }, subtitle = if (data.learn) strings.phoneSkillsLearnHint else strings.phoneSkillsLearnOffHint,
                                    enabled = canEdit)
                                DshSettingsRow(strings.phoneSkillImport, subtitle = strings.phoneSkillImportHint,
                                    enabled = canEdit, onClick = {
                                        try { picker.launch(arrayOf("*/*")) }
                                        catch (_: Exception) { model.notice(strings.phoneSkillImportReadFailed) }
                                    })
                                Choice(strings.phoneSkillsTabMine, !drafts, canEdit, "skills-mine") { drafts = false }
                                Choice(strings.phoneSkillsTabDrafts(data.drafts.size.toLong()), drafts,
                                    canEdit, "skills-drafts") { drafts = true }
                            }
                        }
                        val rows = if (drafts) data.drafts else data.skills
                        if (rows.isEmpty()) item("empty") {
                            DshSettingsSection {
                                Paragraph(if (drafts) strings.phoneSkillsDraftsEmpty else strings.phoneSkillsEmpty)
                            }
                        }
                        items(rows, key = { "skill-${it.id ?: it.name}" }, contentType = { "skill" }) { row ->
                            DshSettingsSection {
                                DshSettingsRow(row.display,
                                    subtitle = row.description, enabled = canEdit, onClick = {
                                        if (row.id != null) selected = row
                                        else perform { selected = gateway.read(row.name) }
                                    })
                                Paragraph(strings.skillState(row))
                            }
                        }
                        if (!drafts) {
                            items(data.legacy, key = { "legacy-${it.name}" }, contentType = { "legacy" }) { legacy ->
                                DshSettingsSection(title = strings.phoneSkillLegacyTitle, footer = strings.phoneSkillLegacyHint) {
                                    DshSettingsRow(legacy.name, subtitle = strings.phoneSkillDelete, enabled = canEdit,
                                        danger = true, onClick = { delete(legacy.name, legacy.name) })
                                }
                            }
                            items(data.archived, key = { "archive-$it" }, contentType = { "archive" }) { name ->
                                DshSettingsSection {
                                    DshSettingsRow(name, subtitle = strings.phoneSkillUndo, enabled = canEdit, onClick = {
                                        approval = Approval(strings.phoneSkillRestore, name, strings.phoneSkillUndo) {
                                            perform {
                                                gateway.restore(name)
                                                model.notice(strings.phoneSkillRestored)
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (discardEdit && editing != null && state.resumed) {
        DshConfirmDialog(strings.botsDiscardTitle, strings.pluginConfigUnsaved,
            strings.botsDiscard, strings.botsKeepEditing, destructive = true,
            onConfirm = {
                // Leave the local editor only. Discarding a learned draft is a separate action.
                if (!saving && editor === editing) editor = null
                discardEdit = false
            }, onDismiss = { discardEdit = false })
    }
    val pending = approval
    if (pending != null && state.resumed) DshConfirmDialog(pending.title, pending.message, pending.action,
        strings.commonCancel, { if (approval === pending) { approval = null; pending.confirm() } }, { approval = null })
    val incoming = preview
    if (incoming != null && state.resumed) PhoneDialog(strings.phoneSkillImportPreview, strings.commonClose, { preview = null },
        strings.phoneSkillImportConfirm, canEdit, onConfirm = {
            preview = null
            perform {
                try {
                    selected = gateway.importMarkdown(incoming.text)
                    model.notice(strings.phoneSkillImportDone)
                } catch (failure: SkillProblem) {
                    if (failure.code == "io") throw SkillProblem("checkList")
                    throw failure
                }
            }
        }) {
        Text(strings.phoneSkillImportPreviewHint)
        SkillContent(strings, incoming.preview)
    }
}

private fun L10n.skillFailure(code: String?) = when (code) {
    "changed" -> phoneSkillErrorChanged
    "invalid" -> phoneSkillErrorInvalid
    "sensitive" -> phoneSkillErrorSensitive
    "unreadable" -> phoneSkillImportReadFailed
    "extension" -> phoneSkillImportExtension
    "encoding" -> phoneSkillImportEncoding
    "bytes" -> phoneSkillImportFileTooLarge
    "codeUnits" -> phoneSkillImportTextTooLong
    "duplicate" -> phoneSkillImportDuplicate
    "checkList" -> phoneSkillImportCheckList
    else -> phoneSkillErrorUnavailable
}

private fun L10n.skillState(skill: SkillRecord) = when {
    skill.kind == "update" -> phoneSkillUpdateTitle(skill.display)
    skill.id != null -> phoneSkillLearnedTitle
    skill.state == "active" -> phoneSkillStateActive(skill.uses)
    skill.state == "trial" -> phoneSkillStateTrial
    skill.suspensionReason == "misses" -> phoneSkillStateSuspendedMisses
    else -> phoneSkillStateSuspended
}

private fun L10n.sectionTitles() = listOf(
    phoneSkillSectionEntry, phoneSkillSectionSteps, phoneSkillSectionPitfalls, phoneSkillSectionSuccess,
    phoneSkillSectionHandoff,
)

@Composable
private fun SkillContent(strings: L10n, record: SkillRecord): Unit = with(strings) {
    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(record.display, style = MaterialTheme.typography.titleMedium)
            Text(record.name, style = MaterialTheme.typography.bodySmall)
            if (record.apps.isNotEmpty()) Text(phoneSkillApps(record.apps.joinToString(viewListSeparator)))
            Text(record.description)
            Text(phoneSkillFieldWhen, style = MaterialTheme.typography.titleSmall)
            Text(record.whenToUse)
            val sections = record.sections
            if (sections != null) sectionTitles().zip(sections.fields().values).forEach { (label, content) ->
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(content)
            }
            if (record.diff.isNotEmpty()) {
                Text(phoneSkillUpdateTitle(record.display), style = MaterialTheme.typography.titleSmall)
                Text(record.diff.filterNot { it.op == " " }.joinToString("\n") { "${it.op} ${it.text}" })
            }
            if (record.recent.isNotEmpty()) {
                Text(phoneSkillRecent, style = MaterialTheme.typography.titleSmall)
                Text(record.recent.joinToString(phoneSkillRecentSeparator) {
                    when (it) {
                        "ok" -> phoneSkillRecentOk
                        "miss" -> phoneSkillRecentMiss
                        else -> phoneSkillRecentVoid
                    }
                })
            }
        }
    }
}

@Composable
private fun SkillEditor(strings: L10n, edit: SkillEdit, metadata: Boolean, update: (SkillEdit) -> Unit) {
    DshSettingsSection(title = strings.phoneSkillEditHint) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (metadata) {
                OutlinedTextField(edit.display, { update(edit.copy(display = it)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("skill-display"), label = { Text(strings.phoneSkillFieldName) })
                OutlinedTextField(edit.description, { update(edit.copy(description = it)) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.phoneSkillFieldDescription) })
                OutlinedTextField(edit.whenToUse, { update(edit.copy(whenToUse = it)) }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(strings.phoneSkillFieldWhen) })
            }
            val fields = edit.sections
            strings.sectionTitles().zip(fields.fields().entries).forEach { (title, field) ->
                OutlinedTextField(field.value, { value ->
                    val changed = when (field.key) {
                        "entry" -> fields.copy(entry = value)
                        "steps" -> fields.copy(steps = value)
                        "pitfalls" -> fields.copy(pitfalls = value)
                        "success" -> fields.copy(success = value)
                        else -> fields.copy(handoff = value)
                    }
                    update(edit.copy(sections = changed))
                }, minLines = 2, maxLines = 8, modifier = Modifier.fillMaxWidth().testTag("skill-${field.key}"),
                    label = { Text(title) })
            }
        }
    }
}
