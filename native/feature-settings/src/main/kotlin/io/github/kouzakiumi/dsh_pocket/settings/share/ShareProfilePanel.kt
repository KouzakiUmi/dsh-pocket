package io.github.kouzakiumi.dsh_pocket.settings.share

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.settings.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private class Review(val title: String, val body: String, val action: suspend () -> Unit)

@Composable
internal fun ProfilePanel(
    s: L10n, carrier: DshCarrier, local: PersonalizationHost?, current: () -> Boolean,
    proposed: ProfileBundle?, back: () -> Unit,
) = key(PresetOwnerKey(carrier), local, proposed) { s.ProfileReview(carrier, local, current, proposed, back) }

@Composable
private fun L10n.ProfileReview(
    carrier: DshCarrier, local: PersonalizationHost?, current: () -> Boolean,
    proposed: ProfileBundle?, back: () -> Unit,
) {
    val s = this
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val live = { scope.isActive && current() }
    val importing = proposed != null
    val title = if (importing) pluginsImportProfile else pluginsShareProfile
    val host = if (local == null) commonRemoteHost else pluginsThisDevice
    var generation by remember { mutableIntStateOf(0) }
    val model = remember(generation) { ProfileSession(carrier, local, s, live) }
    var loaded by remember(model) { mutableStateOf<ProfileBundle?>(null) }
    var failed by remember(model) { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<SkillUndo?>(null) }
    var editPreferences by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var checked by remember(model) { mutableStateOf(emptySet<String>()) }
    var decision by remember(model) { mutableStateOf<Review?>(null) }
    var install by remember { mutableStateOf<PluginChange?>(null) }
    var qr by remember { mutableStateOf<String?>(null) }
    val backIfIdle = { if (!busy) back() }
    BackHandler(onBack = backIfIdle)
    LaunchedEffect(model) {
        try {
            val bundle = model.read(proposed)
            if (live()) {
                checked = buildSet {
                    if (importing) {
                        model.changes.values.filterNot { it.sensitive }.forEach { add("settings:${it.ns}") }
                    } else {
                        bundle.settings.keys.forEach { add("settings:$it") }
                        bundle.plugins.forEach { add("plugin:${it.str("name")}") }
                        bundle.skills.forEach { add("skill:${it.str("name")}") }
                    }
                }
                loaded = bundle
            }
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { failed = true }
    }
    if (editPreferences && local != null && proposed?.preferences != null) {
        ReplyEditor(s, local, live, proposed.preferences) { editPreferences = false }
        return
    }
    fun execute(review: Review) {
        if (!live() || busy || decision !== review) return
        decision = null
        busy = true
        scope.launch {
            try {
                if (live()) review.action()
            } catch (cancel: CancellationException) { throw cancel } catch (_: TooLarge) {
                notice = pluginsTooLargeShareFile
            } catch (_: Exception) {
                notice = if (importing) pluginsImportFailedCount(1) else pluginsShareSheetOpenFailed
                if (importing) generation++
            } finally { busy = false }
        }
    }
    install?.let { change ->
        PluginChangeDialog(change, s, local != null, if (model.plugins.canInstall()) null else pluginsHostInstallBlocked,
            model.plugins, reload = { generation++ }, beforeChange = {
                if (local != null) withContext(Dispatchers.IO) { local.checkpoint(live) }
            }, onDismiss = { install = null })
    }
    decision?.let { review ->
        PluginPrompt(review.title, review.body, review.title, commonCancel, { execute(review) }, { decision = null })
    }
    notice?.let { message ->
        AlertDialog(onDismissRequest = { notice = null }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { notice = null }) { Text(commonClose) } })
    }
    qr?.let { value ->
        AlertDialog(onDismissRequest = { qr = null }, text = { ShareQr(value, pluginsShareQrCode, s) },
            confirmButton = { TextButton(onClick = { qr = null }) { Text(commonClose) } })
    }
    val bundle = loaded
    val enabled = !busy && live() && install == null && decision == null && bundle != null
    fun select(key: String) { checked = if (key in checked) checked - key else checked + key }
    fun export(label: String) {
        if (bundle == null || !enabled) return
        val selected = checked
        val caption = name.trim().ifBlank { pluginsProfileTitle }
        decision = Review(label, "$caption\n\n" + selected.joinToString("\n")) {
            val code = withContext(Dispatchers.Default) { profileCode(bundle.body(selected, caption)) }
            if (live()) {
                val link = "$ORIGIN/share/#p=$code"
                when (label) {
                    pluginsQrCode -> if (link.length <= 1800) qr = link else throw TooLarge()
                    commonCopy -> if (code.length <= 200_000) copyLink(context, code) else throw TooLarge()
                    else -> shareProfile(context, s, caption, code, label == pluginsSaveAsFile, live)
                }
            }
        }
    }
    val changes = model.changes.values.filter { "settings:${it.ns}" in checked }
    DshSettingsScaffold(title, onNavigateBack = backIfIdle, backContentDescription = commonBack) {
        item {
            DshSettingsSection(title = if (importing) pluginsImportTo else null) {
                DshSettingsRow(host, trailing = {
                    TextButton(onClick = { if (!busy) generation++ }, enabled = !busy && (failed || bundle != null)) {
                        Text(commonRetry, style = MaterialTheme.typography.labelSmall)
                    }
                })
                if (failed) DshSettingsRow(pluginsProfileReadFailed, onClick = { generation++ })
                if (busy || bundle == null && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
                if ((proposed == null || proposed.settings.isNotEmpty()) && model.snapshot == null && bundle != null)
                    DshSettingsRow(pluginsHostProfileReadFailed)
                if ((proposed == null || proposed.plugins.isNotEmpty()) && model.inventory == null && bundle != null)
                    DshSettingsRow(pluginsHostPluginsReadFailed)
                if (bundle?.empty == true) DshSettingsRow(pluginsNothingToShare)
                if (!importing && bundle?.empty == false) {
                    OutlinedTextField(name, { name = it.limit(40) }, enabled = enabled, singleLine = true,
                        label = { Text(commonName) }, placeholder = { Text(pluginsProfileTitle) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                }
            }
        }
        undo?.let { receipt ->
            item {
                DshSettingsRow(remoteUndo, subtitle = pluginsSkills, enabled = enabled, onClick = {
                    decision = Review(remoteUndo, pluginsSkills) {
                        withContext(Dispatchers.IO) { receipt.undo(live) }
                        undo = null
                        generation++
                    }
                })
            }
        }
        if (bundle != null) {
            items(bundle.plugins, key = { "plugin:${it.str("name")}" }) { entry ->
                val plugin = requireNotNull(entry.str("name"))
                val presets = bundle.presets.filter { it.str("bundle") == plugin }.mapNotNull { it.str("id") }
                val info = listOfNotNull(entry.str("spec") ?: entry.str("source"),
                    if (presets.isEmpty()) null else pluginsIncludesPresets(presets.joinToString())).joinToString("\n")
                if (!importing) {
                    ProfileOption(plugin, info, "plugin:$plugin", checked, enabled, ::select)
                } else {
                    val before = model.inventory?.singleOrNull { it.name == plugin }
                    val change = sharedPluginChange(entry, before)
                    val official = entry.str("source") == "official" && before?.official == true
                    val activate = official && before != null && !before.enabled && before.installed &&
                        before.readOnlyReason == null && model.plugins.capabilities().canToggleBundles
                    val same = if (official) before?.enabled == true else before?.installed == true &&
                        before.version != null && before.version == entry.str("version")
                    val allowed = model.inventory != null && !same && (activate || change != null && model.plugins.canInstall())
                    val status = when {
                        same -> pluginsAlreadyMatches
                        activate -> commonEnable
                        allowed -> commonInstall
                        else -> pluginsHostInstallBlocked
                    }
                    DshSettingsRow(plugin, subtitle = "$info\n$status", enabled = enabled && allowed, onClick = {
                        if (activate && before != null) {
                            decision = Review(commonEnable, "$plugin · $host\n$pluginsOfficialToggleOnly") {
                                if (local != null) withContext(Dispatchers.IO) { local.checkpoint(live) }
                                check(model.plugins.listBundles().singleOrNull { it.name == plugin } == before)
                                check(model.plugins.setBundleEnabled(plugin, true).succeeded)
                                check(model.plugins.listBundles().singleOrNull { it.name == plugin }?.enabled == true)
                                notice = pluginsImportedCount(1)
                                generation++
                            }
                        } else if (live() && allowed) install = change
                    })
                }
            }
            items(bundle.settings.keys.toList(), key = { "settings:$it" }) { ns ->
                val raw = bundle.settings.getValue(ns)
                val change = model.changes[ns]
                val label = model.snapshot?.sections?.get(ns)?.title ?: ns
                if (!importing || change != null) {
                    ProfileOption(label, change?.detail ?: raw.toString().limit(400), "settings:$ns", checked,
                        enabled, ::select)
                } else {
                    val section = model.snapshot?.sections?.get(ns)
                    val state = when {
                        section == null -> pluginsUnavailable
                        !section.canWrite || model.snapshot?.writable != true -> pluginsSettingsReadOnly
                        section.review(raw) != null -> pluginsSettingsReadOnly
                        else -> pluginsNoChanges
                    }
                    DshSettingsRow(label, subtitle = state, enabled = false)
                }
            }
            items(bundle.skills, key = { "skill:${it.str("name")}" }) { raw ->
                val skill = remember(raw) { raw.skill() }
                val count = pluginsFileCount(skill.files.size.toLong())
                val key = "skill:${skill.name}"
                if (!importing) {
                    ProfileOption(skill.name, count, key, checked, enabled, ::select)
                } else {
                    val plan = model.proposals[skill.name]
                    val state = when {
                        local == null -> pluginsImportLocalOnly
                        plan == null -> pluginsUnavailable
                        plan.same -> pluginsAlreadyMatches
                        plan.replaces -> pluginsReplaceSkill
                        else -> pluginsImport
                    }
                    DshSettingsRow(skill.name, subtitle = "$count · $state",
                        enabled = enabled && plan != null && !plan.same, onClick = {
                            if (plan != null && !plan.same) {
                                val preview = skill.files.entries.joinToString("\n\n") { (file, text) -> "$file\n$text" }
                                decision = Review(state, "$host · ${skill.name}\n\n$preview") {
                                    undo = withContext(Dispatchers.IO) { plan.commit(live) }
                                    notice = if ("script.json" in skill.files) pluginsPhoneSkillNotCarried else pluginsImportedCount(1)
                                    generation++
                                }
                            }
                        })
                }
            }
            bundle.preferences?.let { text ->
                item {
                    if (!importing) ProfileOption(pluginsPersonalPreferences, text, "agents-md", checked, enabled, ::select)
                    else DshSettingsRow(pluginsPersonalPreferences,
                        subtitle = if (local == null) pluginsImportLocalOnly else "AGENTS.md",
                        enabled = enabled && local != null, onClick = { editPreferences = true })
                }
            }
            if (importing && model.changes.isNotEmpty()) item {
                val label = pluginsImportCount(changes.size.toLong())
                Button(enabled = enabled && changes.isNotEmpty(), modifier = Modifier.fillMaxWidth().padding(16.dp),
                    onClick = {
                        decision = Review(label, "$host\n\n" + changes.joinToString("\n\n") { "${it.ns}\n${it.detail}" }) {
                            val (done, errors) = model.apply(changes)
                            notice = listOfNotNull(pluginsImportedCount(done.toLong()),
                                if (errors == 0) null else pluginsImportFailedCount(errors.toLong()),
                                if (done == 0) null else if (local != null) pluginsEngineRestartToApply
                                    else pluginsRemoteRestartToApply(host)).joinToString("\n")
                            generation++
                        }
                    }) { Text(label) }
            }
            if (!importing && !bundle.empty) item {
                DshSettingsSection(title = stateShareCode) {
                    for (label in listOf(pluginsShareLink, commonCopy, pluginsQrCode, pluginsSaveAsFile)) {
                        DshSettingsRow(label, enabled = enabled && checked.isNotEmpty(), onClick = { export(label) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileOption(
    title: String, detail: String, key: String, selected: Set<String>, enabled: Boolean, onSelect: (String) -> Unit,
) {
    DshSettingsRow(title, subtitle = detail, enabled = enabled, role = Role.Checkbox, onClick = { onSelect(key) },
        trailing = { Checkbox(key in selected, onCheckedChange = null, enabled = enabled) })
}
