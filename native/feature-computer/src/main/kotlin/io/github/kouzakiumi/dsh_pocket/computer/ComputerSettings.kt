package io.github.kouzakiumi.dsh_pocket.computer

import android.os.Build
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import io.github.kouzakiumi.dsh_pocket.core.design.DshConfirmDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshMultilineTextDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSecretInputDialog
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSecureSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStoreException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.noise.NoiseSessionError
import io.github.kouzakiumi.dsh_pocket.qr.rememberQrImagePicker
import io.github.kouzakiumi.dsh_pocket.qr.rememberQrScanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Directory metadata only. The pairing offer and installation identity stay out of shell state. */
data class ComputerBookmark(val id: String, val name: String, val address: String?)

private fun computerStore(context: Context): ComputerStore {
    val app = context.applicationContext
    return ComputerStore(FlutterSharedPrefsStore(app), FlutterSecureSecretStore(app))
}

private fun computerConnector(store: ComputerStore) =
    ComputerConnector(store, computerLabel(Build.MODEL.orEmpty()).take(64).ifEmpty { "DSH Pocket" })

/**
 * Connect only to the Agent Host of a saved Desktop. A missing bookmark or a declined
 * handoff returns false. If accepted, the caller owns the forward, observes [ComputerForward.lost]
 * and must close it after retiring its [agentCarrier]. Failure before the handoff releases it here.
 */
suspend fun connectHiveComputer(
    context: Context,
    id: String,
    onConnected: (ComputerForward) -> Boolean,
): Boolean {
    val connector = withContext(Dispatchers.IO) { computerConnector(computerStore(context)) }
    return connector.connectHive(id, onConnected)
}

/** An explicit "Open conversation" changes the active host through the usual paired login. */
suspend fun selectHiveComputer(
    context: Context, id: String, onConnected: (ComputerForward) -> Boolean,
): Boolean {
    val (connector, paired) = withContext(Dispatchers.IO) {
        val store = computerStore(context)
        computerConnector(store) to store.all().singleOrNull { it.id == id }
    }
    return connector.connect(paired ?: return false, onConnected = onConnected)
}

suspend fun computerBookmarks(context: Context): List<ComputerBookmark> = withContext(Dispatchers.IO) {
    computerStore(context).all().map {
        ComputerBookmark(it.id, it.name, it.addresses.firstOrNull())
    }
}

@Composable
fun ComputerSettings(strings: L10n, onBack: () -> Unit, onConnected: (ComputerForward) -> Boolean) {
    ComputerSettings(strings, null, onBack, onConnected = onConnected)
}

/** A deep link is an untrusted offer and always goes through the same confirmation as a QR scan. */
@Composable
fun ComputerSettings(
    strings: L10n,
    initialLink: String?,
    onBack: () -> Unit,
    initialHost: String? = null,
    editOnly: Boolean = false,
    onConnected: (ComputerForward) -> Boolean,
) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { computerStore(context) }
    val connector = remember(store) { computerConnector(store) }
    ComputerPanel(strings, initialLink, store, onBack, initialHost, editOnly) { computer, pair ->
        connector.connect(computer, pair, onConnected)
    }
}

private enum class Edit { NAME, ADDRESSES, REMOVE }

