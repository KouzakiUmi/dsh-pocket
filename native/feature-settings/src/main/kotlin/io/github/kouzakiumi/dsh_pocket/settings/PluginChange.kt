package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

internal enum class PluginChangeStage {
    Verifying,
    Checking,
    RemovingOld,
    Installing,
    Waiting,
}

/** The source and the inventory row belong to the user's confirmation. */
internal data class PluginChange(
    val before: PluginBundle?, val entry: MarketEntry?, val imported: LocalPluginInstall? = null,
) {
    init { require(imported == null || (entry == null && before == null)) }
    val name = imported?.archive?.name ?: entry?.name ?: requireNotNull(before).name
    val updating = before?.installed == true && entry != null
    val removing = entry == null && imported == null
    val allowed = when {
        removing -> before?.canRemove == true && validPluginName(name)
        imported != null -> !dshUploadModule(name)
        else -> entry?.allowsInstall(before) == true
    }

    suspend fun apply(
        gateway: CarrierPluginSettingsGateway, approved: List<String>, requestId: String,
        installing: (String) -> Unit = {},
        onStage: (PluginChangeStage) -> Unit = {},
        integrity: suspend (String, String) -> String? = ::npmIntegrity,
    ): PluginOperationResult {
        check(allowed && gateway.canInstall())
        // Public npm metadata, checked before an update removes anything. pnpm verifies its own download.
        entry?.integrity?.let { expected ->
            onStage(PluginChangeStage.Verifying)
            val reported = try {
                integrity(name, entry.version)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { null }
            if (reported != expected) throw VerificationFailed(reported != null)
        }
        onStage(PluginChangeStage.Checking)
        val active = gateway.listBundles().singleOrNull { it.name == name }
        if (imported != null) {
            if (active != null && (active.installed || active.availability != "missing" || active.official)) {
                throw AlreadyInstalled()
            }
            check(imported.current())
        } else if (before != active) throw InventoryChanged()
        if (active?.installed == true) {
            check(gateway.canInstall())
            onStage(PluginChangeStage.RemovingOld)
            val removed = PluginOperationResult.fromJson(gateway.call(
                CarrierPluginSettingsGateway.EP_REMOVE,
                buildJsonObject { put("name", name) }, 10.minutes,
            ))
            if (entry == null || !removed.succeeded) return removed
        }
        val pin = imported?.let { MarketTarget(it.archive.version, it.archive.specFor(it.direct)) }
            ?: requireNotNull(entry).target
        val options = buildJsonObject {
            put("spec", pin.spec)
            putJsonObject("options") {
                put("requestId", requestId)
                put("saveExact", true)
                put("enabled", true)
                pin.registry?.let { put("registry", it) }
                if (approved.isNotEmpty()) putJsonArray("approvedBuilds") { approved.forEach { add(it) } }
            }
        }
        onStage(PluginChangeStage.Installing)
        installing(requestId)
        // A lost response or a cancelled UI cannot prove pnpm no longer needs the archive.
        imported?.retain = true
        val value = try {
            gateway.call(CarrierPluginSettingsGateway.EP_INSTALL, options, 30.minutes)
        } catch (e: DshException) {
            if (e is DshRemoteException) throw e
            // A lost reply must never replay an install.
            onStage(PluginChangeStage.Waiting)
            gateway.call("pluginManager/waitForInstall", buildJsonObject { put("requestId", requestId) }, 30.minutes)
        }
        val result = PluginOperationResult.fromJson(value)
        if (imported != null && value is JsonObject) {
            imported.retain = result.succeeded || result.application == PluginApplication.Unknown ||
                value["bundle"]?.let { it != JsonNull } == true || result.pendingBuilds.isNotEmpty()
        }
        return result
    }
}

internal fun L10n.pluginChangeStageMessage(
    stage: PluginChangeStage?,
    removing: Boolean,
    stopping: Boolean,
): String = when {
    stopping -> statePluginCancelling
    removing -> when (stage) {
        PluginChangeStage.Checking -> stateLoading
        else -> statePluginRemoving
    }
    else -> when (stage) {
        PluginChangeStage.Verifying -> marketVerifying
        PluginChangeStage.Checking -> stateLoading
        PluginChangeStage.RemovingOld -> statePluginRemoving
        PluginChangeStage.Installing -> statePluginInstalling
        PluginChangeStage.Waiting -> statePluginResultPending
        null -> pluginsInstalling
    }
}

private class VerificationFailed(val mismatch: Boolean) : Exception()
private class InventoryChanged : Exception()
internal class AlreadyInstalled : Exception()

internal fun L10n.flagDescription(flag: String) = when (flag) {
    "install-scripts" -> marketFlagInstallScriptsBody
    "native-code" -> marketFlagNativeCodeBody
    "shell" -> marketFlagShellBody
    "network" -> marketFlagNetworkBody
    "filesystem" -> marketFlagFilesystemBody
    "obfuscated" -> marketFlagObfuscatedBody
    "not-adapted" -> marketFlagNotAdaptedBody
    else -> "$flag · $marketFlagOtherBody"
}

@Composable
internal fun PluginPrompt(
    title: String, message: String, confirm: String?, cancel: String,
    onConfirm: () -> Unit, onDismiss: () -> Unit, busy: Boolean = false, onStop: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title, maxLines = 3) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))
                Text(message)
            }
        },
        confirmButton = {
            if (confirm != null && !busy) Button(onClick = onConfirm) { Text(confirm) }
        },
        dismissButton = {
            if (!busy || onStop != null) TextButton(onClick = onStop ?: onDismiss) { Text(cancel) }
        },
    )
}

