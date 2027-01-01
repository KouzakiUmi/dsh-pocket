package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection

/** Logical host identity can remain the same while the authenticated connection changes. */
private class ProviderOwner(val carrier: DshCarrier, val secrets: SecretStore?) {
    override fun equals(other: Any?) = other is ProviderOwner && carrier === other.carrier && secrets === other.secrets
    override fun hashCode() = 31 * System.identityHashCode(carrier) + System.identityHashCode(secrets)
}

@NonRestartableComposable
@Composable
fun ProviderSettings(carrier: DshCarrier, strings: L10n, onBack: () -> Unit) =
    ProviderSettings(carrier, strings, null, onBack)

/** Only the shell that owns a verified on-device engine may provide [localSecrets]. */
@NonRestartableComposable
@Composable
fun ProviderSettings(carrier: DshCarrier, strings: L10n, localSecrets: SecretStore?, onBack: () -> Unit) {
    ProviderSettings(carrier, strings, localSecrets, workOnly = false, onBack = onBack)
}

@NonSkippableComposable
@Composable
fun ProviderSettings(
    carrier: DshCarrier, strings: L10n, localSecrets: SecretStore?, workOnly: Boolean, onBack: () -> Unit,
) = ProviderSettings(carrier, strings, localSecrets, workOnly, ProviderEntry.List, onBack)

@NonSkippableComposable
@Composable
fun ProviderSettings(
    carrier: DshCarrier, strings: L10n, localSecrets: SecretStore?, workOnly: Boolean, entry: ProviderEntry, onBack: () -> Unit,
) = ProviderSettings(carrier, strings, localSecrets, workOnly, entry, null, {}, onBack)

@NonSkippableComposable
@Composable
fun ProviderSettings(
    carrier: DshCarrier, strings: L10n, localSecrets: SecretStore?, workOnly: Boolean, entry: ProviderEntry,
    onAccount: (() -> Unit)?, onConfigurationChanged: () -> Unit, onBack: () -> Unit,
    localOrigin: String? = null, current: () -> Boolean = { false },
    currentHost: () -> Boolean = current,
    auxiliaryGrant: Any? = null, onAuxiliaryChanged: () -> Unit = onConfigurationChanged,
) {
    key(ProviderOwner(carrier, localSecrets), workOnly, entry) {
        val scope = rememberCoroutineScope()
        val changed by rememberUpdatedState(onConfigurationChanged)
        val controller = remember {
            ProviderController(ProviderApi(carrier, localSecrets?.let(::DeviceProviderKeys), workOnly), scope) { changed() }
        }
        val state by controller.state.collectAsState()
        val owns by rememberUpdatedState(current)
        val account by produceState<String?>(null, state.snapshot, localOrigin, strings) {
            value = null
            if (localSecrets != null && localOrigin != null && onAccount != null && owns() && state.snapshot != null) {
                val api = AccountService(PresetHost(carrier) { owns() }, localOrigin, "", strings.locale.tag)
                val view = if (api.supported) try {
                    readWhenReady({ owns() }, optionalRoute = true) { api.state() }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                } else null
                if (owns()) value = when {
                    view?.signedIn == true -> strings.engineProvidersAccount(strings.commonSignedIn)
                    view?.active == true -> strings.engineProvidersSigningIn
                    else -> null
                }
            }
        }
        var pending by remember { mutableStateOf(entry) }
        var auxiliary by remember { mutableStateOf(false) }
        val auxiliarySave = remember(auxiliaryGrant) { AuxiliarySave(scope) }
        DisposableEffect(auxiliarySave) { onDispose { auxiliarySave.close() } }
        LaunchedEffect(controller) { controller.load() }
        DisposableEffect(controller) { onDispose { controller.close() } }
        var discard by remember { mutableStateOf(false) }

        fun back() {
            when {
                auxiliary -> {
                    auxiliarySave.leave()
                    auxiliary = false
                }
                state.busy && state.task != ProviderTask.Load -> controller.back()
                state.page == ProviderPage.List -> onBack()
                state.page == ProviderPage.Editor && state.dirty -> discard = true
                else -> controller.back()
            }
        }

        BackHandler(enabled = auxiliary || state.page != ProviderPage.List || state.busy, onBack = ::back)
        if (auxiliary) key(auxiliarySave) {
            AuxiliaryModelSettings(carrier, strings, auxiliarySave, currentHost, ::back, onAuxiliaryChanged)
        } else key(state.page, state.route) {
            when (state.page) {
                ProviderPage.List -> ProviderDirectory(state, controller, strings, localSecrets != null,
                    pending, { pending = ProviderEntry.List }, onAccount, account, ::back, auxiliarySave,
                    { if (auxiliarySave.saving == null) auxiliary = true })
                ProviderPage.Detail -> ProviderDetails(state, controller, strings, ::back)
                ProviderPage.Editor -> ProviderEditor(state, controller, strings, ::back)
                ProviderPage.Candidates -> ProviderCandidates(state, controller, strings, ::back)
                ProviderPage.Defaults -> ProviderDefaultPicker(state, controller, strings, ::back)
                ProviderPage.Subscription -> ProviderSubscriptionPage(state, controller, strings, localSecrets != null, ::back)
            }
        }
        if (!auxiliary && discard) DshConfirmDialog(
            title = strings.botsDiscardTitle, message = strings.pluginConfigUnsaved,
            confirmLabel = strings.botsDiscard, dismissLabel = strings.botsKeepEditing,
            onConfirm = { discard = false; controller.back() }, onDismiss = { discard = false },
            destructive = true,
        )
    }
}

