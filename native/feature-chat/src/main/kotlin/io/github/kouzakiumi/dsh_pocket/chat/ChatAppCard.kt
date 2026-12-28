package io.github.kouzakiumi.dsh_pocket.chat

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal val LocalAppStreaming = compositionLocalOf { false }

@Composable
private fun appCss(): String {
    val scheme = MaterialTheme.colorScheme
    val colors = DshThemeTokens.colors
    val dark = scheme.surface.red + scheme.surface.green + scheme.surface.blue < 1.5f
    fun Color.css() = "#" + (toArgb() and 0xffffff).toString(16).padStart(6, '0')
    return ":root{--dsh-bg:${scheme.surface.css()};--dsh-surface:${scheme.surfaceContainer.css()};" +
        "--dsh-text:${scheme.onSurface.css()};--dsh-text-2:${scheme.onSurfaceVariant.css()};" +
        "--dsh-text-3:${colors.textTertiary.css()};--dsh-accent:${scheme.primary.css()};" +
        "--dsh-on-accent:${scheme.onPrimary.css()};--dsh-border:${scheme.onSurface.css()}${if (dark) "24" else "1f"};" +
        "--dsh-success:${colors.success.css()};--dsh-warning:${colors.warning.css()};--dsh-danger:${colors.danger.css()};" +
        "--dsh-radius:12px;--dsh-pad:16px;--dsh-font:system-ui,-apple-system,\"PingFang SC\",\"HarmonyOS Sans SC\"," +
        "\"Noto Sans CJK SC\",\"Microsoft YaHei\",sans-serif;--dsh-mono:ui-monospace,\"JetBrains Mono\",\"SF Mono\",Menlo,Consolas,monospace}" +
        ":where(:root){color-scheme:${if (dark) "dark" else "light"};background:transparent;color:var(--dsh-text);" + appBaseStyle
}

@Composable
private fun AppViewport(session: ChatAppSession, modifier: Modifier) {
    val view = session.web ?: return
    AndroidView(factory = { FrameLayout(it) }, modifier = modifier.testTag("chat-app-viewport"),
        onRelease = { it.removeAllViews() }, update = { holder ->
            if (view.parent !== holder) {
                (view.parent as? ViewGroup)?.removeView(view)
                holder.removeAllViews()
                holder.addView(view, FrameLayout.LayoutParams(-1, -1))
            }
        })
}

