package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal fun L10n.subscriptionLabel(account: ProviderSubscription): String = when (account.id) {
    "openai-siwc" -> engineProvidersChatGptOfficial
    "anthropic" -> "Claude"
    else -> "ChatGPT"
}

@Composable
internal fun ProviderSubscriptionPage(
    state: ProviderState, controller: ProviderController, s: L10n, local: Boolean, back: () -> Unit,
) {
    val account = state.account ?: return
    val snapshot = state.snapshot ?: return
    val title = s.subscriptionLabel(account)
    val destination = if (local) s.commonThisPhone else s.commonRemoteHost
    val models = snapshot.catalog.orEmpty().filter { it.provider == account.id }.distinctBy { it.id }
    var signOut by remember { mutableStateOf(false) }
    var login by remember { mutableStateOf<Boolean?>(null) }
    var edit by remember { mutableStateOf<ModelInfo?>(null) }
    DshSettingsScaffold(
        title, onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton(onClick = controller::load, enabled = !state.busy) { Text(s.engineAccountRefresh) }
        },
        bottomBar = { ProviderNotice(state, s) },
    ) {
        item("subscription-account") {
            DshSettingsSection(title = destination) {
                DshSettingsRow(s.engineAccountTitle, subtitle = when {
                    account.signOutPending -> s.engineSubscriptionSignOutFailed(s.commonRetry)
                    !account.signedIn -> s.engineAccountSignedOut
                    else -> account.account ?: s.commonSignedIn
                })
                if (account.official && account.signedIn && account.planEnabled == false) {
                    DshSettingsRow(s.engineSubscriptionPlanNotEnabled)
                }
                if (!account.signOutPending && (!account.signedIn || account.planEnabled == false)) {
                    val reconnect = account.official && account.reconnect
                    DshSettingsRow(
                        if (reconnect) s.engineSubscriptionReconnectAccount else s.engineSubscriptionSignIn(title),
                        onClick = { login = false }, enabled = !state.busy,
                        modifier = Modifier.testTag("provider-signin"),
                    )
                    if (reconnect) DshSettingsRow(
                        s.engineSubscriptionUseAnotherAccount, onClick = { login = true }, enabled = !state.busy,
                    )
                }
                if (account.signedIn || account.signOutPending) DshSettingsRow(
                    s.commonSignOut, enabled = !state.busy, danger = true, onClick = { signOut = true },
                    modifier = Modifier.testTag("provider-signout"),
                )
            }
        }
        if (account.signedIn && !account.signOutPending && account.planEnabled != false) {
            item("model-count") {
                DshSettingsSection {
                    DshSettingsRow(when {
                        snapshot.catalog == null -> s.engineSubscriptionModelsFailed
                        models.isEmpty() -> s.engineSubscriptionNoModels
                        else -> s.engineProviderModelCount(models.size.toLong())
                    })
                }
            }
            items(models, key = { "model-${it.id}" }, contentType = { "subscription-model" }) { model ->
                DshSettingsSection {
                    DshSettingsRow(
                        model.name, subtitle = model.id.takeUnless { it == model.name },
                        value = account.contexts?.let { it[model.id]?.toString() ?: s.commonDefault },
                        enabled = !state.busy, modifier = Modifier.testTag("provider-context-${model.id}"),
                        onClick = if (account.contexts != null && snapshot.writable) ({ edit = model }) else null,
                    )
                }
            }
        }
    }
    if (signOut) DshConfirmDialog(
        title = s.engineSubscriptionSignOutTitle(title), message = s.engineSubscriptionSignOutBody,
        modifier = Modifier.testTag("provider-confirm-signout"),
        confirmLabel = s.commonSignOut, dismissLabel = s.commonCancel, destructive = true,
        onConfirm = { signOut = false; controller.signOut() }, onDismiss = { signOut = false },
    )
    login?.let { newAccount ->
        ProviderLoginDialog(
            controller.subscriptions, account, newAccount, s, destination,
            dismiss = { login = null }, done = { login = null; controller.signedIn() },
        )
    }
    edit?.let { model ->
        var text by remember(model) { mutableStateOf(account.contexts?.get(model.id)?.toString().orEmpty()) }
        var invalid by remember(model) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { edit = null }, title = { Text(model.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(text, { text = it; invalid = false }, singleLine = true,
                        label = { Text(s.engineModelContextLength) }, isError = invalid,
                        modifier = Modifier.testTag("provider-context-input"))
                    Text(if (invalid) s.stateProviderTokenCountInvalid else s.engineModelContextOverrideHint)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        controller.updateContext(model.id, providerTokenCount(text))
                        edit = null
                    } catch (_: ProviderFailure) {
                        invalid = true
                    }
                }) { Text(s.commonSave) }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text(s.commonCancel) } },
        )
    }
}

