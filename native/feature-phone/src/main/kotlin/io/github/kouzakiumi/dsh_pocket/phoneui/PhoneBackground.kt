package io.github.kouzakiumi.dsh_pocket.phoneui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

internal fun L10n.label(channel: PhoneChannel) = when (channel) {
    PhoneChannel.Off -> phoneDisabled
    PhoneChannel.Shizuku -> "Shizuku"
    PhoneChannel.Sui -> phonePrivilegedSui
    PhoneChannel.Adb -> phoneDndDirectAdb
    PhoneChannel.Root -> phonePrivilegedRoot
}

internal fun L10n.backgroundSummary(value: BackgroundState) = when {
    !value.androidOk -> phoneDndRequiresAndroid
    value.current == PhoneChannel.Off -> phoneDndHiddenScreen
    value.ready -> phoneDndChannelReady(label(value.current))
    else -> phoneDndChannelStatus(label(value.current), value.privileged?.reason ?: value.reason ?: phoneNotReadyYet)
}

internal fun LazyListScope.background(scope: PhoneScope, status: PhoneStatus): Unit = with(scope) {
    val bg = status.background
    val current = bg.current
    val keep = bg.privileged?.keep ?: KeepState()
    item("dnd-status", "status") {
        with(strings) {
            DshSettingsSection(title = phoneDndSubtitle) {
                when {
                    !bg.androidOk -> Paragraph(phoneDndUnsupported)
                    bg.privileged?.v != 1 -> Paragraph(bg.reason ?: phonePrivilegedUpgrade, danger = true)
                    current == PhoneChannel.Off -> DshSettingsRow(phoneDndTitle, subtitle = phoneDisabled)
                    else -> DshSettingsRow(phoneDndUsing(label(current)), subtitle = backgroundSummary(bg))
                }
                if (current != PhoneChannel.Off || state.active.any { it is PhoneChange.Mode }) {
                    val off = PhoneChange.Mode(PhoneChannel.Off)
                    DshSettingsRow(commonClose, Modifier.testTag("dnd-close"), danger = true,
                        enabled = state.canSubmit(off), onClick = { change(off) })
                }
                if (keep.enabled) keepMessage(keep)?.let { Paragraph(it, danger = keep.phase == "failed") }
            }
        }
    }

    if (bg.preview?.v == 1 && current != PhoneChannel.Off) item("preview", "preview") {
        var task by remember(state.resumed) { mutableStateOf<Long?>(null) }
        DshSettingsSection {
            DshSettingsSwitchRow(strings.phonePreviewTitle, bg.preview.enabled, { change(PhoneChange.Preview(it)) },
                Modifier.testTag("dnd-preview"), subtitle = strings.phonePreviewDescription, enabled = idle)
            status.previewTasks.forEach { active ->
                DshSettingsRow(strings.phonePreviewTask(active.id.toString()), Modifier.testTag("preview-${active.id}"),
                    enabled = state.ready, onClick = { task = active.id })
            }
        }
        val selected = task
        if (selected != null && state.ready && status.previewTasks.any { it.id == selected }) {
            PreviewDialog(selected) { task = null }
        }
    }
    val choices = bg.channels.filter { it != PhoneChannel.Off }.sortedByDescending { it == current }
    items(choices, key = { "channel-${it.wire}" }, contentType = { "channel" }) { channel ->
        var expanded by remember(channel, current) { mutableStateOf(current == channel) }
        with(strings) {
            DshSettingsSection(title = if (choices.first() == channel) phoneDndChannels else null) {
                DshSettingsRow(label(channel), Modifier.testTag("dnd-${channel.wire}"), subtitle = channelHint(bg, channel),
                    value = phonePrivilegedSuggested.takeIf { bg.privileged?.let { it.mode != channel.wire &&
                        it.recommendedMode == channel.wire } == true },
                    onClick = { expanded = !expanded }, showChevron = !expanded)
                if (expanded) ChannelPanel(channel, status)
            }
        }
    }
    if (current != PhoneChannel.Off && bg.privileged?.v == 1) item("keep", "keep") {
        with(strings) {
            DshSettingsSection(title = phoneControlAdvanced) {
                DshSettingsSwitchRow(phoneKeepTitle(current.wire), keep.enabled && keep.mode == current.wire,
                    { change(PhoneChange.Keep(current, it)) }, Modifier.testTag("dnd-keep"), enabled = idle,
                    subtitle = when (current) {
                        PhoneChannel.Root -> phoneKeepRootDescription
                        PhoneChannel.Adb -> phoneKeepAdbDescription
                        else -> phoneKeepSharedDescription
                    })
            }
        }
    }
    bg.parallelism?.takeIf { it.valid }?.let { capacity ->
        item("capacity", "radio") {
            with(strings) {
                DshSettingsSection(title = phoneBackgroundParallelTitle) {
                    DshSettingsRow(phoneBackgroundParallelStatus(capacity.configuredLimit.toLong(),
                        capacity.effectiveLimit.toLong(), capacity.heldSlots.toLong()), subtitle = when (capacity.reason) {
                        "off" -> phoneBackgroundParallelOff
                        "unsupported" -> phoneBackgroundParallelUnsupported
                        "connectionRequired" -> phoneBackgroundParallelConnection
                        "busy" -> phoneBackgroundParallelBusy
                        "transportSerial" -> phoneBackgroundParallelSerial
                        else -> phoneBackgroundParallelDescription
                    })
                    for (limit in 1..3) Choice(phoneBackgroundParallelChoice(limit.toLong()),
                        limit == capacity.configuredLimit, idle, "dnd-limit-$limit") { change(PhoneChange.Capacity(limit)) }
                }
            }
        }
    }
    bg.viewport?.takeIf { it.valid && bg.androidOk }?.let { viewport ->
        item("viewport", "radio") {
            with(strings) {
                DshSettingsSection(title = phoneViewportTitle, footer = phoneViewportDescription) {
                    Choice(phoneViewportPortrait, viewport.preset == "portrait", idle, "dnd-portrait") {
                        change(PhoneChange.Layout("portrait"))
                    }
                    Choice(phoneViewportLandscape, viewport.preset == "landscape", idle, "dnd-landscape") {
                        change(PhoneChange.Layout("landscape"))
                    }
                }
            }
        }
    }
    item("requirements", "info") {
        with(strings) {
            DshSettingsSection(title = phoneDndRequirements) {
                Paragraph(phoneDndKeepUnlocked)
                if (!keep.enabled) Paragraph(phoneDndReactivate)
                if (current != PhoneChannel.Sui && current != PhoneChannel.Root) Paragraph(phoneDndKeepDebugging)
            }
        }
    }
}

