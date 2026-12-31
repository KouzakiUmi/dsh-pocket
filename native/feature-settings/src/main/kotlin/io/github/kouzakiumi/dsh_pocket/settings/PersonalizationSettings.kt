package io.github.kouzakiumi.dsh_pocket.settings

import android.icu.text.BreakIterator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.settings.share.*
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only the app that owns the local daemon provides this binding. All methods run on IO. */
interface PersonalizationHost {
    fun checkpoint(current: () -> Boolean) { error("Profile checkpoint unavailable") }
    fun read(current: () -> Boolean): ReplyPreferences
    fun save(expected: ReplyPreferences, text: String, importing: Boolean, current: () -> Boolean): ReplyPreferences
}

class ReplyConflict : Exception()

class ReplyPreferences(val text: String?, private val version: String?) {
    fun verify(now: ReplyPreferences) {
        if (version != now.version || text != now.text) throw ReplyConflict()
    }
}

internal const val REPLY_LIMIT = 64 * 1024
private fun managed(text: String) = text.trimStart { it.isWhitespace() || it == '\ufeff' }
    .startsWith("<!-- dsh-app:managed")

/** Use Android ICU on the whole candidate, including both sides of an IME replacement. */
private fun fitsEditor(text: String): Boolean {
    if (text.length <= REPLY_LIMIT) return true
    if (text.length > 4 * 1024 * 1024) return false
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
    iterator.setText(text)
    repeat(REPLY_LIMIT) { if (iterator.next() == BreakIterator.DONE) return true }
    return iterator.next() == BreakIterator.DONE
}

fun requireReplyText(text: String) {
    require(!managed(text) && '\u0000' !in text && fitsEditor(text))
    require(text.encodeToByteArray(throwOnInvalidSequence = true).size <= 4 * 1024 * 1024)
}