internal fun L10n.providerIssue(issue: ProviderIssue) = when (issue) {
    ProviderIssue.Unsupported -> stateProviderUnsupported
    ProviderIssue.Offline -> commonEngineUnreachable
    ProviderIssue.Malformed -> engineProviderReadFailed
    ProviderIssue.Conflict -> stateProviderConflict
    ProviderIssue.ReadOnly -> engineProvidersReadOnly
    ProviderIssue.Rejected -> stateProviderConfigRejected
    ProviderIssue.ConfirmFailed -> hostCardUnconfirmed
    ProviderIssue.KeyWrite -> stateProviderKeySaveFailed(commonSaveFailedRetry)
    ProviderIssue.LocalWrite -> "$commonThisPhone · $commonSaveFailedRetry"
    ProviderIssue.UrlRequired -> stateProviderUrlRequired
    ProviderIssue.UrlInvalid -> stateProviderUrlInvalid
    ProviderIssue.UrlSuffix -> stateProviderUrlSuffix
    ProviderIssue.KeyRequired -> stateProviderKeyRequired
    ProviderIssue.KeyOnly -> stateProviderKeyOnly
    ProviderIssue.KeyQuotes -> stateProviderKeyQuotes
    ProviderIssue.KeyInvalid -> stateProviderKeyInvalid
    ProviderIssue.KeyLocked -> stateCredentialFromEnvironment
    ProviderIssue.KeyRejected -> stateProviderKeyRejected
    ProviderIssue.HeaderInvalid -> engineProviderHeaderInvalidName
    ProviderIssue.HeaderValue -> engineProviderHeaderInvalidValue
    ProviderIssue.HeaderDuplicate -> engineProviderHeaderDuplicate
    ProviderIssue.HeaderLocked -> engineProviderHeaderReserved
    ProviderIssue.HeaderTarget -> "$engineProviderHeaders · $commonEdit / $commonClear"
    ProviderIssue.HeaderUnsupported -> stateProviderHeaderDiscoveryUnsupported
    ProviderIssue.NoModels -> engineProviderNeedModel
    ProviderIssue.InvalidModel -> stateProviderModelSpaces
    ProviderIssue.DuplicateModel -> stateProviderAlreadyAdded
    ProviderIssue.LevelRequired -> engineModelNeedLevel
    ProviderIssue.InvalidTokens -> stateProviderTokenCountInvalid
    ProviderIssue.DiscoveryEmpty -> engineProviderNoDiscoveredModels
    ProviderIssue.DiscoveryMissing -> stateProviderModelsMissing
    ProviderIssue.DiscoveryUnreadable -> stateProviderModelsUnreadable
    ProviderIssue.RateLimited -> stateProviderRateLimited
    ProviderIssue.Unreachable -> stateProviderUnreachable
    ProviderIssue.SelectionUnavailable -> engineNewChatDefaultsSelectionUnavailable
    ProviderIssue.InheritedEffort -> engineNewChatDefaultsInheritedEffort
    ProviderIssue.DefaultsUnconfirmed -> engineNewChatDefaultsUnconfirmed
    ProviderIssue.Failed -> commonFailedTryAgain
}