private fun L10n.keepMessage(keep: KeepState) = when (keep.phase) {
    "restoring" -> phoneKeepRestoring
    "failed" -> phoneKeepFailed
    "waiting" -> when (keep.reasonCode) {
        "serviceUnavailable", "providerChanged" -> phoneKeepWaitingService
        "permissionRequired" -> phoneKeepWaitingPermission
        "networkUnavailable" -> phoneKeepWaitingNetwork
        "notPaired" -> phoneKeepNotPaired
        else -> phoneKeepWaiting
    }
    else -> null
}

private fun L10n.channelHint(bg: BackgroundState, channel: PhoneChannel): String {
    val provider = bg.shizuku
    return when {
        channel == bg.current && bg.ready -> phoneDndStateInUse
        channel == PhoneChannel.Root -> when {
            bg.root.starting -> phoneDndStateWaiting
            bg.root.connected -> phoneDndConnected
            bg.root.checked -> phoneDndStateDisconnected
            else -> phonePrivilegedRootUnchecked
        }
        channel == PhoneChannel.Adb -> when {
            bg.adb.connected -> phoneDndConnected
            bg.adb.paired -> phoneDndPaired
            else -> phoneDndStateNotPaired
        }
        channel == PhoneChannel.Sui && provider.provider != "sui" -> phoneDndStateNotFound
        channel == PhoneChannel.Shizuku && provider.provider == "sui" -> phoneDndStateViaSui
        !provider.installed && provider.provider != "sui" -> phoneDndStateNotInstalled
        !provider.running -> phoneDndStateNotRunning
        !provider.granted -> phoneDndStateNeedsGrant
        else -> phoneDndStateUsable
    }
}