@Composable
internal fun ComputerPanel(
    strings: L10n,
    initialLink: String?,
    store: ComputerStore,
    onBack: () -> Unit,
    initialHost: String? = null,
    editOnly: Boolean = false,
    connect: suspend (PairedComputer, String?) -> Boolean,
) {
    val scope = rememberCoroutineScope()
    val currentConnect by rememberUpdatedState(connect)
    var computers by remember(store) { mutableStateOf<List<PairedComputer>?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableStateOf(0) }
    var offer by remember { mutableStateOf<ComputerOffer?>(null) }
    var editing by remember { mutableStateOf<Pair<Edit, PairedComputer>?>(null) }
    var editError by remember { mutableStateOf<String?>(null) }
    var paste by remember { mutableStateOf(false) }
    val enabled = !loading && task == null && computers != null

    fun present(value: String) {
        if (editOnly) return
        val parsed = ComputerOffer.parse(value)
        problem = if (parsed == null) strings.computerPairErrNotLink else null
        offer = parsed
    }

    LaunchedEffect(store, reload) {
        loading = true
        try {
            computers = withContext(Dispatchers.IO) { store.all() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            computers = null
            problem = strings.remoteErrRefreshHosts
        } finally {
            loading = false
        }
    }
    LaunchedEffect(initialLink) {
        if (initialLink != null) {
            task?.cancel()
            editing = null
            paste = false
            present(initialLink)
        }
    }

    fun perform(computer: PairedComputer, pairing: Boolean, action: suspend () -> Unit) {
        if (!enabled || task != null) return
        problem = null
        task = scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.LAZY) {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                problem = strings.connectionProblem(computer.name, pairing, error)
            } finally {
                task = null
                reload++
            }
        }
        task?.start()
    }

    fun dial(computer: PairedComputer, pair: String? = null) {
        if (editOnly) return
        perform(computer, pair != null) {
            if (!currentConnect(computer, pair)) problem = strings.commonConnectionFailed
        }
    }

    var restored by remember(store) { mutableStateOf(false) }
    LaunchedEffect(computers, loading, initialLink) {
        if (initialLink != null) restored = true
        if (!restored && enabled) {
            restored = true
            computers?.singleOrNull { it.id == initialHost }?.let {
                if (editOnly) editing = Edit.NAME to it else dial(it)
            }
        }
    }

    val scan = rememberQrScanner(
        onCode = { if (enabled) present(it) },
        onError = { problem = strings.remotePairScannerFailed },
    )
    val photo = rememberQrImagePicker(
        onCode = { if (enabled) present(it) },
        onError = { problem = strings.remotePairImageNoCode },
    )
    val leave = {
        task?.cancel()
        onBack()
    }
    BackHandler(onBack = leave)
    val rows = computers.orEmpty().filter { !editOnly || it.id == initialHost }
    LaunchedEffect(editOnly, enabled, rows) {
        if (editOnly && enabled && rows.isEmpty()) onBack()
    }
    DshSettingsScaffold(
        title = strings.computerSectionTitle,
        onNavigateBack = leave,
        backContentDescription = strings.commonBack,
    ) {
        if (loading || task != null) item("progress") {
            DshSettingsSection {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (task != null) {
                    DshSettingsRow(
                        title = strings.remoteConnecting, value = strings.commonCancel,
                        modifier = Modifier.testTag("computer.cancel"), onClick = { task?.cancel() },
                    )
                } else DshSettingsRow(title = strings.remoteLoading)
            }
        }
        problem?.let { message ->
            item("problem") {
                DshSettingsSection(Modifier.testTag("computer.problem")) {
                    Text(message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                    if (computers == null && !loading) {
                        TextButton(onClick = { problem = null; reload++ }) { Text(strings.commonRetry) }
                    }
                }
            }
        }
        if (!editOnly) item("pair") {
            DshSettingsSection(title = strings.remotePairTitle, footer = strings.computerPairHint) {
                DshSettingsRow(
                    strings.computerPairEntry, Modifier.testTag("computer.scan"),
                    subtitle = strings.computerPairSubtitle, enabled = enabled, onClick = scan,
                )
                DshSettingsRow(
                    strings.remotePairFromImage, Modifier.testTag("computer.photo"), enabled = enabled, onClick = photo,
                )
                DshSettingsRow(
                    strings.remotePairPasteLink, Modifier.testTag("computer.paste"),
                    enabled = enabled, onClick = { paste = true },
                )
            }
        }
        items(rows, key = { it.id }) { computer ->
            DshSettingsSection(title = computer.name) {
                if (!editOnly) DshSettingsRow(
                    strings.phoneDndConnect,
                    Modifier.testTag("computer.connect.${computer.id}"),
                    subtitle = computer.addresses.firstOrNull(),
                    enabled = enabled && computer.addresses.isNotEmpty(), onClick = { dial(computer) },
                )
                DshSettingsRow(strings.remotePairFingerprint, subtitle = computer.fingerprint)
                DshSettingsRow(
                    strings.commonRename, Modifier.testTag("computer.rename.${computer.id}"),
                    enabled = enabled, onClick = { editing = Edit.NAME to computer },
                )
                DshSettingsRow(
                    strings.computerPairAddress, Modifier.testTag("computer.address.${computer.id}"),
                    enabled = enabled, onClick = { editing = Edit.ADDRESSES to computer },
                )
                DshSettingsRow(
                    strings.computerRemove, Modifier.testTag("computer.remove.${computer.id}"),
                    danger = true, enabled = enabled, onClick = { editing = Edit.REMOVE to computer },
                )
            }
        }
    }
    if (paste) DshSecretInputDialog(
        title = strings.remotePairPasteLink,
        confirmLabel = strings.commonContinue, dismissLabel = strings.commonCancel,
        showSecretContentDescription = strings.activitySecretShow,
        hideSecretContentDescription = strings.activitySecretHide,
        inputTag = "computer.link",
        onConfirm = { paste = false; present(it) },
        onDismiss = { paste = false },
    )
    offer?.let { proposed ->
        if (enabled) ConfirmComputer(
            strings, proposed.computer,
            onDismiss = {
                offer = null
                // Consume an inbound link when the user declines. Rotation must not
                // resurrect the same one-time pairing request from the shell.
                if (initialLink != null) onBack()
            },
            onConfirm = {
                offer = null
                dial(proposed.computer, proposed.secret)
            },
        )
    }
    editing?.let { (edit, computer) ->
        val dismiss = { editing = null; editError = null }
        if (edit == Edit.REMOVE) {
            DshConfirmDialog(
                strings.computerRemoveTitle(computer.name), strings.computerRemoveBody,
                strings.computerRemove, strings.commonCancel,
                onConfirm = {
                    dismiss()
                    perform(computer, false) { withContext(Dispatchers.IO) { store.forget(computer) } }
                },
                onDismiss = dismiss, modifier = Modifier.testTag("computer.remove.confirm"), destructive = true,
            )
        } else {
            val rename = edit == Edit.NAME
            DshMultilineTextDialog(
                title = if (rename) strings.computerRename else strings.computerPairAddress,
                confirmLabel = strings.commonSave, dismissLabel = strings.commonCancel,
                initialValue = if (rename) computer.name else computer.addresses.joinToString("\n"),
                minLines = 1, maxLines = if (rename) 1 else 8, maxLength = if (rename) 96 else 4096,
                inputTag = "computer.edit", errorText = editError, allowEmpty = false,
                onConfirm = { input ->
                    val name = computerLabel(input)
                    val updated = input.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    if (rename && name.isBlank()) editError = strings.commonName
                    else if (!rename && (updated.size !in 1..16 || updated.any { GatewayAddress.parse(it) == null })) {
                        editError = strings.remoteErrInvalidServer
                    } else {
                        val next = if (rename) computer.copy(name = name) else computer.copy(addresses = updated)
                        dismiss()
                        perform(computer, false) { withContext(Dispatchers.IO) { store.remember(next, pairing = false) } }
                    }
                },
                onDismiss = dismiss,
            )
        }
    }
}