internal fun L10n.providerProtocol(protocol: ProviderProtocol) = when (protocol) {
    ProviderProtocol.Completions -> stateProviderOpenAi
    ProviderProtocol.Responses -> "Responses"
    ProviderProtocol.Anthropic -> stateProviderAnthropic
    ProviderProtocol.Gemini -> "Gemini API"
}

internal fun L10n.providerEffort(id: String) = when (id) {
    "off", "none" -> viewModelThinkingOff
    "minimal" -> viewModelThinkingMinimal
    "low" -> viewModelThinkingLow
    "medium" -> viewModelThinkingMedium
    "high" -> viewModelThinkingHigh
    "xhigh" -> viewModelThinkingXhigh
    "max" -> viewModelThinkingMax
    else -> id
}

private fun L10n.health(row: ProviderProfile) = when (row.health) {
    ProviderHealth.Ready -> engineProviderReady
    ProviderHealth.MissingKey -> engineProviderMissingKey
    ProviderHealth.Invalid -> engineProviderMisconfigured
    ProviderHealth.Inactive -> engineProviderInactive
    ProviderHealth.Unknown -> engineProviderReadFailed
}

@Composable
internal fun ProviderNotice(state: ProviderState, s: L10n) {
    val message = when {
        state.issue != null -> s.providerIssue(state.issue)
        state.tested != null -> s.engineProviderTestPassed(state.tested.toLong())
        state.saved -> s.commonSaved
        state.completedUrl != null -> s.engineProviderCompletedUrl(state.completedUrl)
        else -> null
    }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    else if (message != null) {
        val colors = MaterialTheme.colorScheme
        Surface(
            color = if (state.issue == null) colors.secondaryContainer else colors.errorContainer,
            modifier = Modifier.fillMaxWidth().testTag("provider-notice"),
        ) {
            Text(message, modifier = Modifier.navigationBarsPadding().padding(16.dp))
        }
    }
}

@Composable
internal fun ProviderSecret(
    s: L10n, title: String, label: String,
    onClose: () -> Unit, onSave: (String) -> Unit,
) {
    var error by remember { mutableStateOf<ProviderIssue?>(null) }
    DshSecretInputDialog(
        title = title, message = label, label = s.agentAccountViaKey,
        confirmLabel = s.commonConfirm, dismissLabel = s.commonCancel,
        showSecretContentDescription = s.activitySecretShow, hideSecretContentDescription = s.activitySecretHide,
        onConfirm = {
            try {
                onSave(normalizeProviderKey(it, required = true))
            } catch (e: ProviderFailure) {
                error = e.issue
            }
        },
        onDismiss = onClose, inputTag = "provider-secret-input", errorText = error?.let(s::providerIssue),
    )
}

