package io.github.kouzakiumi.dsh_pocket.settings

import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** The Host keeps the source URLs and credentials. Only the scanned identifiers and digests go back. */
internal class McpImportItem(
    val id: String, private val digest: String, val name: String, val disabled: Boolean,
    val project: String?, val command: String?, val block: String?, private val detail: String,
) {
    val folded = name.lowercase().replace("-", "").replace("_", "")
    fun pick() = buildJsonObject { put("id", id); put("digest", digest) }

    fun samePick(other: McpImportItem): Boolean = block == null && other.block == null &&
        id == other.id && digest == other.digest && name == other.name && disabled == other.disabled &&
        project == other.project && command == other.command

    fun blockedText(s: L10n): String? = when (block) {
        null -> null
        "app-entry" -> s.mcpBlockedAppEntry
        "template" -> s.mcpBlockedTemplate
        "directory" -> s.mcpBlockedDirectory
        "transport" -> s.mcpBlockedTransport(detail)
        "environment" -> s.mcpBlockedEnvironment(detail)
        "entry" -> s.mcpBlockedEntry(detail)
        "name-taken" -> s.mcpBlockedNameTaken(detail)
        else -> s.mcpBlockedDraft + " " + s.mcpNotEditable
    }
}

private val importClients = mapOf(
    "codex" to "Codex", "claude-code" to "Claude Code", "kimi-code" to "Kimi Code",
    "zcode" to "ZCode", "antigravity" to "Antigravity",
)

internal class McpImportSource(
    val kind: String, val state: String, val path: String, val servers: List<McpImportItem>, val held: Int = 0,
)

internal class McpImportPlan private constructor(val sources: List<McpImportSource>) {
    val all = sources.flatMap { it.servers }
    val defaults = all.filter { it.block == null && !it.disabled && it.project == null }
        .distinctBy { it.folded }.mapTo(mutableSetOf()) { it.id }.toSet()

    /** Fresh defaults would silently undo both checked and unchecked choices. */
    fun retainPicks(previous: McpImportPlan, selected: Set<String>): Set<String> = buildSet {
        for (source in sources) {
            val old = previous.sources.singleOrNull { it.kind == source.kind && it.path == source.path } ?: continue
            val prior = old.servers.filter { it.id in selected }.associateBy { it.id }
            for (item in source.servers) if (prior[item.id]?.samePick(item) == true) add(item.id)
        }
    }

    fun toggle(picked: Set<String>, item: McpImportItem): Set<String> {
        if (item !in all || item.block != null) return picked
        if (item.id in picked) return picked - item.id
        return picked.minus(all.filter { it.folded == item.folded }.map { it.id }.toSet()) + item.id
    }

    fun arguments(picked: Set<String>): JsonObject {
        val rows = all.filter { it.id in picked && it.block == null }
        require(rows.isNotEmpty() && rows.distinctBy { it.folded }.size == picked.size)
        return buildJsonObject { put("picks", JsonArray(rows.map { it.pick() })) }
    }

    fun results(picked: Set<String>, raw: JsonElement?): Map<String, String> {
        val results = mutableMapOf<String, String>()
        (raw as? JsonArray ?: invalidMcp()).forEach {
            val row = it as? JsonObject ?: invalidMcp()
            val id = row["id"].textValue() ?: invalidMcp()
            val status = row["status"].textValue() ?: invalidMcp()
            if (status !in setOf("imported", "skipped", "failed") || results.put(id, status) != null) invalidMcp()
        }
        if (results.keys != picked) invalidMcp()
        return results
    }

    companion object {
        fun fromJson(raw: JsonElement?): McpImportPlan {
            val seen = mutableSetOf<String>()
            val sources = (raw as? JsonArray ?: invalidMcp()).map { entry ->
                val src = entry as? JsonObject ?: invalidMcp()
                val kind = src["kind"].textValue()?.takeIf { it in importClients } ?: invalidMcp()
                val state = src["state"].textValue()?.takeIf { it in setOf("read", "missing", "unreadable") } ?: invalidMcp()
                val path = src["path"].textValue() ?: invalidMcp()
                val values = src["servers"]
                val servers = if (values == null || values is JsonNull) emptyList() else
                    (values as? JsonArray ?: invalidMcp()).map { item ->
                        val row = item as? JsonObject ?: invalidMcp()
                        val id = row["id"].textValue()?.takeIf { it.isNotBlank() && seen.add(it) } ?: invalidMcp()
                        val digest = row["digest"].textValue()?.takeIf { it.isNotBlank() } ?: invalidMcp()
                        val blocked = row["blocked"]?.takeUnless { it is JsonNull }?.let { it as? JsonObject ?: invalidMcp() }
                        val project = row["project"]?.takeUnless { it is JsonNull }?.let { it.textValue() ?: invalidMcp() }
                        McpImportItem(id, digest, row["name"].textValue() ?: invalidMcp(),
                            row["disabled"].boolValue() ?: invalidMcp(), project, row["command"].textValue(),
                            blocked?.let { it["kind"].textValue().orEmpty() }, blocked?.get("detail").textValue().orEmpty())
                    }
                if (state != "read" && servers.isNotEmpty()) invalidMcp()
                McpImportSource(kind, state, path, servers, (src["held"] as? JsonPrimitive)?.intOrNull ?: 0)
            }
            if (sources.distinctBy { it.kind }.size != sources.size) invalidMcp()
            return McpImportPlan(sources)
        }
    }
}

