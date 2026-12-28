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
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** The Host keeps the source URLs and credentials. Only the scanned identifiers and digests go back. */
internal class McpImportItem(
    val id: String, private val digest: String, val name: String, val disabled: Boolean,
    val project: String?, val command: String?, val block: String?, private val detail: String,
) {
    val folded = name.lowercase().replace("-", "").replace("_", "")
    fun pick() = buildJsonObject { put("id", id); put("digest", digest) }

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun McpImportSheet(gateway: CarrierMcpSettingsGateway, s: L10n, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var plan by remember { mutableStateOf<McpImportPlan?>(null) }
    var shown by remember { mutableStateOf<McpImportSource?>(null) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var results by remember { mutableStateOf<Map<String, String>?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(gateway) { onDispose { gateway.dismissImport() } }
    LaunchedEffect(gateway, refresh) {
        failed = false
        picked = emptySet()
        plan = null
        shown = null
        try {
            val snapshot = gateway.scanImports()
            ensureActive()
            plan = snapshot
            picked = snapshot.defaults
            shown = snapshot.sources.firstOrNull { it.servers.isNotEmpty() } ?: snapshot.sources.firstOrNull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { failed = true }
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
                    failed -> item {
                        Text(s.connectorsFailed, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { refresh++ }) { Text(s.commonRetry) }
                    }
                    snapshot == null -> item { CircularProgressIndicator() }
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
                                        { Text(importClients.getValue(tab.kind)) }, enabled = !saving)
                                }
                            }
                        }
                        when {
                            source.state == "missing" -> item { Text(s.mcpImportMissing(source.path)) }
                            source.state == "unreadable" -> item { Text(s.mcpImportUnreadable(source.path)) }
                            source.servers.isEmpty() -> item { Text(if (source.held > 0) s.mcpImportHeld else s.mcpImportEmpty) }
                            else -> items(source.servers) { row ->
                                val enabled = !saving && row.block == null
                                val checked = row.id in picked
                                Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox) {
                                    if (!saving && plan === snapshot) picked = snapshot.toggle(picked, row)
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
            if (report != null) Button(close, Modifier.fillMaxWidth()) { Text(s.commonDone) }
            else if (!failed && snapshot != null) Button(
                onClick = {
                    if (!saving && picked.isNotEmpty() && plan === snapshot && results == null) {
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
                                    outcomes.values.all { it == "skipped" } -> { plan = null; refresh++ }
                                    else -> results = outcomes
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) { failed = true } finally { saving = false }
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