@Composable
private fun PhoneScope.ChannelPanel(channel: PhoneChannel, status: PhoneStatus): Unit = with(strings) {
    val bg = status.background
    val provider = bg.shizuku
    val supported = idle && bg.androidOk
    val ready = when (channel) {
        PhoneChannel.Off -> false
        PhoneChannel.Shizuku, PhoneChannel.Sui -> {
            val sui = channel == PhoneChannel.Sui
            Paragraph(if (sui) phoneDndSuiFor else phoneDndShizukuFor)
            when {
                sui && provider.provider != "sui" -> Paragraph(phoneDndSuiMissing)
                !sui && provider.provider == "sui" -> Paragraph(phoneDndShizukuViaSui)
                !sui && provider.provider != "shizuku" && !(provider.appInstalled ?: provider.installed) -> {
                    Paragraph(phoneDndInstallShizuku)
                    DshSettingsRow(phoneDndOpenShizukuSite, onClick = { openSettings(Destination.ProviderSite) })
                }
                !provider.running -> Paragraph(if (sui) phoneDndSuiStopped else phoneDndStartShizuku)
                !provider.granted -> DshSettingsRow(phoneDndGrantShizuku, enabled = supported,
                    subtitle = if (sui) phonePrivilegedSuiDescription else phoneDndGrantShizukuHint,
                    onClick = { change(PhoneChange.Authorize(SetupTarget.Dnd, channel)) })
                else -> Paragraph(if (sui) phoneDndSuiAllSet else phoneDndShizukuAllSet)
            }
            if (!sui && status.device.sdkInt >= 37) Paragraph(phoneDndShizukuCompatibility)
            (provider.provider == "sui") == sui && provider.running && provider.granted
        }
        PhoneChannel.Root -> {
            Paragraph(phoneDndRootFor)
            Paragraph(when {
                bg.root.starting -> phoneDndRootWaiting
                !bg.root.connected -> phonePrivilegedRootDescription
                bg.privileged?.keep?.enabled == true -> phoneDndRootConnectedKept
                else -> phoneDndRootConnected
            })
            !bg.root.starting
        }
        PhoneChannel.Adb -> {
            Paragraph(phoneDndAdbFor)
            AdbSetup(SetupTarget.Dnd, bg.adb.paired, !bg.adb.connected)
            if (!bg.adb.paired) {
                var help by remember { mutableStateOf(false) }
                DshSettingsRow(phoneDndPairingHelp, onClick = { help = !help })
                if (help) {
                    listOf(phoneDndDeveloperOptionsStep, phoneDndWirelessDebuggingStep, phoneDndStartPairingStep,
                        phoneDndGetPairingCodeStep, phoneDndEnterPairingCodeStep).forEachIndexed { index, step ->
                        Paragraph("${index + 1}. $step")
                    }
                }
            }
            bg.adb.connected
        }
    }
    if (ready && (channel != bg.current || !bg.ready)) {
        val title = when {
            bg.current == channel -> phoneGateRetest
            bg.current == PhoneChannel.Off -> phoneDndEnableWith(channel.wire)
            else -> phoneDndSwitchTo(channel.wire)
        }
        DshSettingsRow(title, Modifier.testTag("dnd-use-${channel.wire}"), enabled = supported,
            onClick = { change(PhoneChange.Mode(channel)) })
    }
}

@Composable
private fun PhoneScope.PreviewDialog(taskId: Long, close: () -> Unit) {
    var picture by remember(taskId) { mutableStateOf<ImageBitmap?>(null) }
    var progress by remember(taskId) { mutableStateOf("waiting") }
    LaunchedEffect(model, taskId) {
        var generation = -1L
        var sequence = -1L
        try {
            model.host.preview(taskId).collectLatest { frame ->
                if (!frame.validFor(taskId) || frame.generation < generation ||
                    frame.generation == generation && frame.sequence <= sequence) return@collectLatest
                generation = frame.generation
                sequence = frame.sequence
                progress = frame.state
                if (frame.state != "frame") {
                    picture = null
                    return@collectLatest
                }
                picture = withContext(Dispatchers.Default) {
                    val data = requireNotNull(frame.bytes)
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, options)
                    if (options.outWidth != frame.width || options.outHeight != frame.height) null
                    else BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
                }
                if (picture == null) progress = "unavailable"
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            picture = null
            progress = "unavailable"
        }
    }
    PhoneDialog(strings.phonePreviewTask(taskId.toString()), strings.commonClose, close) {
        val image = picture
        if (image != null) Image(image, strings.phonePreviewTitle, Modifier.fillMaxWidth().heightIn(max = 420.dp))
        else Text(when (progress) {
            "off" -> strings.phonePreviewOff
            "waiting", "frame" -> strings.phonePreviewWaiting
            "inUse" -> strings.phonePreviewInUse
            else -> strings.phonePreviewUnavailable
        })
        DshSettingsRow(strings.commonStop, danger = true, onClick = {
            change(PhoneChange.Task(taskId, TaskCommand.Stop))
            close()
        })
    }
}

