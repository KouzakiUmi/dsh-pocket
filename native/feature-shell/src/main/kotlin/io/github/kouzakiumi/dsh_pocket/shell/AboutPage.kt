package io.github.kouzakiumi.dsh_pocket.shell

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.viewModelScope
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val POCKET_AUTHOR = "KouzakiUmi"
private const val SOURCE = "https://github.com/$POCKET_REPO"
private const val UPSTREAM_AUTHOR = "ccch1mneyyy"
private val writes = Mutex()
private val knockFeedback = object : DshFeedback {}
private enum class KeepsakeView { Ticket, Cabinet }

internal data class AboutProfile(val id: String, val title: String, val handle: String, val url: String)

internal fun authorProfiles(s: L10n) = listOf(
    AboutProfile("about-author-website", s.hubAboutWebsite, "github.com/$POCKET_REPO", SOURCE),
    AboutProfile("about-author-github", s.hubAboutGithub, "@$POCKET_AUTHOR", "https://github.com/$POCKET_AUTHOR"),
    AboutProfile("about-author-bilibili", s.hubAboutBilibili, "space.bilibili.com/3044708", "https://space.bilibili.com/3044708"),
)

internal fun upstreamProfiles(s: L10n) = listOf(
    AboutProfile("about-upstream-repo", s.hubAboutUpstreamRepo, "github.com/$UPSTREAM_AUTHOR/dsh-go",
        "https://github.com/$UPSTREAM_AUTHOR/dsh-go"),
    AboutProfile("about-upstream-website", s.hubAboutPersonalSite, "chimneys.ai", "https://chimneys.ai"),
    AboutProfile("about-upstream-github", s.hubAboutGithub, "@$UPSTREAM_AUTHOR", "https://github.com/$UPSTREAM_AUTHOR"),
    AboutProfile("about-upstream-bilibili", s.hubAboutBilibili, "ccchimneyyy", "https://b23.tv/9WBns6Y"),
    AboutProfile("about-upstream-x", s.hubAboutX, "@cccch1mneyyyy", "https://x.com/cccch1mneyyyy"),
)

internal fun openAboutLink(s: L10n, link: String, open: (String) -> Unit, copy: (String) -> Unit): String? =
    if (runCatching { open(link) }.isSuccess) null
    else if (runCatching { copy(link) }.isSuccess) s.shellBrowserUrlCopied else s.stateBrowserOpenFailed

@Suppress("DEPRECATION")
@Composable
internal fun AboutPage(model: ShellModel, s: L10n, navigate: (ShellPage) -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { FlutterSharedPrefsStore(context.applicationContext) }
    val browser = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val update by model.updates.state.collectAsState()
    val initial = remember(store) { AboutKeepsakes.restore(runCatching { store.string(KEEPSAKE_KEY) }.getOrNull()) }
    AboutContent(
        s, update.current, initial, navigate,
        remote = { hasSavedSshHost(runCatching { store.string("remote_ssh_hosts") }.getOrNull()) },
        persist = { state ->
            // The user may leave the page immediately after visiting a profile. Serialize writes
            // under the shell owner, keeping existing legacy data and the earliest unlock times.
            model.viewModelScope.launch {
                writes.withLock {
                    withContext(Dispatchers.IO) {
                        runCatching { store.putString(KEEPSAKE_KEY, state.saveOver(store.string(KEEPSAKE_KEY))) }
                    }
                }
            }
        },
        open = { link ->
            openAboutLink(s, link, { browser.openUri(it) }, { clipboard.setText(AnnotatedString(it)) })?.let {
                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            }
        },
    ) { UpdateRows(model.updates, s, onPair = { navigate(ShellPage.AndroidShell) }) }
}

