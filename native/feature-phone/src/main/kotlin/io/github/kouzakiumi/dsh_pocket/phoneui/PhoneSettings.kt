package io.github.kouzakiumi.dsh_pocket.phoneui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Phone control is a local device setting. Chat handoffs are offered only by the current local host. */
@Composable
fun PhoneSettings(
    strings: L10n,
    host: PhoneSettingsHost,
    initialPage: String? = null,
    isLocalHost: Boolean = true,
    onOpenEngine: (() -> Unit)? = null,
    onUsePhoneSkill: ((String) -> Unit)? = null,
    onOpenPhoneSession: ((String) -> Unit)? = null,
    onManageProviders: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val activity = LocalActivity.current
    val owner = remember(host, initialPage, isLocalHost) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    val model: PhoneSettingsViewModel = viewModel(viewModelStoreOwner = owner) { PhoneSettingsViewModel(host) }
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(model, activity) {
        model.resume(activity)
        onPauseOrDispose { model.pause() }
    }

    var stack by rememberSaveable(host, initialPage, isLocalHost) {
        mutableStateOf(listOf(PhonePage.from(initialPage).link))
    }
    val page = PhonePage.from(stack.last())
    DisposableEffect(model, page) {
        model.setShellVisible(page == PhonePage.Shell)
        onDispose {
            model.setShellVisible(false)
            if (page == PhonePage.SelfCheck) host.checks.stop()
        }
    }
    fun navigate(next: PhonePage) {
        if (page == next) return
        model.dismiss()
        val index = stack.indexOf(next.link)
        stack = if (index >= 0) stack.take(index + 1) else stack + next.link
    }
    fun back() {
        model.dismiss()
        if (stack.size > 1) stack = stack.dropLast(1) else onBack()
    }
    BackHandler { back() }
    val scope = PhoneScope(strings, state, model, activity, isLocalHost, onOpenEngine, onManageProviders, ::navigate, ::back)
    val current = state.snapshot
    key(model, page) {
        if (current != null && page == PhonePage.Skills && current.status.enabled) {
            PhoneSkills(scope, if (isLocalHost) onUsePhoneSkill else null, if (isLocalHost) onOpenPhoneSession else null)
        } else {
            DshSettingsScaffold(
                title = strings.title(page),
                modifier = Modifier.imePadding().testTag("phone-page-${page.link}"),
                onNavigateBack = ::back,
                backContentDescription = strings.commonBack,
                actions = {
                    if (page == PhonePage.Home) AskGuideButton(GuideTopic.PhoneControl, strings.askAiTooltip)
                    scope.StopAction()
                    TextButton(onClick = {
                        if (state.streamFailed) model.resume(activity) else model.refresh()
                    }, enabled = !state.loading, modifier = Modifier.testTag("phone-refresh")) {
                        Text(strings.phoneActionLogRefresh)
                    }
                },
                bottomBar = { scope.Notice() },
            ) {
                if (state.failed || state.streamFailed) item("failure", "failure") {
                    DshSettingsSection {
                        DshSettingsRow(strings.phoneControlNotReady, subtitle = strings.phoneControlModuleNotReady,
                            danger = true)
                        DshSettingsRow(strings.commonRetry, Modifier.testTag("phone-retry"),
                            onClick = { model.resume(activity) })
                    }
                }
                if (current == null && !state.failed) item("loading", "loading") {
                    DshSettingsSection { DshSettingsRow(strings.phoneControlReadingEllipsis) }
                }
                if (current != null) {
                    when (page) {
                        PhonePage.Home -> home(scope, current)
                        PhonePage.System -> systemActions(scope, current)
                        PhonePage.Rules -> rules(scope, current.policies)
                        PhonePage.AlwaysAllow -> alwaysAllow(scope, current.policies)
                        PhonePage.Restrictions -> restrictions(scope, current)
                        PhonePage.Confirmation -> confirmation(scope, current.policies)
                        PhonePage.Advanced -> advanced(scope, current)
                        PhonePage.History -> history(scope)
                        PhonePage.Shell -> shell(scope, current)
                        PhonePage.Dnd -> if (current.status.enabled) background(scope, current.status)
                            else master(scope, current)
                        PhonePage.Skills -> master(scope, current)
                        PhonePage.Restore -> restore(scope, current.status)
                        PhonePage.SelfCheck -> selfChecks(scope, current.status)
                        PhonePage.Guide -> backgroundGuide(scope, current.status)
                        PhonePage.AccessibilityGuide -> accessibilityGuide(scope, current.status)
                    }
                }
            }
        }
        if (state.resumed) scope.Dialogs()
    }
}

