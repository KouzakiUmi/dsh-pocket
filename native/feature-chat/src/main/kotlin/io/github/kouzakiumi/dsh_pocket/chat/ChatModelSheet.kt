package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelProviderFailure
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderEntry
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderSetup
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Stable test tags for [ChatModelSheet] Compose UI regressions. */
object ChatModelSheetTags {
    const val Sheet = "chat-model-sheet"
    const val Search = "chat-model-search"
    const val SearchClear = "chat-model-search-clear"
    const val Provider = "chat-model-provider"
    const val Manage = "chat-model-manage"
    const val Channel = "model-channel-control"
    const val ChannelMenu = "model-channel-menu"
    const val EffortBar = "chat-model-effort-bar"
    const val Team = "chat-model-team"
    const val TeamDefault = "chat-model-team-default"
    const val VerifyAgain = "chat-model-verify-again"
    fun window(id: String) = "chat-model-window:$id"
    fun channelItem(provider: String) = "chat-model-channel:$provider"
    const val Loading = "chat-model-loading"
    const val LoadError = "chat-model-load-error"
    const val Retry = "chat-model-retry"
    const val Refresh = "chat-model-refresh"
    const val Empty = "chat-model-empty"
    const val ActionError = "chat-model-action-error"
    const val ActionRetry = "chat-model-action-retry"
    const val DefaultSaveWarning = "chat-model-default-save-warning"
    const val List = "chat-model-list"
    const val ProviderFailure = "chat-model-provider-failure"
    fun modelRow(provider: String, modelId: String): String = "chat-model-row:$provider/$modelId"
    fun effortChip(provider: String, modelId: String, effortId: String): String =
        "chat-model-effort:$provider/$modelId:$effortId"
}

// The 2.3.25 Android sheet closes immediately for a card, but lets the effort
// thumb land first. A new gesture supersedes only the close, never the write.
internal class PickerDismissal(
    private val scope: CoroutineScope, private val animate: Boolean, private val dismiss: () -> Unit,
) {
    private var pending: Any? = null
    private var closed = false

    fun interrupt() { pending = null }

    fun close() {
        if (closed) return
        closed = true
        interrupt()
        dismiss()
    }

    fun afterEffort(): () -> Unit {
        val ticket = Any()
        pending = ticket
        val started = System.nanoTime()
        return {
            scope.launch {
                if (animate) delay(360L - (System.nanoTime() - started) / 1_000_000)
                if (pending === ticket) close()
            }
        }
    }
}

@Composable
private fun rememberPickerDismissal(owner: Any, onDismiss: () -> Unit): PickerDismissal {
    val latest by rememberUpdatedState(onDismiss)
    val scope = rememberCoroutineScope()
    val animate = LocalChatPreferences.current.animations && systemMotionAllowed()
    val dismissal = remember(owner, scope, animate) { PickerDismissal(scope, animate) { latest() } }
    DisposableEffect(dismissal) { onDispose { dismissal.interrupt() } }
    return dismissal
}