/** Poll a single attempt at a time. An answer interrupts the delay and cannot race an in-flight poll. */
internal suspend fun followProviderLogin(
    auth: ProviderSubscriptions,
    account: ProviderSubscription,
    newAccount: Boolean,
    answers: Channel<String>,
    update: (ProviderLoginStep) -> Unit,
    interval: Long = 1_000,
): Boolean {
    val login = auth.login(account, newAccount)
    currentCoroutineContext().ensureActive()
    try {
        // Capture even a late id so dismissal can cancel it on its original carrier.
        withContext(NonCancellable) { login.begin() }
        var misses = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val next = try {
                login.poll()
            } catch (error: ProviderFailure) {
                if (++misses >= 3) throw error
                delay(interval)
                continue
            }
            misses = 0
            update(next)
            when (next.phase) {
                ProviderLoginPhase.Done -> return true
                ProviderLoginPhase.Cancelled, ProviderLoginPhase.Failed -> return false
                ProviderLoginPhase.Prompt -> {
                    val answer = withTimeoutOrNull(interval) { answers.receive() }
                    if (answer != null) login.answer(answer)
                }
                ProviderLoginPhase.Device, ProviderLoginPhase.Open -> {
                    if (next.url == null) throw ProviderFailure(ProviderIssue.Malformed)
                    delay(interval)
                }
                ProviderLoginPhase.Starting -> delay(interval)
            }
        }
    } finally {
        answers.cancel()
        withContext(NonCancellable) {
            withTimeoutOrNull(2_000) {
                try {
                    login.cancel()
                } catch (_: ProviderFailure) {
                    // The original bridge may already have been closed by the connection owner.
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ProviderLoginDialog(
    auth: ProviderSubscriptions,
    account: ProviderSubscription,
    newAccount: Boolean,
    s: L10n,
    destination: String,
    dismiss: () -> Unit,
    done: () -> Unit,
) {
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val answers = remember { Channel<String>(1) }
    var stage by remember { mutableStateOf(ProviderLoginStep(ProviderLoginPhase.Starting)) }
    var response by remember { mutableStateOf("") }
    var waiting by remember { mutableStateOf(false) }
    var browserFailed by remember { mutableStateOf(false) }
    LaunchedEffect(auth, account, newAccount) {
        try {
            val signedIn = followProviderLogin(auth, account, newAccount, answers, update = { next ->
                if (next.phase != ProviderLoginPhase.Prompt) response = ""
                stage = next
                waiting = false
            })
            ensureActive()
            if (signedIn) done()
        } catch (_: ProviderFailure) {
            ensureActive()
            stage = ProviderLoginStep(ProviderLoginPhase.Failed)
        }
    }
    val current = stage
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = dismiss,
        title = { Text(s.engineSubscriptionSignIn(s.subscriptionLabel(account))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(destination, style = MaterialTheme.typography.labelLarge)
                Text(when (current.phase) {
                    ProviderLoginPhase.Starting -> s.engineSubscriptionPreparing
                    ProviderLoginPhase.Device -> s.engineSubscriptionWaitingVerification
                    ProviderLoginPhase.Open -> s.engineSubscriptionWaitingSignIn
                    ProviderLoginPhase.Prompt -> if (current.requestRedirect) s.engineSubscriptionPasteRedirect
                        else s.engineSubscriptionPasteCode
                    ProviderLoginPhase.Done -> s.commonSignedIn
                    ProviderLoginPhase.Cancelled -> s.engineSubscriptionCancelled
                    ProviderLoginPhase.Failed -> s.stateSubscriptionSignInFailed
                })
                current.url?.let { url ->
                    TextButton(onClick = {
                        browserFailed = runCatching { browser.openUri(url) }.isFailure
                    }) { Text(s.engineSubscriptionOpenVerification) }
                }
                if (browserFailed) Text(s.engineAccountBrowserFailed, color = MaterialTheme.colorScheme.error)
                current.userCode?.let { code ->
                    Text(code, style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { clipboard.setText(AnnotatedString(code)) }) { Text(s.engineSubscriptionCopyCode) }
                }
                if (current.phase == ProviderLoginPhase.Prompt) OutlinedTextField(
                    response, { response = it }, label = { Text(s.engineSubscriptionPasteHere) },
                    modifier = Modifier.testTag("provider-signin-input"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    enabled = !waiting,
                )
            }
        },
        confirmButton = {
            if (current.phase == ProviderLoginPhase.Prompt) TextButton(
                enabled = response.isNotBlank() && !waiting,
                onClick = {
                    if (answers.trySend(response).isSuccess) {
                        response = ""
                        waiting = true
                    }
                },
            ) { Text(s.commonConfirm) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(s.commonClose) } },
    )
}
