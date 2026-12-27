package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val routePattern = Regex("phone-task-[a-f0-9]{32}")
fun isPhoneRoute(name: String) = routePattern.matches(name)

interface PhoneRouteHost {
    suspend fun inspectRoute(activity: Activity, sessionId: String, name: String): PhoneRouteReview?
}

class RouteTarget(val label: String, val packageName: String)

class PhoneRouteReview(
    val summary: String, val revision: String, val apps: List<RouteTarget>, val current: () -> Boolean,
    private val release: () -> Unit, private val prepare: suspend (RouteTarget) -> PreparedPhoneRoute?,
) {
    private var consumed = false
    fun dismiss() {
        if (!consumed) {
            consumed = true
            release()
        }
    }

    suspend fun confirm(target: RouteTarget, confirmed: Boolean, active: () -> Boolean): PreparedPhoneRoute? {
        fun valid() = !consumed && active() && current()
        if (!confirmed || apps.none { it === target } || !valid()) return null
        val prepared = prepare(target) ?: return null
        if (!valid() || !prepared.current()) {
            prepared.discard()
            return null
        }
        consumed = true
        return prepared
    }
}

class PreparedPhoneRoute(
    invocation: String, val current: () -> Boolean, private val revoke: () -> Unit,
) {
    init { require(Regex("[a-f0-9]{32}").matches(invocation)) }
    private val instruction = """{"operation":"start","invocation":"$invocation"}"""
    fun text(s: L10n) = s.phoneSkillReplayStartText(instruction)
    var sending by mutableStateOf(false)
        private set
    private var closed = false

    fun discard() {
        if (!closed && !sending) {
            closed = true
            revoke()
        }
    }

    /** Once only. Changing conversation must not cancel a route already accepted by the Host. */
    suspend fun queue(active: () -> Boolean, deliver: suspend () -> Unit): Boolean {
        if (closed || sending || !active() || !current()) return false
        sending = true
        return try {
            deliver()
            closed = true
            true
        } finally {
            sending = false
            if (!closed) discard()
        }
    }
}

@Composable
internal fun PhoneRouteReviewDialog(
    s: L10n, read: suspend () -> PhoneRouteReview?, current: () -> Boolean,
    close: () -> Unit, selected: (PreparedPhoneRoute) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(true) }
    var stale by remember { mutableStateOf(false) }
    var inspection by remember { mutableStateOf<PhoneRouteReview?>(null) }
    var app by remember { mutableStateOf<RouteTarget?>(null) }
    var confirmed by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(current)
    DisposableEffect(Unit) { onDispose { inspection?.dismiss() } }
    LaunchedEffect(Unit) {
        try {
            if (latest()) inspection = read()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { inspection = null }
        stale = !latest()
        busy = false
    }
    val review = inspection
    AlertDialog(onDismissRequest = close, title = { Text(s.phoneSkillReplayReview) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when {
                    stale -> Text(s.phoneSkillReplaySourceChanged)
                    review != null -> {
                        Text(review.summary)
                        Text(s.phoneSkillBundleRevision(review.revision), style = MaterialTheme.typography.bodySmall)
                        review.apps.forEach { option ->
                            TextButton(onClick = { app = option; confirmed = false }, enabled = !busy,
                                modifier = Modifier.fillMaxWidth().testTag("route-app-" + option.packageName)) {
                                RadioButton(selected = app === option, onClick = null)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(option.label)
                                    Text(option.packageName, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        TextButton(onClick = { confirmed = !confirmed }, enabled = !busy && app != null,
                            modifier = Modifier.testTag("route-check")) {
                            Checkbox(confirmed, onCheckedChange = null)
                            Text(s.phoneSkillReplayConfirm, Modifier.weight(1f))
                        }
                    }
                    !busy -> Text(s.phoneSkillReplayUnavailable)
                }
            }
        }, dismissButton = { TextButton(onClick = close) { Text(s.commonCancel) } },
        confirmButton = {
            TextButton(enabled = !busy && confirmed && review != null && app != null && !stale,
                modifier = Modifier.testTag("route-prepare"), onClick = click@{
                    val target = app ?: return@click
                    if (busy || !confirmed || review == null) return@click
                    busy = true
                    scope.launch {
                        val ready = try { review.confirm(target, confirmed) { latest() } }
                            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        busy = false
                        if (ready == null) stale = true else selected(ready)
                    }
                }) { Text(s.phoneSkillReplayToComposer) }
        })
}

@Composable
internal fun PreparedPhoneRouteCard(
    route: PreparedPhoneRoute, s: L10n, enabled: Boolean, close: () -> Unit, send: () -> Unit,
) {
    Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("route-pending"),
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(s.phoneSkillReplayReview, style = MaterialTheme.typography.titleSmall)
            SelectionContainer {
                Text(route.text(s), Modifier.heightIn(max = 128.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = close, enabled = !route.sending) { Text(s.commonClose) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = send, enabled = enabled && !route.sending) { Text(s.phoneSkillReplayQueue) }
            }
        }
    }
}
