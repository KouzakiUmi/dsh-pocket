package io.github.kouzakiumi.dsh_pocket.chat

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/**
 * SelectionContainer exposes the rendered range only through its Copy command.
 * Give just this one selection a destination for that command. Quote, share
 * and speech take the rendered text directly, never reading the system clipboard
 * or temporarily putting the selection there. Buttons inside the message still
 * use the real clipboard.
 */
internal class PassageClipboard(private val original: Clipboard, private val scope: CoroutineScope) : Clipboard by original {
    private var destination: ((String) -> Unit)? = null

    fun take(consume: (String) -> Unit, copy: () -> Unit) {
        if (destination != null) return
        destination = consume
        try {
            copy()
            // Compose schedules the copy on its UI scope. A cancelled or
            // collapsed selection must never redirect a subsequent copy.
            scope.launch {
                withFrameNanos { }
                if (destination === consume) destination = null
            }
        } catch (failure: Throwable) {
            destination = null
            throw failure
        }
    }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val send = destination ?: return original.setClipEntry(clipEntry)
        destination = null
        val clip = clipEntry?.clipData ?: return
        if (clip.itemCount != 1) return
        val text = clip.getItemAt(0).text?.toString() ?: return
        if (text.isNotBlank()) send(text)
    }
}

internal data class PassageActions(
    val quote: ((String) -> Unit)?,
    val share: (String) -> Unit,
    val read: ((String) -> Unit)?,
    val labels: ChatTimelineLabels,
    val messageId: String?,
    val extensions: List<ChatMessageAction>,
)

internal fun passageMenu(source: TextContextMenuData, actions: PassageActions, target: PassageClipboard): TextContextMenuData {
    val copy = source.components.filterIsInstance<TextContextMenuItem>().firstOrNull {
        it.key == TextContextMenuKeys.CopyKey
    } ?: return source
    val labels = actions.labels
    val strings = labels.visualStrings
    fun command(key: String, label: String, consume: (String) -> Unit) = TextContextMenuItem(key, label) {
        target.take(consume) { copy.onClick(this) }
    }
    val menu = buildList {
        addAll(source.components.filter { it.key == MessageAction.Edit })
        add(copy)
        actions.quote?.let { add(command("chat.quote", labels.quote, it)) }
        val more = source.components.filter { it.key == MessageAction.More }
        val editable = source.components.any { it.key == MessageAction.Edit }
        if (editable) addAll(more)
        if (strings != null) {
            add(command("chat.share", strings.commonShare, actions.share))
            actions.read?.let { add(command("chat.read", strings.speechReadAloud, it)) }
        }
        if (!editable) addAll(more)
        val id = actions.messageId
        if (!id.isNullOrBlank()) actions.extensions.filterNot { it.busy }.forEach { action ->
            add(command("chat.plugin." + action.key, action.label) { action.run(id, it) })
        }
        addAll(source.components.filter { it !== copy && it.key != MessageAction.Edit && it.key != MessageAction.More })
    }
    return TextContextMenuData(menu)
}

internal val LocalPassageActions = androidx.compose.runtime.staticCompositionLocalOf<PassageActions?> { null }

@Composable
internal fun passageActions(
    text: String, messageId: String?, labels: ChatTimelineLabels, quote: ((String) -> Unit)?, read: ((String) -> Unit)?,
): PassageActions {
    val context = LocalContext.current
    val extensions = LocalChatMessageActions.current
    return remember(context, text, messageId, labels, quote, read, extensions) {
        PassageActions(quote, share = { selected ->
            try {
                val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, selected)
                context.startActivity(Intent.createChooser(intent, labels.visualStrings?.commonShare))
            } catch (_: Exception) {
                labels.visualStrings?.let { Toast.makeText(context, it.commonFailedTryAgain, Toast.LENGTH_SHORT).show() }
            }
        }, read = read?.let { speak -> { selected -> speak(speakableSelection(selected, text)) } }, labels, messageId, extensions)
    }
}

@Composable
internal fun MessageSelection(
    actions: PassageActions? = LocalPassageActions.current,
    content: @Composable () -> Unit,
) {
    val original = LocalClipboard.current
    val toolbar = LocalTextContextMenuToolbarProvider.current
    if (actions == null || toolbar == null) {
        SelectionContainer(content = content)
        return
    }
    val current = rememberUpdatedState(actions)
    val scope = rememberCoroutineScope()
    val target = remember(original, scope) { PassageClipboard(original, scope) }
    val provider = remember(toolbar, target) {
        object : TextContextMenuProvider {
            override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
                toolbar.showTextContextMenu(object : TextContextMenuDataProvider by dataProvider {
                    override fun data() = passageMenu(dataProvider.data(), current.value, target)
                })
            }
        }
    }
    CompositionLocalProvider(LocalClipboard provides target, LocalTextContextMenuToolbarProvider provides provider) {
        SelectionContainer {
            CompositionLocalProvider(LocalClipboard provides original, LocalTextContextMenuToolbarProvider provides toolbar,
                LocalPassageActions provides null, content = content)
        }
    }
}
