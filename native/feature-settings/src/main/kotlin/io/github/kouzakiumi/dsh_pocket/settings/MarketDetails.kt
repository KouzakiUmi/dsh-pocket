package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdown
import io.github.kouzakiumi.dsh_pocket.chat.ChatMarkdownLabels
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.share.marketShareCode
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

internal fun L10n.marketMetrics(row: MarketCounts?, liked: Boolean): String? {
    if (row == null || !row.hasCounts) return null
    return listOfNotNull(
        if (row.downloads > 0) marketStatsDownloads + " " + formatMarketCount(row.downloads, locale.tag) else null,
        if (row.likes > 0) (if (liked) "♥ " else "♡ ") + formatMarketCount(row.likes, locale.tag) else null,
    ).joinToString("   ")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MarketVoteControls(
    s: L10n,
    current: MarketVote,
    enabled: Boolean,
    send: suspend (MarketVote, Boolean) -> MarketVote,
    onConfirmed: (MarketVote) -> Unit,
    header: @Composable () -> Unit = {},
    details: @Composable () -> Unit = {},
) {
    val jobs = rememberCoroutineScope()
    var pending by remember { mutableStateOf<MarketVote?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val vote = pending ?: current
    val active = enabled && pending == null
    fun toggle(tag: String?) {
        if (!enabled || pending != null) return
        val next = current.toggle(tag)
        if (next == null) {
            notice = s.marketReactionsLimitNotice
            return
        }
        pending = next
        notice = null
        jobs.launch {
            try {
                onConfirmed(send(next, tag == null))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: MarketRateLimited) {
                notice = s.marketLikeRateLimited
            } catch (_: Exception) {
                notice = s.marketLikeFailed
            } finally {
                pending = null
            }
        }
    }
    val like = if (vote.choice.liked) s.marketLikedAction else s.marketLikeAction
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(s.hubPluginDetails, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        FilterChip(
            selected = vote.choice.liked, enabled = active, onClick = { toggle(null) },
            modifier = Modifier.testTag("market-like").semantics { contentDescription = like },
            label = {
                Text((if (vote.choice.liked) "♥ " else "♡ ") +
                    if (vote.counts.likes > 0) formatMarketCount(vote.counts.likes, s.locale.tag) else like)
            },
        )
        header()
    }
    details()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(s.marketReactionsTitle, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(s.marketReactionsHint, style = MaterialTheme.typography.bodySmall)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tag in reactionOrder) {
            val label = when (tag) {
                "stable" -> s.marketReactionStable
                "adapted" -> s.marketReactionAdapted
                "useful" -> s.marketReactionUseful
                "cute" -> s.marketReactionCute
                "polished" -> s.marketReactionPolished
                else -> s.marketReactionFun
            }
            val count = vote.counts.reactions[tag] ?: 0L
            FilterChip(
                selected = tag in vote.choice.tags, enabled = active, onClick = { toggle(tag) },
                modifier = Modifier.testTag("market-reaction-$tag"),
                label = { Text(if (count > 0) label + " " + formatMarketCount(count, s.locale.tag) else label) },
            )
        }
    }
    notice?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketDetails(
    s: L10n,
    entry: MarketEntry,
    installed: PluginBundle?,
    label: String,
    loading: Boolean,
    vote: MarketVote,
    ready: Boolean,
    send: suspend (MarketVote, Boolean) -> MarketVote,
    onConfirmed: (MarketVote) -> Unit,
    onSelect: (PluginChange) -> Unit,
    onDismiss: () -> Unit,
    commandOnly: Boolean = false,
    loadReadme: suspend (MarketEntry) -> String? = { loadMarketReadme(it) },
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val entryKey = entry.name to entry.version
    val currentEntryKey by rememberUpdatedState(entryKey)
    val readmeUrl = remember(entry.name, entry.target.spec, entry.target.registry) { marketReadmeUrl(entry) }
    val homepageUrl = entry.homepage?.takeIf(::isSafeMarketUrl)
    var failedShare by remember { mutableStateOf(false) }
    var shareCode by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<String?>(null) }
    var browserError by remember(entryKey) { mutableStateOf<String?>(null) }
    var readmeLoading by remember(entryKey) { mutableStateOf(false) }
    var readmeLoaded by remember(entryKey) { mutableStateOf(false) }
    var readmeFailed by remember(entryKey) { mutableStateOf(false) }
    var readmeText by remember(entryKey) { mutableStateOf<String?>(null) }
    fun openSafeUrl(url: String) {
        if (!isSafeMarketUrl(url)) {
            browserError = s.hubPluginBrowserFailed(url)
            return
        }
        runCatching { uriHandler.openUri(url) }
            .onSuccess { browserError = null }
            .onFailure { browserError = s.hubPluginBrowserFailed(url) }
    }
    fun fetchReadme() {
        if (readmeLoading || readmeUrl == null) return
        val targetKey = entryKey
        readmeLoading = true
        readmeFailed = false
        scope.launch {
            try {
                val text = readWhenReady({ isActive && currentEntryKey == targetKey }, optionalRoute = true) {
                    loadReadme(entry)
                }
                if (isActive && currentEntryKey == targetKey) {
                    readmeText = text
                    readmeLoaded = true
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (isActive && currentEntryKey == targetKey) {
                    readmeFailed = true
                }
            } finally {
                if (isActive && currentEntryKey == targetKey) {
                    readmeLoading = false
                }
            }
        }
    }
    DshBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MarketVoteControls(s, vote, ready, send, onConfirmed, header = {
                TextButton(onClick = {
                    shareCode = runCatching { marketShareCode(entry) }.getOrNull()
                    failedShare = shareCode == null
                }) { Text(s.commonShare) }
            }) {
                if (failedShare) Text(s.pluginsShareSheetOpenFailed, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PluginAvatar(entry.name, entry.title, entry.icon ?: installed?.meta?.icon, 56)
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, style = MaterialTheme.typography.headlineSmall)
                        Text(listOfNotNull(entry.author, entry.category?.text, entry.name).joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium)
                        Text(label, color = MaterialTheme.colorScheme.primary)
                    }
                }
                val updated = Instant.ofEpochSecond(entry.target.published).atZone(ZoneId.systemDefault()).toLocalDate()
                Text(listOfNotNull(
                    if (vote.counts.downloads > 0) s.marketStatsDownloads + " " +
                        formatMarketCount(vote.counts.downloads, s.locale.tag) else null,
                    s.commonVersion + " " + entry.version,
                    if (entry.target.published > 0) s.commonUpdate + " " + updated else null,
                ).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
                if (entry.screenshots.isNotEmpty()) Row(
                    Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    entry.screenshots.forEachIndexed { i, url ->
                        AsyncImage(url, s.marketScreenshot(i + 1L),
                            Modifier.size(136.dp, 196.dp).clickable { preview = url })
                    }
                }
                if (entry.summary.isNotBlank()) ChatMarkdown(
                    sanitizeMarketMarkdown(entry.summary),
                    onLink = ::openSafeUrl,
                    labels = ChatMarkdownLabels.fromL10n(s),
                )
                if (entry.features.isNotEmpty()) Text(s.marketFeaturesTitle + " · " + entry.features.joinToString("  ") {
                    when (it) {
                        "native-slots" -> s.marketFeatureNativeSlots
                        "native-cards" -> s.marketFeatureNativeCards
                        "media" -> s.marketFeatureMedia
                        "settings-page" -> s.marketFeatureSettingsPage
                        else -> it
                    }
                })
                val tags = entry.tags.filterNot { it.noise || it.id == "featured" }
                if (tags.isNotEmpty()) Text(s.marketTagsTitle + " · " + tags.joinToString("  ") { it.text })
                if (entry.listed) {
                    Text(s.marketChecksTitle, style = MaterialTheme.typography.titleMedium)
                    if (entry.flags.isEmpty() && entry.sourceReady) Text(s.marketChecksClean)
                    for (flag in entry.flags) Text(s.flagDescription(flag), style = MaterialTheme.typography.bodySmall)
                    if (entry.flags.isNotEmpty()) Text(s.marketChecksNote, style = MaterialTheme.typography.bodySmall)
                }
            }
            browserError?.let {
                Text(it, Modifier.testTag("market-browser-error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (readmeUrl != null) {
                Text(s.featuresPresetDescription, style = MaterialTheme.typography.titleMedium)
                when {
                    readmeLoading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth().testTag("market-readme-loading"))
                        Text(s.stateLoading, style = MaterialTheme.typography.bodySmall)
                    }
                    readmeFailed -> Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            s.featuresLoadFailed,
                            Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = ::fetchReadme, modifier = Modifier.testTag("market-readme-retry")) {
                            Text(s.commonRetry)
                        }
                    }
                    readmeLoaded && readmeText != null -> ChatMarkdown(
                        readmeText!!,
                        modifier = Modifier.testTag("market-readme-content"),
                        onLink = ::openSafeUrl,
                        labels = ChatMarkdownLabels.fromL10n(s),
                    )
                    readmeLoaded -> Text(
                        s.marketSectionEmpty,
                        modifier = Modifier.testTag("market-readme-empty"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> OutlinedButton(onClick = ::fetchReadme, modifier = Modifier.testTag("market-readme-load")) {
                        Text(s.pluginsViewDetails)
                    }
                }
            }
            homepageUrl?.let { url ->
                DshSettingsRow(
                    title = s.hubPluginHomepage,
                    modifier = Modifier.testTag("market-homepage"),
                    subtitle = url,
                    onClick = { openSafeUrl(url) },
                )
            }
            installed?.version?.let { DshSettingsRow(s.hubPluginInstalledVersion, value = it) }
            if (entry.listed) DshSettingsRow(s.marketPinnedVersion, value = entry.version)
            SelectionContainer { Text(s.pluginsSource + "\n" + entry.target.spec) }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (installed?.canRemove == true) {
                OutlinedButton(enabled = !loading, onClick = { onSelect(PluginChange(installed, null)) }) {
                    Text(if (commandOnly) s.hubPluginRemoveCommand else s.pluginsUninstall)
                }
            }
            val change = PluginChange(installed, entry)
            Button(
                onClick = { onSelect(change) }, enabled = !loading && change.allowed,
                modifier = Modifier.weight(1f).testTag("market-install"),
            ) {
                Text(when {
                    !change.allowed -> label
                    commandOnly -> s.hubPluginInstallCommand
                    change.updating -> s.commonUpdate
                    else -> s.commonInstall
                })
            }
        }
    }
    preview?.let { image ->
        Dialog(onDismissRequest = { preview = null }) {
            AsyncImage(image, s.commonClose, Modifier.fillMaxSize().clickable { preview = null })
        }
    }
    shareCode?.let { code -> MarketShareSheet(s, entry, code) { shareCode = null } }
}
