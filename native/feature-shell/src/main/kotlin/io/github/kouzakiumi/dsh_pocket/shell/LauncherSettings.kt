package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ComponentName
import android.widget.ImageView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsScaffold
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsSection
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bound only by the application that owns the launcher components and their persisted state. */
interface LauncherIconHost {
    fun install()
    val images: Map<String, Int>
    fun entry(): ComponentName
    fun current(): String
    suspend fun select(id: String): String
}

@Composable
fun LauncherSettings(strings: L10n, host: LauncherIconHost, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var selected by remember(host) { mutableStateOf<String?>(null) }
    var busy by remember(host) { mutableStateOf(true) }
    var failed by remember(host) { mutableStateOf(false) }
    var retryChoice by remember(host) { mutableStateOf<String?>(null) }
    var changed by remember(host) { mutableStateOf(false) }
    suspend fun refresh(choice: String? = null) {
        busy = true
        failed = false
        changed = false
        try {
            selected = withContext(Dispatchers.IO) { if (choice == null) host.current() else host.select(choice) }
            changed = choice != null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
            retryChoice = choice
            selected = withContext(Dispatchers.IO) { runCatching { host.current() }.getOrNull() }
        } finally {
            busy = false
        }
    }

    LaunchedEffect(host) { refresh() }
    DshSettingsScaffold(strings.pluginsAppIcon, onNavigateBack = onBack, backContentDescription = strings.commonBack) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (failed) item {
            DshSettingsRow(strings.pluginsIconChangeFailed, value = strings.commonRetry,
                enabled = !busy, onClick = { scope.launch { refresh(retryChoice) } })
        }
        item {
            DshSettingsSection() {
                for ((id, icon) in host.images) {
                    val name = when (id) {
                        "mist" -> strings.stateIconMist
                        "night" -> strings.stateIconNight
                        "frost" -> strings.stateIconFrost
                        "ink" -> strings.stateIconInk
                        else -> continue
                    }
                    DshSettingsRow(
                        title = name, enabled = !busy,
                        leading = {
                            // ImageView lets Android draw each adaptive mipmap with the device's own mask.
                            AndroidView(factory = { ImageView(it) }, modifier = Modifier.size(40.dp)) {
                                it.setImageResource(icon)
                            }
                        },
                        trailing = { RadioButton(selected == id, onClick = null, enabled = !busy) },
                        onClick = { if (!busy && selected != id) scope.launch { refresh(id) } },
                    )
                }
            }
        }
        item { DshSettingsRow(if (changed) strings.pluginsIconChanged else strings.viewTipLauncher) }
    }
}