/**
 * Pure Compose model-selection bottom sheet wired to a single [SessionActions] generation.
 *
 * - Shares the login's catalog with the header and loads the current selection via
 *   `actions.directory.readModelSelection(actions.sessionId)`.
 * - Writes selections via `actions.directory.setModelResult(...)` and confirms them with a
 *   subsequent `readModelSelection(...)` before invoking [onSelected].
 * - Cancels in-flight loads and writes immediately when dismissed or when [actions] rotates.
 * - Shows explicit errors with Retry; never retries writes automatically.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatModelSheet(
    actions: SessionActions,
    strings: L10n,
    onDismiss: () -> Unit,
    onSelected: (ModelSelection) -> Unit,
    modifier: Modifier = Modifier,
    initialSelection: ModelSelection? = null,
    onAccepted: (SessionActions, ChatModelReading) -> Unit = { _, _ -> },
    onReadSelection: (SessionActions, ChatModelReading) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val catalogs = LocalChatModelCatalog.current
    val snapshot = catalogs?.state?.collectAsState()?.value
    val currentOnAccepted by rememberUpdatedState(onAccepted)
    val currentOnRead by rememberUpdatedState(onReadSelection)
    val controller = remember(actions, scope, catalogs) {
        ChatModelSheetController(actions.modelGateway(), scope, catalogs, initialSelection,
            onAccepted = { currentOnAccepted(actions, it) },
            onReadSelection = { currentOnRead(actions, it) })
    }
    val state by controller.state.collectAsState()
    val displayedRetry = state.pendingRetry
    val currentOnSelected by rememberUpdatedState(onSelected)
    val dismissal = rememberPickerDismissal(controller, onDismiss)

    LaunchedEffect(controller) {
        controller.load()
        actions.currentModel.collect { controller.observeLiveModel(it) }
    }
    DisposableEffect(controller) {
        onDispose {
            controller.cancel()
        }
    }

    DshBottomSheet(
        onDismissRequest = {
            controller.cancel()
            dismissal.close()
        },
        modifier = modifier.testTag(ChatModelSheetTags.Sheet),
        title = strings.viewModelSelect,
        closeContentDescription = strings.commonClose,
    ) {
        ChatModelSheetContent(
            state = state,
            strings = strings,
            onQueryChange = controller::updateQuery,
            onRetryLoad = controller::load,
            onRetryProjection = controller::retryProjection,
            readOnly = snapshot?.loading == true || snapshot?.catalog != null && snapshot.failure != null,
            refreshing = snapshot?.loading == true,
            refreshFailure = snapshot?.failure,
            sessionId = actions.sessionId,
            onReselect = dismissal::close,
            onOpenSettings = dismissal::close,
            interruptClose = dismissal::interrupt,
            onSelect = { selection ->
                controller.select(selection) { confirmed ->
                    currentOnSelected(confirmed)
                    if (!controller.state.value.defaultSaveFailed) dismissal.close()
                }
            },
            onEffort = { selection ->
                val finish = dismissal.afterEffort()
                controller.select(selection) { confirmed ->
                    currentOnSelected(confirmed)
                    if (!controller.state.value.defaultSaveFailed) finish()
                }
            },
            onRetrySelect = {
                controller.retrySelection(displayedRetry) { confirmed ->
                    currentOnSelected(confirmed)
                    if (!controller.state.value.defaultSaveFailed) dismissal.close()
                }
            },
            onDismissActionError = controller::dismissActionError,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
/** Same model list and effort controls, but no session mutation until first send. */
@Composable
fun NewChatModelSheet(
    directory: SessionDirectory,
    selected: ModelSelection?,
    strings: L10n,
    onDismiss: () -> Unit,
    // Bot editors own their asynchronous save and close only after it succeeds.
    autoDismiss: Boolean = false,
    readOnly: Boolean = false,
    saveError: String? = null,
    onSelected: (ModelSelection) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val shared = LocalChatModelCatalog.current
    val catalogs = shared ?: remember(directory) {
        ChatModelCatalog(scope, read = directory::listModels)
    }
    DisposableEffect(catalogs) {
        catalogs.start()
        onDispose { if (shared == null) catalogs.retire() }
    }
    val dismissal = rememberPickerDismissal(catalogs, onDismiss)
    var submitted by remember(catalogs) { mutableStateOf(false) }
    var query by remember(catalogs) { mutableStateOf("") }
    val snapshot by catalogs.state.collectAsState()
    val shown = snapshot
    val phase = shown.catalog?.let { ChatModelPhase.Ready(it, selected) }
        ?: if (shown.loading) ChatModelPhase.Loading else ChatModelPhase.Error(shown.failure)
    val state = ChatModelSheetState(phase, query)
    DshBottomSheet(
        onDismissRequest = dismissal::close, modifier = Modifier.testTag(ChatModelSheetTags.Sheet),
        title = strings.viewModelSelect, closeContentDescription = strings.commonClose,
    ) {
        ChatModelSheetContent(
            if (submitted) state.copy(actionError = saveError) else state,
            strings, { query = it }, catalogs::retry,
            readOnly = readOnly || shown.loading || shown.catalog != null && shown.failure != null,
            refreshing = shown.loading,
            refreshFailure = shown.failure,
            allowManagement = autoDismiss,
            useCatalogDefault = autoDismiss,
            onSelect = {
                if (!readOnly && catalogs.accepts(shown)) {
                    submitted = true
                    onSelected(it)
                    if (autoDismiss) dismissal.close()
                }
            },
            onRetrySelect = {},
            onDismissActionError = { submitted = false },
            onReselect = dismissal::close,
            onOpenSettings = dismissal::close,
            interruptClose = dismissal::interrupt,
            onEffort = { next ->
                if (!readOnly && catalogs.accepts(shown)) {
                    submitted = true
                    onSelected(next)
                    if (autoDismiss) dismissal.afterEffort().invoke()
                }
            },
        )
    }
}

