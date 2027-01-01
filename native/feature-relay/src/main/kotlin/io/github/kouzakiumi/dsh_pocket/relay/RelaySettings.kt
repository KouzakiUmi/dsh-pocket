// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.noise.identityFingerprint
import io.github.kouzakiumi.dsh_pocket.qr.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus

@Composable
fun RelaySettings(
    strings: L10n,
    onBack: () -> Unit,
    localCarrier: DshCarrier? = null,
    localOrigin: String? = null,
    initialHost: String? = null,
    onConnected: (RelaySession) -> Boolean,
) {
    val presenter = rememberRelayPresenter(strings, localCarrier, localOrigin, onConnected)
    key(presenter) { RelayScreen(strings, presenter, initialHost, onBack) }
}

@Composable
internal fun rememberRelayPresenter(
    strings: L10n, localCarrier: DshCarrier?, localOrigin: String?, onConnected: (RelaySession) -> Boolean,
): RelayPresenter {
    val context = LocalContext.current
    val connected by rememberUpdatedState(onConnected)
    val scope = rememberCoroutineScope()
    val presenter = remember(context, localCarrier, localOrigin, strings) {
        val app = context.applicationContext
        @Suppress("DEPRECATION")
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
            ?.substringBefore('+')?.takeIf { it.isNotBlank() } ?: "0.1.0"
        RelayPresenter(
            scope + Dispatchers.Main.immediate, FlutterSharedPrefsStore(app), FlutterSecureSecretStore(app), version,
            PairingAccount(localCarrier, localOrigin, version, strings.locale.tag),
            openBrowser = { url ->
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: Exception) {
                    throw RelayFailure("OAUTH_PROVIDER_UNAVAILABLE")
                }
            },
            dial = { account, host, compact ->
                connectRelay(account, host, compact, preferredPaths(app)) { receive, failed ->
                    AndroidDataPeer(app, receive, failed)
                }
            },
            connected = { connected(it) },
        )
    }
    return presenter
}

internal fun String.display() = filterNot {
    it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' || it == '\u200f'
}.take(128)

