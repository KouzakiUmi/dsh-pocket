package io.github.kouzakiumi.dsh_pocket.shell

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.settings.CommunityMarket
import io.github.kouzakiumi.dsh_pocket.settings.loadCommunityMarket
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun Context.openCommunityUrl(url: String): Boolean = runCatching {
    val uri = Uri.parse(url)
    require(uri.scheme.equals("https", true) && !uri.host.isNullOrEmpty())
    startActivity(Intent(Intent.ACTION_VIEW, uri))
}.isSuccess

@Composable
internal fun CommunityPage(
    strings: L10n, back: () -> Unit, forum: () -> Unit, onOpen: (ShellEntry) -> Boolean,
) {
    val context = LocalContext.current
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    val store = remember(prefs) {
        CommunityStore(prefs, bundle = {
            context.assets.open("community.json").bufferedReader().use { it.readText() }
        })
    }
    var feed by remember(store) { mutableStateOf<CommunityFeed?>(null) }
    var feedRetry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf<CommunityGroup?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    fun open(entry: ShellEntry) {
        if (!onOpen(entry)) error = strings.stateLinkOpenFailed
    }
    LaunchedEffect(store, feedRetry) {
        failed = false
        val cached = withContext(Dispatchers.IO) { store.cached() }
        feed = cached
        feed = withContext(Dispatchers.IO) { store.refresh(cached, force = feedRetry > 0) }
        failed = feed == null
    }
    val stats by produceState(emptyMap<String, CommunityCounts>(), prefs) {
        value = withContext(Dispatchers.IO) { communityStats(prefs) }
    }

    val current = feed
    val plugins = current != null && (current.plugins.isNotEmpty() || stats.isNotEmpty())
    var marketRetry by remember { mutableIntStateOf(0) }
    val locale = strings.locale.tag
    val market by produceState<Result<CommunityMarket>?>(null, plugins, marketRetry, locale) {
        value = null
        if (plugins) value = withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                @Suppress("DEPRECATION")
                val version = "${info.versionName}+${info.versionCode}"
                loadCommunityMarket(prefs, locale, version)
            }
        }
    }
    val catalog = market?.getOrNull()
    val listings = remember(current, catalog, stats) {
        if (current == null || catalog == null) emptyList()
        else communityListings(current.plugins, catalog.entries, stats)
    }

    SettingsFrame(strings.botsCommunity, strings, back, "page-Community") {
        LazyColumn(
            Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            item("forum") {
                DshSettingsSection {
                    DshSettingsRow(
                        strings.botsForum, Modifier.heightIn(min = 76.dp).testTag("community-forum"),
                        subtitle = strings.botsForumSubtitle, leading = {
                            DshSettingsIconBadge(tintIndex = 2) { ChatGlyph(0xe0c5, color = LocalContentColor.current) }
                        },
                        onClick = forum,
                    )
                }
            }
            if (error != null) item { Text(error.orEmpty(), Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error) }
            if (failed) item {
                DshSettingsSection {
                    DshSettingsRow(strings.commonFailedTryAgain, value = strings.commonRetry,
                        onClick = { feedRetry++ }, modifier = Modifier.testTag("community-retry"))
                }
            }
            if (current == null) return@LazyColumn
            if (current.empty && !plugins) item {
                Text(strings.botsCommunityEmpty, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val loading = market == null
            val retry = market?.isFailure == true || (listings.isEmpty() && catalog?.partial == true)
            if (plugins && (loading || retry || listings.isNotEmpty())) item("plugins") {
                DshSettingsSection(
                    title = strings.botsFeaturedPlugins,
                    footer = catalog?.let { strings.botsPluginSource(if (it.pro) strings.marketSourcePro else strings.marketSourceDshfind) },
                ) {
                    when {
                        loading -> {
                            if (current.plugins.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                            for (pick in current.plugins) DshSettingsRow(pick.name, subtitle = pick.note, enabled = false)
                        }
                        retry -> DshSettingsRow(strings.botsPluginCatalogFailed, subtitle = strings.botsTapRetry,
                            onClick = { marketRetry++ }, modifier = Modifier.testTag("community-market-retry"))
                        else -> listings.forEachIndexed { index, listing ->
                            if (index > 0) DshSettingsDivider(indented = true)
                            val counts = listing.counts
                            val summary = listOfNotNull(
                                listing.summary, counts?.let { "${strings.marketStatsDownloads} ${it.downloads} · ${strings.marketStatsLikes} ${it.likes}" },
                            ).joinToString("\n")
                            DshSettingsRow(
                                listing.title, Modifier.testTag("community-plugin-$index"),
                                subtitle = summary, leading = {
                                    DshSettingsIconBadge { ChatGlyph(0xe0a0, size = 20, color = LocalContentColor.current) }
                                },
                                trailing = {
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                        Text(strings.pluginsGet, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            style = MaterialTheme.typography.labelLarge)
                                    }
                                },
                                onClick = { open(listing.pick.open()) },
                            )
                        }
                    }
                }
            }
            if (current.prompts.isNotEmpty()) item("prompts") {
                CommunityPrompts(strings, current.prompts) { open(it.draft()) }
            }
            if (current.groups.isNotEmpty()) item("groups") {
                DshSettingsSection(title = strings.botsCommunityGroups) {
                    current.groups.forEachIndexed { index, row ->
                        if (index > 0) DshSettingsDivider(indented = true)
                        DshSettingsRow(
                            row.title, Modifier.testTag("community-group-$index"), subtitle = row.subtitle,
                            leading = {
                                DshSettingsIconBadge(tintIndex = 5) {
                                    ChatGlyph(groupGlyph(row.kind), size = 20, color = LocalContentColor.current)
                                }
                            },
                            trailing = { ChatGlyph(0xe021, size = 20, color = DshThemeTokens.colors.textTertiary) },
                            onClick = { group = row },
                        )
                    }
                }
            }
            if (current.updates.isNotEmpty()) item("updates") {
                DshSettingsSection(title = strings.botsUpdates) {
                    current.updates.forEachIndexed { index, update ->
                        if (index > 0) DshSettingsDivider()
                        val date = update.date.atZone(ZoneId.systemDefault()).toLocalDate()
                        val month = date.monthValue.toString()
                        val label = if (date.year == LocalDate.now().year) strings.commonMonthDay(month, date.dayOfMonth.toLong())
                            else strings.botsYearMonth(date.year.toLong(), month)
                        DshSettingsRow(
                            update.title, Modifier.testTag("community-news-$index"),
                            subtitle = update.summary, value = label, showChevron = false,
                            onClick = update.url?.let { url ->
                                {
                                    if (!context.openCommunityUrl(url)) {
                                        error = strings.botsLinkOpenFailed(Uri.parse(url).host ?: strings.botsLink)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
    group?.let { CommunityGroupSheet(it, strings) { group = null } }
}

private fun promptGlyph(icon: String?) = when (icon) {
    "code" -> 0xe09b
    "doc" -> 0xe04c
    "bug" -> 0xe0dc
    "chart" -> 0xe0bd
    "school" -> 0xe0dd
    "travel" -> 0xe0de
    "search" -> 0xe0ab
    "image" -> 0xe01d
    "write" -> 0xe03f
    "translate" -> 0xe0ad
    "terminal" -> 0xe04d
    "mail" -> 0xe0db
    "calendar" -> 0xe0df
    else -> 0xe09e
}

private fun groupGlyph(kind: String) = when (kind) {
    "qq" -> 0xe0e1
    "wechat" -> 0xe0e0
    "telegram" -> 0xe0e2
    "discord" -> 0xe0e3
    "forum" -> 0xe0c5
    "github" -> 0xe09b
    else -> 0xe03d
}

@Composable
private fun CommunityPrompts(strings: L10n, prompts: List<CommunityPrompt>, open: (CommunityPrompt) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(strings.botsPromptIdeas, Modifier.padding(start = 8.dp, bottom = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.labelLarge, color = DshThemeTokens.colors.textTertiary)
        BoxWithConstraints {
            val columns = if (maxWidth < 260.dp * LocalDensity.current.fontScale) 1 else 2
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                prompts.chunked(columns).forEachIndexed { row, pair ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEachIndexed { i, prompt ->
                            Surface(
                                onClick = { open(prompt) },
                                modifier = Modifier.weight(1f).fillMaxHeight().testTag("community-prompt-${row * columns + i}"),
                                shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    DshSettingsIconBadge {
                                        ChatGlyph(promptGlyph(prompt.icon), size = 20, color = LocalContentColor.current)
                                    }
                                    Text(prompt.title, style = MaterialTheme.typography.titleSmall)
                                    prompt.summary?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = DshThemeTokens.colors.textTertiary)
                                    }
                                }
                            }
                        }
                        if (pair.size < columns) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