@Composable
internal fun AboutContent(
    s: L10n, installed: InstalledPocket, initial: AboutKeepsakes, navigate: (ShellPage) -> Unit,
    remote: () -> Boolean, persist: (AboutKeepsakes) -> Unit, open: (String) -> Unit,
    now: () -> Long = System::currentTimeMillis, elapsed: () -> Long = SystemClock::elapsedRealtime,
    updates: @Composable () -> Unit,
) {
    var keepsakes by remember { mutableStateOf(initial) }
    var knocks by remember { mutableStateOf(AuthorKnocks()) }
    var view by remember { mutableStateOf<KeepsakeView?>(null) }
    val feedback = LocalDshFeedback.current
    fun change(next: AboutKeepsakes) {
        if (keepsakes == next) return
        keepsakes = next
        persist(next)
    }
    fun cabinet() {
        feedback.emit(DshBeat.Tap)
        change(keepsakes.sync(now(), remote()))
        view = KeepsakeView.Cabinet
    }
    fun knock() {
        if (keepsakes.unlocked != null) return cabinet()
        val next = knocks.tap(elapsed())
        if (next.count >= REQUIRED_KNOCKS) {
            knocks = AuthorKnocks()
            feedback.emit(DshBeat.Launch)
            feedback.emit(DshBeat.Success, haptic = false)
            change(keepsakes.sync(now(), remote(), unlock = true))
            view = KeepsakeView.Ticket
        } else {
            feedback.emit(when (next.count) {
                in 1..3 -> DshBeat.Tick
                in 4..6 -> DshBeat.Tap
                else -> DshBeat.Press
            })
            knocks = next
        }
    }
    LaunchedEffect(Unit) { if (keepsakes.unlocked != null) change(keepsakes.sync(now(), remote())) }
    LaunchedEffect(knocks) {
        val started = knocks
        if (started.count != 0) {
            delay(KNOCK_GAP)
            if (knocks == started) knocks = AuthorKnocks()
        }
    }
    DshSettingsSection(title = "DSH Pocket") {
        val version = installed.name + if (installed.code > 0) " (" + installed.code + ")" else ""
        DshSettingsValueRow(s.commonVersion, version, settingFocus("commonVersion").testTag("version"))
    }
    updates()
    DshSettingsSection(footer = s.shellUsageTermsBody) {
        DshSettingsRow(s.starSettingsTitle, Modifier.testTag("settings-star"), onClick = { open(SOURCE) })
        DshSettingsRow(s.hubSettingsLicenses, Modifier.testTag("licenses"), onClick = { navigate(ShellPage.Licenses) })
        LocalAskGuide.current?.let { guide ->
            DshSettingsRow(s.askAiHelpTitle, settingFocus("askAiHelpTitle").testTag("about-ask"), subtitle = s.askAiHelpSubtitle,
                onClick = { guide.open(GuideTopic.Overview) })
        }
        DshSettingsRow(s.shellOfficialGithubRepo, onClick = { open(SOURCE) })
        DshSettingsRow(s.hubPrivacy, onClick = { navigate(ShellPage.Privacy) })
    }
    DshSettingsSection(title = s.hubAboutAuthor) {
        val hint = when {
            knocks.count >= 4 -> s.easterEggKnockHint((REQUIRED_KNOCKS - knocks.count).toLong())
            keepsakes.unlocked != null -> s.easterEggKeepsakePill(keepsakes.badges.size.toLong(), KeepsakeBadge.entries.size.toLong())
            else -> null
        }
        // The author owns the escalating feedback. Suppress the generic row tap for this row only.
        CompositionLocalProvider(LocalDshFeedback provides knockFeedback) {
            DshSettingsRow(POCKET_AUTHOR, Modifier.testTag("about-author-name"), value = hint, onClick = ::knock)
        }
        for (profile in authorProfiles(s)) ProfileRow(profile) {
            if (profile.id == "about-author-website") change(keepsakes.visit(now()))
            open(profile.url)
        }
    }
    DshSettingsSection(title = s.hubAboutUpstream + " · " + UPSTREAM_AUTHOR,
        footer = s.appSlogan + "\n\n" + s.stateAppDisclaimer) {
        for (profile in upstreamProfiles(s)) ProfileRow(profile) { open(profile.url) }
    }
    when (view) {
        KeepsakeView.Ticket -> BoardingPass(s, keepsakes, installed.name, ::cabinet) { view = null }
        KeepsakeView.Cabinet -> KeepsakeCabinet(s, keepsakes, reopen = {
            feedback.emit(DshBeat.Tap)
            view = KeepsakeView.Ticket
        }) { view = null }
        null -> Unit
    }
}

@Composable
private fun ProfileRow(profile: AboutProfile, visit: () -> Unit) {
    DshSettingsRow(profile.title, Modifier.testTag(profile.id), subtitle = profile.handle,
        trailing = { ChatGlyph(0xe00a, size = 18, color = DshThemeTokens.colors.textTertiary) },
        onClick = visit)
}
