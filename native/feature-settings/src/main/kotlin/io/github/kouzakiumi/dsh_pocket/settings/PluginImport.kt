package io.github.kouzakiumi.dsh_pocket.settings

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.*

internal class LocalPluginInstall(
    val archive: LocalPluginArchive, val direct: Boolean, val current: () -> Boolean,
) {
    var retain = false
}

@Composable
internal fun ReleasePluginImport(imported: LocalPluginInstall) {
    DisposableEffect(imported) {
        onDispose {
            if (!imported.retain) Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                runCatching { imported.archive.discard() }
            }
        }
    }
}

internal class ArchivePicker(val busy: Boolean, val launch: () -> Unit)

/** Keep the picker and its owner above the lazy list. Scrolling the button away must not lose a result. */
@Composable
internal fun rememberPluginImport(
    strings: L10n, direct: Boolean, current: () -> Boolean, select: (PluginChange) -> Unit,
): ArchivePicker {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val live by rememberUpdatedState(current)
    var picking by remember { mutableStateOf(false) }
    var staging by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = picking
        picking = false
        if (uri != null && !staging) {
            if (!expected || !live()) {
                problem = strings.pluginsOperationHostChanged
            } else {
                staging = true
                scope.launch {
                    var pending: LocalPluginArchive? = null
                    try {
                        withContext(Dispatchers.IO) {
                            val resolver = context.contentResolver
                            require(uri.scheme == "content")
                            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                            require(name?.endsWith(".tgz", ignoreCase = true) == true)
                            val stream = resolver.openInputStream(uri) ?: throw IOException()
                            stream.use { pending = LocalPluginArchive.stage(it, context.filesDir) }
                        }
                        ensureActive()
                        if (live()) {
                            val approved = LocalPluginInstall(checkNotNull(pending), direct) { scope.isActive && live() }
                            select(PluginChange(null, null, approved))
                            pending = null
                        } else problem = strings.pluginsOperationHostChanged
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: LocalPluginArchive.TooLarge) {
                        problem = strings.pluginsImportLocalTooLarge
                    } catch (_: IllegalArgumentException) {
                        problem = strings.pluginsImportLocalInvalid
                    } catch (_: Exception) {
                        problem = strings.pluginsImportLocalReadFailed
                    } finally {
                        staging = false
                        pending?.let { archive ->
                            withContext(NonCancellable + Dispatchers.IO) { runCatching { archive.discard() } }
                        }
                    }
                }
            }
        }
    }
    problem?.let {
        PluginPrompt(strings.pluginsImportLocal, it, null, strings.commonClose, {}, { problem = null })
    }
    return ArchivePicker(picking || staging) {
        if (!picking && !staging && live()) {
            picking = true
            try {
                open.launch(arrayOf("*/*"))
            } catch (_: Exception) {
                picking = false
                problem = strings.pluginsImportLocalReadFailed
            }
        }
    }
}

@Composable
internal fun PluginImportButton(strings: L10n, picker: ArchivePicker, enabled: Boolean) {
    OutlinedButton(
        onClick = picker.launch, enabled = enabled && !picker.busy,
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("plugins-import-local"),
    ) { Text(if (picker.busy) strings.pluginsInstalling else strings.pluginsImportLocal) }
}
