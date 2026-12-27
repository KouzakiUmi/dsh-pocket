package io.github.kouzakiumi.dsh_pocket.shell

import android.graphics.Typeface
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.kouzakiumi.dsh_pocket.chat.NativeComposerPalette
import io.github.kouzakiumi.dsh_pocket.chat.slashCompletion
import io.github.kouzakiumi.dsh_pocket.core.design.DshBundledFontLoader
import io.github.kouzakiumi.dsh_pocket.core.design.FontResolver
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicInteger

internal class ComposerPicker {
    var preview: ((KeyEvent) -> Boolean)? = null
    var pickMention: (() -> Boolean)? = null
    var expanded by mutableStateOf(false)
    fun key(event: KeyEvent) = preview?.invoke(event) == true
    fun pick() = !expanded && pickMention?.invoke() == true
}

private val revisions = AtomicInteger()

/** The native palette dispatches an index including group headings. Reject taps from a retired listing. */
@Composable
internal fun PaletteView(
    rows: List<Pair<Map<String, Any?>, Candidate?>>, dismiss: () -> Unit, choose: (Candidate, Boolean) -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = dismiss)
    val colors = MaterialTheme.colorScheme
    val assets = LocalContext.current.assets
    val icons = remember(assets) {
        runCatching { DshBundledFontLoader.loadBundledTypeface(assets, FontResolver.FAMILY_DSH_ICONS) }.getOrDefault(Typeface.DEFAULT)
    }
    val revision = remember(rows, colors) { revisions.incrementAndGet() }
    val current by rememberUpdatedState(choose)
    var height by remember { mutableStateOf(52.dp) }
    val dispatch by rememberUpdatedState<(String, Map<String, Any>) -> Unit> { action, data ->
        if (data["revision"] == revision) {
            val i = data["index"] as? Int
            if (i != null) rows.getOrNull(i)?.second?.let { current(it, action == "drill") }
        }
    }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("composer-candidates"),
        shape = RoundedCornerShape(22.dp), color = colors.surfaceContainerHigh, tonalElevation = 2.dp) {
        AndroidView(factory = { context ->
            NativeComposerPalette(context, { method, data -> dispatch(method, data) }, { height = it.toFloat().dp })
        }, modifier = Modifier.fillMaxWidth().height(height), onRelease = { it.dispose() }, update = { palette ->
            if (palette.tag != revision) {
                palette.tag = revision
                palette.render(mapOf(
                    "revision" to revision, "fg" to colors.onSurface.toArgb(), "muted" to colors.onSurfaceVariant.toArgb(),
                    "subtle" to colors.outline.toArgb(), "accent" to colors.primary.toArgb(),
                    "enterIcon" to 0xe013, "drillIcon" to 0xe006, "rows" to rows.map { it.first },
                ), icons, Typeface.DEFAULT)
            }
        })
    }
}