internal class PhoneScope(
    val strings: L10n,
    val state: PhoneUiState,
    val model: PhoneSettingsViewModel,
    val activity: Activity?,
    val local: Boolean,
    val engine: (() -> Unit)?,
    val providers: (() -> Unit)?,
    val go: (PhonePage) -> Unit,
    val back: () -> Unit,
) {
    val idle get() = state.idle
    fun change(value: PhoneChange) = model.request(value, strings)
    fun policy(edit: PolicyEdit) {
        val before = state.snapshot?.policies ?: return
        change(PhoneChange.Policy(before, edit))
    }

    fun openSettings(destination: Destination, failure: String? = null) {
        if (activity == null || !model.host.open(activity, destination)) {
            model.notice(failure ?: when (destination) {
                Destination.Accessibility -> strings.phoneOpenAccessibilityFailed
                Destination.ProviderSite -> strings.phoneDndBrowserFailed("https://shizuku.rikka.app/download/")
                else -> strings.phoneOpenAppInfoFailed
            })
        } else if (destination == Destination.Accessibility) {
            model.openedAccessibility()
        }
    }
}

@Composable
internal fun PhoneScope.Link(page: PhonePage, subtitle: String? = null, danger: Boolean = false) {
    DshSettingsRow(strings.title(page), Modifier.testTag("phone-link-${page.link}"),
        subtitle = subtitle, danger = danger, onClick = { go(page) })
}

@Composable
internal fun PhoneScope.StopAction() {
    val tasks = state.live?.visibleTasks.orEmpty()
    val selected = tasks.firstOrNull() ?: return
    var choose by remember { mutableStateOf(false) }
    TextButton(
        modifier = Modifier.testTag("phone-stop"),
        onClick = {
            if (tasks.size == 1) change(PhoneChange.Task(selected.id, TaskCommand.Stop)) else choose = true
        },
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) { Text(strings.commonStop) }
    if (choose && state.resumed) {
        PhoneDialog(strings.commonStop, strings.commonCancel, { choose = false }) {
            tasks.forEach { task ->
                DshSettingsRow(strings.taskTitle(task), subtitle = "#${task.id}",
                    danger = true, onClick = {
                        choose = false
                        change(PhoneChange.Task(task.id, TaskCommand.Stop))
                    })
            }
        }
    }
}

@Composable
internal fun PhoneScope.Notice() {
    val notice = state.notice
    if (notice != null) Surface(color = MaterialTheme.colorScheme.inverseSurface) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }.testTag("phone-notice"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 4)
            TextButton(onClick = { model.notice(null) }) {
                Text(strings.commonClose, color = MaterialTheme.colorScheme.inversePrimary)
            }
        }
    }
}