private val PairedComputer.fingerprint: String get() = id.uppercase().chunked(4).joinToString(" ")

@Composable
private fun ConfirmComputer(strings: L10n, computer: PairedComputer, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        title = { Text(strings.remotePairConfirmTitle) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(computer.name, style = MaterialTheme.typography.titleMedium)
                Text(strings.remotePairFingerprint)
                Text(computer.fingerprint, style = MaterialTheme.typography.titleMedium)
                Text(strings.computerPairAddress)
                Text(computer.addresses.joinToString("\n"))
                Text(strings.computerPairHint, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag("computer.confirm")) {
                Text(strings.remotePairConfirm)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("computer.decline")) {
                Text(strings.commonCancel)
            }
        },
    )
}

private fun L10n.connectionProblem(name: String, pairing: Boolean, e: Exception): String = when (e) {
    is SecretStoreException -> remoteErrKeyUnreadable
    is NoiseSessionError -> if (e.code == "INVALID_KEY") remoteErrKeyUnreadable else remotePairErrIdentity
    is DshHttpException -> if (e.requiresSignIn) remoteErrDshTokenRejected else remoteErrDshSignIn
    is DshException -> remoteErrDshSignIn
    is ComputerFailure -> when (e.code) {
        "identity" -> remotePairErrIdentity
        "changed" -> remoteErrConnectionReplaced
        "storage" -> commonSaveFailedRetry
        "expired" -> computerPairErrExpired
        "unknown" -> if (pairing) computerPairErrRefused else computerErrUnknown(name)
        "version" -> computerErrVersion(name)
        "refused" -> if (pairing) computerPairErrRefused else remoteErrHostRejected
        else -> if (pairing) computerPairErrUnreachable else computerErrUnreachable(name)
    }
    else -> commonConnectionFailed
}