@Composable
internal fun RelayScreen(s: L10n, page: RelayPresenter, initialHost: String? = null, onBack: () -> Unit) {
    DisposableEffect(page) { onDispose { page.dispose() } }
    LaunchedEffect(page) { page.restoreHost(initialHost) }
    val scan = rememberQrScanner(page::scan) { page.reportError("SCAN_FAILED") }
    val picture = rememberQrImagePicker(page::scan) { page.reportError("IMAGE_FAILED") }
    var email by remember(page.origin) { mutableStateOf("") }
    val enabled = !page.busy && page.selected
    fun back() {
        if (page.busy || page.prompt != null) page.cancel() else onBack()
    }
    BackHandler { back() }
    DshSettingsScaffold(
        title = s.remoteManageHosts,
        modifier = Modifier.testTag("relay-screen").imePadding(),
        onNavigateBack = ::back,
        backContentDescription = s.commonBack,
        bottomBar = {
            if (page.busy || page.error != null) {
                Surface(color = if (page.error != null) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                        if (page.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(page.error?.let { s.relayError(it) } ?: when (page.operation) {
                                Operation.Browser -> s.remoteBrowserSignInPending
                                Operation.Pair -> s.remotePairClaiming
                                Operation.Resolve -> s.remotePairReading
                                Operation.Connect -> s.remoteConnecting
                                else -> s.stateLoading
                            }, Modifier.weight(1f).testTag("relay-notice"))
                            if (page.busy) {
                                TextButton(onClick = page::cancel) { Text(s.commonCancel) }
                            } else if (page.retryableError) {
                                TextButton(onClick = page::restore, modifier = Modifier.testTag("relay-error-action")) {
                                    Text(s.commonRetry)
                                }
                            } else {
                                TextButton(onClick = page::dismissError, modifier = Modifier.testTag("relay-error-action")) {
                                    Text(s.commonClose)
                                }
                            }
                        }
                    }
                }
            }
        },
    ) {
        item {
            DshSettingsSection(title = s.remotePairServer, footer = s.remoteNetworkAutomatic) {
                OutlinedTextField(
                    value = page.server, onValueChange = { if (it.length <= 2048) page.server = it },
                    modifier = Modifier.fillMaxWidth().padding(16.dp).testTag("relay-server"),
                    label = { Text(s.remoteServerAddress) }, singleLine = true, enabled = !page.busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (!page.selected) DshSettingsRow(s.remoteUseServer, enabled = !page.busy,
                    modifier = Modifier.testTag("relay-select-server"),
                    onClick = { page.selectServer(page.server) })
                if (page.server != DEFAULT_SERVER) DshSettingsRow(s.remoteRestoreServer, enabled = !page.busy,
                    onClick = { page.selectServer(DEFAULT_SERVER) })
            }
        }
        if (page.selected) {
            val user = page.user
            if (user == null) {
                item {
                    DshSettingsSection(title = s.remoteRelaySignInTitle, footer = s.remoteRelaySignInHelp) {
                        DshSettingsRow(s.remoteBrowserSignIn, enabled = enabled, onClick = page::discover)
                        page.providers.forEach { provider ->
                            DshSettingsRow(s.remoteSignInWithProvider(provider.name.display()), enabled = enabled,
                                onClick = { page.browser(provider) })
                        }
                        OutlinedTextField(
                            value = email, onValueChange = { if (it.length <= 320) email = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("relay-email"),
                            label = { Text(s.remoteEmail) }, singleLine = true, enabled = enabled,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        )
                        DshSettingsRow(s.commonSignIn, subtitle = s.remotePassword, enabled = enabled && email.isNotBlank(),
                            modifier = Modifier.testTag("relay-password-login"),
                            onClick = { page.prompt = RelayPrompt.Password(email.trim()) })
                    }
                }
            } else {
                item {
                    DshSettingsSection(title = user.account.display(), footer = s.remoteRelaySwitchWarning) {
                        DshSettingsRow(s.remoteRefreshHosts, enabled = enabled, onClick = page::restore)
                        DshSettingsRow(s.remoteSignOut, enabled = enabled, danger = true, onClick = {
                            page.prompt = RelayPrompt.SignOut
                        })
                        if (page.hosts.isEmpty() && !page.busy && page.error == null) {
                            DshSettingsRow(s.remoteNoHosts, subtitle = s.remoteRelaySetupHelp)
                        }
                    }
                }
                items(page.hosts, key = { it.id }) { host ->
                    DshSettingsSection {
                        DshSettingsRow(host.name.display(), subtitle = if (host.online) s.remoteOnline else s.remoteOffline,
                            enabled = enabled, onClick = { page.inspect(host) })
                        if (host.pinned) DshSettingsRow(s.remoteHostFingerprint, value = s.remoteReset, enabled = enabled,
                            onClick = { page.prompt = RelayPrompt.Reset(host.id) })
                    }
                }
            }
            item {
                DshSettingsSection(title = s.remotePairTitle, footer = s.remotePairNeedsDeepSeekBody) {
                    if (page.profile == null) {
                        DshSettingsRow(s.engineAccountSignInDeepSeek,
                            modifier = Modifier.testTag("relay-local-auth"),
                            subtitle = if (page.local.available) s.remotePairScanHint else s.remoteSwitchToPhone,
                            enabled = enabled && page.local.available, onClick = page::authorizeLocal)
                    } else {
                        DshSettingsRow(s.remotePairSystemScan, subtitle = s.remotePairScanHint,
                            enabled = enabled, onClick = scan)
                        DshSettingsRow(s.remotePairFromImage, enabled = enabled, onClick = picture)
                        DshSettingsRow(s.remotePairPasteLink, modifier = Modifier.testTag("relay-paste"),
                            enabled = enabled, onClick = { page.prompt = RelayPrompt.Paste })
                    }
                }
            }
            item {
                DshSettingsSection(footer = s.remoteCompactHistoryHint) {
                    DshSettingsSwitchRow(s.remoteCompactHistory, page.compact, page::toggleCompact,
                        modifier = Modifier.testTag("relay-compact"), enabled = enabled)
                }
            }
        }
    }
    page.progress?.let { PairingCode(s, it, page::cancel) }
    RelayDialogs(s, page)
}

@Composable
internal fun RelayDialogs(s: L10n, page: RelayPresenter) {
    val dismiss = { page.prompt = null }
    when (val dialog = page.prompt) {
        null -> Unit
        is RelayPrompt.Password, RelayPrompt.Paste -> {
            val login = dialog as? RelayPrompt.Password
            DshSecretInputDialog(
                title = if (login != null) s.remoteRelaySignInTitle else s.remotePairPasteLink,
                label = if (login != null) s.remotePassword else s.remotePairPasteLink,
                message = if (login != null) page.origin + "\n" + login.email.display() else s.remotePairScanHint,
                confirmLabel = if (login != null) s.commonSignIn else s.commonContinue,
                dismissLabel = s.commonCancel,
                showSecretContentDescription = s.activitySecretShow, hideSecretContentDescription = s.activitySecretHide,
                onConfirm = { if (login != null) page.login(login.email, it) else page.scan(it) },
                onDismiss = dismiss, inputTag = "relay-private-input",
            )
        }
        RelayPrompt.SignOut -> DshConfirmDialog(
            s.remoteRelaySignOutTitle, s.remoteRelaySignOutBody, s.remoteSignOut, s.commonCancel,
            page::logout, dismiss, destructive = true,
        )
        is RelayPrompt.Reset -> DshConfirmDialog(
            s.remoteHostKeyResetTitle, s.remoteHostKeyResetBody, s.remoteReset, s.commonCancel,
            { page.reset(dialog.id) }, dismiss, destructive = true,
        )
        is RelayPrompt.Scan -> {
            val other = dialog.code.server != page.origin
            DshConfirmDialog(s.remotePairServer,
                if (other) s.remotePairOtherServerBody(dialog.code.server) else dialog.code.server,
                if (other) s.remotePairSwitchServer else s.commonContinue,
                s.commonCancel, { page.resolve(dialog.code) }, dismiss)
        }
        is RelayPrompt.Offer -> {
            val offer = dialog.offer
            DshConfirmDialog(s.remotePairConfirmTitle,
                listOf(offer.host.name.display(), offer.server, s.remotePairFingerprintHint, offer.host.fingerprint)
                    .joinToString("\n\n"),
                s.remotePairConfirm, s.remotePairNotThis, { page.pair(offer) }, dismiss)
        }
        is RelayPrompt.Pin -> {
            val host = dialog.host
            val name = host.device.name.display()
            val fingerprint = identityFingerprint(host.device.key).chunked(4).joinToString(" ")
            val label = when {
                host.changed -> s.remoteRelayKeyChangedBody(name)
                host.pinnedKey == null -> s.remoteRelayKeyFirstBody(name)
                else -> s.remoteQuotedHostName(name)
            }
            DshConfirmDialog(
                if (host.changed) s.remoteHostKeyChangedTitle else s.remoteHostKeyTrustTitle,
                "$label\n\n$fingerprint\n\n${s.remoteRelaySwitchWarning}",
                if (host.changed) s.remoteReset else s.remoteHostKeyTrustConnect, s.commonCancel,
                { if (host.changed) page.prompt = RelayPrompt.Reset(host.device.id) else page.connect(host) },
                dismiss, destructive = host.changed,
            )
        }
    }
}

@Composable
private fun PairingCode(s: L10n, state: PairingProgress, cancel: () -> Unit) {
    var left by remember(state) { mutableLongStateOf((state.expires - System.currentTimeMillis()) / 1000L) }
    LaunchedEffect(state) {
        while (left > 0L && !state.approved) {
            delay(1000L)
            left = (state.expires - System.currentTimeMillis()) / 1000L
        }
    }
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, dismissOnClickOutside = false),
        onDismissRequest = cancel, title = { Text(s.remotePairCodeTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    state.approved -> Text(s.remotePairApproved)
                    left <= 0L -> Text(s.remotePairCodeExpired)
                    else -> {
                        Text(state.code.orEmpty().chunked(4).joinToString(" "),
                            style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Monospace)
                        Text(s.remotePairCodeHint)
                        Text(s.remotePairOneAttempt)
                        Text(s.remotePairWaiting("%d:%02d".format(left / 60, left % 60)))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = cancel) { Text(s.commonCancel) } },
    )
}

