package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import kotlinx.coroutines.*

/** Keep the last confirmed value during a read or write. A failed write permits only a fresh read. */
private class FooterRequest<T>(private val scope: CoroutineScope) {
    var value by mutableStateOf<T?>(null, referentialEqualityPolicy())
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun submit(read: suspend () -> T?) {
        if (busy || !scope.isActive) return
        busy = true // Also guards a second click before the next frame.
        scope.launch {
            try {
                val confirmed = read()
                ensureActive()
                value = confirmed
                failed = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun PersonalModelFooter(
    extras: ChatModelExtras, sessionId: String?, model: ModelInfo?, strings: L10n, enabled: Boolean,
    refreshing: Boolean = false,
) {
    var previousHeight by remember { mutableIntStateOf(0) }
    // A new login, conversation or model retires even an in-flight preflight or dialog.
    key(extras, sessionId, model?.provider, model?.id) {
        val scope = rememberCoroutineScope()
        val window = remember { FooterRequest<PersonalWindow>(scope) }
        val team = remember { FooterRequest<ModelTeamMode>(scope) }
        val defaults = remember { FooterRequest<TeamDefault>(scope) }
        val active by rememberUpdatedState(enabled)
        var confirmation by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
        fun readWindow() {
            if (model != null) window.submit {
                val next = extras.readWindow(model.provider, model.id)
                check(next.tokens != null || window.value?.tokens == null)
                next
            }
        }
        fun readTeam() {
            if (sessionId != null) team.submit { extras.readTeam(sessionId) }
        }
        // A Web edit can change TRAE Max without changing the provider or model ID. Refresh
        // only a settled catalog, never retire a pending save or replay an unconfirmed write.
        if (model?.provider == "trae") {
            LaunchedEffect(model, refreshing) { if (!refreshing && !window.failed) readWindow() }
        } else LaunchedEffect(Unit) { readWindow() }
        LaunchedEffect(Unit) { readTeam() }
        val shown = window.value
        val mode = team.value
        fun readDefaults() {
            if (sessionId != null && mode != null) defaults.submit { extras.readTeamDefault(sessionId) }
        }
        LaunchedEffect(mode != null) { readDefaults() }
        val waiting = model != null && shown == null && !window.failed
        val minHeight = with(LocalDensity.current) { if (waiting) previousHeight.toDp() else 0.dp }
        Column(Modifier.fillMaxWidth().heightIn(min = minHeight).onSizeChanged {
            if (!waiting) previousHeight = it.height
        }) {
            if (model != null && shown != null && (shown.tokens != null || shown.image != null)) {
                ContextOptions(shown, extras.local, strings, window.busy, enabled && !window.failed) { choice ->
                    if (active && extras.local && !window.failed && window.value === shown &&
                        (shown.current != choice.id || shown.inherited)) {
                        window.submit { extras.chooseWindow(model.provider, model.id, shown, choice.id) }
                    }
                }
            }
            if (sessionId != null && mode != null) {
                DshSettingsSwitchRow(
                    title = strings.pickerTeamTitle,
                    subtitle = strings.pickerTeamScope,
                    checked = mode.enabled,
                    modifier = Modifier.testTag(ChatModelSheetTags.Team).semantics {
                        toggleableState = ToggleableState(mode.enabled)
                    },
                    enabled = enabled && !team.busy && !team.failed && mode.hasRequests != null,
                    onCheckedChange = { wanted ->
                        if (active && !team.failed && team.value === mode && mode.hasRequests != null && wanted != mode.enabled) {
                            team.submit {
                                val fresh = extras.readTeam(sessionId)
                                currentCoroutineContext().ensureActive()
                                check(fresh != null && fresh.enabled == mode.enabled && fresh.hasRequests != null)
                                if (!active) return@submit fresh
                                if (!wanted && fresh.hasRequests) {
                                    val answer = CompletableDeferred<Boolean>()
                                    confirmation = answer
                                    try {
                                        if (!answer.await() || !active) return@submit fresh
                                    } finally {
                                        confirmation = null
                                    }
                                }
                                extras.setTeam(sessionId, fresh, wanted).also { check(it.enabled == wanted) }
                            }
                        }
                    },
                )
            }
            val preference = defaults.value
            if (mode != null && sessionId != null && preference != null) {
                DshSettingsSwitchRow(
                    title = strings.pickerTeamTitle + " · " + strings.featuresNewChatDefault,
                    checked = preference.enabled,
                    modifier = Modifier.testTag(ChatModelSheetTags.TeamDefault).semantics {
                        toggleableState = ToggleableState(preference.enabled)
                    },
                    enabled = enabled && preference.writable && !defaults.busy && !defaults.failed && !team.failed,
                    onCheckedChange = { wanted ->
                        if (active && preference.writable && !defaults.failed && !team.failed &&
                            defaults.value === preference && team.value === mode && wanted != preference.enabled) {
                            defaults.submit {
                                extras.setTeamDefault(sessionId, preference, wanted).also { check(it.enabled == wanted) }
                            }
                        }
                    },
                )
            }
            if (team.failed || window.failed || defaults.failed) TextButton(
                onClick = {
                    if (active && !window.busy && !team.busy && !defaults.busy) {
                        if (window.failed) readWindow()
                        if (team.failed) readTeam()
                        if (defaults.failed) readDefaults()
                    }
                },
                modifier = Modifier.testTag(ChatModelSheetTags.VerifyAgain),
                enabled = enabled && !window.busy && !team.busy && !defaults.busy,
            ) { Text(strings.pickerVerifyAgain) }
        }
        confirmation?.let { answer ->
            if (!enabled) LaunchedEffect(answer) { answer.complete(false) }
            else DshConfirmDialog(
                title = strings.pickerTeamDisable, message = strings.pickerTeamDisableNote,
                confirmLabel = strings.pickerTeamDisable, dismissLabel = strings.commonCancel,
                onConfirm = { answer.complete(true) }, onDismiss = { answer.complete(false) },
            )
        }
    }
}

internal fun windowNumber(tokens: Int) = when {
    tokens % 1_000_000 == 0 -> "${tokens / 1_000_000}M"
    tokens % 1_000 == 0 -> "${tokens / 1_000}K"
    else -> tokens.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContextOptions(
    shown: PersonalWindow, local: Boolean, strings: L10n, busy: Boolean, enabled: Boolean,
    choose: (WindowChoice) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val capacities = remember(shown) { shown.capacities }
    val writable = local && capacities.size > 1 && !shown.revision.isNullOrBlank()
    val title = listOfNotNull(
        shown.tokens?.let { size ->
            if (writable && capacities.any { it.tokens == size }) strings.engineModelContextLength
            else strings.pickerContextWindow(windowNumber(size))
        },
        shown.image?.let { if (it) strings.pickerSupportsImage else strings.pickerTextInput },
    ).joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            color = DshThemeTokens.colors.textTertiary)
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
    }
    if (!writable) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (choice in capacities) {
            val selected = shown.selected(choice)
            FilterChip(
                selected = selected, enabled = enabled && !busy,
                onClick = { choose(choice) },
                modifier = Modifier.testTag(ChatModelSheetTags.window(choice.id)),
                label = { Text(windowNumber(choice.tokens)) },
                leadingIcon = if (selected) ({ ChatGlyph(0xe02f, size = 16, color = colors.primary) }) else null,
                shape = pickerPill(32.dp), border = null,
                colors = FilterChipDefaults.filterChipColors(containerColor = colors.onSurface.copy(alpha = 0.07f),
                    selectedContainerColor = colors.primary.copy(alpha = 0.16f)),
            )
        }
    }
    Text(when (shown.scope) {
        "max-mode" -> strings.pickerMaxModeScope
        "paired-routes" -> strings.pickerPairedRoutes
        "account-model" -> strings.pickerAccountScope
        else -> strings.pickerModelScope
    }, Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant)
}