@Composable
private fun ProviderDirectory(
    state: ProviderState,
    controller: ProviderController,
    s: L10n,
    local: Boolean,
    pending: ProviderEntry,
    consume: () -> Unit,
    onAccount: (() -> Unit)?,
    accountLabel: String?,
    back: () -> Unit,
    auxiliarySave: AuxiliarySave,
    auxiliary: () -> Unit,
) {
    val snapshot = state.snapshot
    val deepSeek = snapshot?.deepSeek
    var enterKey by remember { mutableStateOf(false) }
    var clearKey by remember { mutableStateOf(false) }
    LaunchedEffect(snapshot, state.busy, pending) {
        if (snapshot != null && !state.busy && pending != ProviderEntry.List) {
            consume()
            // A login or provider may have been configured since the empty picker was shown.
            if (snapshot.profiles.isEmpty() && deepSeek?.configured == false && deepSeek.writable) {
                if (pending == ProviderEntry.EnterKey) enterKey = true
                else if (snapshot.writable) controller.editor()
            }
        }
    }
    val destination = if (local) s.commonThisPhone else s.commonRemoteHost
    DshSettingsScaffold(
        title = s.engineProvidersTitle, modifier = Modifier.testTag("provider-settings"),
        onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton(controller::load, Modifier.testTag("provider-refresh"), enabled = !state.busy) {
                Text(s.engineAccountRefresh)
            }
            TextButton(controller::editor, Modifier.testTag("provider-add"), enabled = snapshot?.writable == true && !state.busy) {
                Text(s.commonAdd)
            }
        },
        bottomBar = { ProviderNotice(state, s) },
    ) {
        if (snapshot == null) {
            item("provider-status") {
                DshSettingsSection {
                    if (state.busy) DshSettingsRow(s.stateLoading)
                    else DshSettingsRow(s.commonRetry, subtitle = s.engineProviderReadFailed,
                        modifier = Modifier.testTag("provider-retry"), onClick = controller::load)
                }
            }
            return@DshSettingsScaffold
        }
        item("provider-default") {
            val defaults = snapshot.defaults
            val selection = defaults?.selection
            val reason = when {
                defaults == null -> s.engineNewChatDefaultsUnsupported
                !defaults.writable -> s.engineProvidersReadOnly
                snapshot.catalog == null -> s.viewModelLoadFailed
                snapshot.catalog.isNullOrEmpty() -> s.viewModelNone
                selection != null && snapshot.catalog.orEmpty().none { it.matches(selection) } ->
                    s.engineNewChatDefaultsSelectionUnavailable
                defaults.remember == null -> s.engineNewChatDefaultsLegacy
                else -> null
            }
            DshSettingsSection(footer = reason) {
                DshSettingsRow(
                    title = if (defaults?.remember == false) s.engineNewChatDefaultsFixed else s.engineNewChatDefaultsLast,
                    subtitle = selection?.let { listOfNotNull(it.provider, it.model, it.reasoningEffort?.let(s::providerEffort))
                        .joinToString(" · ") } ?: s.viewModelSelect,
                    modifier = Modifier.testTag("provider-default"),
                    enabled = defaults?.writable == true && !snapshot.catalog.isNullOrEmpty() && !state.busy,
                    onClick = controller::defaults,
                )
            }
        }
        if (snapshot.hasAuxiliarySettings) item("provider-auxiliary") {
            DshSettingsSection {
                DshSettingsRow(s.auxiliaryModels, Modifier.testTag("provider-auxiliary"),
                    subtitle = if (auxiliarySave.saving != null) s.engineProviderSaving else auxiliarySave.problem,
                    enabled = !state.busy && auxiliarySave.saving == null,
                    onClick = auxiliary)
            }
        }
        item("provider-deepseek") {
            DshSettingsSection(title = s.engineProvidersOfficial) {
                val available = snapshot.catalog.orEmpty().any { it.provider.startsWith("deepseek") }
                DshSettingsRow("DeepSeek", subtitle = when {
                    !local -> if (available) s.engineFieldConfigured else s.engineProvidersNotConfiguredHere
                    accountLabel != null -> accountLabel
                    deepSeek?.configured == true -> s.engineFieldConfigured
                    else -> s.engineProvidersSignInOrKey
                }, value = destination, modifier = Modifier.testTag("provider-deepseek"),
                    enabled = !state.busy, onClick = if (local) onAccount else null)
                if (local && deepSeek != null) DshSettingsRow(
                    if (deepSeek.configured) s.engineAccountReplaceKey else s.engineProviderEnterKey,
                    subtitle = if (deepSeek.writable) null else s.stateCredentialFromEnvironment,
                    modifier = Modifier.testTag("provider-deepseek-key"),
                    enabled = !state.busy && deepSeek.writable, onClick = { enterKey = true })
                if (local && deepSeek?.configured == true && deepSeek.writable) DshSettingsRow(
                    s.engineAccountClearKeyTitle, danger = true, enabled = !state.busy,
                    modifier = Modifier.testTag("provider-deepseek-clear"), onClick = { clearKey = true },
                )
            }
        }
        items(snapshot.subscriptions, key = { "subscription-${it.id}" }, contentType = { "subscription" }) { account ->
            DshSettingsSection(title = s.engineProvidersSubscription) {
                DshSettingsRow(
                    s.subscriptionLabel(account), subtitle = when {
                        account.signOutPending -> s.engineSubscriptionSignOutFailed(s.commonRetry)
                        account.official && account.signedIn && account.planEnabled == false -> s.engineSubscriptionPlanNotEnabled
                        account.signedIn -> account.account ?: s.commonSignedIn
                        else -> s.commonSignIn
                    },
                    enabled = !state.busy, modifier = Modifier.testTag("provider-subscription-${account.id}"),
                    onClick = { controller.subscription(account) },
                )
            }
        }
        item("provider-summary") {
            DshSettingsSection(title = s.engineProvidersCustom,
                footer = if (snapshot.revision == null) s.engineProvidersUnavailableBody else null) {
                DshSettingsRow(
                    title = if (snapshot.revision == null) s.engineProvidersUnsupported else
                        s.engineProvidersSummary(snapshot.profiles.size.toLong(),
                            snapshot.profiles.count { it.health == ProviderHealth.Ready }.toLong()),
                    subtitle = if (!snapshot.writable) s.engineProvidersReadOnly else s.engineProvidersCompatibleHint,
                )
            }
        }
        items(snapshot.profiles, key = { "route-${it.id}" }, contentType = { "provider" }) { item ->
            DshSettingsSection {
                DshSettingsRow(
                    title = item.name, subtitle = listOfNotNull(item.protocol?.let(s::providerProtocol),
                        s.engineProviderModels(item.models.size.toLong()), s.health(item)).joinToString(" · "),
                    modifier = Modifier.testTag("provider-row-${item.id}"),
                    enabled = !state.busy, onClick = { controller.open(item.id) },
                )
            }
        }
    }
    if (enterKey) ProviderSecret(s, "DeepSeek", destination, { enterKey = false }) {
        enterKey = false
        controller.deepSeek(it)
    }
    if (clearKey) DshConfirmDialog(
        title = s.agentApiKeyRemoveTitle("DeepSeek"),
        message = if (local) s.engineAccountClearKeyBody else destination,
        confirmLabel = s.commonDelete, dismissLabel = s.commonCancel,
        onConfirm = { clearKey = false; controller.deepSeek(null) }, onDismiss = { clearKey = false },
        destructive = true,
    )
}

