package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ChatItem

/** Real chat components with local sample data, no host, editor registration or send actions. */
@Composable
fun ChatAppearancePreview(
    strings: L10n,
    title: String,
    subtitle: String,
    items: List<ChatItem>,
    modifier: Modifier = Modifier,
    newChat: Boolean = false,
    composerText: String = "",
    showFileChanges: Boolean = false,
) {
    val header = remember(title, subtitle, newChat, strings) {
        ChatScreenState(title = if (newChat) strings.commonNewChat else title, subtitle = subtitle)
    }
    val labels = remember(strings) { buildChatTimelineLabels(strings) }
    val composer = remember(strings) { ChatComposerLabels.from(strings) }
    val draft = remember(composerText) { TextFieldState(composerText) }
    val files = remember { listOf("theme.json", "colors.json").map { ChatFileChange(it, 2, 1, false, false) } }
    val timeline = rememberChatTimelineState()

    CompositionLocalProvider(LocalHostUiAction provides null) {
        ChatTextScale {
            Box(modifier.fillMaxSize().focusProperties { canFocus = false }) {
                ChatChromeFrame(
                    timelineState = timeline, veiled = true, hideHeader = false, sessionKey = newChat,
                    header = {
                        ChatTopBar(header, strings, onOpenDrawer = {},
                            onNewChat = if (newChat) null else ({}), onHive = {})
                    },
                    bottom = {
                        Column(Modifier.fillMaxWidth()) {
                            if (!newChat) {
                                if (showFileChanges) Box(Modifier.padding(horizontal = DshThemeTokens.style.shapes.gutter.dp,
                                    vertical = DshSpace.xs)) {
                                    FileChangeCard("preview", files, labels, null)
                                }
                                ChatComposerActions {
                                    ChatComposerAction(strings.activityUsage, 0xe0bd) {}
                                    ChatComposerAction(strings.hubPlugins, 0xe0a0) {}
                                }
                            }
                            Box(Modifier.padding(start = DshSpace.floatInset, end = DshSpace.floatInset,
                                top = DshSpace.xs, bottom = DshSpace.sm)) {
                                ChatComposer(draft, composer, {}, {}, onPlus = {})
                            }
                        }
                    },
                ) { padding ->
                    if (newChat) ChatWelcome(strings, true, {}, Modifier.fillMaxSize().padding(
                        top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()))
                    else ChatTimeline(items, labels, Modifier.fillMaxSize(), state = timeline, contentPadding = padding)
                }
                // Keep link, selection, keyboard and toolbar gestures out of these read-only samples.
                Box(Modifier.matchParentSize().pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                })
            }
        }
    }
}
