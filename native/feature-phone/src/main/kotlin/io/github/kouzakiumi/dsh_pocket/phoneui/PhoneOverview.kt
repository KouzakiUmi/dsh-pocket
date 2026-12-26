package io.github.kouzakiumi.dsh_pocket.phoneui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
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
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

internal fun LazyListScope.master(scope: PhoneScope, snapshot: PhoneSnapshot): Unit = with(scope) {
    val status = snapshot.status
    val runtime = snapshot.engine
    val toggle = PhoneChange.Master(!status.enabled)
    item("phone-master", "master") {
        with(strings) {
            DshSettingsSection(footer = phoneControlSubtitle) {
                DshSettingsSwitchRow(
                    phoneControlTitle, status.enabled, { change(toggle) }, Modifier.testTag("phone-master"),
                    enabled = state.canSubmit(toggle),
                    subtitle = when {
                        !status.enabled -> phoneControlNotEnabled
                        runtime.safeMode -> phoneControlSafeModeNotLoaded
                        !local -> phoneControlLocalOnly
                        runtime.phase == "notInstalled" -> localEnvPhoneNeedsRuntime
                        state.needsRestart -> hubSettingsRestartRequired
                        runtime.phase != "running" -> phoneControlAfterEngineStarts
                        !status.bridgeListening -> phoneControlNotReady
                        !status.a11y.ready -> phoneControlNeedsAccessibility
                        else -> phoneControlReady
                    },
                )
                if (runtime.safeMode) DshSettingsRow(phoneControlSafeModeUnavailable, subtitle = phoneControlSafeModeHint, danger = true)
                if (!local) DshSettingsRow(phoneControlRemoteHost, subtitle = phoneControlRemoteHint(commonRemoteHost))
                if (engine != null && (runtime.phase != "running" || runtime.safeMode ||
                        state.needsRestart || status.enabled && !status.bridgeListening)) {
                    DshSettingsRow(phoneEngineTitle, Modifier.testTag("phone-engine"),
                        subtitle = if (state.needsRestart) pluginsRestartExplanation(phoneControlTitle) else null,
                        onClick = engine)
                }
                if (snapshot.policies.lifted.isNotEmpty()) DshSettingsRow(phoneUnlockedBadge,
                    subtitle = phoneUnlockCount(snapshot.policies.lifted.size.toLong()), danger = true,
                    onClick = { go(PhonePage.Restrictions) })
            }
        }
    }
}