@Composable
internal fun ComposerCandidates(
    picker: ComposerPicker, model: ChatHostModel, chat: Conversation?, field: TextFieldState?,
    s: L10n, slash: String?, commands: List<ComposerCommand>, enabled: Boolean,
    agentCurrent: (() -> Boolean)? = null, run: (String) -> Unit,
) {
    val jobs = rememberCoroutineScope()
    if (field == null || !enabled || picker.expanded) return
    val carrier = model.carrier ?: return
    val context = LocalContext.current.applicationContext
    val prefs = remember(context) { FlutterSharedPrefsStore(context) }
    // An external Agent never resolves mentions or files through a DSH conversation.
    val q = if (agentCurrent != null || !field.selection.collapsed || !carrier.supportsReferences()) null
        else referenceQuery(field.text.toString(), field.selection.end)
    val command = if (q == null) slash else null
    var dismissed by remember(q?.start, command) { mutableStateOf(false) }
    if ((q == null && command == null) || dismissed) return
    val listing = if (q != null) {
        val source = remember(carrier, chat) { ReferenceSource(carrier, chat?.id, prefs) }
        var previous by remember(source) { mutableStateOf<Int?>(null) }
        var sections by remember(source, q) { mutableStateOf<List<CandidateSection>?>(null) }
        LaunchedEffect(source, q) {
            if (previous == q.start) delay(120)
            previous = q.start
            val visible = model.sessions.mapTo(mutableSetOf()) { it.sessionId } - model.workspace?.archivedIds.orEmpty()
            sections = try { source.query(q, model.hostSessions, visible, s) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        }
        sections
    } else {
        val input = command.orEmpty()
        val token = input.takeWhile { !it.isWhitespace() }
        if (token != input) {
            val exact = resolveCommand(commands, input)?.takeIf { it.hint != null } ?: return
            PaletteView(listOf(mapOf("kind" to "hint", "title" to exact.title,
                "detail" to (exact.hint?.takeIf(String::isNotBlank) ?: exact.description)) to null), dismiss = { dismissed = true }) { _, _ -> }
            return
        }
        matchingCommands(commands, input).groupBy { it.group ?: s.activitySlashCommands }.map { (group, rows) ->
            CandidateSection(group, rows.map {
                Candidate("cmd:" + it.name, ReferenceKind.Command, "/" + it.name, it.name,
                    listOf(it.title.takeUnless { label -> label == it.name }, it.description)
                        .filterNotNull().filter(String::isNotBlank).joinToString(" · "))
            })
        }
    }
    val choices = listing.orEmpty().flatMap { it.items }
    var index by remember(q, command, choices) { mutableIntStateOf(if (q?.text == "" || choices.isEmpty()) -1 else 0) }
    val active = choices.getOrNull(index)
    fun choose(item: Candidate, drill: Boolean) {
        if (!model.owns(carrier) || !choices.contains(item)) return
        if (agentCurrent != null) {
            if (!agentCurrent()) return
        } else if (model.selection !== chat) return
        if (q != null) {
            if (!field.selection.collapsed || referenceQuery(field.text.toString(), field.selection.end) != q) return
            val folder = drill && item.kind == ReferenceKind.Folder
            val followed = field.text.getOrNull(q.end)?.isWhitespace() == true
            field.edit {
                replace(q.start, q.end, item.wire + if (folder || followed) "" else " ")
                placeCursorBeforeCharAt(q.start + item.wire.length + if (folder) 0 else 1)
            }
            if (!folder) {
                val cwd = model.hostSessions.firstOrNull { it.sessionId == chat?.id }?.cwd
                jobs.launch(Dispatchers.IO) {
                    try { prefs.rememberReference(item, chat?.id, cwd) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* A corrupt recents entry does not undo a completed insertion. */ }
                }
            }
        } else {
            val c = commands.firstOrNull { it.name == item.wire } ?: return
            val text = field.text.toString()
            if (text.trimStart() != "/" + command) return
            if (c.hint != null || c.skill) {
                val completion = slashCompletion(text, c.name)
                field.edit { replace(0, length, completion.text); placeCursorBeforeCharAt(completion.caret) }
            } else run(c.name)
        }
    }
    val handle by rememberUpdatedState<(KeyEvent) -> Boolean> { event ->
        when {
            event.key == Key.Escape -> { dismissed = true; true }
            choices.isEmpty() -> false
            event.key == Key.DirectionDown -> { index = (index + 1) % choices.size; true }
            event.key == Key.DirectionUp -> { index = if (index <= 0) choices.lastIndex else index - 1; true }
            active == null || event.nativeKeyEvent.repeatCount != 0 || event.isShiftPressed -> false
            event.key == Key.Tab || event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                choose(active, event.key == Key.Tab); true
            }
            else -> false
        }
    }
    val pick by rememberUpdatedState<() -> Boolean> {
        when {
            field.composition != null -> false
            agentCurrent != null && !command.isNullOrEmpty() && choices.isNotEmpty() &&
                field.text.toString().trimStart() == "/" + command -> { choose(choices.first(), false); true }
            active == null || q == null || q.text.isEmpty() -> false
            else -> { choose(active, false); true }
        }
    }
    DisposableEffect(picker) {
        picker.preview = { handle(it) }
        picker.pickMention = { pick() }
        onDispose { picker.preview = null; picker.pickMention = null }
    }
    val rows = buildList<Pair<Map<String, Any?>, Candidate?>> {
        if (choices.isEmpty()) {
            val title = when {
                q == null -> s.activitySlashNoMatch
                listing == null -> s.chatMentionSearching
                q.pathOnly -> s.chatMentionNoFiles
                else -> s.chatMentionNoMatches
            }
            add(mapOf("kind" to if (listing == null) "loading" else "empty", "title" to title, "icon" to 0xe06f) to null)
        } else for (section in listing.orEmpty()) {
            section.heading?.let { add(mapOf("kind" to "heading", "title" to it) to null) }
            for (item in section.items) {
                val folder = item.kind == ReferenceKind.Folder
                val kind = when (item.kind) {
                    ReferenceKind.File -> s.chatFile
                    ReferenceKind.Folder -> s.chatFolder
                    else -> s.chatChat
                }
                val icon = if (agentCurrent == null) null else commands.firstOrNull { it.name == item.wire }?.glyph
                add(mapOf("kind" to "item", "title" to item.label, "detail" to item.detail,
                    "icon" to (icon ?: item.kind.glyph), "drillLabel" to s.chatOpenFolder.takeIf { folder },
                    "semantics" to if (q == null) item.label else s.chatMentionSemantics(kind, item.label),
                    "selected" to (item == active)) to item)
            }
        }
    }
    PaletteView(rows, { dismissed = true }, ::choose)
}