class ChatModelSetup(val read: suspend () -> ProviderSetup?, val open: (ProviderEntry) -> Unit)

/** The shell supplies this only for its authenticated DSH conversation stack. */
val LocalChatModelSetup = staticCompositionLocalOf<ChatModelSetup?> { null }

@Composable
private fun EmptyModelPicker(
    setup: ChatModelSetup, strings: L10n, failures: List<ModelProviderFailure>, onOpenSettings: () -> Unit,
) {
    fun open(entry: ProviderEntry) {
        setup.open(entry)
        onOpenSettings()
    }
    var choices by remember(setup, failures) { mutableStateOf<ProviderSetup?>(null) }
    var failed by remember(setup, failures) { mutableStateOf(false) }
    var attempt by remember(setup, failures) { mutableIntStateOf(0) }
    LaunchedEffect(setup, failures, attempt) {
        if (failures.isNotEmpty()) return@LaunchedEffect
        try {
            val result = setup.read()
            currentCoroutineContext().ensureActive()
            choices = result
        } catch (_: Exception) {
            // Preserve cancellation on dismissal or login change. Never render the host exception.
            currentCoroutineContext().ensureActive()
            failed = true
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(DshSheetGutter)
            .testTag(ChatModelSheetTags.Empty),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        val access = choices
        Text(if (access == null) strings.viewModelNone else strings.viewModelKeyRequired,
            style = MaterialTheme.typography.titleMedium)
        // This route already has its own access checks. Don't gate it on the optional key probe.
        Button({ open(ProviderEntry.List) }, Modifier.testTag(ChatModelSheetTags.Manage)) {
            Text(strings.viewModelManageProviders)
        }
        if (failed) {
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
                    ChatGlyph(0xe060, size = 18, color = MaterialTheme.colorScheme.error)
                    Text(
                        strings.engineProviderReadFailed,
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    TextButton(
                        onClick = { failed = false; attempt++ },
                        modifier = Modifier.testTag("chat-model-setup-retry"),
                    ) {
                        Text(strings.commonRetry)
                    }
                }
            }
        } else if (access != null) {
            Text(strings.viewModelProvidersHint, style = MaterialTheme.typography.bodyMedium)
            if (access.enterKey) OutlinedButton({ open(ProviderEntry.EnterKey) }, Modifier.testTag("chat-model-key")) {
                Text(strings.viewModelEnterKey)
            }
            if (access.add) TextButton({ open(ProviderEntry.Add) }, Modifier.testTag("chat-model-add")) {
                Text(strings.viewModelAddProvider)
            }
        }
    }
}

