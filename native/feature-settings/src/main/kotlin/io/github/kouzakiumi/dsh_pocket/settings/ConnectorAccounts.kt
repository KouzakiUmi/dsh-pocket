package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.net.URI

private const val WATCH = "connectorAccounts/watch"
private const val START = "connectorAccounts/start"
private const val CANCEL = "connectorAccounts/cancel"

internal fun JsonElement?.connectorText(s: L10n) = LocalizedPluginText.fromJson(this)?.resolve(s.locale.tag).orEmpty()
internal fun connectorAuthorizationUrl(value: String?): String? = value?.takeIf { url ->
    if (url.length !in 1..16384 || url.any(Char::isISOControl)) return@takeIf false
    val uri = runCatching { URI(url) }.getOrNull() ?: return@takeIf false
    val host = uri.host?.lowercase() ?: return@takeIf false
    uri.rawUserInfo == null && (uri.scheme.equals("https", true) ||
        uri.scheme.equals("http", true) && host in setOf("localhost", "127.0.0.1", "[::1]"))
}

internal class ConnectorButton(val source: JsonObject) {
    val command = source["command"] as? JsonObject
    val kind = command?.get("kind").textValue()
    val operation = command?.get("operation").textValue()?.takeIf { it.isNotBlank() }
    val confirm = source["confirm"] as? JsonObject
    val valid = (source["confirm"] == null || confirm != null) &&
        (kind == "open" || kind == "cancel" || kind == "start" && operation != null)
}

