package io.github.kouzakiumi.dsh_pocket.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileClient
import kotlinx.coroutines.*

/** Reuse the workspace media renderer and document picker while keeping reads pinned to a
 * specific turn or a verified phone output. A cancelled load never starts an external action. */
@Composable
internal fun SessionArtifactPreview(
    owner: WorkspaceFileOwner, files: WorkspaceFileClient, file: SessionArtifact, source: ArtifactCopy,
    strings: L10n, current: () -> Boolean, onBack: () -> Unit,
) {
    var request by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<WorkspacePage?>(null) }
    var loading by remember { mutableStateOf<Job?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(request) {
        if (!current()) return@LaunchedEffect
        val job = coroutineContext.job
        loading = job
        notice = strings.chatDownloading
        try {
            val result = withContext(Dispatchers.IO) {
                source.preview { done, total ->
                    if (total != null && total > 0 && current() && job.isActive) {
                        notice = strings.chatDownloadingPercent(done * 100L / total)
                    }
                }
            }
            ensureActive()
            if (current()) {
                page = result
                notice = null
            }
        } catch (cancelled: CancellationException) {
            if (loading === job) notice = strings.commonCancelled
            throw cancelled
        } catch (e: Exception) {
            notice = when ((e as? DshRemoteException)?.code) {
                "workspace-file/not-found" -> strings.viewArtifactMissing
                "workspace-file/too-large" -> strings.viewArtifactLarge
                "workspace-file/changed" -> strings.viewArtifactChanged
                else -> strings.viewArtifactOpenFailed
            }
        } finally {
            if (loading === job) loading = null
        }
    }
    val actions = artifactActions(owner, files, file, source, strings, current).workspace
    BackHandler(onBack = onBack)
    DshSettingsScaffold(title = file.name, onNavigateBack = onBack, backContentDescription = strings.commonBack,
        actions = {
            if (!file.alreadyDownloaded(null)) DownloadFileButton(strings, page != null && !actions.busy) {
                if (current()) actions.download(file.path, null)
            }
            if (file.phone == null) TextButton(
                enabled = page != null && !actions.busy, modifier = Modifier.testTag("workspace-save"),
                onClick = { if (current()) actions.save(file.path, null) },
            ) { Text(strings.commonSave) }
        }, bottomBar = { Column(Modifier.navigationBarsPadding()) { WorkspaceFileProgress(actions, strings) } },
    ) {
        val active = loading
        if (active != null) item {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton({
                if (loading === active) active.cancel()
            }, Modifier.testTag("artifact-cancel")) { Text(strings.commonCancel) }
        }
        notice?.let { message -> item { Text(message, Modifier.padding(16.dp)) } }
        when (val result = page) {
            null -> if (active == null) item {
                DshSettingsRow(strings.commonRetry, Modifier.testTag("workspace-retry"),
                    onClick = { if (current() && loading == null) request++ })
            }
            is WorkspacePage.Media -> workspaceFileMedia(result, file.path, strings)
            is WorkspacePage.TextPage -> items(result.chunks) { text ->
                SelectionContainer { Text(text, Modifier.padding(horizontal = 16.dp)) }
            }
            else -> item { Text(strings.viewArtifactNoPreview) }
        }
    }
}
