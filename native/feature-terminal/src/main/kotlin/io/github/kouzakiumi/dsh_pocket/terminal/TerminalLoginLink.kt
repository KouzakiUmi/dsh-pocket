package io.github.kouzakiumi.dsh_pocket.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.net.URI
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive

// Keep the CLI sign-in allowlist separate from ordinary links. Terminal output is untrusted.
private val loginPaths = buildMap<String, List<String>> {
    fun allow(hosts: String, vararg paths: String) {
        for (host in hosts.split(' ')) put(host, paths.asList())
    }
    allow("chat.qwen.ai auth.qwen.ai login.qwen.ai claude.ai claude.com platform.claude.com opencode.ai",
        "/authorize", "/oauth", "/login", "/auth", "/device")
    allow("auth.openai.com", "/codex/device", "/oauth", "/authorize", "/login")
    allow("platform.openai.com", "/auth", "/login", "/authorize")
    allow("console.anthropic.com openrouter.ai", "/oauth", "/authorize", "/login", "/auth")
    allow("accounts.google.com", "/o/oauth2", "/signin", "/v3/signin", "/servicelogin", "/device")
    allow("github.com", "/login")
    allow("gitlab.com", "/oauth/authorize", "/users/sign_in")
    allow("login.microsoftonline.com", "/oauth2")
    allow("microsoft.com", "/devicelogin", "/link")
    allow("huggingface.co", "/oauth/authorize", "/login")
    allow("dash.cloudflare.com", "/oauth2", "/login")
    allow("vercel.com", "/oauth", "/login", "/confirm")
    allow("auth.deepseek.com platform.deepseek.com", "/oauth", "/authorize", "/login")
    allow("view.awsapps.com", "/start")
    allow("app.kiro.dev", "/signin")
    allow("app.perchai.app", "/api/perch-terminal/cli-auth/start")
    allow("app.devin.ai", "/auth/cli/continue")
}

internal fun parseTerminalLogin(raw: String): URI? {
    if (raw.length !in 1..4096 || !raw.startsWith("https://") || raw.any { it !in '!'..'~' }) return null
    val uri = runCatching { URI(raw) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (uri.rawAuthority.lowercase() != host) return null // no user info, ports or escapes
    val path = uri.rawPath.lowercase()
    if ('%' in path || path.split('/').any { it == "." || it == ".." }) return null
    val allowed = loginPaths[host]
    if (allowed != null && allowed.any { path == it || path.startsWith("$it/") }) return uri
    if (awsSsoDeviceHost.matches(host) && (path == "/device" || path == "/start" || path.startsWith("/start/"))) return uri
    // Microsoft also prefixes /oauth2 with a tenant, e.g. /common/oauth2/v2.0/authorize.
    return uri.takeIf { host == "login.microsoftonline.com" && microsoftTenantPath.matches(path) }
}

private val awsSsoDeviceHost = Regex("device\\.sso\\.[a-z0-9-]+\\.amazonaws\\.com")
private val microsoftTenantPath = Regex("/[a-z0-9.-]+/oauth2(?:/.*)?")
private val candidate = Regex("""(?<![A-Za-z0-9+./:=@_-])https://[^\s<>"'`]+""")
private val shortToken = Regex("[a-z0-9_-]{1,32}")
private const val BARS = "│┃║┆┇┊┋|"

/** Merge soft wraps before removing TUI borders. Never scan the entire scrollback or
 * offer a truncated URL from an incomplete logical line at the bottom of the screen. */
internal fun visibleTerminalLogin(lines: List<TermLine>, first: Int, last: Int): URI? {
    if (first !in lines.indices || last !in first..lines.lastIndex) return null
    var start = maxOf(first, last - 199)
    while (start > 0 && start > first - 8 && lines[start - 1].wraps) start--
    var end = last
    while (end >= start && lines[end].wraps) end--
    if (end < first) return null
    val text = terminalText(lines.subList(start, end + 1))
    if ("https://" !in text) return null
    var latest: URI? = null
    var pending = ""
    var boxed = false
    fun finish() {
        if (pending.isNotEmpty()) {
            val clean = pending.trimEnd('.', ',', ';', ':', '!', '?', ')', ']')
            parseTerminalLogin(clean)?.let { latest = it }
            pending = ""
        }
    }
    for (raw in text.lineSequence()) {
        val row = raw.trim()
        val framed = row.isNotEmpty() && (row.first() in BARS || row.last() in BARS)
        val body = row.trim { it in BARS }.trim()
        if (pending.isNotEmpty() && boxed == framed && body.isNotEmpty() && "://" !in body) {
            val token = body.takeWhile { it in '!'..'~' && it !in "<>\"`|" }
            val continuation = token.any { it in "=&?/%#" } || pending.last() in "=&?/%-_.+" ||
                (token == body && '?' in pending && shortToken.matches(token))
            if (continuation && token.isNotEmpty() && (token == body || body[token.length].isWhitespace())) {
                pending = if (pending.length + token.length > 4096) "" else pending + token
                if (token == body) continue
            }
        }
        finish()
        for (match in candidate.findAll(body)) {
            pending = match.value
            boxed = framed
            if (match.range.last != body.lastIndex) finish()
        }
    }
    finish()
    return latest
}

@Composable
internal fun TerminalLoginBar(list: LazyListState, lines: List<TermLine>, strings: L10n) {
    val currentLines by rememberUpdatedState(lines)
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf<URI?>(null) }
    fun visible(): URI? {
        val rows = list.layoutInfo.visibleItemsInfo
        if (rows.isEmpty()) return null
        return visibleTerminalLogin(currentLines, rows.first().index, rows.last().index)
    }
    LaunchedEffect(list) {
        snapshotFlow {
            val rows = list.layoutInfo.visibleItemsInfo
            Triple(currentLines, rows.firstOrNull()?.index, rows.lastOrNull()?.index)
        }.conflate().collect {
            // A busy CLI spinner must not postpone scanning indefinitely.
            delay(150)
            link = visible()
        }
    }
    val target = link ?: return
    fun act(copy: Boolean) {
        // Old callbacks cannot open a new tab's URL or act on output already erased.
        if (!scope.isActive || target != link || target != visible()) return
        try {
            if (copy) {
                val clip = ClipData.newPlainText(strings.commonCopyLink, target.toString())
                clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
                Toast.makeText(context, strings.commonCopied, Toast.LENGTH_SHORT).show()
            } else browser.openUri(target.toString())
        } catch (_: RuntimeException) {
            Toast.makeText(context, strings.commonFailedTryAgain, Toast.LENGTH_SHORT).show()
        }
    }
    Row(Modifier.fillMaxWidth().testTag("terminal-login-link-bar").padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(target.host.lowercase(), Modifier.weight(1f).testTag("terminal-login-host"),
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val button = Modifier.focusProperties { canFocus = false }
        TextButton({ act(true) }, button.testTag("terminal-login-copy")) { Text(strings.commonCopyLink) }
        TextButton({ act(false) }, button.testTag("terminal-login-open")) { Text(strings.agentAuthOpenLink) }
    }
}