internal fun LazyListScope.home(scope: PhoneScope, snapshot: PhoneSnapshot) {
    val status = snapshot.status
    val policies = snapshot.policies
    master(scope, snapshot)
    taskRows(scope, status)
    with(scope) {
        item("setup", "permissions") {
            with(strings) {
                if (status.enabled) {
                    DshSettingsSection(title = phoneControlSetup) {
                        DshSettingsRow(phoneControlAccessibilityService, Modifier.testTag("phone-a11y"),
                            subtitle = when {
                                status.a11y.ready -> phoneControlAccessibilityReady
                                status.a11y.enabled -> phoneControlAccessibilityReconnect
                                else -> phoneControlAccessibilityHint
                            }, onClick = { openSettings(Destination.Accessibility) })
                        if (!status.a11y.enabled && status.device.showGuide) {
                            DshSettingsRow(phoneControlAccessibilityBlocked, subtitle = phoneControlRestrictedHint,
                                onClick = { go(PhonePage.AccessibilityGuide) })
                        }
                        DshSettingsDivider()
                        DshSettingsRow(phoneControlNotifications, Modifier.testTag("phone-notifications"),
                            subtitle = when {
                                !status.notifications -> phoneControlNotificationsHint
                                !status.confirmationNotifications -> phoneBackgroundNotificationBlocked
                                else -> phoneControlAllowed
                            }, onClick = { openSettings(Destination.Notifications) })
                        DshSettingsDivider()
                        DshSettingsRow(phoneControlReadScreen, Modifier.testTag("phone-screen-read"),
                            subtitle = if (status.a11y.ready) phoneControlReadScreenHint else phoneControlEnableAccessibilityFirst,
                            enabled = idle && status.a11y.ready && status.notifications && status.confirmationNotifications,
                            onClick = { change(PhoneChange.ScreenRead) })
                    }
                } else {
                    DshSettingsSection(title = phoneControlCapabilities) {
                        DshSettingsRow(phoneControlIntents, subtitle = phoneControlNoExtraPermissions)
                        DshSettingsRow(phoneControlReadToTable, subtitle = phoneControlNeedsAccessibilityHint)
                        DshSettingsRow(phoneControlTapType, subtitle = phoneControlSensitiveHint)
                    }
                }
            }
        }
        item("rules", "navigation") {
            with(strings) {
                DshSettingsSection(title = phoneControlRules, footer = phoneSensitiveActionsNote.takeIf { policies.lifted.isEmpty() }) {
                    Link(PhonePage.Rules, phoneControlPolicySummary(
                        policies.denyPackages.size.toLong(), policies.confirmEveryWritePackages.size.toLong()))
                    Link(PhonePage.Confirmation, label(policies.confirmation))
                    Link(PhonePage.Restrictions,
                        if (policies.lifted.isEmpty()) phoneUnlockNone else phoneUnlockCount(policies.lifted.size.toLong()),
                        danger = policies.lifted.isNotEmpty())
                    Link(PhonePage.AlwaysAllow, if (policies.alwaysAllowEnabled) {
                        phoneAlwaysAllowCount(policies.alwaysAllowPackages.size.toLong())
                    } else phoneAlwaysAllowOff)
                }
            }
        }
        item("tools", "navigation") {
            DshSettingsSection {
                if (status.enabled) {
                    Link(PhonePage.Dnd, strings.backgroundSummary(status.background))
                    SkillsLink()
                }
                Link(PhonePage.System, strings.systemActionsSubtitle)
                Link(PhonePage.Advanced)
            }
        }
    }
}

@Composable
private fun PhoneScope.SkillsLink() {
    var counts by remember { mutableStateOf(null as Pair<Int, Int>?) }
    LaunchedEffect(model, state.skillsRevision, state.resumed) {
        if (!state.resumed) return@LaunchedEffect
        try {
            val list = model.host.skills.catalog()
            counts = list.skills.size to list.drafts.size
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            counts = null
        }
    }
    Link(PhonePage.Skills, counts?.let { (skills, drafts) ->
        when {
            drafts > 0 -> strings.phoneSkillsSummaryDrafts(skills.toLong(), drafts.toLong())
            skills > 0 -> strings.phoneSkillsSummary(skills.toLong())
            else -> strings.phoneSkillsSummaryNone
        }
    })
}

internal fun L10n.taskTitle(task: PhoneTask) = when {
    task.waiting -> phoneTaskWaiting(task.id)
    task.app != null -> phoneControlWorkingApp(task.app)
    else -> phoneControlWorking
}

private fun L10n.taskHint(task: PhoneTask): String {
    val seconds = (task.waitingForMs ?: 0).coerceAtLeast(0L) / 1000
    return when {
        task.waitingForApp != null -> task.waitingForApp.packageName?.let { phoneTaskWaitingApp(it, seconds) }
            ?: phoneTaskWaitingUnknown(seconds)
        task.waiting -> phoneTaskWaitingScreen(
            if (task.waitingForScreen == "background") phoneTaskBackgroundResource else phoneTaskMainResource,
            seconds,
        )
        task.paused -> commonPaused
        task.waived -> phoneControlTaskNoConfirmHint
        else -> phoneControlFloatingBarHint
    }
}

