package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.math.roundToLong

private const val MANAGER = "mcpManager/watch"
private const val PROBE = "mcpManager/probe"
private const val RESTART = CarrierMcpSettingsGateway.EP_RESTART_MANAGED

internal fun invalidMcp(): Nothing = throw DshProtocolException("Invalid MCP result")
internal fun JsonElement?.textValue() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.boolValue() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

internal class McpProbe(
    val name: String, val ok: Boolean, val duration: Long,
    val info: String, val tools: List<String>, val truncated: Boolean, val closed: Boolean,
) {
    companion object {
        fun parse(name: String, result: JsonElement?): McpProbe {
            val data = result as? JsonObject ?: invalidMcp()
            val ok = data["ok"].boolValue() ?: invalidMcp()
            val duration = (data["durationMs"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
                ?.takeIf { it.isFinite() && it >= 0 }?.roundToLong() ?: invalidMcp()
            val closed = data["closeConfirmed"].boolValue() ?: invalidMcp()
            val info = data["serverInfo"] as? JsonObject
            val tools = (data["toolNames"] as? JsonArray)?.map { it.textValue() ?: invalidMcp() }
            val truncated = data["truncated"].boolValue()
            if (ok && (tools == null || truncated == null)) invalidMcp()
            if (!ok && (data["stage"].textValue() == null || data["message"].textValue() == null)) invalidMcp()
            return McpProbe(name, ok, duration,
                listOfNotNull(info?.get("name").textValue(), info?.get("version").textValue()).joinToString(" "),
                tools.orEmpty(), truncated == true, closed && data["cleanupError"].textValue().isNullOrBlank())
        }
    }
}

internal fun McpManagedServer.description(s: L10n): String {
    val label = when (state) {
        "connected" -> toolCount?.let { s.connectorsStateTools(it.toLong()) } ?: s.connectorsStateConnected
        "connecting", "reconnecting" -> s.connectorsStateConnecting
        "waiting-authorization" -> s.connectorsStateAuthorize
        "waiting-credentials" -> s.connectorsStateCredentials
        "failed" -> s.connectorsStateFailed
        "disabled", "closed" -> s.connectorsStateStopped
        else -> s.connectorsStateStopped
    }
    return if (configured) label else "$label · ${s.connectorsRemoved}"
}

/** The Manager runs even when the optional Connectors editor is absent. It owns no chat subscriptions. */
internal class McpRuntime(
    private val carrier: DshCarrier, private val scope: CoroutineScope,
    private val allowed: (String) -> Boolean = { true }, private val current: () -> Boolean,
) {
    var rows by mutableStateOf<Map<String, McpManagedServer>>(emptyMap())
        private set
    var failed by mutableStateOf(false)
        private set
    var loading by mutableStateOf(carrier.allowsEndpoint(MANAGER))
        private set
    var busy by mutableStateOf<Set<String>>(emptySet())
        private set
    var result by mutableStateOf<McpProbe?>(null)
        private set
    private var watch: Job? = null
    val canProbe = carrier.allowsEndpoint(PROBE)
    val canRestart = carrier.allowsEndpoint(RESTART)

    fun dismiss() { result = null }

    fun load() {
        if (!current() || busy.isNotEmpty()) return
        watch?.cancel()
        failed = false
        loading = true
        watch = scope.launch {
            try {
                carrier.mcpSnapshots(MANAGER, current).collect { item ->
                    val fresh = if (item == null) emptyList() else (item as? JsonArray ?: invalidMcp()).map {
                        McpManagedServer.fromJson(it)?.takeIf { row -> row.name.isNotBlank() } ?: invalidMcp()
                    }
                    if (fresh.distinctBy { it.name }.size != fresh.size) invalidMcp()
                    ensureActive()
                    if (current()) {
                        rows = fresh.associateBy { it.name }
                        loading = false
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (isActive && current()) {
                    rows = emptyMap()
                    failed = true
                    loading = false
                }
            }
        }
    }

    // Older hosts expose only mcpManager/watch. Its link is never opened by receiving a snapshot.
    fun canAuthorize(row: McpManagedServer, accounts: ConnectorAccounts) =
        scope.isActive && current() && !loading && !failed && rows[row.name] === row &&
            row.configured && row.authorization?.url != null && row.name !in busy && allowed(row.name) &&
            carrier.allowsEndpoint(MANAGER) && accounts.mayOpenAuthorization(carrier)

    fun openAuthorization(row: McpManagedServer, accounts: ConnectorAccounts): Boolean {
        val url = row.authorization?.url ?: return false
        return canAuthorize(row, accounts) && accounts.openAuthorization(carrier, url)
    }

    fun act(row: McpManagedServer, probe: Boolean) {
        val endpoint = if (probe) PROBE else RESTART
        fun owns() = scope.isActive && current() && rows[row.name] === row
        if (!owns() || !allowed(row.name) || !carrier.allowsEndpoint(endpoint) || row.name in busy) return
        busy = busy + row.name
        failed = false
        scope.launch {
            try {
                if (!owns() || !allowed(row.name) || !carrier.allowsEndpoint(endpoint)) return@launch
                val reply = carrier.call(endpoint, buildJsonObject { put("name", row.name) })
                ensureActive()
                if (!current()) return@launch
                if (reply is DshRpcResult.Error) throw reply.error
                if (probe && owns()) result = McpProbe.parse(row.name, (reply as DshRpcResult.Ok).value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (owns()) failed = true
            } finally { busy = busy - row.name }
        }
    }
}

@Composable
internal fun McpEditorActions(runtime: McpRuntime, row: McpManagedServer, s: L10n, enabled: Boolean) {
    val idle = enabled && row.name !in runtime.busy
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (runtime.canProbe) OutlinedButton(
            onClick = { runtime.act(row, true) }, enabled = idle, modifier = Modifier.weight(1f),
        ) { Text(s.connectorsProbe) }
        if (runtime.canRestart) OutlinedButton(
            onClick = { runtime.act(row, false) }, enabled = idle, modifier = Modifier.weight(1f),
        ) { Text(s.connectorsRestart) }
    }
}

@Composable
internal fun McpRuntimeRow(runtime: McpRuntime, server: McpManagedServer, s: L10n) {
    var menu by remember(server) { mutableStateOf(false) }
    DshSettingsRow(server.name, Modifier.testTag("mcp-running-${server.name}"), subtitle = server.description(s),
        trailing = {
            if (server.name in runtime.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else if (runtime.canProbe || runtime.canRestart) Box {
                TextButton({ menu = true }, Modifier.testTag("mcp-actions-${server.name}")) { Text(s.connectorsActions) }
                DropdownMenu(menu, { menu = false }) {
                    if (runtime.canProbe) DropdownMenuItem(text = { Text(s.connectorsProbe) }, onClick = {
                        menu = false
                        runtime.act(server, true)
                    })
                    if (runtime.canRestart) DropdownMenuItem(text = { Text(s.connectorsRestart) }, onClick = {
                        menu = false
                        runtime.act(server, false)
                    })
                }
            }
        })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun McpProbeSheet(result: McpProbe, s: L10n, close: () -> Unit) {
    DshBottomSheet(close, title = result.name, closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (result.ok) s.connectorsProbeOk(result.duration) else s.connectorsProbeFailed,
                style = MaterialTheme.typography.titleSmall)
            if (result.info.isNotEmpty()) Text(result.info)
            if (result.tools.isNotEmpty()) {
                Text(s.connectorsTools(result.tools.size.toLong()))
                Text(result.tools.joinToString("  ·  "))
            }
            if (result.truncated) Text(s.connectorsToolsTruncated)
            if (!result.closed) Text(s.hostCardUnconfirmed, color = MaterialTheme.colorScheme.error)
        }
    }
}