internal class ConnectorAccount(val source: JsonObject) {
    val key = source["key"].textValue()?.takeIf { it.isNotBlank() } ?: invalidMcp()
    val pkg = source["packageName"].textValue()
    val copy = source["copy"] as? JsonObject ?: invalidMcp()
    val display = source["display"] as? JsonObject ?: invalidMcp()
    val operation = source["operation"] as? JsonObject
    val id = operation?.get("id").textValue()
    val result = source["result"] as? JsonObject
    val phase = display["phase"].textValue()
    val notes = (display["notes"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    val buttons = ((display["buttons"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>() +
        notes.mapNotNull { it["button"] as? JsonObject }).map(::ConnectorButton).filter { it.valid }
    val activation = (copy["activation"] as? JsonObject)?.let { activation ->
        val command = display["connect"] as? JsonObject ?: return@let null
        if (phase != "disconnected") return@let null
        ConnectorButton(buildJsonObject {
            put("command", command)
            putJsonObject("confirm") {
                put("title", activation["title"] ?: JsonNull)
                put("body", activation["body"] ?: JsonNull)
                put("label", activation["connect"] ?: JsonNull)
            }
        }).takeIf { it.valid && it.kind == "start" }
    }
    fun status(s: L10n) = (display["badge"] ?: display["status"]).connectorText(s)
}

/** One watch for the whole visit. A login started on another device must never trigger a browser here. */
internal class ConnectorAccounts(
    private val host: PresetHost, private val scope: CoroutineScope,
    private val safeMode: () -> Boolean, private val open: (String) -> Boolean,
) {
    var rows by mutableStateOf<Map<String, ConnectorAccount>>(emptyMap())
        private set
    var busy by mutableStateOf<Set<String>>(emptySet())
        private set
    // Only routing names survive a dropped watch. Never keep commands or OAuth payloads for retry.
    private data class Issue(val targets: Map<String, String?>, val watch: Boolean)
    private var issue by mutableStateOf<Issue?>(null)
    val failed get() = issue != null
    var retrying by mutableStateOf(false)
        private set

    fun retryForPlugin(name: String): Boolean = issue?.let { error ->
        name in error.targets.values || error.watch && OfficialConnector.entries.any { it.pkg == name }
    } == true

    fun retryForMcp(name: String, oauth: Boolean): Boolean = issue?.let { error ->
        "mcp:$name" in error.targets || error.watch && oauth
    } == true

    private var owned by mutableStateOf<Map<String, String>>(emptyMap())
    private val seen = mutableSetOf<String>()
    private val opened = mutableSetOf<String>()
    private var job: Job? = null

    fun belongsTo(carrier: DshCarrier) = host.carrier === carrier && host.live()
    fun mayOpenAuthorization(carrier: DshCarrier) = scope.isActive && !safeMode() && belongsTo(carrier)
    fun openAuthorization(carrier: DshCarrier, url: String): Boolean =
        mayOpenAuthorization(carrier) && connectorAuthorizationUrl(url) != null && open(url)
    fun mine(row: ConnectorAccount) = row.id != null && owned[row.key] == row.id
    fun dispose() {
        host.retire()
        job?.cancel()
        issue = null
    }

    fun load() {
        if (!scope.isActive || !host.live() || busy.isNotEmpty() || retrying) return
        job?.cancel()
        retrying = failed
        job = scope.launch {
            try {
                host.carrier.mcpSnapshots(WATCH, host::live).collect { snapshot ->
                    val items = if (snapshot == null) emptyList() else
                        ((snapshot as? JsonObject)?.get("accounts") as? JsonArray ?: invalidMcp()).map {
                            val source = it as? JsonObject ?: invalidMcp()
                            rows[source["key"].textValue().orEmpty()]?.takeIf { old -> old.source == source } ?: ConnectorAccount(source)
                        }
                    if (items.distinctBy { it.key }.size != items.size) invalidMcp()
                    host.verify()
                    rows = items.associateBy { it.key }
                    retrying = false
                    issue = null
                    handoff()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (isActive && host.live()) {
                    val dropped = failure is DshTransportException || failure is DshCarrierLostException ||
                        failure is DshHttpException && failure.statusCode in 502..504
                    val targets = when {
                        !dropped -> emptyMap()
                        rows.isNotEmpty() -> rows.mapValues { it.value.pkg }
                        else -> issue?.targets.orEmpty()
                    }
                    retrying = false
                    issue = Issue(targets, watch = true)
                    rows = emptyMap()
                    owned = emptyMap()
                }
            }
        }
    }

    private fun handoff() {
        if (!scope.isActive || !host.live() || safeMode()) return
        for ((key, id) in owned) {
            val row = rows[key]
            if (row != null && row.id == id) {
                seen.add(id)
                val url = row.operation?.get("authorizationUrl").textValue() ?: continue
                if (opened.add(id) && !openAuthorization(host.carrier, url)) {
                    issue = Issue(mapOf(row.key to row.pkg), watch = false)
                }
            } else if (row == null || row.result?.get("id").textValue() == id || id in seen) {
                owned = owned - key
            }
        }
    }

    fun allowed(row: ConnectorAccount, button: ConnectorButton?): Boolean {
        if (!scope.isActive || safeMode() || !host.live() || retrying || row.key in busy || rows[row.key] !== row) return false
        if (button == null) return mine(row) && row.phase != "connected" && host.allows(CANCEL)
        if (button !in row.buttons && button !== row.activation) return false
        return when (button.kind) {
            "open" -> row.pkg != null
            "cancel" -> !row.id.isNullOrBlank() && host.allows(CANCEL)
            "start" -> host.allows(START) && row.id == null && row.key !in owned
            else -> false
        }
    }

    fun press(row: ConnectorAccount, button: ConnectorButton?, confirmed: Boolean = false) {
        if (!allowed(row, button) || button?.kind == "open" || button?.confirm != null && !confirmed) return
        val cancel = button == null || button.kind == "cancel"
        val method = if (cancel) CANCEL else START
        val args = buildJsonObject {
            put("key", row.key)
            if (cancel) put("id", requireNotNull(row.id)) else put("operation", requireNotNull(button?.operation))
        }
        issue = null
        busy = busy + row.key
        scope.launch {
            try {
                if (safeMode() || rows[row.key] !== row) return@launch
                val reply = host.request(method, args)
                if (!cancel) {
                    val id = reply.textValue()?.takeIf { it.isNotBlank() } ?: invalidMcp()
                    owned = owned + (row.key to id)
                    handoff()
                } else if (mine(row)) owned = owned - row.key
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (host.live() && rows[row.key] === row) issue = Issue(mapOf(row.key to row.pkg), watch = false)
            }
            finally { busy = busy - row.key }
        }
    }
}

internal val LocalConnectorAccounts = staticCompositionLocalOf<ConnectorAccounts?> { null }

@Composable
internal fun ConnectorSection(
    accounts: ConnectorAccounts, rows: List<ConnectorAccount>, s: L10n,
    hint: Boolean = false, open: ((String) -> Unit)? = null,
    title: String = s.connectorsAccounts,
    showRetry: Boolean = accounts.failed,
) {
    if (rows.isEmpty() && !showRetry) return
    DshSettingsSection(title = title) {
        if (showRetry) DshSettingsRow(s.commonRetry, subtitle = s.connectorsFailed,
            enabled = !accounts.retrying && accounts.busy.isEmpty(), onClick = accounts::load)
        rows.forEachIndexed { index, row ->
            if (index != 0) DshSettingsDivider()
            key(row.key) { ConnectorAccountRow(accounts, row, s, hint, open) }
        }
    }
}

@Composable
internal fun rememberConnectorAccounts(carrier: DshCarrier, current: () -> Boolean, safeMode: Boolean): ConnectorAccounts {
    val shared = LocalConnectorAccounts.current
    if (shared != null && shared.belongsTo(carrier)) return shared
    val scope = rememberCoroutineScope()
    val active by rememberUpdatedState(current)
    val restricted by rememberUpdatedState(safeMode)
    val context = LocalContext.current
    val accounts = remember(scope, EngineOwner(carrier)) {
        ConnectorAccounts(PresetHost(carrier) { active() }, scope, { restricted }) { context.forumBrowser(it) }
    }
    LaunchedEffect(accounts) { accounts.load() }
    DisposableEffect(accounts) { onDispose { accounts.dispose() } }
    return accounts
}

@Composable
internal fun ConnectorAccountRow(
    accounts: ConnectorAccounts, row: ConnectorAccount, s: L10n, hint: Boolean = false,
    open: ((String) -> Unit)? = null,
) {
    var confirm by remember(row) { mutableStateOf<ConnectorButton?>(null) }
    val title = row.copy["title"].connectorText(s).ifEmpty { row.key }
    Column(Modifier.fillMaxWidth().testTag("account-${row.key}").padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        val display = row.display
        val lines = listOf(row.status(s), if (hint) row.copy["hint"].connectorText(s) else "",
            display["detail"].connectorText(s), row.result?.get("notice").connectorText(s)) +
            row.notes.map { it["text"].connectorText(s) }
        for (line in lines.filter { it.isNotBlank() }) Text(line, style = MaterialTheme.typography.bodySmall)
        (display["failure"] as? JsonObject)?.get("text").connectorText(s).takeIf { it.isNotEmpty() }?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
        }
        if (row.key in accounts.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        for (button in row.buttons) {
            if (button.kind == "open" && open == null) continue
            val label = button.source["label"].connectorText(s)
            if (label.isBlank()) continue
            val click: () -> Unit = {
                if (accounts.allowed(row, button)) {
                    if (button.kind == "open") row.pkg?.let { open?.invoke(it) }
                    else if (button.confirm != null) confirm = button
                    else accounts.press(row, button)
                }
            }
            val allowed = accounts.allowed(row, button)
            when (button.source["variant"].textValue()) {
                "primary" -> FilledTonalButton(click, enabled = allowed) { Text(label) }
                "ghost" -> TextButton(click, enabled = allowed) { Text(label) }
                else -> OutlinedButton(click, enabled = allowed) { Text(label) }
            }
        }
        if (accounts.mine(row) && row.phase != "connected" && row.buttons.none { it.kind == "cancel" }) {
            TextButton({ accounts.press(row, null) }, enabled = accounts.allowed(row, null)) { Text(s.commonCancel) }
        }
    }
    confirm?.let { button -> ConnectorConfirm(row, button, s, accounts) { confirm = null } }
}

@Composable
internal fun ConnectorConfirm(
    row: ConnectorAccount, button: ConnectorButton, s: L10n, accounts: ConnectorAccounts, dismiss: () -> Unit,
) {
    val message = button.confirm ?: return
    val title = message["title"].connectorText(s)
    val body = message["body"].connectorText(s)
    val action = message["label"].connectorText(s)
    PluginPrompt(title.ifBlank { row.key }, body.ifBlank { s.connectorsFailed },
        action.takeIf { it.isNotBlank() && body.isNotBlank() && accounts.allowed(row, button) },
        s.commonCancel, { accounts.press(row, button, confirmed = true); dismiss() }, dismiss)
}
