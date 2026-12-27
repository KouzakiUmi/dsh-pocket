package io.github.kouzakiumi.dsh_pocket.shell

import android.content.ComponentName
import android.widget.ImageView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
    DshSettingsScaffold(strings.pluginsAppIcon, onNavigateBack = onBack, backContentDescription = strings.commonBack) {
        item { LauncherOptions(strings, host, standalone = true) }
    }
}

@Composable
internal fun LauncherOptions(strings: L10n, host: LauncherIconHost, standalone: Boolean = false) {
    val scope = rememberCoroutineScope()
    var selected by remember(host) { mutableStateOf<String?>(null) }
    var busy by remember(host) { mutableStateOf(true) }
    var failed by remember(host) { mutableStateOf(false) }
    var retryChoice by remember(host) { mutableStateOf<String?>(null) }
    var changed by remember(host) { mutableStateOf(false) }
    var picture by remember(host) { mutableStateOf(false) }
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
    val colors = MaterialTheme.colorScheme
    DshSettingsSection(title = if (standalone) null else strings.pluginsAppIcon) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) {
            DshSettingsRow(strings.pluginsIconChangeFailed, value = strings.commonRetry,
                enabled = !busy, onClick = { scope.launch { refresh(retryChoice) } })
        }
        Row(Modifier.fillMaxWidth().padding(16.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((id, icon) in host.images) {
                val name = when (id) {
                    "mist" -> strings.stateIconMist
                    "night" -> strings.stateIconNight
                    "frost" -> strings.stateIconFrost
                    "ink" -> strings.stateIconInk
                    else -> continue
                }
                val picked = selected == id
                Column(Modifier.weight(1f).testTag("app-icon-" + id)
                    .selectable(picked, enabled = !busy && selected != null, role = Role.RadioButton) {
                        if (!busy && !picked) scope.launch { refresh(id) }
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.sizeIn(maxWidth = 66.dp).fillMaxWidth().aspectRatio(1f)
                        .then(if (picked) Modifier.border(2.dp, colors.primary, LauncherMask) else Modifier)
                        .padding(5.dp)) {
                        // Use the actual adaptive mipmap under the same launcher mask as its selection ring.
                        AndroidView(factory = { ImageView(it) }, modifier = Modifier.fillMaxSize()) {
                            it.setImageResource(icon)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(name, style = MaterialTheme.typography.labelMedium,
                        color = if (picked) colors.primary else colors.onSurfaceVariant,
                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (host is PictureShortcutHost) {
            DshSettingsRow(strings.iconShortcutRow, settingFocus("iconShortcutRow"), subtitle = strings.iconShortcutRowSubtitle,
                enabled = !busy, onClick = { picture = true })
        }
        if (changed || standalone) DshSettingsRow(if (changed) strings.pluginsIconChanged else strings.viewTipLauncher)
    }
    if (picture && host is PictureShortcutHost) PictureShortcutSheet(strings, host) { picture = false }
}