@Composable
fun PersonalizationSettings(
    strings: L10n, local: PersonalizationHost?, current: () -> Boolean, onBack: () -> Unit,
    onPresets: () -> Unit, visualReplies: Boolean, onVisualReplies: (Boolean) -> Unit,
    onRestart: (() -> Unit)? = null, initialReply: Boolean = false,
) {
    val owner = remember(local) { current }
    val live = { owner() && current() }
    var editing by remember(local) { mutableStateOf(initialReply && local != null) }
    var importing by remember(local) { mutableStateOf(false) }
    var restartFor by remember(local) { mutableStateOf<Boolean?>(null) }
    var restart by remember(local) { mutableStateOf(false) }
    if (!live()) {
        DshSettingsScaffold(strings.hubPersonalization, onNavigateBack = onBack, backContentDescription = strings.commonBack) {
            item { DshSettingsRow(strings.commonNotConnected) }
        }
        return
    }
    if (local != null && editing) {
        ReplyEditor(strings, local, live, null) { if (initialReply) onBack() else editing = false }
        return
    }
    if (local != null && importing) {
        BackHandler { importing = false }
        strings.ShareScreen(onBack = { importing = false }, current = live, personalization = local)
        return
    }
    var summary by remember(local) { mutableStateOf(strings.stateLoading) }
    LaunchedEffect(local, editing) {
        if (editing || local == null || !live()) return@LaunchedEffect
        summary = try {
            withContext(Dispatchers.IO) {
                val text = local.read(live).text.orEmpty()
                if (sensitivePreferences(text)) strings.pluginsLineCount((text.count { it == '\n' } + 1).toLong())
                else text.trim().lineSequence().first().limit(180).ifBlank { strings.commonNotSet }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            strings.commonFailedTryAgain
        }
    }
    if (restart && onRestart != null) DshConfirmDialog(
        strings.hubSettingsRestartNow, strings.pluginsReloadExplanation, strings.hubSettingsRestartNow,
        strings.commonCancel, onConfirm = {
            restart = false
            if (live() && restartFor == visualReplies) onRestart()
        }, onDismiss = { restart = false },
    )
    DshSettingsScaffold(strings.hubPersonalization, onNavigateBack = onBack, backContentDescription = strings.commonBack) {
        if (local != null) {
            item {
                DshSettingsSection(title = strings.hubPersonalizationAboutYou) {
                    DshSettingsRow(strings.pluginsPersonalPreferences, subtitle = summary, enabled = live(), onClick = { editing = true })
                    DshSettingsRow(strings.stateShareCode, subtitle = strings.pluginsImportProfile, enabled = live(), onClick = { importing = true })
                }
            }
            item {
                DshSettingsSection(title = strings.hubPersonalizationReplies) {
                    DshSettingsSwitchRow(
                        strings.hubSettingsVisualReplies, visualReplies, { next ->
                            if (live()) {
                                restartFor = next
                                onVisualReplies(next)
                            }
                        }, subtitle = strings.hubSettingsVisualRepliesHint, enabled = live(),
                    )
                    if (restartFor == visualReplies) DshSettingsRow(
                        strings.hubSettingsRestartRequired, enabled = live(),
                        value = if (onRestart == null) null else strings.hubSettingsRestartNow,
                        onClick = if (onRestart == null) null else { { restart = true } },
                    )
                }
            }
        }
        item {
            DshSettingsSection(title = strings.hubPersonalizationWorkStyle) {
                DshSettingsRow(strings.featuresAgentPresets, subtitle = strings.featuresAgentPresetsSubtitle,
                    enabled = live(), onClick = onPresets)
            }
        }
    }
}

private enum class ReplyAction { Save, Discard, Code, File }

/** A proposed import is only a local draft. On a conflict the user can compare it to a fresh read. */
@Composable
internal fun ReplyEditor(
    strings: L10n, host: PersonalizationHost, current: () -> Boolean, proposed: String?, onBack: () -> Unit,
) = key(host, proposed) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val live = { scope.isActive && current() }
    var record by remember { mutableStateOf<ReplyPreferences?>(null) }
    var draft by remember { mutableStateOf(proposed) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var compare by remember { mutableStateOf(proposed != null) }
    var confirm by remember { mutableStateOf<ReplyAction?>(null) }
    val importing = proposed != null
    LaunchedEffect(reload) {
        busy = true
        problem = null
        try {
            val loaded = withContext(Dispatchers.IO) { host.read(live) }
            if (live()) {
                record = loaded
                if (draft == null) draft = loaded.text.orEmpty()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            record = null
            problem = strings.commonFailedTryAgain
        } finally { busy = false }
    }
    val old = record
    val value = draft.orEmpty()
    val dirty = old != null && old.text.orEmpty() != value
    val ready = old != null && !busy && live()
    val clearing = value.isBlank()
    val change = when {
        clearing -> strings.commonDelete
        importing && old?.text != null -> strings.pluginsReplaceContent
        else -> strings.commonSave
    }
    val sensitive = remember(value) { sensitivePreferences(value) }
    val shareable = !sensitive && !clearing && value.length <= REPLY_LIMIT && !dirty && !importing
    val back: () -> Unit = {
        if (!busy) {
            if ((dirty || old == null && draft != null) && value != proposed) confirm = ReplyAction.Discard else onBack()
        }
    }
    BackHandler(onBack = back)
    confirm?.let { action ->
        val label = when (action) {
            ReplyAction.Discard -> strings.botsDiscard
            ReplyAction.Save -> change
            else -> strings.commonShare
        }
        DshConfirmDialog(
            if (action == ReplyAction.Discard) strings.botsDiscardTitle else label,
            when (action) {
                ReplyAction.Discard -> strings.pluginConfigUnsaved
                ReplyAction.Save -> "${strings.pluginsPreferencesDescription}\n/root/.agents/AGENTS.md"
                else -> "${strings.pluginsPersonalPreferences}\n${value.limit(120)}"
            },
            label, strings.commonCancel,
            onDismiss = { confirm = null }, destructive = action == ReplyAction.Save && (clearing || importing),
            onConfirm = {
                confirm = null
                if (action == ReplyAction.Discard) onBack()
                else if (old != null && ready && live() && value == draft) {
                    busy = true
                    problem = null
                    scope.launch {
                        try {
                            if (action == ReplyAction.Save) {
                                withContext(Dispatchers.IO) { host.save(old, value, importing, live) }
                                if (live()) {
                                    android.widget.Toast.makeText(context, strings.commonSaved, android.widget.Toast.LENGTH_SHORT).show()
                                    onBack()
                                }
                            } else {
                                withContext(Dispatchers.IO) { old.verify(host.read(live)) }
                                if (live() && shareable) sharePreferences(context, strings, value, action == ReplyAction.File, live)
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: ReplyConflict) {
                            record = null
                            compare = true
                            problem = strings.pluginsSettingsChanged
                        } catch (_: Exception) {
                            problem = if (action == ReplyAction.Save) strings.commonSaveFailedRetry else strings.viewShareOpenFailed
                        } finally {
                            busy = false
                        }
                    }
                }
            },
        )
    }
    DshSettingsScaffold(
        strings.pluginsPersonalPreferences, onNavigateBack = back, backContentDescription = strings.commonBack,
        actions = {
            TextButton(onClick = { confirm = ReplyAction.Save }, enabled = ready && dirty && !managed(value) &&
                '\u0000' !in value, modifier = Modifier.testTag("reply-prefs-save")) { Text(change) }
        },
    ) {
        if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        problem?.let { issue -> item {
            DshSettingsRow(issue, value = strings.commonRetry, enabled = !busy, onClick = {
                if (draft != null) compare = true
                reload++
            })
        } }
        if (draft == null) return@DshSettingsScaffold
        if (compare && old?.text != null) item {
            DshSettingsSection(title = strings.pluginsCurrentVersion) {
                val previous = old.text
                Text(if (sensitivePreferences(previous)) strings.pluginsSecretsUnshareable else redactShare(previous),
                    Modifier.padding(16.dp))
            }
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp).imePadding()) {
                Text(strings.pluginsPreferencesDescription)
                OutlinedTextField(
                    value, { candidate -> if (fitsEditor(candidate)) draft = candidate },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp).testTag("reply-prefs-input"),
                    enabled = ready, placeholder = { Text(strings.pluginsPreferencesHint) },
                    minLines = 8, maxLines = 18, isError = managed(value) || '\u0000' in value,
                )
                if (managed(value) || '\u0000' in value) Text(strings.commonSaveFailed, color = MaterialTheme.colorScheme.error)
                if (sensitive) Text(strings.pluginsSecretsUnshareable)
                if (value.length > REPLY_LIMIT) Text(strings.pluginsTooLargeShareFile)
            }
        }
        if (!importing && !clearing) item {
            DshSettingsSection(title = strings.pluginsShareProfile) {
                DshSettingsRow(strings.stateShareCode, enabled = ready && shareable, onClick = { confirm = ReplyAction.Code })
                DshSettingsRow(".dshgo", enabled = ready && shareable, onClick = { confirm = ReplyAction.File })
            }
        }
    }
}