internal fun L10n.relayError(code: String): String = when (code) {
    "HOST_OFFLINE" -> remoteErrHostOffline
    "ACCOUNT_AUTH_REQUIRED", "TOKEN_EXPIRED", "AUTH_INVALID", "DEVICE_REVOKED" -> remoteErrRelaySignInExpired
    "CONNECTION_REPLACED" -> remoteErrConnectionReplaced
    "CONNECTION_REJECTED", "PERMISSION_DENIED" -> remoteErrHostRejected
    "MEMBERSHIP_REQUIRED", "DEVICE_NOT_FOUND", "DEVICE_OWNERSHIP_REQUIRED" -> remoteErrHostNotOwned
    "LOGIN_EXPIRED" -> remoteErrSignInTimeout
    "HARNESS_VERSION_INCOMPATIBLE", "CAPABILITY_NOT_SUPPORTED", "UNSUPPORTED_VERSION" -> remoteErrVersionIncompatible
    "PEER_IDENTITY_MISMATCH" -> remoteErrIdentityKeyChanged
    "INVALID_SERVER" -> remoteErrInvalidServer
    "OAUTH_PROVIDER_UNAVAILABLE" -> remoteErrBrowserSignInUnsupported
    "EMAIL_PASSWORD" -> remoteErrEmailPassword
    "RATE_LIMITED" -> remoteErrTooManyRequests
    "SAVE_FAILED" -> commonSaveFailedRetry
    "SECRETS_UNREADABLE" -> harmonyCredentialsUnreadable
    "LOCAL_REQUIRED" -> remotePairNeedsDeepSeek
    "SCAN_FAILED" -> remotePairScannerFailed
    "IMAGE_FAILED" -> remotePairImageNoCode
    "PAIRING_SCAN_INVALID" -> remotePairErrInvalidCode
    "PAIRING_UNSUPPORTED" -> remotePairErrUnsupported
    "PAIRING_SERVER_MISMATCH" -> remotePairErrOtherServer
    "PAIRING_EXPIRED", "PAIRING_NOT_FOUND", "PAIRING_CLOSED" -> remotePairErrExpired
    "PAIRING_CANCELLED" -> remotePairErrCancelled
    "PAIRING_ACCOUNT_CONFLICT" -> remotePairErrAccountConflict
    "PAIRING_DEVICE_CONFLICT", "PAIRING_IDENTITY_MISMATCH" -> remotePairErrIdentity
    "PAIRING_CODE_REJECTED" -> remotePairErrCodeRejected
    "PAIRING_PIN_SAVE_FAILED" -> remotePairErrPinSave
    else -> remoteErrRemoteConnection
}