private fun recheckLabel(s: L10n) = when (s.locale) {
    L10nLocale.Zh -> "重新扫描"
    L10nLocale.En -> "Scan again"
    L10nLocale.Ja -> "再スキャン"
    L10nLocale.Ko -> "다시 스캔"
    L10nLocale.Ru -> "Проверить снова"
    L10nLocale.Es -> "Volver a buscar"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun McpImportSheet(gateway: CarrierMcpSettingsGateway, s: L10n, close: () -> Unit) = key(gateway) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var plan by remember { mutableStateOf<McpImportPlan?>(null) }
    var shown by remember { mutableStateOf<McpImportSource?>(null) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var results by remember { mutableStateOf<Map<String, String>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun fail(failure: Exception, message: String) {
        if (failure.revokesPluginAccess()) {
            plan = null
            shown = null
            picked = emptySet()
            results = null
        }
        problem = message
    }
    fun scanAgain() {
        if (!saving && !scanning) {
            scanning = true
            refresh++
        }
    }
    DisposableEffect(gateway) { onDispose { gateway.dismissImport() } }
    LaunchedEffect(gateway, refresh) {
        val previous = plan
        val source = shown
        try {
            val snapshot = gateway.scanImports(allowEnable = refresh == 0)
            ensureActive()
            val wanted = picked.filterNot { results?.get(it) == "imported" }.toSet()
            picked = if (previous == null) snapshot.defaults else snapshot.retainPicks(previous, wanted)
            shown = snapshot.sources.firstOrNull { it.kind == source?.kind }
                ?: snapshot.sources.firstOrNull { it.servers.isNotEmpty() } ?: snapshot.sources.firstOrNull()
            plan = snapshot
            problem = null
            results = null
        } catch (cancelled: CancellationException) {
            if (!isActive) throw cancelled
            problem = s.connectorsFailed
        } catch (failure: Exception) { fail(failure, s.connectorsFailed) }
        finally { scanning = false }
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true,
        confirmValueChange = { value -> value != SheetValue.Hidden || !saving })
    DshBottomSheet({ if (!saving) close() }, title = s.mcpImportTitle, sheetState = sheet,
        closeContentDescription = s.commonClose) {
        val snapshot = plan
        val source = shown
        val report = results
        Column(Modifier.fillMaxWidth().fillMaxHeight(.8f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(s.mcpImportNote, style = MaterialTheme.typography.bodySmall) }
                when {
                    snapshot == null && scanning -> item { CircularProgressIndicator() }
                    snapshot == null -> Unit
                    report != null -> items(snapshot.all.filter { it.id in report }) { item ->
                        Text(item.name, style = MaterialTheme.typography.titleSmall)
                        Text(when (report[item.id]) {
                            "imported" -> s.mcpImportImported
                            "skipped" -> s.mcpImportSkipped
                            else -> s.mcpImportFailedItem(s.connectorsFailed)
                        })
                    }
                    source == null -> item { Text(s.mcpImportEmpty) }
                    else -> {
                        item {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                snapshot.sources.forEach { tab ->
                                    FilterChip(tab === source, { shown = tab },
                                        { Text(importClients.getValue(tab.kind)) }, enabled = !saving && !scanning)
                                }
                            }
                        }
                        when {
                            source.state == "missing" -> item { Text(s.mcpImportMissing(source.path)) }
                            source.state == "unreadable" -> item { Text(s.mcpImportUnreadable(source.path)) }
                            source.servers.isEmpty() -> item { Text(if (source.held > 0) s.mcpImportHeld else s.mcpImportEmpty) }
                            else -> items(source.servers) { row ->
                                val enabled = !saving && !scanning && row.block == null
                                val checked = row.id in picked
                                Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox) {
                                    if (!saving && !scanning && plan === snapshot) picked = snapshot.toggle(picked, row)
                                }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Checkbox(checked, null, enabled = enabled)
                                    Column(Modifier.weight(1f)) {
                                        Text(row.name, style = MaterialTheme.typography.titleSmall)
                                        row.project?.replace('\\', '/')?.trimEnd('/')?.substringAfterLast('/')
                                            ?.takeIf { it.isNotEmpty() }?.let { Text(s.mcpImportProject(it)) }
                                        if (row.disabled) Text(s.mcpImportDisabled)
                                        row.command?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                        row.blockedText(s)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (report != null || problem != null) {
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(::scanAgain, Modifier.weight(1f).testTag("mcp-import-rescan"), enabled = !scanning) {
                        if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        else Text(if (snapshot == null) s.commonRetry else recheckLabel(s))
                    }
                    if (report != null) Button(close, Modifier.weight(1f)) { Text(s.commonDone) }
                }
            } else if (snapshot != null) Button(
                onClick = {
                    if (!saving && !scanning && problem == null && picked.isNotEmpty() && plan === snapshot && results == null) {
                        saving = true
                        val selected = picked
                        scope.launch {
                            try {
                                val outcomes = gateway.importServers(snapshot, selected)
                                ensureActive()
                                when {
                                    outcomes.values.all { it == "imported" } -> {
                                        Toast.makeText(context, s.mcpImportDone(selected.size.toLong()), Toast.LENGTH_SHORT).show()
                                        close()
                                    }
                                    outcomes.values.all { it == "skipped" } -> problem = s.mcpImportSkipped
                                    outcomes.values.all { it == "failed" } -> problem = s.dsImportFailed
                                    else -> results = outcomes
                                }
                            } catch (cancelled: CancellationException) {
                                if (!isActive) throw cancelled
                                problem = s.hostCardUnconfirmed
                            } catch (failure: Exception) {
                                fail(failure, if (failure is DshRemoteException) s.dsImportFailed else s.hostCardUnconfirmed)
                            } finally { saving = false }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("mcp-import-confirm"), enabled = !saving && picked.isNotEmpty(),
            ) {
                if (saving) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(s.mcpImportAction(picked.size.toLong()))
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
