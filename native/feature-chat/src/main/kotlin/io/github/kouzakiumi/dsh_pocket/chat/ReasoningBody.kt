package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate

val LocalReasoningTranslator = compositionLocalOf<ReasoningTranslator?> { null }

@Composable
internal fun ReasoningBody(
    original: String, active: Boolean, expanded: Boolean, s: L10n?, body: @Composable (String) -> Unit,
) {
    val host = LocalReasoningTranslator.current
    if (s == null || host == null) {
        if (expanded) body(original)
        return
    }
    var limits by remember(host, expanded) { mutableStateOf<TranslationLimits?>(null) }
    var probeFailed by remember(host, expanded) { mutableStateOf(false) }
    var chosen by remember(host) { mutableStateOf<TranslationLimits?>(null) }
    var showing by remember(host) { mutableStateOf(false) }
    var translationFailed by remember(host) { mutableStateOf(false) }
    var pending by remember(host) { mutableStateOf(false) }
    var attempt by remember(host) { mutableIntStateOf(0) }
    val cache = remember(host) { mutableStateMapOf<String, String>() }
    val source by rememberUpdatedState(original)
    val streaming by rememberUpdatedState(active)
    fun clearSelection() {
        chosen = null
        showing = false
        translationFailed = false
        cache.clear()
    }
    LaunchedEffect(host, expanded, attempt) {
        if (!expanded) return@LaunchedEffect
        try {
            if (limits == null) {
                limits = host.limits()
                // Only resume a previous selection if the host still accepts the same settings.
                if (limits != chosen) clearSelection()
            }
            val accepted = chosen ?: return@LaunchedEffect
            if (!translationFailed) {
                // Keep a single in-flight translation when the trailing paragraph changes.
                snapshotFlow { source to streaming }.conflate().collect { (text, running) ->
                    for (part in reasoningFragments(text, running, accepted.max)) {
                        if (!part.complete || part.text.isBlank() || part.text in cache) continue
                        if (source != text && !source.startsWith(text)) break
                        pending = true
                        cache[part.text] = host.translate(accepted, part.text)
                    }
                    pending = false
                }
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: TranslationEndpointAbsent) {
            // The bundle can disappear after limits succeeded. Reprobe only on re-expansion.
            limits = null
            clearSelection()
        }
        catch (_: Exception) {
            if (limits == null) probeFailed = true else translationFailed = true
        }
        finally { pending = false }
    }
    if (!expanded) return
    val available = limits
    val spec = chosen?.takeIf { available != null }
    val failed = probeFailed || (spec != null && translationFailed)
    val offer = remember(available, original, spec) {
        spec == null && available != null && reasoningNeedsTranslation(original, available.target)
    }
    if (failed || offer || spec != null) {
        Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (failed) Text(s.chatTranslationUnavailable, style = MaterialTheme.typography.labelMedium)
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.combinedClickable(
                    onLongClick = host.settings,
                    onClick = {
                        when {
                            probeFailed -> { probeFailed = false; attempt++ }
                            translationFailed -> { translationFailed = false; attempt++ }
                            spec != null -> showing = !showing
                            available != null -> { chosen = available; showing = true; attempt++ }
                        }
                    },
                ).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ChatGlyph(if (failed) 0xe024 else 0xe0ad, size = 14)
                    Text(when {
                        failed -> s.commonRetry
                        spec == null -> s.chatTranslate
                        showing -> s.chatViewOriginal
                        else -> s.chatViewTranslation
                    }, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (pending && !failed) CircularProgressIndicator(
                Modifier.size(12.dp).semantics { contentDescription = s.chatTranslating }, strokeWidth = 1.6.dp)
        }
    }
    val parts = remember(original, active, spec) { spec?.let { reasoningFragments(original, active, it.max) } }
    val display = if (showing && !failed && parts != null) buildString {
        for (part in parts) {
            append(if (part.complete) cache[part.text] ?: part.text else part.text)
            append(part.suffix)
        }
    }.trim() else original
    body(display)
}