private fun ModelInfo.matches(selection: ModelSelection) = id == selection.model && provider == selection.provider &&
    (selection.reasoningEffort == null || efforts.any { it.id == selection.reasoningEffort })

@Composable
private fun ProviderDetails(
    state: ProviderState, controller: ProviderController, s: L10n, back: () -> Unit,
) {
    val row = state.current ?: return
    var remove by remember { mutableStateOf(false) }
    var editingModel by remember { mutableStateOf<ProviderModel?>(null) }
    val editable = state.snapshot?.writable == true && row.editable && !state.busy
    DshSettingsScaffold(
        row.name, modifier = Modifier.testTag("provider-detail"),
        onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton(controller::load, enabled = !state.busy) { Text(s.engineAccountRefresh) }
            TextButton(controller::editor, Modifier.testTag("provider-edit"), enabled = editable) { Text(s.commonEdit) }
        },
        bottomBar = { ProviderNotice(state, s) },
    ) {
        item("provider-info") {
            DshSettingsSection(title = s.engineProviderConnection,
                footer = if (!row.editable) s.engineProviderWebConfigured else null) {
                DshSettingsRow(s.health(row), subtitle = row.id)
                DshSettingsRow(s.engineProviderProtocol, subtitle = row.protocol?.let(s::providerProtocol) ?: s.commonDefault)
                DshSettingsRow("Base URL", subtitle = row.baseUrl.ifEmpty { s.engineProviderDefaultUrl })
                DshSettingsRow(s.agentAccountViaKey, subtitle = when {
                    !row.keyRequired -> s.engineProviderKeyNotRequired
                    row.credential == null -> s.engineProviderReadFailed
                    row.credential?.writable == false -> s.stateCredentialFromEnvironment
                    row.credential?.configured == true -> s.engineProviderKeepStoredKey
                    else -> s.engineProviderEnterKey
                }, modifier = Modifier.testTag("provider-detail-key"),
                    onClick = if (editable && row.credential?.writable != false) controller::editor else null)
                if (row.headerNames.isNotEmpty()) DshSettingsRow(s.engineProviderHeaders, subtitle = row.headerNames.joinToString())
                if (row.editable) DshSettingsRow(
                    if (state.task == ProviderTask.Test) s.engineProviderTesting else s.engineProviderTestConnection,
                    modifier = Modifier.testTag("provider-test"), enabled = !state.busy, onClick = controller::test,
                )
            }
        }
        if (row.health == ProviderHealth.Invalid) item("provider-issues") {
            DshSettingsSection(title = s.engineProviderIssues) {
                DshSettingsRow(s.engineProviderRejectedConfig, danger = true)
            }
        }
        if (row.models.isEmpty()) item("provider-empty") {
            DshSettingsSection {
                DshSettingsRow(s.engineProviderNoModels, onClick = if (editable) controller::editor else null)
            }
        }
        items(row.models, key = { "model-${it.id}" }, contentType = { "model" }) { model ->
            DshSettingsSection {
                DshSettingsRow(model.label, modifier = Modifier.testTag("provider-detail-model-${model.id}"),
                    subtitle = model.summary(s, row), onClick = if (editable) ({ editingModel = model }) else null)
            }
        }
        item("provider-remove") {
            DshSettingsSection(footer = if (!row.removable) s.engineProviderConfigFile else null) {
                DshSettingsRow(
                    s.engineProviderDelete, modifier = Modifier.testTag("provider-delete"), danger = true,
                    enabled = row.removable && state.snapshot?.writable == true && !state.busy,
                    onClick = { remove = true },
                )
            }
        }
    }
    editingModel?.let { model ->
        ProviderModelDialog(s, row, model, row.models, { editingModel = null }) { update ->
            editingModel = null
            controller.saveModel(update)
        }
    }
    if (remove) DshConfirmDialog(
        title = s.engineProviderDeleteTitle(row.name),
        message = if (row.removesKey) s.engineProviderDeleteBody else "${s.engineProviderDelete} · ${row.name}",
        confirmLabel = s.commonDelete, dismissLabel = s.commonCancel,
        onDismiss = { remove = false }, onConfirm = { remove = false; controller.remove() },
        modifier = Modifier.testTag("provider-confirm-delete"), destructive = true,
    )
}

internal fun ProviderModel.summary(s: L10n, profile: ProviderProfile?) = listOfNotNull(
    id.takeIf { it != label },
    s.engineProviderContext((contextWindow ?: profile?.contextWindow ?: 1_000_000).toString()),
    s.engineModelVision.takeIf { if (input.isNullOrEmpty()) profile?.acceptsImages == true else "image" in input.orEmpty() },
    s.engineModelThinking.takeIf { efforts.isNotEmpty() },
).joinToString(" · ")