@Composable
internal fun PhoneDialog(
    title: String,
    cancel: String,
    onDismiss: () -> Unit,
    confirm: String? = null,
    enabled: Boolean = true,
    onConfirm: () -> Unit = {},
    danger: Boolean = false,
    unsaved: L10n? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var discarding by remember(unsaved) { mutableStateOf(false) }
    val dismiss = { if (unsaved != null) discarding = true else onDismiss() }
    val secure = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
    if (discarding && unsaved != null) {
        // Keep the secure window policy even while the pairing fields are hidden.
        AlertDialog(
            properties = secure, onDismissRequest = { discarding = false },
            title = { Text(unsaved.botsDiscardTitle) }, text = { Text(unsaved.pluginConfigUnsaved) },
            confirmButton = {
                Button(onClick = onDismiss, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                    Text(unsaved.botsDiscard)
                }
            },
            dismissButton = { TextButton({ discarding = false }) { Text(unsaved.botsKeepEditing) } },
        )
        return
    }
    AlertDialog(
        properties = secure,
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        },
        confirmButton = {
            if (confirm != null) Button(
                onClick = onConfirm,
                enabled = enabled,
                modifier = Modifier.testTag("phone-dialog-confirm"),
                colors = if (danger) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.buttonColors(),
            ) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = dismiss, modifier = Modifier.testTag("phone-dialog-cancel")) { Text(cancel) } },
    )
}

@Composable
private fun PhoneScope.Dialogs() {
    val pending = state.pending
    val result = state.screen
    val snapshot = state.snapshot ?: return
    val dismiss = model::dismiss
    when {
        pending is PhoneChange.Master -> with(strings) {
            PhoneDialog(phoneDisclosureTitle, phoneDisclosureNotNow, dismiss, phoneDisclosureAgreeEnable,
                onConfirm = { model.confirm(pending, strings) }) {
                Text(phoneDisclosureIntro)
                for ((title, body) in listOf(
                    phoneDisclosureWhatTitle to phoneDisclosureWhatBody,
                    phoneDisclosureWhenTitle to phoneDisclosureWhenBody,
                    phoneDisclosureWhoTitle to phoneDisclosureWhoBody,
                    phoneDisclosureNeverTitle to phoneDisclosureNeverBody,
                    phoneDisclosureStopTitle to phoneDisclosureStopBody,
                )) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(body)
                }
                if (snapshot.engine.running) Text(pluginsRestartExplanation(phoneControlTitle))
                AskGuideLink(GuideTopic.PhoneControl, riskAskAi, dismiss)
            }
        }
        pending != null -> key(pending) { RiskDialog(pending) }
        result != null -> with(strings) {
            PhoneDialog(if (result.ok) phoneScreenCurrent else phoneScreenReadFailed, commonClose, dismiss) {
                Text(if (result.ok) phoneScreenReadNote else phoneScreenReadFailedHint)
                SelectionContainer {
                    Text(if (result.ok) result.screenText?.ifEmpty { phoneScreenEmpty } ?: phoneScreenEmpty
                        else result.reason ?: phoneScreenUnknownReason)
                }
            }
        }
        state.offerGuide && snapshot.status.enabled -> with(strings) {
            fun seen() {
                dismiss()
                change(PhoneChange.Flag(Option.GuideSeen, true))
            }
            PhoneDialog(phoneBackgroundGuideTitle, phoneBackgroundGotIt, ::seen, phoneBackgroundOpenSettings,
                onConfirm = { seen(); openSettings(Destination.AppDetails) }) {
                Text(backgroundHelp(snapshot.status))
            }
        }
    }
}

fun L10n.title(page: PhonePage) = when (page) {
    PhonePage.Home -> phoneControlTitle
    PhonePage.Rules -> phoneAppRulesTitle
    PhonePage.Confirmation -> phoneConfirmTitle
    PhonePage.AlwaysAllow -> phoneAlwaysAllowTitle
    PhonePage.Restrictions -> phoneUnlockTitle
    PhonePage.Dnd -> phoneDndTitle
    PhonePage.Shell -> androidShellTitle
    PhonePage.Skills -> phoneSkillsTitle
    PhonePage.Advanced -> phoneControlAdvanced
    PhonePage.History -> phoneActionLogTitle
    PhonePage.Restore -> a11yRestoreTitle
    PhonePage.System -> systemActionsTitle
    PhonePage.SelfCheck -> phoneSelfCheckTitle
    PhonePage.Guide -> phoneBackgroundGuideTitle
    PhonePage.AccessibilityGuide -> phoneRestrictedTitle
}