@Composable
internal fun ChatModelSheetContent(
    state: ChatModelSheetState,
    strings: L10n,
    onQueryChange: (String) -> Unit,
    onRetryLoad: () -> Unit,
    onSelect: (ModelSelection) -> Unit,
    onRetrySelect: () -> Unit,
    onDismissActionError: () -> Unit,
    modifier: Modifier = Modifier,
    sessionId: String? = null,
    onReselect: () -> Unit = {},
    onEffort: (ModelSelection) -> Unit = onSelect,
    interruptClose: () -> Unit = {},
    readOnly: Boolean = false,
    useCatalogDefault: Boolean = true,
    refreshing: Boolean = false,
    refreshFailure: ModelRequestFailure? = null,
    allowManagement: Boolean = true,
    onOpenSettings: () -> Unit = {},
    onRetryProjection: () -> Unit = onRetryLoad,
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    val busy = state.selecting != null || readOnly
    val confirmation = state.pendingRetry as? ChatModelStep.Confirm
    val interrupt by rememberUpdatedState(interruptClose)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    interrupt()
                }
            }
            .verticalScroll(rememberScrollState()),
    ) {
        if (state.defaultSaveFailed) {
            ModelBanner(
                message = strings.engineModelDefaultSaveFailed,
                containerColor = dshColors.warningContainer,
                contentColor = dshColors.onWarningContainer,
                iconTint = dshColors.warning,
                modifier = Modifier
                    .padding(horizontal = DshSheetGutter, vertical = DshSpace.xs)
                    .testTag(ChatModelSheetTags.DefaultSaveWarning),
            )
        }

        if (state.actionError != null) {
            val message = when {
                confirmation == null -> (state.pendingRetry as? ChatModelStep.Write)?.failure?.message(strings)
                    ?: state.actionError.ifBlank { strings.stateChatModelSwitchFailed }
                !confirmation.acknowledged -> strings.sessionModelMismatch
                else -> {
                    val applied = confirmation.selection
                    val catalog = (state.phase as? ChatModelPhase.Ready)?.catalog
                    val group = catalog?.groups?.firstOrNull { it.id == applied.provider }
                    val model = group?.models?.firstOrNull { isSameModel(applied, it) }
                    val effort = model?.efforts?.firstOrNull { it.id == applied.reasoningEffort }
                    val receipt = listOfNotNull(
                        remember(catalog, applied) { modelRouteLabel(applied, catalog) },
                        effort?.let { resolveEffortLabel(it, strings) } ?: applied.reasoningEffort,
                    ).joinToString(" · ")
                    "${strings.sessionModelAccepted}\n$receipt"
                }
            }
            ModelBanner(
                message = message,
                maxLines = if (confirmation != null) 5 else 3,
                containerColor = if (confirmation != null) dshColors.warningContainer else colors.errorContainer,
                contentColor = if (confirmation != null) dshColors.onWarningContainer else colors.onErrorContainer,
                iconTint = if (confirmation != null) dshColors.warning else colors.error,
                actionLabel = when (state.pendingRetry) {
                    is ChatModelStep.Confirm -> strings.pluginsRefresh
                    is ChatModelStep.Write -> strings.commonRetry
                    null -> null
                },
                actionTag = ChatModelSheetTags.ActionRetry,
                actionEnabled = !busy && state.phase !is ChatModelPhase.Loading,
                onAction = onRetrySelect,
                closeContentDescription = strings.commonClose,
                onClose = onDismissActionError,
                modifier = Modifier
                    .padding(horizontal = DshSheetGutter, vertical = DshSpace.xs)
                    .testTag(ChatModelSheetTags.ActionError),
            )
        }

        when (val phase = state.phase) {
            ChatModelPhase.Loading -> Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .testTag(ChatModelSheetTags.Loading),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(20.dp), color = dshColors.textTertiary, strokeWidth = 2.dp)
            }

            is ChatModelPhase.Error -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DshSheetGutter, vertical = DshSpace.xxl)
                    .testTag(ChatModelSheetTags.LoadError),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DshSpace.md),
            ) {
                Icon(
                    imageVector = DshIcons.Warning,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = phase.failure?.message(strings) ?: strings.viewModelLoadFailed,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
                TextButton(
                    onClick = onRetryLoad,
                    modifier = Modifier.testTag(ChatModelSheetTags.Retry),
                ) {
                    Text(text = strings.commonRetry)
                }
            }

            is ChatModelPhase.Ready -> {
                val groups = remember(phase.catalog.groups) { pickerGroups(phase.catalog.groups) }
                val setup = LocalChatModelSetup.current?.takeIf { allowManagement }
                if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                val projectionFailed = phase.projection == ChatModelPhase.Projection.Failed
                val providerFailed = phase.catalog.failures.isNotEmpty()
                val offerProjectionRefresh = projectionFailed && confirmation == null
                val missing = phase.currentSelection?.takeIf { current ->
                    !refreshing && refreshFailure == null && !projectionFailed &&
                        phase.projection == ChatModelPhase.Projection.Read &&
                        groups.none { group -> group.models.any { isSameModel(current, it) } } &&
                        phase.catalog.failures.none { it.provider == current.provider }
                }
                if (providerFailed || offerProjectionRefresh || refreshFailure != null || missing != null) {
                    // The host error may contain a private endpoint or an upstream response.
                    val names = phase.catalog.failures.joinToString(limit = 2, truncated = "…") {
                        it.name.ifBlank { it.provider }
                    }
                    ModelBanner(
                        message = listOfNotNull(
                            "${strings.engineProviderReadFailed} · $names".takeIf { providerFailed },
                            strings.sessionModelUnknown.takeIf { offerProjectionRefresh },
                            refreshFailure?.message(strings),
                            missing?.let { "${it.provider} / ${it.model} · ${strings.engineNewChatDefaultsSelectionUnavailable}" },
                        ).joinToString("\n"),
                        containerColor = dshColors.warningContainer,
                        contentColor = dshColors.onWarningContainer,
                        iconTint = dshColors.warning,
                        actionLabel = strings.pluginsRefresh,
                        actionTag = ChatModelSheetTags.Refresh,
                        actionEnabled = !busy || refreshFailure != null && !refreshing && state.selecting == null,
                        onAction = if (providerFailed || refreshFailure != null || missing != null) onRetryLoad else onRetryProjection,
                        modifier = Modifier.padding(horizontal = DshSheetGutter, vertical = DshSpace.xs)
                            .then(if (groups.isEmpty()) Modifier.testTag(ChatModelSheetTags.ProviderFailure) else Modifier),
                    )
                }
                if (groups.isEmpty()) {
                    if (phase.catalog.failures.isEmpty() && refreshFailure == null && missing == null && !offerProjectionRefresh) {
                        TextButton(onRetryLoad, Modifier.align(Alignment.CenterHorizontally)
                            .testTag(ChatModelSheetTags.Refresh), enabled = !busy) {
                            Text(strings.pluginsRefresh)
                        }
                    }
                    if (refreshing || refreshFailure != null) return@Column
                    if (setup != null) EmptyModelPicker(setup, strings, phase.catalog.failures, onOpenSettings)
                    else Column(Modifier.fillMaxWidth().padding(DshSheetGutter).testTag(ChatModelSheetTags.Empty),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(strings.viewModelNone)
                    }
                    return@Column
                }
                ModelPickerBody(
                    groups = groups,
                    // A Bot with no model must still be able to save the host default explicitly.
                    current = phase.currentSelection ?: phase.catalog.defaultSelection.takeIf {
                        useCatalogDefault && !projectionFailed && !phase.explicitlyCleared
                    },
                    // A provisional highlight must not make tapping the actual target a no-op.
                    canReselect = confirmation == null &&
                        (phase.currentSelection != null || phase.projection == ChatModelPhase.Projection.Read),
                    selecting = state.selecting,
                    query = state.query,
                    strings = strings,
                    sessionId = sessionId,
                    readOnly = readOnly,
                    onQueryChange = onQueryChange,
                    onSelect = onSelect,
                    onEffort = onEffort,
                    onReselect = onReselect,
                    onManage = setup?.let { owner -> {
                        owner.open(ProviderEntry.List)
                        onOpenSettings()
                    } },
                    interruptClose = interruptClose,
                )
            }
        }
    }
}