internal fun LazyListScope.restore(scope: PhoneScope, status: PhoneStatus): Unit = with(scope) {
    val privilege = status.background.privileged
    val path = privilege?.grantPath ?: status.a11yKeeper.path
    val rootLost = path == "setup" && privilege?.rootSelected == true
    val available = idle && status.enabled && !status.background.root.starting
    item("restore", "restore") {
        with(strings) {
            DshSettingsSection {
                Paragraph(a11yRestoreNotice, danger = true)
                Paragraph(a11yRestoreForceStop)
                when {
                    status.a11yKeeper.granted -> DshSettingsRow(if (status.enabled) phoneEnabled else phoneDisabled)
                    path == "setup" -> {
                        if (!rootLost) DshSettingsRow(a11yRestoreSetup, enabled = available,
                            onClick = { go(PhonePage.Dnd) })
                        if (PhoneChannel.Root in status.background.channels) {
                            DshSettingsRow(phonePrivilegedRootPrepare, enabled = available,
                                onClick = { change(PhoneChange.PrepareRoot) })
                        }
                    }
                    else -> {
                        val title = when (path) {
                            "shizuku" -> a11yRestoreGrantShizuku
                            "shizukuPermission" -> a11yRestoreGrantShizukuPermission
                            "sui" -> phonePrivilegedGrantSui
                            "suiPermission" -> phonePrivilegedGrantSuiPermission
                            "root" -> phonePrivilegedGrantRoot
                            "adb" -> a11yRestoreGrantAdb
                            else -> null
                        }
                        if (title != null) DshSettingsRow(title, Modifier.testTag("phone-restore-grant"),
                            enabled = available, onClick = { change(PhoneChange.Restore(path)) })
                        else Paragraph(phonePrivilegedUpgrade)
                    }
                }
            }
        }
    }
    val command = status.a11yKeeper.command
    if (!status.a11yKeeper.granted && command.isNotBlank()) item("restore-command", "copy") {
        DshSettingsSection(title = strings.a11yRestoreComputer) {
            SelectionContainer { Paragraph(command) }
            DshSettingsRow(strings.a11yRestoreCopy, onClick = {
                val clipboard = activity?.getSystemService(android.content.ClipboardManager::class.java)
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(strings.a11yRestoreTitle, command))
                    model.notice(strings.a11yRestoreCopied)
                }
            })
        }
    }
}

internal fun L10n.backgroundHelp(status: PhoneStatus) = buildList {
    add(phoneBackgroundGuideBody)
    val manufacturer = status.device.manufacturer.lowercase()
    if (listOf("vivo", "iqoo", "xiaomi", "redmi").any { it in manufacturer }) add(phoneBackgroundOemHint)
    add(phoneBackgroundReturnHint)
}.joinToString("\n\n")

internal fun LazyListScope.backgroundGuide(scope: PhoneScope, status: PhoneStatus): Unit = with(scope) {
    item("guide", "info") {
        DshSettingsSection(title = strings.phoneBackgroundGuideSubtitle) {
            Paragraph(strings.backgroundHelp(status))
            DshSettingsRow(strings.phoneBackgroundOpenSettings, onClick = { openSettings(Destination.AppDetails) })
            DshSettingsRow(strings.phoneControlNotifications, onClick = { openSettings(Destination.Notifications) })
        }
    }
}

internal fun LazyListScope.accessibilityGuide(scope: PhoneScope, status: PhoneStatus): Unit = with(scope) {
    item("access", "permissions") {
        with(strings) {
            DshSettingsSection(title = phoneControlAccessibilityService) {
                if (!status.a11y.enabled && status.device.showGuide) {
                    Paragraph(phoneControlRestrictedHint)
                    DshSettingsRow(accessRestrictedTap, enabled = status.device.restricted != "acknowledged",
                        onClick = { openSettings(Destination.Accessibility) })
                    Paragraph(accessRestrictedMenu)
                    Paragraph(accessRestrictedAdvanced)
                    DshSettingsRow(phoneBackgroundOpenSettings, onClick = { openSettings(Destination.AppDetails) })
                }
                DshSettingsRow(if (status.a11y.ready) phoneControlAccessibilityReady else accessRestrictedBack,
                    onClick = { openSettings(Destination.Accessibility) })
            }
        }
    }
}