@Composable
internal fun PluginChangeDialog(
    change: PluginChange, strings: L10n, local: Boolean, blocked: String?,
    gateway: CarrierPluginSettingsGateway, reload: () -> Unit,
    restart: (suspend () -> Unit)? = null,
    beforeChange: (suspend () -> Unit)? = null, onDismiss: () -> Unit,
) = with(strings) {
    val scope = rememberCoroutineScope()
    val host = if (local) pluginsThisDevice else commonRemoteHost
    val plugin = change.entry
    var busy by remember { mutableStateOf(false) }
    var stage by remember { mutableStateOf<PluginChangeStage?>(null) }
    var running by remember { mutableStateOf<String?>(null) }
    var stopping by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<String?>(null) }
    var needsRestart by remember { mutableStateOf(false) }
    var builds by remember { mutableStateOf(emptyList<String>()) }
    val approving = builds.isNotEmpty()
    val archive = change.imported?.archive
    val writable = change.allowed && blocked == null && (archive == null || local && change.imported?.current?.invoke() == true)
    val label = when {
        change.removing -> pluginsUninstall
        plugin == null -> commonInstall
        change.updating -> commonUpdate
        plugin.risk == "high" || plugin.risk == "medium" -> marketRiskConfirmAction
        else -> commonInstall
    }
    val confirmation = when {
        approving -> "$pluginsBuildScriptPackages\n${builds.joinToString("\n")}\n\n${pluginsBuildScriptWarning(host)}"
        archive != null -> pluginsImportLocalConfirm(archive.name, archive.version)
        plugin == null -> pluginsUninstallExplanation(host)
        else -> buildList {
            add(pluginsInstallHost(host) + " · " + commonEnable)
            add("$pluginsSource · ${plugin.target.registry ?: if (plugin.target.spec.startsWith("git+")) "Git" else "npm"}")
            add(plugin.target.spec)
            if (plugin.risk == "high") add(marketRiskHigh)
            if (plugin.risk == "medium") add(marketRiskMedium)
            add(if (local) pluginsPermissionLocalTrusted else pluginsPermissionRemoteTrusted)
            for (flag in plugin.flags) add("• ${flagDescription(flag)}")
            if (plugin.flags.isNotEmpty()) add(marketChecksNote)
            if (change.updating && change.allowed) {
                add(pluginsUpdateVersionWarning(change.before?.version.orEmpty(), plugin.version))
            }
            if (plugin.version in plugin.withdrawn) add(marketBlockedTitle)
            change.before?.version?.takeIf { it in plugin.withdrawn }?.let { add(marketBlockedMessage(it)) }
            plugin.needsApp?.let { add(marketNeedsApp(it)) }
            if (!plugin.sourceReady) add(marketSectionFailed)
            if (blocked != null) add(blocked)
            if (plugin.summary.isNotBlank()) add(plugin.summary)
        }.joinToString("\n\n")
    }
    var undoWindow by remember(change, gateway) { mutableStateOf(false) }
    fun submit() {
        if (!busy && writable && outcome == null) {
            busy = true
            stage = null
            scope.launch {
                val approved = builds
                builds = emptyList()
                try {
                    // A blocked update has already removed its old copy. Never remove again on approval.
                    val action = if (approving && change.updating) change.copy(before = null) else change
                    if (!approving) beforeChange?.invoke()
                    val result = action.apply(
                        gateway, approved, UUID.randomUUID().toString(),
                        installing = { running = it },
                        onStage = { stage = it },
                    )
                    outcome = when {
                        result.succeeded -> {
                            val done = if (change.removing) pluginsUninstalledNamed(change.name) else pluginsInstalledNamed(change.name)
                            needsRestart = result.needsRestart || change.updating
                            if (needsRestart) "$done\n$pluginsRestartRequired" else done
                        }
                        result.application == PluginApplication.Cancelled -> pluginsInstallCancelled
                        change.removing -> pluginsUninstallFailed
                        !approving && result.pendingBuilds.isNotEmpty() &&
                            result.pendingBuilds.all(::validPluginName) -> {
                            builds = result.pendingBuilds
                            null
                        }
                        else -> pluginsInstallFailed
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: VerificationFailed) {
                    outcome = if (e.mismatch) marketMismatchMessage(plugin?.version.orEmpty()) else marketVerificationUnavailableBody
                } catch (_: AlreadyInstalled) {
                    outcome = "$statePluginAlreadyInstalled\n$statePluginUninstallFirst"
                } catch (_: InventoryChanged) {
                    outcome = pluginsReloadChanged
                } catch (_: Exception) {
                    outcome = if (change.removing) pluginsUninstallFailed else pluginsInstallFailed
                } finally {
                    running = null
                    stage = null
                    busy = false
                    reload()
                }
            }
        }
    }
    if (needsRestart && local && restart != null) {
        PluginRestartDialog(strings, pluginsRestartExplanation(change.name), restart, onDismiss)
    } else if (undoWindow) {
        PluginRemoval(
            strings = strings, title = change.before?.title(strings.locale.tag) ?: change.name,
            owner = gateway, current = { writable && gateway.canInstall() },
            onUndo = onDismiss,
            onExpired = { undoWindow = false; submit() },
            onInvalidated = { undoWindow = false; outcome = pluginsReloadChanged },
        )
    } else PluginPrompt(
        title = when {
            approving -> pluginsAllowBuildScripts
            archive != null -> pluginsImportLocal
            plugin == null -> pluginsUninstallNamed(change.name)
            change.updating && change.allowed -> pluginsUpdateNamed(change.name)
            else -> change.name
        },
        message = outcome ?: if (!busy) confirmation else pluginChangeStageMessage(stage, change.removing, stopping),
        confirm = when {
            outcome != null || !writable -> null
            approving -> pluginsAllowRetry
            else -> label
        },
        cancel = if (outcome != null || !writable) commonClose else commonCancel,
        busy = busy,
        onStop = running?.takeIf { busy && !stopping && gateway.canCancel() }?.let { id ->
            {
                stopping = true
                scope.launch {
                    try {
                        gateway.call("pluginManager/cancelInstall", buildJsonObject { put("requestId", id) }, 5.minutes)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // The original install call remains authoritative.
                    } finally {
                        stopping = false
                    }
                }
                Unit
            }
        },
        onConfirm = {
            if (change.removing && writable && !busy && outcome == null) undoWindow = true
            else if (!change.removing) submit()
        },
        onDismiss = onDismiss,
    )
}
