package io.github.kouzakiumi.dsh_pocket.settings

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatFrame
import kotlinx.coroutines.*

/** The plus panel and the conversation overview use the same registered session.
 * Neither switch edits the composer or prompts the agent. */
@Composable
fun SessionModeRows(
    carrier: DshCarrier, frame: NativeChatFrame, strings: L10n, preset: String?, under: Boolean,
    readOnly: Boolean, local: PermissionLocalHost? = null, current: () -> Boolean,
) {
    val actions = frame.actions
    val live = actions?.sessionId == frame.session && frame.phase == NativeChatFrame.Phase.READY
    key(PresetOwnerKey(carrier, local), frame.session, actions, readOnly) {
        val host = rememberPaneHost(carrier, current)
        val logged = frame.progress.permissionPreset ?: preset
        var confirmed by remember(logged) { mutableStateOf<String?>(null) }
        val selected = confirmed ?: logged
        var open by remember { mutableStateOf(false) }
        val writable = live && !readOnly && host.live()
        val canChoose = writable && host.allows("permissionPresets/catalog")
        if (selected != null || canChoose) {
            val label = selected?.let { PermissionChoice(it, null, null).label(strings) }
            DshSettingsRow(strings.featuresPermissions, Modifier.testTag("overview-permission"),
                subtitle = label.takeIf { under }, value = label.takeUnless { under }, leading = { ChatGlyph(0xe083) },
                onClick = if (canChoose) {
                    { if (host.live()) open = true }
                } else null)
            if (open && canChoose) SessionPermissionSheet(host, frame.session, local, strings,
                onSelected = { confirmed = it }, close = { open = false })
        }
        if (!readOnly && actions != null) {
            val scope = rememberCoroutineScope()
            val context = LocalContext.current
            var requested by remember { mutableStateOf<Boolean?>(null) }
            var busy by remember { mutableStateOf(false) }
            val plan = frame.progress.planActive
            LaunchedEffect(plan, requested) { if (requested == plan) requested = null }
            DshSettingsSwitchRow(strings.hubSessionPlanMode, requested ?: plan, { next ->
                if (!busy && writable && host.live() && host.allows("commands/execute")) {
                    requested = next
                    busy = true
                    scope.launch {
                        try {
                            host.verify()
                            actions.commands.executeCommand(if (next) "/plan" else "/plan off")
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) {
                            requested = null
                            if (host.live()) Toast.makeText(context, strings.chatCommandFailed, Toast.LENGTH_SHORT).show()
                        } finally { busy = false }
                    }
                }
            }, modifier = Modifier.testTag("overview-plan"), leading = { ChatGlyph(0xe0a6) },
                enabled = !busy && writable && host.allows("commands/execute"))
        }
    }
}

@Composable
fun SessionPermissionModal(
    carrier: DshCarrier,
    sessionId: String,
    local: PermissionLocalHost?,
    strings: L10n,
    current: () -> Boolean,
    onSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) = key(PresetOwnerKey(carrier, local), sessionId) {
    val host = rememberPaneHost(carrier, current)
    SessionPermissionSheet(host, sessionId, local, strings, onSelected = onSelected, close = onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SessionPermissionSheet(
    host: PresetHost, session: String, local: PermissionLocalHost?, s: L10n,
    onSelected: (String) -> Unit, close: () -> Unit,
) {
    val api = remember(host, session, local) { PermissionSettingsApi(host, session, local) }
    val scope = rememberCoroutineScope()
    var page by remember(api) { mutableStateOf<PermissionSnapshot?>(null) }
    var confirmation by remember(api) { mutableStateOf<PermissionAction?>(null) }
    var busy by remember(api) { mutableStateOf(false) }
    var problem by remember(api) { mutableStateOf<String?>(null) }
    fun submit(snapshot: PermissionSnapshot? = null, action: PermissionAction? = null) {
        if (busy || !host.live() || action != null && snapshot !== page) return
        busy = true
        problem = null
        confirmation = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (action == null) api.read() else api.apply(checkNotNull(snapshot), action)
                }
                host.verify()
                page = result
                result.selected?.let(onSelected)
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                page = null
                problem = when (error.presetIssue()) {
                    PresetIssue.Changed -> s.engineSettingsHostChanged
                    PresetIssue.Conflict -> s.pluginsSettingsChanged
                    PresetIssue.Unconfirmed -> s.hostCardUnconfirmed
                    else -> if (action == null) s.featuresPermissionsReadFailed else s.featuresSwitchFailed
                }
            } finally { busy = false }
        }
    }
    LaunchedEffect(api) { submit() }
    val snapshot = page
    fun pick(choice: PermissionChoice, action: PermissionAction) {
        if (!busy && host.live() && snapshot === page) {
            if (choice.requiresHold) confirmation = action else submit(snapshot, action)
        }
    }
    DshBottomSheet(onDismissRequest = { if (!busy) close() }, title = s.nearbyPermissionTitle) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            problem?.let { message ->
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = DshThemeTokens.style.cardShape(),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatGlyph(0xe061, size = 18, color = MaterialTheme.colorScheme.error)
                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton({ submit() }) { Text(s.commonRetry) }
                    }
                }
            }
            if (snapshot != null) {
                DshSettingsSection {
                    for (choice in snapshot.options) {
                        val checked = choice.id == snapshot.selected
                        DshSettingsRow(choice.label(s), Modifier.testTag("permission-current-" + choice.id)
                            .semantics { selected = checked }, subtitle = choice.description(s),
                            trailing = {
                                if (checked) ChatGlyph(0xe02f, color = MaterialTheme.colorScheme.primary)
                                else if (choice.id == "danger-full-access") ChatGlyph(0xe060, color = DshThemeTokens.colors.warning)
                            }, enabled = !busy && snapshot.sessionWritable,
                            onClick = { if (!checked) pick(choice, PermissionAction.Session(choice)) })
                    }
                }
                if (!snapshot.sessionWritable) Text(s.engineSettingsReadOnly, style = MaterialTheme.typography.bodySmall)
                val default = if (snapshot.device?.legacyOverride == true) "danger-full-access" else snapshot.defaultId
                if (default != null) Text(s.nearbyNewChatDefault(PermissionChoice(default, null, null).label(s)),
                    style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                val makeDefault = snapshot.defaults.firstOrNull { it.id == snapshot.selected && it.id != default }
                if (snapshot.revision != null && makeDefault != null) TextButton(enabled = !busy,
                    onClick = { pick(makeDefault, PermissionAction.Default(makeDefault)) }) {
                    Text(s.nearbySetAsDefault)
                    ChatGlyph(0xe006, size = 14)
                }
            }
        }
    }
    val action = confirmation
    if (action != null && host.live() && snapshot != null) key(action) {
        PermissionConfirmation(s, action, !busy, {
            if (confirmation === action) submit(snapshot, action)
        }, { confirmation = null })
    }
}