private fun LazyListScope.taskRows(scope: PhoneScope, status: PhoneStatus): Unit = with(scope) {
    val interrupted = status.taskInterruption
    if (interrupted.visible) item("interrupted", "interruption") {
        with(strings) {
            DshSettingsSection(title = if (interrupted.state == "ready") phoneInterruptionNoticeTitle else phoneInterruptionTitle) {
                val text = when (interrupted.state) {
                    "ready" -> phoneInterruptionHint(interrupted.count.toLong())
                    "loading" -> phoneInterruptionLoading
                    "corrupt" -> phoneInterruptionCorrupt
                    else -> phoneInterruptionStorageError
                }
                interrupted.last?.let { last ->
                    DshSettingsRow(last.tool.ifBlank { phoneInterruptionUnknownAction },
                        subtitle = listOfNotNull(last.at.takeIf { it > 0 }?.let(::logTime), last.detail).joinToString(" · "))
                }
                Paragraph(text)
                if (interrupted.canAcknowledge) {
                    DshSettingsRow(if (interrupted.state == "corrupt") phoneInterruptionRebuild else phoneInterruptionAcknowledge,
                        Modifier.testTag("phone-interruption-ack"), enabled = idle,
                        onClick = { change(PhoneChange.Acknowledge(checkNotNull(interrupted.batchToken))) })
                } else if (interrupted.state == "error") {
                    DshSettingsRow(phoneInterruptionRetry, enabled = idle, onClick = { change(PhoneChange.RetryStorage) })
                }
            }
        }
    }
    items(status.visibleTasks, key = { "active-${it.id}" }, contentType = { "task" }) { task ->
        val stop = PhoneChange.Task(task.id, TaskCommand.Stop)
        DshSettingsSection(title = "#${task.id}") {
            DshSettingsRow(strings.taskTitle(task), subtitle = strings.taskHint(task), trailing = {
                TextButton(onClick = { change(stop) }, enabled = state.canSubmit(stop),
                    modifier = Modifier.testTag("phone-stop-${task.id}")) { Text(strings.commonStop) }
            })
            if (task.active && !task.waiting) {
                val pause = PhoneChange.Task(task.id, if (task.paused) TaskCommand.Continue else TaskCommand.Pause)
                DshSettingsRow(if (task.paused) strings.commonContinue else strings.chatTimelinePause,
                    enabled = state.canSubmit(pause), onClick = { change(pause) }, showChevron = false)
            }
        }
    }
    items(status.recovery, key = { "recover-${it.id}" }, contentType = { "recovery" }) { task ->
        val next = PhoneChange.Task(task.id, if (task.cleanupFailed) TaskCommand.Cleanup else TaskCommand.Resume)
        with(strings) {
            DshSettingsSection {
                DshSettingsRow(if (task.stopped) phoneStoppedTask(task.id) else phoneFinishingTask(task.id),
                    subtitle = when {
                        task.cleanupFailed -> phoneTaskCleanupFailedHint
                        task.canResume -> phoneResumeTaskHint
                        else -> phoneTaskDrainingHint
                    })
                DshSettingsRow(if (task.cleanupFailed) phoneCleanupRetry else phoneResumeTask,
                    Modifier.testTag("phone-resume-${task.id}"), enabled = state.canSubmit(next),
                    onClick = { change(next) }, showChevron = false)
            }
        }
    }
}