@Composable
internal fun ChatAppCard(
    block: MarkdownBlock.CodeBlock, strings: L10n, html: Boolean, draft: ((String) -> Unit)?,
    onLink: (String) -> Unit, source: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val code = block.code
    val title = remember(code, strings) { miniAppTitle(code) ?: if (html) strings.chatHtmlPage else strings.viewAppUntitled }
    val bytes = remember(code) { code.encodeToByteArray().size }
    val writing = !block.closed && LocalAppStreaming.current
    val reason = when {
        writing -> strings.viewAppWriting + " · " + strings.viewAppLines((code.trimEnd().count { it == '\n' } + 1).toLong())
        !block.closed || code.isBlank() -> strings.viewAppIncomplete
        bytes > MINI_APP_LIMIT -> strings.viewAppTooLarge((bytes + 1023L) / 1024, MINI_APP_LIMIT.toLong() / 1024)
        else -> null
    }
    val app = remember(code, context) { ChatAppSession(code, deviceAppBudget(context)) }
    var showCode by remember(app) { mutableStateOf(false) }
    var showErrors by remember(app) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var active by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle, app) {
        val observer = LifecycleEventObserver { owner, _ ->
            active = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (!active) app.quiet(true)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); app.close() }
    }
    val css = appCss()
    val zoom = (LocalDensity.current.fontScale * 100).toInt().coerceIn(50, 300)
    val visible = active && (app.fullscreen || app.visible && !showCode)
    LaunchedEffect(app, visible, reason, app.web, app.stopped) {
        app.quiet(!visible)
        if (visible && reason == null && app.web == null && !app.stopped && !html) {
            delay(160)
            withContext(Dispatchers.Main.immediate) {
                if (app.visible && !app.stopped && app.web == null && active && !showCode) {
                    app.start(context, false, css, zoom)
                }
            }
        }
    }
    LaunchedEffect(app, css, zoom) { app.restyle(css, zoom) }
    fun run() {
        if (reason != null) return
        showCode = false
        app.start(context, true, css, zoom)
        if (html && app.web != null) app.fullscreen = true
    }

    @Composable fun header(full: Boolean) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            if (!writing && !full) TextButton(onClick = { showCode = !showCode }) {
                Text(if (showCode) strings.chatPreview else strings.viewAppSource)
            }
            if (app.web != null && !showCode) {
                TextButton(onClick = ::run) { Text(strings.viewAppReload) }
                if (!full) TextButton(onClick = { app.fullscreen = true }) { Text(strings.viewAppFullscreen) }
            }
            if (full) IconButton(onClick = { if (html) app.close() else app.fullscreen = false }) {
                Icon(DshIcons.Close, strings.commonClose)
            }
        }
    }
    @Composable fun errors() {
        if (app.left) Text(strings.viewAppLeft, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
        if (app.errors.isNotEmpty()) TextButton(onClick = { showErrors = true }) {
            Text(strings.viewAppErrors(app.errors.size.toLong()), color = MaterialTheme.colorScheme.error)
        }
    }

    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    Surface(modifier = Modifier.fillMaxWidth().testTag("chat-app-card").onGloballyPositioned {
        app.visible = !it.boundsInWindow().isEmpty
    }, shape = style.cardShape(), color = surfaces.card.effectiveFill(surfaces.blurEnabled),
        border = BorderStroke(style.borderWidth, surfaces.card.hairline)) {
        Column {
            header(false)
            when {
                showCode -> source()
                reason != null -> {
                    ChatShimmerText(reason, active = writing, modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium)
                    if (writing) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                app.fullscreen -> Text(strings.viewAppInFullscreen, Modifier.padding(16.dp))
                app.web == null -> {
                    if (app.stopped) Text(strings.viewAppClosed, Modifier.padding(horizontal = 12.dp))
                    TextButton(onClick = ::run, modifier = Modifier.testTag("chat-app-run")) {
                        Text(if (html) strings.chatPreview else strings.viewAppTapToRun)
                    }
                }
                else -> {
                    if (!app.ready) LinearProgressIndicator(Modifier.fillMaxWidth())
                    AppViewport(app, Modifier.fillMaxWidth().height(app.height.dp))
                    errors()
                }
            }
        }
    }
    if (app.fullscreen && app.web != null) {
        Dialog(onDismissRequest = { if (html) app.close() else app.fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column {
                    header(true)
                    AppViewport(app, Modifier.fillMaxWidth().weight(1f))
                    errors()
                }
            }
        }
    }
    app.link?.let { url ->
        AlertDialog(onDismissRequest = { app.link = null }, text = { Text(strings.viewAppOpenLink(URI(url).host)) },
            confirmButton = { TextButton(onClick = { app.link = null; onLink(url) }) { Text(strings.viewAppOk) } },
            dismissButton = { TextButton(onClick = { app.link = null }) { Text(strings.commonCancel) } })
    }
    if (showErrors) {
        val message = app.errors.joinToString("\n")
        AlertDialog(onDismissRequest = { showErrors = false }, title = { Text(strings.viewAppErrors(app.errors.size.toLong())) },
            text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                if (draft != null && message.isNotBlank()) TextButton(onClick = {
                    showErrors = false
                    app.fullscreen = false
                    draft(if (html) strings.chatHtmlFixMessage(title, message) else strings.viewAppFixMessage(title, message))
                }) { Text(strings.viewAppFix) }
            },
            dismissButton = { TextButton(onClick = { showErrors = false }) { Text(strings.commonClose) } })
    }
}
