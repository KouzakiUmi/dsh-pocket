package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal data class WorkspaceLocation(val path: String = "", val offset: Int = 0, val version: String? = null)
internal data class WorkspaceChild(val name: String, val directory: Boolean, val bytes: Long?)
internal sealed interface WorkspacePage {
    data class Folder(val children: List<WorkspaceChild>, val truncated: Boolean) : WorkspacePage
    data class TextPage(val text: String, val version: String?, val next: Int?) : WorkspacePage
    data object Changed : WorkspacePage
    data object Failed : WorkspacePage
}

/** Read only the direct children or one text window. Never treat a file name as a URL. */
internal class WorkspaceReader(private val carrier: DshCarrier, private val sessionId: String) {
    init { require(sessionId.isNotBlank()) }

    private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun segment(name: String) = name.isNotBlank() && name !in setOf(".", "..") &&
        name.none { it == '/' || it == '\\' || it.isISOControl() }

    suspend fun read(location: WorkspaceLocation): WorkspacePage {
        val (path, offset, version) = location
        require(offset >= 0 && (path.isNotEmpty() || offset == 0))
        require(path.isEmpty() || path.split('/').all(::segment))
        val endpoint = if (offset == 0) "workspaceFiles/list" else "workspaceFiles/read"
        val args = buildJsonObject {
            put("workspaceFileScopeId", sessionId)
            put("path", path.ifEmpty { "." })
            if (offset > 0) putJsonObject("range") {
                put("offset", offset)
                put("limit", 200)
            }
        }
        val response = when (val rpc = carrier.call(endpoint, args)) {
            is DshRpcResult.Error -> throw rpc.error
            is DshRpcResult.Ok -> rpc.value as? JsonObject ?: return WorkspacePage.Failed
        }
        if (offset == 0) {
            val rows = response["entries"] as? JsonArray ?: return WorkspacePage.Failed
            val entries = rows.take(2000).mapNotNull { item ->
                val row = item as? JsonObject ?: return@mapNotNull null
                val name = row["name"].text()?.takeIf(::segment) ?: return@mapNotNull null
                val directory = when (row["type"].text()) {
                    "file" -> false
                    "directory" -> true
                    else -> return@mapNotNull null
                }
                WorkspaceChild(name, directory, (row["size"] as? JsonPrimitive)?.longOrNull)
            }.distinctBy { it.name }
            return WorkspacePage.Folder(entries, rows.size > 2000 || response["truncated"] == JsonPrimitive(true))
        }
        val current = response["version"].text()
        if (version != null && current != version) return WorkspacePage.Changed
        val text = response["text"].text() ?: return WorkspacePage.Failed
        if (text.length > 2 * 1024 * 1024 || '\u0000' in text) return WorkspacePage.Failed
        val count = (response["lines"] as? JsonPrimitive)?.intOrNull ?: return WorkspacePage.Failed
        if (count !in 0..200 || offset > Int.MAX_VALUE - count) return WorkspacePage.Failed
        val next = if (count > 0 && response["eof"] == JsonPrimitive(false)) offset + count else null
        return WorkspacePage.TextPage(text, current, next)
    }
}

@Composable
fun WorkspaceBrowser(carrier: DshCarrier, sessionId: String, strings: L10n, onBack: () -> Unit) {
    key(carrier, sessionId) {
        val reader = remember { WorkspaceReader(carrier, sessionId) }
        var location by remember { mutableStateOf(WorkspaceLocation()) }
        var reload by remember { mutableIntStateOf(0) }
        val history = remember { mutableStateListOf<WorkspaceLocation>() }
        fun enter(target: WorkspaceLocation) {
            history.add(location)
            location = target
        }
        fun up() {
            if (history.isEmpty()) onBack() else location = history.removeAt(history.lastIndex)
        }
        BackHandler { up() }
        key(location, reload) {
            val target = location
            val result by produceState<WorkspacePage?>(null) {
                value = try {
                    withContext(Dispatchers.IO) { reader.read(target) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    WorkspacePage.Failed
                }
            }
            DshSettingsScaffold(
                title = target.path.ifBlank { strings.catalogFiles },
                onNavigateBack = ::up, backContentDescription = strings.commonBack,
                actions = { TextButton(onClick = { reload++ }) { Text(strings.webRefresh) } },
            ) {
                when (val page = result) {
                    null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    WorkspacePage.Changed, WorkspacePage.Failed -> item {
                        DshSettingsSection {
                            DshSettingsRow(strings.commonRetry,
                                subtitle = if (page == WorkspacePage.Changed) strings.viewArtifactChanged else strings.featuresLoadFailed,
                                onClick = {
                                    if (page == WorkspacePage.Changed) {
                                        while (history.lastOrNull()?.path == target.path) history.removeAt(history.lastIndex)
                                        location = target.copy(offset = 1, version = null)
                                    }
                                    reload++
                                })
                        }
                    }
                    is WorkspacePage.Folder -> {
                        if (page.children.isEmpty()) item { Text(strings.botsEmptyFolder, Modifier.padding(16.dp)) }
                        items(page.children, key = { it.name }) { entry ->
                            DshSettingsRow(entry.name, modifier = Modifier.testTag("file-" + entry.name),
                                subtitle = if (entry.directory) null else entry.bytes?.let { "$it B" },
                                showChevron = entry.directory, onClick = {
                                    val path = if (target.path.isEmpty()) entry.name else target.path + "/" + entry.name
                                    enter(WorkspaceLocation(path, if (entry.directory) 0 else 1))
                                })
                        }
                        if (page.truncated) item { Text("…", Modifier.padding(16.dp)) }
                    }
                    is WorkspacePage.TextPage -> {
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(enabled = target.offset > 1, onClick = ::up) { Text(strings.plugInputPrevious) }
                                TextButton(enabled = page.next != null, onClick = {
                                    page.next?.let { enter(target.copy(offset = it, version = page.version)) }
                                }) { Text(strings.plugInputNext) }
                            }
                        }
                        // Bound individual text layouts even for a single multi-megabyte line.
                        items(page.text.chunked(4096)) { part ->
                            SelectionContainer { Text(part, Modifier.padding(horizontal = 12.dp), fontFamily = FontFamily.Monospace) }
                        }
                    }
                }
            }
        }
    }
}
