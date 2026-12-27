package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGutter
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.botsCurrent
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClear
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClose
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDefault
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNoResults
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.engineModelDefaultSaveFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.engineProviderSearchModels
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatModelSwitchFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateLoading
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelEffort
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelLoadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelNone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelSelect
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelProviderFailure
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderEntry
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderSetup
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelEnterKey
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelKeyRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelProvidersHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelKeyHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelAddProvider
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelManageProviders
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection

/** Stable test tags for [ChatModelSheet] Compose UI regressions. */
object ChatModelSheetTags {
    const val Sheet = "chat-model-sheet"
    const val Search = "chat-model-search"
    const val SearchClear = "chat-model-search-clear"
    const val Loading = "chat-model-loading"
    const val LoadError = "chat-model-load-error"
    const val Retry = "chat-model-retry"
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

/**
 * Pure Compose model-selection bottom sheet wired to a single [SessionActions] generation.
 *
 * - Loads the catalog via `actions.directory.listModels()` and current selection via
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
) {
    val scope = rememberCoroutineScope()
    val controller = remember(actions, scope) {
        ChatModelSheetController(actions.modelGateway(), scope)
    }
    val state by controller.state.collectAsState()
    val currentOnSelected by rememberUpdatedState(onSelected)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(controller) {
        controller.load()
    }
    DisposableEffect(controller) {
        onDispose {
            controller.cancel()
        }
    }

    DshBottomSheet(
        onDismissRequest = {
            controller.cancel()
            currentOnDismiss()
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
            onSelect = { selection ->
                controller.select(selection) { confirmed -> currentOnSelected(confirmed) }
            },
            onRetrySelect = {
                controller.retrySelection { confirmed -> currentOnSelected(confirmed) }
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
    onSelected: (ModelSelection) -> Unit,
) {
    var state by remember(directory) { mutableStateOf(ChatModelSheetState()) }
    var attempt by remember(directory) { mutableStateOf(0) }
    LaunchedEffect(directory, attempt) {
        state = state.copy(phase = ChatModelPhase.Loading)
        try {
            val catalog = directory.listModels()
            state = state.copy(phase = ChatModelPhase.Ready(catalog, selected ?: catalog.defaultSelection))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            state = state.copy(phase = ChatModelPhase.Error(null))
        }
    }
    DshBottomSheet(
        onDismissRequest = onDismiss, modifier = Modifier.testTag(ChatModelSheetTags.Sheet),
        title = strings.viewModelSelect, closeContentDescription = strings.commonClose,
    ) {
        ChatModelSheetContent(
            state, strings, { state = state.copy(query = it) }, { attempt++ }, onSelected, {}, {},
        )
    }
}

class ChatModelSetup(val read: suspend () -> ProviderSetup?, val open: (ProviderEntry) -> Unit)

/** The shell supplies this only for its authenticated DSH conversation stack. */
val LocalChatModelSetup = staticCompositionLocalOf<ChatModelSetup?> { null }

@Composable
private fun EmptyModelPicker(setup: ChatModelSetup, strings: L10n, failures: List<ModelProviderFailure>) {
    var choices by remember(setup, failures) { mutableStateOf<ProviderSetup?>(null) }
    var loading by remember(setup, failures) { mutableStateOf(failures.isEmpty()) }
    LaunchedEffect(setup, failures) {
        if (failures.isEmpty()) {
            choices = setup.read()
            loading = false
        }
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(DshSheetGutter)
            .testTag(ChatModelSheetTags.Empty),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
    ) {
        val access = choices
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else if (access == null) {
            Text(strings.viewModelNone, style = MaterialTheme.typography.titleMedium)
            if (failures.isEmpty()) Text(strings.viewModelKeyHint) else failures.forEach { ProviderFailureRow(it) }
            Button({ setup.open(ProviderEntry.List) }, Modifier.testTag("chat-model-manage")) {
                Text(strings.viewModelManageProviders)
            }
        } else {
            Text(strings.viewModelKeyRequired, style = MaterialTheme.typography.titleMedium)
            Text(strings.viewModelProvidersHint, style = MaterialTheme.typography.bodyMedium)
            if (access.enterKey) Button({ setup.open(ProviderEntry.EnterKey) }, Modifier.testTag("chat-model-key")) {
                Text(strings.viewModelEnterKey)
            }
            if (access.add) TextButton({ setup.open(ProviderEntry.Add) }, Modifier.testTag("chat-model-add")) {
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
) {
    val colors = MaterialTheme.colorScheme
    val dshColors = DshThemeTokens.colors
    val busy = state.selecting != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 540.dp),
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
            val errorText = state.actionError.ifBlank { strings.stateChatModelSwitchFailed }
            ModelBanner(
                message = errorText,
                containerColor = colors.errorContainer,
                contentColor = colors.onErrorContainer,
                iconTint = colors.error,
                actionLabel = if (state.pendingRetry != null) strings.commonRetry else null,
                actionTag = ChatModelSheetTags.ActionRetry,
                actionEnabled = !busy,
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
                    .padding(vertical = DshSpace.xxxl)
                    .testTag(ChatModelSheetTags.Loading),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = strings.stateLoading,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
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
                    text = phase.message ?: strings.viewModelLoadFailed,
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
                val setup = LocalChatModelSetup.current
                if (phase.catalog.models.isEmpty() && setup != null) {
                    EmptyModelPicker(setup, strings, phase.catalog.failures)
                    return@Column
                }
                val filteredGroups = remember(phase.catalog.groups, state.query) {
                    filterModelGroups(phase.catalog.groups, state.query)
                }

                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = DshSheetGutter, vertical = DshSpace.sm)
                        .testTag(ChatModelSheetTags.Search),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = strings.engineProviderSearchModels,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = if (state.query.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { onQueryChange("") },
                                modifier = Modifier.testTag(ChatModelSheetTags.SearchClear),
                            ) {
                                Icon(
                                    imageVector = DshIcons.Close,
                                    contentDescription = strings.commonClear,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    shape = DshShapeTokens.radiusMd,
                )

                if (filteredGroups.isEmpty() && phase.catalog.failures.isEmpty()) {
                    val emptyMessage = if (phase.catalog.models.isEmpty()) {
                        strings.viewModelNone
                    } else {
                        strings.commonNoResults
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = DshSheetGutter, vertical = DshSpace.xxxl)
                            .testTag(ChatModelSheetTags.Empty),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emptyMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .testTag(ChatModelSheetTags.List),
                        contentPadding = PaddingValues(
                            start = DshSheetGutter,
                            end = DshSheetGutter,
                            top = DshSpace.xs,
                            bottom = DshSpace.md,
                        ),
                        verticalArrangement = Arrangement.spacedBy(DshSpace.sm),
                    ) {
                        if (filteredGroups.isEmpty()) {
                            item(key = "empty-results") {
                                Text(
                                    text = if (phase.catalog.models.isEmpty()) {
                                        strings.viewModelNone
                                    } else {
                                        strings.commonNoResults
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier
                                        .padding(vertical = DshSpace.lg)
                                        .testTag(ChatModelSheetTags.Empty),
                                )
                            }
                        }

                        for (group in filteredGroups) {
                            item(key = "group:${group.id}") {
                                ProviderGroupHeader(group = group)
                            }
                            items(
                                items = group.models,
                                key = { model -> "model:${model.provider}/${model.id}" },
                            ) { model ->
                                val isCurrent = isSameModel(phase.currentSelection, model)
                                val isDefault = isSameModel(phase.catalog.defaultSelection, model)
                                val isSelectingThis = isSameModel(state.selecting, model)
                                ModelRowCard(
                                    model = model,
                                    currentSelection = phase.currentSelection,
                                    selectingSelection = state.selecting,
                                    isCurrent = isCurrent,
                                    isDefault = isDefault,
                                    isSelecting = isSelectingThis,
                                    enabled = !busy,
                                    strings = strings,
                                    onSelect = onSelect,
                                )
                            }
                        }

                        if (phase.catalog.failures.isNotEmpty()) {
                            items(
                                items = phase.catalog.failures,
                                key = { failure -> "failure:${failure.provider}:${failure.message}" },
                            ) { failure ->
                                ProviderFailureRow(failure = failure)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderGroupHeader(group: ProviderGroup) {
    Text(
        text = group.name.ifBlank { group.id },
        style = MaterialTheme.typography.labelLarge,
        color = DshThemeTokens.colors.textTertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = DshSpace.sm, start = DshSpace.xs, bottom = DshSpace.xxs),
    )
}

@Composable
private fun ModelRowCard(
    model: ModelInfo,
    currentSelection: ModelSelection?,
    selectingSelection: ModelSelection?,
    isCurrent: Boolean,
    isDefault: Boolean,
    isSelecting: Boolean,
    enabled: Boolean,
    strings: L10n,
    onSelect: (ModelSelection) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val borderColor = if (isCurrent) colors.primary else surfaces.card.hairline
    val borderWidth = if (isCurrent) 1.5.dp else style.borderWidth
    val targetEffort = defaultEffortForModel(model, currentSelection)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ChatModelSheetTags.modelRow(model.provider, model.id)),
        shape = style.cardShape(),
        color = if (isCurrent) colors.primaryContainer.copy(alpha = 0.25f) else surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(borderWidth, borderColor),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) {
                    onSelect(
                        ModelSelection(
                            provider = model.provider,
                            model = model.id,
                            reasoningEffort = targetEffort,
                        ),
                    )
                }
                .padding(horizontal = DshSpace.md, vertical = DshSpace.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(DshSpace.sm),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                    ) {
                        Text(
                            text = model.name.ifBlank { model.id },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isCurrent) {
                            ModelBadge(
                                text = strings.botsCurrent,
                                containerColor = colors.primaryContainer,
                                contentColor = colors.onPrimaryContainer,
                            )
                        }
                        if (isDefault) {
                            ModelBadge(
                                text = strings.commonDefault,
                                containerColor = colors.secondaryContainer,
                                contentColor = colors.onSecondaryContainer,
                            )
                        }
                    }
                    val description = model.description
                    if (!description.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(DshSpace.xxs))
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                when {
                    isSelecting -> CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    isCurrent -> Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = ChatModelSheetIcons.Check,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            if (model.efforts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(DshSpace.sm))
                Text(
                    text = strings.viewModelEffort,
                    style = MaterialTheme.typography.labelSmall,
                    color = DshThemeTokens.colors.textTertiary,
                )
                Spacer(modifier = Modifier.height(DshSpace.xs))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(DshSpace.xs),
                ) {
                    for (effort in model.efforts) {
                        val candidate = ModelSelection(
                            provider = model.provider,
                            model = model.id,
                            reasoningEffort = effort.id,
                        )
                        val selected = isSameSelection(currentSelection, candidate) ||
                            (isCurrent && currentSelection?.reasoningEffort == null && effort.id == targetEffort)
                        val selectingChip = isSameSelection(selectingSelection, candidate)
                        FilterChip(
                            selected = selected || selectingChip,
                            onClick = { onSelect(candidate) },
                            enabled = enabled,
                            label = {
                                Text(
                                    text = resolveEffortLabel(effort, strings),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag(
                                ChatModelSheetTags.effortChip(model.provider, model.id, effort.id),
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = DshShapeTokens.radiusXs,
        color = containerColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = DshSpace.xs, vertical = DshSpace.xxs),
        )
    }
}

@Composable
private fun ProviderFailureRow(failure: ModelProviderFailure) {
    val dshColors = DshThemeTokens.colors
    ModelBanner(
        message = buildString {
            append(failure.name.ifBlank { failure.provider })
            if (failure.message.isNotBlank()) {
                append(" · ")
                append(failure.message)
            }
        },
        containerColor = dshColors.warningContainer,
        contentColor = dshColors.onWarningContainer,
        iconTint = dshColors.warning,
        modifier = Modifier.testTag(ChatModelSheetTags.ProviderFailure),
    )
}

@Composable
private fun ModelBanner(
    message: String,
    containerColor: Color,
    contentColor: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionTag: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null,
    closeContentDescription: String? = null,
    onClose: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = DshShapeTokens.radiusMd,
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
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                TextButton(
                    onClick = onAction,
                    enabled = actionEnabled,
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

private object ChatModelSheetIcons {
    val Check: ImageVector by lazy {
        ImageVector.Builder(
            name = "ChatModelCheck",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.4f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5f, 12.5f)
                lineTo(10f, 17.5f)
                lineTo(19f, 7f)
            }
        }.build()
    }
}
