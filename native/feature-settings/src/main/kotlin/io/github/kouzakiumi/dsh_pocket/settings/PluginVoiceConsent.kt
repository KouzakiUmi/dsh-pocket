package io.github.kouzakiumi.dsh_pocket.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val VOICE_KEY = "native_plugins.voice"
private val consentLock = Mutex()
private val decisions = mutableStateMapOf<String, Boolean>()

/** Flutter saves a tri-state per host and package. Dismissing the question is not a denial. */
internal fun pluginConsent(entries: List<String>, key: String): Boolean? =
    when (entries.lastOrNull { it == "1:$key" || it == "0:$key" }) {
        "1:$key" -> true
        "0:$key" -> false
        else -> null
    }

internal fun updatedPluginConsent(entries: List<String>, key: String, allow: Boolean): List<String> =
    entries.filterNot { it == "1:$key" || it == "0:$key" } + (if (allow) "1:$key" else "0:$key")

internal class PluginVoiceConsent(private val context: Context, private val host: String?) {
    private class Question(val title: String, val valid: () -> Boolean) {
        val answer = CompletableDeferred<Boolean?>()
    }
    private var prompt by mutableStateOf<Question?>(null)
    private var permission by mutableStateOf<Question?>(null)

    fun allowed(pkg: String) = decisions["$host|$pkg"] == true

    suspend fun read(pkg: String): Boolean? {
        if (host.isNullOrBlank()) return false
        val key = "$host|$pkg"
        return consentLock.withLock {
            decisions[key] ?: withContext(Dispatchers.IO) {
                pluginConsent(FlutterSharedPrefsStore(context).stringList(VOICE_KEY).orEmpty(), key)
            }?.also { decisions[key] = it }
        }
    }

    suspend fun save(pkg: String, allow: Boolean, valid: () -> Boolean) {
        check(!host.isNullOrBlank() && validPluginName(pkg))
        val key = "$host|$pkg"
        consentLock.withLock {
            check(valid())
            if (!allow) decisions[key] = false
            withContext(Dispatchers.IO) {
                val prefs = FlutterSharedPrefsStore(context)
                val entries = updatedPluginConsent(prefs.stringList(VOICE_KEY).orEmpty(), key, allow)
                check(valid() && prefs.putStringList(VOICE_KEY, entries))
            }
            decisions[key] = allow
        }
    }

    private suspend fun Question.await(): Boolean? {
        while (!answer.isCompleted && valid()) delay(100)
        return if (valid()) answer.await() else null
    }

    suspend fun ask(pkg: String, title: String, valid: () -> Boolean): Boolean {
        read(pkg)?.let { return it && valid() }
        if (prompt != null || !valid()) return false
        val question = Question(title, valid)
        prompt = question
        return try {
            val decision = question.await() ?: return false
            save(pkg, decision, valid)
            decision && valid()
        } finally { prompt = null }
    }

    suspend fun grant(activity: Activity, valid: () -> Boolean): Boolean {
        fun granted() = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (permission != null || !valid()) return false
        if (granted()) return true
        val request = Question("", valid)
        permission = request
        return try { request.await() == true && valid() && granted() } finally { permission = null }
    }

    @Composable
    fun Dialogs(strings: L10n) {
        prompt?.let { question ->
            PluginVoiceQuestion(strings, question.title) { question.answer.complete(it) }
        }
        permission?.let { request ->
            key(request) {
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                    if (permission === request) request.answer.complete(it && request.valid())
                }
                LaunchedEffect(request) {
                    if (request.valid() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        try { launcher.launch(Manifest.permission.RECORD_AUDIO) }
                        catch (_: Exception) { request.answer.complete(false) }
                    } else request.answer.complete(false)
                }
            }
        }
    }
}

@Composable
internal fun PluginVoiceQuestion(strings: L10n, title: String, answer: (Boolean?) -> Unit) {
    AlertDialog(
        onDismissRequest = { answer(null) },
        title = { Text(strings.plugslotsVoiceAsk(title)) },
        text = { Text(strings.plugslotsVoiceWhen) },
        confirmButton = { Button(onClick = { answer(true) }) { Text(strings.plugslotsAllow) } },
        dismissButton = { TextButton(onClick = { answer(false) }) { Text(strings.plugslotsVoiceDeny) } },
    )
}