@Composable
internal fun Paragraph(content: String, danger: Boolean = false) {
    Text(content, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun LazyListScope.systemActions(scope: PhoneScope, snapshot: PhoneSnapshot) {
    // Android intents share the existing phone master and policy. Harmony's separate toggle is inapplicable.
    master(scope, snapshot)
    with(scope) {
        item("system", "system") {
            with(strings) {
                DshSettingsSection(title = systemActionsCanTitle) {
                    DshSettingsRow(systemActionsCanOpen)
                    DshSettingsRow(systemActionsCanPages, subtitle = systemActionsCanPagesHint)
                    DshSettingsRow(systemActionsCanNotify, subtitle = if (snapshot.status.notifications) {
                        phoneControlAllowed
                    } else phoneControlNotificationsHint, onClick = { openSettings(Destination.Notifications) })
                    DshSettingsRow(phoneToolClipboard)
                    DshSettingsRow(systemActionsCanHandoff)
                    Link(PhonePage.Confirmation, label(snapshot.policies.confirmation))
                    Link(PhonePage.History, phoneActionLogSubtitle)
                }
            }
        }
    }
}

internal fun LazyListScope.advanced(scope: PhoneScope, snapshot: PhoneSnapshot): Unit = with(scope) {
    val options = snapshot.options
    val policies = snapshot.policies
    if (snapshot.status.enabled) {
        item("floating", "overlay") {
            with(strings) {
                DshSettingsSection(title = phoneFloatingBar) {
                    var percent by remember(options.opacity) { mutableIntStateOf((options.opacity * 100).roundToInt()) }
                    DshSettingsValueRow(phoneIdleOpacity, "$percent%")
                    Slider(
                        value = percent.toFloat(), onValueChange = { percent = it.roundToInt() },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("phone-opacity"),
                        valueRange = 30f..100f, steps = 13, enabled = idle,
                        onValueChangeFinished = { change(PhoneChange.Opacity(percent / 100f)) },
                    )
                    DshSettingsSwitchRow(phoneAutoCollapse, options.autoFold, { change(PhoneChange.Flag(Option.AutoFold, it)) },
                        subtitle = phoneAutoCollapseHint, enabled = idle)
                    DshSettingsSwitchRow(phoneEdgeGlow, options.edgeGlow, { change(PhoneChange.Flag(Option.EdgeGlow, it)) },
                        subtitle = phoneEdgeGlowHint, enabled = idle)
                    DshSettingsSwitchRow(phoneSystemIsland, options.hasIsland && options.systemIsland,
                        { change(PhoneChange.Flag(Option.Island, it)) }, enabled = idle && options.hasIsland,
                        subtitle = when {
                            !options.hasIsland -> phoneSystemIslandUnsupported
                            options.systemIsland && !options.islandShows -> phoneSystemIslandOff
                            else -> phoneSystemIslandHint
                        })
                    DshSettingsSwitchRow(phoneReturnAfterDone, options.returnAfterDone,
                        { change(PhoneChange.Flag(Option.Return, it)) }, subtitle = phoneReturnAfterDoneHint, enabled = idle)
                }
            }
        }
        item("guides", "navigation") {
            DshSettingsSection {
                Link(PhonePage.Restore, if (snapshot.status.a11yKeeper.granted) strings.phoneEnabled else strings.a11yRestoreNeedsGrant)
                Link(PhonePage.Guide, strings.phoneBackgroundGuideSubtitle)
                DshSettingsRow(strings.phoneEngineKeepAlive, subtitle = strings.phoneControlKeepAliveHint,
                    onClick = { openSettings(Destination.AppDetails) })
            }
        }
    }
    item("advanced-check", "navigation") {
        with(strings) {
            DshSettingsSection {
                DshSettingsRow(phoneOperatorModelTitle, subtitle = options.operatorModel ?: phoneOperatorModelOffDetail)
                // Only the original verified local operator may offer a model. Always allow revocation.
                if (options.operatorConfigured) DshSettingsRow(phoneOperatorModelOff, subtitle = phoneOperatorModelOffDetail,
                    onClick = { change(PhoneChange.ClearOperator) }, enabled = idle)
                Link(PhonePage.SelfCheck)
                val dismiss = policies.autoDismissEnabled
                if (dismiss != null) DshSettingsSwitchRow(phoneAutoDismissTitle, dismiss,
                    { policy(PolicyEdit.Dismiss(it)) }, Modifier.testTag("phone-auto-dismiss"),
                    subtitle = phoneAutoDismissSummary, enabled = idle)
                else DshSettingsRow(phoneAutoDismissTitle, subtitle = phoneCheckUnknown, onClick = model::refresh)
            }
        }
    }
    item("advanced-ocr", "ocr") {
        with(strings) {
            var privacy by remember { mutableStateOf(false) }
            DshSettingsSection {
                val ocr = policies.localOcrEnabled
                if (ocr != null) DshSettingsSwitchRow(phoneLocalOcrTitle, ocr, { policy(PolicyEdit.Ocr(it)) },
                    Modifier.testTag("phone-ocr"), enabled = idle, subtitle = phoneLocalOcrSummary)
                else DshSettingsRow(phoneLocalOcrTitle, subtitle = phoneLocalOcrUnknown, onClick = model::refresh)
                DshSettingsRow(phoneLocalOcrPrivacyDetails, onClick = { privacy = true })
            }
            if (privacy) PhoneDialog(phoneLocalOcrPrivacyDetails, commonClose, { privacy = false }) {
                Text(phoneLocalOcrDisclosure)
                Text(phoneLocalOcrDetails)
            }
        }
    }
    item("shell", "navigation") { DshSettingsSection { Link(PhonePage.Shell, strings.androidShellEntryHint) } }
    item("recent", "history") {
        DshSettingsSection(title = strings.phoneControlRecentActions) {
            if (state.records.isEmpty()) DshSettingsRow(
                if (state.historyFailed) strings.phoneActionFailedLater else strings.phoneActionLogEmpty,
                subtitle = strings.phoneControlRecentActionsHint)
            state.records.take(3).forEach { LogEntry(strings, it) }
            DshSettingsRow(strings.phoneControlAllActions, Modifier.testTag("phone-history"), onClick = { go(PhonePage.History) })
        }
    }
}

internal fun LazyListScope.history(scope: PhoneScope): Unit = with(scope) {
    item("log-header", "header") {
        DshSettingsSection(title = strings.phoneActionLogSubtitle) {
            when {
                state.historyFailed -> DshSettingsRow(strings.phoneActionFailedLater, subtitle = strings.commonRetry, onClick = model::refresh)
                state.records.isEmpty() -> DshSettingsRow(strings.phoneActionLogEmpty, subtitle = strings.phoneActionLogEmptyHint)
                else -> DshSettingsRow(strings.phoneLogLineCount(state.records.size.toLong()))
            }
        }
    }
    itemsIndexed(state.records, key = { index, row -> "${row.time}-$index" }, contentType = { _, _ -> "record" }) { _, row ->
        DshSettingsSection { LogEntry(strings, row) }
    }
}

private fun logTime(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))

@Composable
private fun LogEntry(strings: L10n, row: PhoneLog): Unit = with(strings) {
    val tool = when (val name = row.tool.removePrefix("mcp__phone__")) {
        "screen" -> phoneToolScreen
        "collect" -> phoneToolCollect
        "tap" -> phoneToolTap
        "type" -> phoneToolType
        "scroll" -> phoneToolScroll
        "key" -> phoneToolKey
        "tap_xy" -> phoneToolTapCoordinates
        "handoff" -> phoneToolHandoff
        "open" -> phoneToolOpenApp
        "apps" -> phoneToolListApps
        "intent" -> phoneToolIntent
        "notify" -> phoneToolNotify
        "clipboard" -> phoneToolClipboard
        "" -> phoneToolAction
        else -> name
    }
    val value = row.decision.lowercase().replace('-', '_')
    val decision = when (value) {
        "continue" -> phoneDecisionContinued
        "ok", "allowed", "done", "auto" -> phoneDecisionDone
        "confirmed", "confirmed_app", "confirmed_task", "confirmed_visual",
        "allow_once", "allow_app_for_task", "allow_all_for_task" -> phoneDecisionAllowed
        "denied", "deny" -> commonDeclined
        "stopped", "stop" -> commonStopped
        "paused" -> phoneDecisionPauseExpired
        "timeout" -> phoneDecisionTimeout
        "unavailable" -> phoneDecisionUnavailable
        "stale" -> phoneDecisionScreenChanged
        "error", "failed" -> phoneDecisionFailed
        "blocked", "handoff" -> phoneDecisionBlocked
        else -> if (value.startsWith("refused")) phoneDecisionBlocked else row.decision
    }
    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.summary.ifBlank { tool }, style = MaterialTheme.typography.bodyLarge)
            Text(listOfNotNull(row.app, tool.takeIf { row.summary.isNotBlank() }, logTime(row.time), decision)
                .joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        }
    }
}
