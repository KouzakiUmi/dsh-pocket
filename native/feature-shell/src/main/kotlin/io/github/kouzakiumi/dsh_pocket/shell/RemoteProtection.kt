package io.github.kouzakiumi.dsh_pocket.shell

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Platform signals for the active remote connection. Only user actions may ask for permission. */
interface RemoteProtectionHost {
    fun active(enabled: Boolean)
    fun visible(started: Boolean)
    fun work(running: Boolean)
    fun preferences(audio: Boolean, location: Boolean)
    fun location(): RemoteLocation
}

enum class RemoteLocation { Unknown, Foreground, Disabled, Ready }
internal enum class LocationAction { Request, Details, System, Enable }

internal fun RemoteLocation.action(requested: Boolean, rationale: Boolean) = when (this) {
    RemoteLocation.Unknown -> if (requested && !rationale) LocationAction.Details else LocationAction.Request
    RemoteLocation.Foreground -> LocationAction.Details
    RemoteLocation.Disabled -> LocationAction.System
    RemoteLocation.Ready -> LocationAction.Enable
}

internal class RemoteProtectionBinding(private val host: RemoteProtectionHost) {
    private var started = false
    private var closed = false
    init { host.active(true) }

    fun visible(value: Boolean) {
        if (closed || value == started) return
        started = value
        host.visible(value)
    }

    fun close() {
        if (closed) return
        closed = true
        // Retire demand first. A final visibility decrement must not start audio on logout.
        host.active(false)
        if (started) host.visible(false)
    }
}

private const val AUDIO = "remote_background_audio"
private const val LOCATION = "remote_background_location"
private data class Options(val audio: Boolean, val location: Boolean)
private val updates = Mutex()

// Serialize cold-start reads with settings writes. Finishing a durable change must also
// signal the process-wide service if the user closes Settings during the disk write.
private suspend fun RemoteProtectionHost.options(
    context: Context, key: String? = null, enable: Boolean = false,
): Options = updates.withLock {
    if (key == LOCATION && enable) check(location() == RemoteLocation.Ready)
    withContext(NonCancellable) {
        val result = withContext(Dispatchers.IO) {
            val prefs = FlutterSharedPrefsStore(context.applicationContext)
            if (key != null) check(prefs.putBoolean(key, enable))
            Options(prefs.boolean(AUDIO) == true, prefs.boolean(LOCATION) == true)
        }
        preferences(result.audio, result.location)
        result
    }
}

@Composable
internal fun RemoteProtectionEffect(host: RemoteProtectionHost, model: ChatHostModel, lifecycle: Lifecycle) {
    val login = model.loginIdentity
    val context = LocalContext.current.applicationContext
    LaunchedEffect(host, login) {
        try { host.options(context) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { host.preferences(false, false) }
    }
    DisposableEffect(host, login, lifecycle) {
        val binding = RemoteProtectionBinding(host)
        fun update() = binding.visible(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        val observer = LifecycleEventObserver { _, _ -> update() }
        lifecycle.addObserver(observer)
        update()
        onDispose {
            lifecycle.removeObserver(observer)
            binding.close()
        }
    }
    val selected = model.selection
    LaunchedEffect(host, login, selected) {
        // Keep consuming the existing mux while the Activity is stopped. A nested
        // destination never registers another main reader.
        val rows = snapshotFlow { model.hostSessions }
        val session = selected?.session
        if (session == null) {
            rows.collect { sessions -> host.work(sessions.any { it.running }) }
        } else {
            combine(rows, session.state, session.hostWork) { sessions, frame, live ->
                frame.running || live.hasWork(sessions, frame.session)
            }.collect { host.work(it) }
        }
    }
}

@Composable
internal fun RemoteProtectionRows(strings: L10n, host: RemoteProtectionHost, launch: (Intent) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saved by remember(host) { mutableStateOf<Options?>(null) }
    var busy by remember(host) { mutableStateOf(false) }
    var failed by remember(host) { mutableStateOf(false) }
    var requested by remember(host) { mutableStateOf(false) }
    var waiting by remember(host) { mutableStateOf(false) }
    fun save(key: String? = null, value: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                saved = host.options(context, key, value)
                failed = false
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    LaunchedEffect(host) { save() }
    fun explain() = Toast.makeText(context, strings.remoteBackgroundLocationPermission, Toast.LENGTH_SHORT).show()
    val request = rememberLauncherForActivityResult(RequestPermission()) {
        if (waiting) {
            waiting = false
            requested = true
            if (host.location() == RemoteLocation.Ready) save(LOCATION, true) else explain()
        }
    }
    val enabled = saved != null && !busy && !waiting
    DshSettingsSection(title = strings.remoteBackgroundProtectionTitle) {
        DshSettingsSwitchRow(strings.backgroundProtectionAudio, saved?.audio == true,
            { save(AUDIO, it) }, Modifier.testTag("remote-background-audio"),
            subtitle = strings.remoteBackgroundAudioHint, enabled = enabled)
        DshSettingsSwitchRow(strings.backgroundProtectionLocation, saved?.location == true, { on ->
            val permission = Manifest.permission.ACCESS_COARSE_LOCATION
            val rationale = context.findComponentActivity()?.shouldShowRequestPermissionRationale(permission) == true
            if (!on) save(LOCATION, false)
            else when (host.location().action(requested, rationale)) {
                LocationAction.Enable -> save(LOCATION, true)
                LocationAction.System -> { launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); explain() }
                LocationAction.Details -> { launch(appInfo(context)); explain() }
                LocationAction.Request -> {
                    waiting = true
                    try { request.launch(permission) }
                    catch (_: RuntimeException) { waiting = false; explain() }
                }
            }
        }, Modifier.testTag("remote-background-location"), subtitle = strings.remoteBackgroundLocationHint, enabled = enabled)
        if (failed) DshSettingsRow(strings.backgroundProtectionUpdateFailed, onClick = { save() })
    }
}
