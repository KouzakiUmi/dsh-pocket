package io.github.kouzakiumi.dsh_pocket.agent

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

@Composable
fun AgentSignInPage(
    carrier: DshCarrier, backend: AgentBackendInfo, s: L10n, local: Boolean, current: () -> Boolean,
    onTerminal: ((String, () -> Boolean) -> Unit)?, onChannels: (() -> Unit)?,
    channelLabel: (@Composable (AgentChannel, String) -> String?)? = null, back: () -> Unit,
    onChoose: (() -> Unit)? = null,
    defaults: AgentModeDefaults? = null,
    hostLabel: String? = null,
) {
    key(AgentCredentialOwner(carrier), backend.id, onChoose != null, defaults) {
        AgentSignInContent(carrier, backend, s, local, current, onTerminal, onChannels, channelLabel, back, onChoose,
            defaults, agentCredentialLabel(hostLabel) ?: if (local) s.remoteThisPhoneDsh else s.remoteHostFallback)
    }
}

@Suppress("DEPRECATION")
@Composable
private fun AgentSignInContent(
    carrier: DshCarrier, backend: AgentBackendInfo, s: L10n, local: Boolean, current: () -> Boolean,
    onTerminal: ((String, () -> Boolean) -> Unit)?, onChannels: (() -> Unit)?,
    channelLabel: (@Composable (AgentChannel, String) -> String?)?, back: () -> Unit, onChoose: (() -> Unit)?,
    defaults: AgentModeDefaults?, hostLabel: String,
) {
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(current)
    val channel = remember { AgentSocketChannel(carrier) }
    val client = remember { AgentLoginClient(channel, backend.id) { active() && scope.isActive } }
    DisposableEffect(client) {
        onDispose {
            CoroutineScope(Dispatchers.Main.immediate).launch {
                try { client.release() } finally { channel.close() }
            }
        }
    }
    val context = LocalContext.current
    val uris = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var status by remember { mutableStateOf<AgentLogin?>(null) }
    var job by remember { mutableStateOf<AgentLogin?>(null) }
    var attempt by remember { mutableStateOf(AgentWorkId()) }
    var checking by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var switch by remember { mutableStateOf(false) }
    var ignorePriorAccount by remember { mutableStateOf(false) }
    var choice by remember { mutableStateOf<AgentProvider?>(null) }
    var signedIn by remember { mutableStateOf(false) }
    var terminalOnly by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var opened by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var keys by remember { mutableStateOf<AgentWorkId?>(null) }
    var checkKey by remember { mutableStateOf(false) }
    var chooseAfterKey by remember { mutableStateOf(false) }
    var keyActive by remember(backend.apiKey) { mutableStateOf(backend.apiKey != null) }
    var keyName by remember(backend.apiKey) { mutableStateOf(agentCredentialLabel((backend.apiKey as? JsonObject)?.text("name"))) }
    var keyReadFailed by remember { mutableStateOf(false) }
    var providerDone by remember { mutableStateOf<AgentWorkId?>(null) }
    val select by rememberUpdatedState(onChoose)
    var consumed by remember { mutableStateOf(false) }
    val command = loginCommand(backend.id, local)
    val shown = attempt

    fun choose(owner: AgentWorkId) {
        val callback = select ?: return
        if (owner !== attempt || consumed || !client.active() || checking || busy || job != null ||
            keys != null || switch) return
        consumed = true
        callback()
    }
    fun signedInNow() {
        signedIn = true
        val owner = attempt
        scope.launch {
            try {
                val fresh = client.status()
                if (attempt === owner && client.active() && signedIn) status = fresh
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A transient re-probe failure must not revert a completed login.
            }
        }
    }
    LaunchedEffect(signedIn, shown) {
        if (signedIn && select != null) {
            delay(1_000)
            if (signedIn) choose(shown)
        }
    }

    fun apply(result: AgentLogin) {
        error = null
        if (result.running) {
            if (job?.prompt != result.prompt) code = ""
            job = result
            val page = result.page
            if (page != null && opened != page && (backend.id != "acp:pi" || result.code == null)) {
                opened = page
                runCatching { uris.openUri(page) }.onFailure {
                    Toast.makeText(context, s.stateLinkOpenFailed, Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            job = null
            code = ""
            when (result.state) {
                "completed" -> if (backend.id != "acp:pi") signedInNow() else error = s.agentLoginFailed
                "done" -> if (backend.id == "acp:pi") {
                    providerDone = attempt
                    refresh++
                }
                "cancelled" -> if (ignorePriorAccount) refresh++
                else -> error = if (result.state == "timed-out" || result.data.text("error") == "auth-expired")
                    s.agentLoginExpired else s.agentLoginFailed
            }
        }
    }
    fun start(expected: AgentLogin, force: Boolean, provider: AgentProvider? = null, type: String = "oauth") {
        if (status !== expected || !client.active() || consumed || busy || checking || job != null ||
            keys != null || !expected.canLogin) return
        val owner = AgentWorkId()
        attempt = owner
        opened = null
        busy = true
        signedIn = false
        if (force) {
            // Device login can sign out the previous account before showing its first prompt.
            // Never restore the old detection result if this replacement fails or is cancelled.
            ignorePriorAccount = true
            status = null
        }
        error = null
        scope.launch {
            try {
                val result = client.start(force, provider, type)
                if (attempt === owner && client.active()) apply(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!client.active() || attempt !== owner) return@launch
                when ((failure as? DshRemoteException)?.code) {
                    "agent-backends/auth-already-signed-in" -> if (backend.id != "acp:pi") signedInNow() else refresh++
                    "agent-backends/auth-busy" -> refresh++
                    "agent-backends/auth-interactive-required" -> terminalOnly = true
                    else -> error = s.agentLoginFailed
                }
            } finally {
                if (attempt === owner) busy = false
            }
        }
    }
    fun cancel(expected: AgentLogin) {
        if (job !== expected || !client.active() || busy) return
        attempt = AgentWorkId()
        job = null
        code = ""
        busy = true
        scope.launch {
            try { client.cancel() } finally {
                busy = false
                if (ignorePriorAccount && client.active()) refresh++
            }
        }
    }
    fun submit(expected: AgentLogin, answer: String = code) {
        if (busy || job !== expected || !client.active() || answer.isBlank()) return
        val text = answer.trim()
        busy = true
        scope.launch {
            try {
                val result = client.update(expected, text)
                if (client.active() && job === expected) {
                    code = ""
                    apply(result)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (client.active() && job === expected) {
                    error = if ((failure as? DshRemoteException)?.code == "agent-backends/bad-request")
                        s.agentSignInGoogleCodeInvalid else s.agentLoginFailed
                }
                // A dropped reply is not permission to submit the code again. Poll for the outcome.
            } finally { busy = false }
        }
    }
    LaunchedEffect(refresh) {
        checking = true
        error = null
        val connected = providerDone
        providerDone = null
        if (checkKey) {
            checkKey = false
            val completeChoice = chooseAfterKey
            chooseAfterKey = false
            // Returning from the editor only counts if the same Host now reports an active key.
            val roster = try {
                AgentKeyStore(channel, backend.id) { client.active() && attempt === shown }.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!client.active() || attempt !== shown) return@LaunchedEffect
            keyReadFailed = roster == null
            keyActive = roster?.hasActiveKey() == true
            keyName = roster?.activeRow?.displayName
            if (keyActive && completeChoice && select != null) {
                checking = false
                choose(shown)
                return@LaunchedEffect
            }
        }
        try {
            val loaded = client.status()
            status = loaded
            if (loaded.running && client.adopt(loaded)) apply(loaded)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if ((failure as? DshRemoteException)?.code in setOf("agent-backends/unsupported", "agent-backends/unknown-op")) {
                terminalOnly = true
            } else error = s.agentLoginFailed
        } finally { checking = false }
        // A confirmed Pi connection is provider-scoped. A plain status read is never a choice.
        if (connected != null) choose(connected)
    }
    val waiting = job
    LaunchedEffect(waiting, busy) {
        if (waiting == null || busy) return@LaunchedEffect
        while (isActive && client.active() && job === waiting && !busy) {
            delay(2_000)
            if (!client.active() || job !== waiting || busy) break
            try {
                val result = client.update(waiting)
                if (job === waiting && !busy && client.active()) apply(result)
                break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: DshTransportException) {
                // Only the status read can be repeated.
            } catch (_: DshCarrierLostException) {
                // Keep the same login id after reconnect.
            } catch (_: Exception) {
                if (job === waiting && !busy && client.active()) {
                    error = s.agentLoginFailed
                    cancel(waiting)
                }
                break
            }
        }
    }
    val view = status
    val accountAuth = if (ignorePriorAccount) view?.account else agentKnownAccountAuth(
        backend,
        checked = view?.account,
        keyActive = keyActive || keyReadFailed || backend.activeChannel != null,
        justSignedIn = signedIn,
    )
    val authenticated = signedIn || accountAuth == "ok"
    val available = !checking && !busy && waiting == null && !consumed
    fun canLeaveForMethod() = client.active() && !consumed && shown === attempt && keys == null &&
        !busy && !checking && job == null && !switch
    fun openKeys() {
        if (!canLeaveForMethod()) return
        signedIn = false
        attempt = AgentWorkId()
        keys = attempt
    }
    BackHandler(onBack = back)
    val editor = keys
    if (editor != null) {
        AgentKeyPage(channel, backend.id, s, current = { keys === editor && client.active() },
            defaults = defaults, hostLabel = hostLabel) {
            if (keys === editor && client.active()) {
                keys = null
                checkKey = backend.id != "acp:pi"
                chooseAfterKey = checkKey && select != null
                status = null
                checking = true
                refresh++
            }
        }
        return
    }
    val route = if (channelLabel != null && onChannels != null && backend.id != "acp:pi") {
        key(refresh) { channelLabel(channel, backend.id) }
    } else null
    if (switch && view != null) DshConfirmDialog(
        title = s.agentSignInSwitchTitle,
        message = "$hostLabel\n\n" + s.agentSignInSwitchBody(backend.label),
        confirmLabel = s.agentSignInSwitchConfirm,
        confirmModifier = Modifier.testTag("agent-login-switch-confirm"),
        dismissLabel = s.commonCancel,
        onConfirm = {
            if (switch) {
                switch = false
                start(view, force = true, provider = choice)
            }
        },
        onDismiss = { switch = false },
    )
    val title = if (authenticated || !backend.offerSignIn) "${backend.label} · ${s.agentControlAccount}"
        else s.agentLoginTitle(backend.label)
    DshSettingsScaffold(title, Modifier.testTag("agent-login-page"),
        onNavigateBack = back, backContentDescription = s.commonBack,
        actions = {
            TextButton({
                if (canLeaveForMethod()) {
                    attempt = AgentWorkId()
                    status = null
                    signedIn = false
                    checkKey = backend.id in agentKeyBackends && backend.id != "acp:pi" && route == null
                    checking = true
                    refresh++
                }
            }, enabled = available) { Text(s.pluginsRefresh) }
        }) {
        if (busy || checking) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        item { DshSettingsRow(s.remoteHost, Modifier.testTag("agent-login-host"), subtitle = hostLabel) }
        if (backend.id == "acp:pi" && view != null && waiting == null) item {
            AgentProviderPicker(view, s, available, connect = { provider, type ->
                start(view, false, provider, type)
            }, disconnect = { provider ->
                if (client.active() && status === view && !busy && job == null) {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            status = client.disconnect(provider)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = s.agentProviderFailed
                        } finally { busy = false }
                    }
                }
            }, endpoints = { if (status === view) openKeys() })
        }
        if (backend.id != "acp:pi") item {
            DshSettingsSection(title = s.agentSignInMethods,
                footer = if (route == null && keyActive) s.agentApiKeyNewChatsOnly else null) {
                val hint = when {
                    checking -> s.agentLoginChecking
                    authenticated -> s.agentLoginSignedIn(backend.label)
                    accountAuth == "missing" -> s.agentSignInMissing
                    else -> s.agentSignInUnknown
                }
                DshSettingsRow(s.agentControlAccount, Modifier.testTag("agent-login-account"), subtitle = hint,
                    leading = { ChatGlyph(0xe0b9) }, enabled = available,
                    onClick = if (view?.canLogin == true && !terminalOnly && !authenticated) ({
                        start(view, force = false)
                    }) else null)
                if (view?.canLogin == true && !terminalOnly && authenticated) {
                    DshSettingsRow(s.agentSignInSwitchAccount, Modifier.testTag("agent-login-switch"),
                        enabled = available, onClick = {
                            if (available && client.active()) {
                                choice = null
                                switch = true
                            }
                        })
                }
                if (view != null && backend.id in setOf("acp:kiro", "acp:perch") && view.canLogin) {
                    view.providers.filter { it.id == "portal" || it.id == "github" }.forEach { alternative ->
                        DshSettingsRow(alternative.name, enabled = available, onClick = {
                            if (available && status === view && client.active()) {
                                if (!authenticated) start(view, false, alternative)
                                else {
                                    choice = alternative
                                    switch = true
                                }
                            }
                        })
                    }
                }
                if (onChannels != null && route != null) {
                    DshSettingsRow(s.channelSignInRow, Modifier.testTag("sign-in-channels"), subtitle = route,
                        enabled = available, onClick = {
                            if (canLeaveForMethod()) {
                                signedIn = false
                                attempt = AgentWorkId()
                                onChannels()
                            }
                        })
                } else if (backend.id in agentKeyBackends) {
                    val title = when (backend.id) {
                        "acp:agy" -> s.agentApiKeyUseGemini
                        else -> s.agentApiKeyUse
                    }
                    DshSettingsRow(title, Modifier.testTag("agent-login-keys"), subtitle = when {
                        keyReadFailed -> s.agentApiKeysLoadFailed
                        keyActive -> keyName?.let { s.agentApiKeysUses(it) } ?: s.agentAccountViaKey
                        backend.id == "acp:agy" -> s.agentApiKeyGeminiHint
                        backend.id == "claude" -> s.agentApiKeyClaudeHint
                        else -> s.agentApiKeyCodexHint
                    }, value = s.channelCurrent.takeIf { keyActive }, enabled = available, onClick = ::openKeys)
                }
            }
        }
        if (available && (terminalOnly || view != null && !view.canLogin) && command != null) item {
            DshSettingsSection(title = s.agentSignInTerminal, footer = s.agentSignInTerminalHint(backend.label)) {
                DshSettingsRow(command, leading = { ChatGlyph(0xe04d) }, value = s.commonCopy, onClick = {
                    if (client.active()) clipboard.setText(AnnotatedString(command))
                })
                if (onTerminal != null) DshSettingsRow(s.agentSignInTerminalRun,
                    Modifier.testTag("agent-login-terminal"), onClick = {
                        fun valid() = canLeaveForMethod() && status === view && (terminalOnly || view?.canLogin == false)
                        if (valid()) onTerminal(command, ::valid)
                    })
            }
        }
        if (onChoose != null && available) item {
            DshSettingsSection {
                DshSettingsRow(if (authenticated && backend.id != "acp:pi") s.agentsUse else s.agentBackendUseAnyway,
                    Modifier.testTag("agent-sign-in-use-anyway"), onClick = { choose(shown) })
            }
        }
        if (waiting != null) item {
            DshSettingsSection(title = if (waiting.state == "starting") s.agentLoginStarting else s.agentLoginEnterCode) {
                waiting.code?.let { deviceCode ->
                    DshSettingsRow(deviceCode, subtitle = s.agentLoginTapToCopy, onClick = {
                        if (job === waiting && client.active()) clipboard.setText(AnnotatedString(deviceCode))
                    })
                }
                waiting.page?.let { page ->
                    DshSettingsRow(s.agentLoginOpenPage, onClick = {
                        if (job === waiting && client.active()) runCatching { uris.openUri(page) }.onFailure {
                            Toast.makeText(context, s.stateLinkOpenFailed, Toast.LENGTH_SHORT).show()
                        }
                    })
                    if (backend.id == "acp:kiro") {
                        DshSettingsRow(s.commonCopy, subtitle = agentEndpointHost(page), onClick = {
                            if (job === waiting && client.active()) clipboard.setText(AnnotatedString(page))
                        })
                    }
                }
                val prompt = waiting.prompt
                val promptType = prompt?.text("type")
                prompt?.text("message")?.takeIf(String::isNotBlank)?.let { DshSettingsRow(it) }
                if (promptType == "select") {
                    waiting.options.forEach { (id, label) ->
                        DshSettingsRow(label, enabled = !busy, onClick = { submit(waiting, id) })
                    }
                } else if (waiting.paste || prompt != null) {
                    val plainCallback = backend.id == "acp:kiro" && waiting.paste
                    OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .testTag("agent-login-code"), enabled = !busy, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        placeholder = { Text(if (plainCallback) "http://localhost:…/oauth/callback?code=…" else s.agentAuthInputHint) })
                    DshSettingsRow(s.agentAuthSubmit, enabled = !busy && code.isNotBlank(), onClick = { submit(waiting) })
                }
                DshSettingsRow(s.commonCancel, Modifier.testTag("agent-login-cancel"),
                    enabled = !busy, onClick = { cancel(waiting) })
            }
        }
        error?.let { reason -> item {
            DshSettingsSection { DshSettingsRow(reason, danger = true, value = s.commonRetry.takeIf { available },
                onClick = if (!available) null else ({ if (client.active()) refresh++ })) }
        } }
    }
}