@Composable
private fun ModelBanner(
    message: String,
    containerColor: Color,
    contentColor: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 3,
    actionLabel: String? = null,
    actionTag: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null,
    closeContentDescription: String? = null,
    onClose: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = DshThemeTokens.style.cardShape(),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DshSpace.md, vertical = DshSpace.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
        ) {
            Icon(
                imageVector = DshIcons.Warning,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(
                    onClick = onAction,
                    enabled = actionEnabled,
                    shape = DshThemeTokens.style.pillShape(36f),
                    contentPadding = PaddingValues(horizontal = DshSpace.sm, vertical = 0.dp),
                    modifier = if (actionTag != null) Modifier.testTag(actionTag) else Modifier,
                ) {
                    Text(text = actionLabel, color = iconTint)
                }
            }
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = DshIcons.Close,
                        contentDescription = closeContentDescription,
                        tint = contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private fun ModelRequestFailure.message(strings: L10n) = when (this) {
    ModelRequestFailure.SignIn -> strings.stateEngineDisconnectedSignIn
    ModelRequestFailure.Refused -> strings.stateHostAuthFailed
    ModelRequestFailure.Unavailable -> strings.stateServiceUnavailableRetry
    ModelRequestFailure.Network -> strings.stateSubscriptionDisconnected
    ModelRequestFailure.Unsupported -> strings.sessionModelUnavailable
    ModelRequestFailure.Model -> strings.stateChatModelUnavailable
}
