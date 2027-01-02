package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSwitch
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HIVE_ACROSS = "hive_across"

/** Unknown is local only. The legacy default applies only after a successful read of an absent key. */
@Stable
class HiveAcrossState internal constructor(private val store: PrefsStore, private val scope: CoroutineScope) {
    var enabled by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    internal var saving by mutableStateOf(false)
        private set
    internal var failed by mutableStateOf(false)
        private set

    internal suspend fun observe() {
        suspend fun read() {
            val current = withContext(Dispatchers.IO) { store.boolean(HIVE_ACROSS) ?: true }
            if (!saving) {
                enabled = current
                loaded = true
                failed = false
            }
        }
        try {
            read()
            store.changes(setOf(HIVE_ACROSS)).flowOn(Dispatchers.IO).collect { read() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            enabled = false
            failed = true
            loaded = true
        }
    }

    fun set(next: Boolean) {
        if (!loaded || saving || next == enabled && !failed) return
        saving = true
        failed = false
        if (!next) enabled = false
        scope.launch {
            try {
                check(withContext(Dispatchers.IO) { store.putBoolean(HIVE_ACROSS, next) })
                enabled = next
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                enabled = false
                failed = true
            } finally {
                saving = false
            }
        }
    }
}

@Composable
fun rememberHiveAcross(): HiveAcrossState {
    val context = LocalContext.current.applicationContext
    return rememberHiveAcross(remember(context) { FlutterSharedPrefsStore(context) })
}

@Composable
internal fun rememberHiveAcross(store: PrefsStore): HiveAcrossState {
    val scope = rememberCoroutineScope()
    val mesh = remember(store, scope) { HiveAcrossState(store, scope) }
    LaunchedEffect(mesh) { mesh.observe() }
    return mesh
}

internal val LocalHiveAcross = compositionLocalOf<HiveAcrossState?> { null }

@Composable
internal fun HiveAcrossRow(mesh: HiveAcrossState, s: L10n) {
    val editable = mesh.loaded && !mesh.saving
    Row(Modifier.fillMaxWidth().testTag("hive-across")
        .toggleable(value = mesh.enabled, enabled = editable, role = Role.Switch, onValueChange = mesh::set)
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(s.hiveAcross, style = MaterialTheme.typography.bodyMedium)
            Text(s.hiveAcrossAbout, style = MaterialTheme.typography.bodySmall)
            if (mesh.failed) Text(s.commonSaveFailed, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error)
        }
        DshSwitch(checked = mesh.enabled, onCheckedChange = null, enabled = editable)
    }
}
