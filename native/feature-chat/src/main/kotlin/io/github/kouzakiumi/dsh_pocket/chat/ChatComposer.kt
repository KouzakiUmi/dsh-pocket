package io.github.kouzakiumi.dsh_pocket.chat

import android.content.ContentResolver
import android.net.Uri
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeSendButtonShape
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeSendButtonStyle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAddAttachment
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatGallery
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatImage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQueue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQueueHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSendMode
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSteer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatSteerHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTakePhoto
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaInstallTitle
import kotlinx.coroutines.flow.distinctUntilChanged

/** A pending attachment chip. [preview] is any Coil model, or null for a name only. */
@Immutable
data class ChatComposerAttachment(val id: String, val name: String, val preview: Any? = null)

/** Dictation, owned by the page. A null value on [ChatComposer] hides the microphone. */
@Immutable
data class ChatComposerVoice(
    val state: ComposerVoiceState,
    /** `hold` is true for press-and-hold, which ends with [onRelease]. */
    val onStart: (hold: Boolean) -> Unit,
    val onRelease: (interrupted: Boolean) -> Unit,
    val onStop: () -> Unit,
    val onCancel: () -> Unit,
)

object ChatComposerTags {
    const val Root = "composer"
    const val Field = "composer-field"
    const val Primary = "composer-primary"
    const val Plus = "composer-plus"
    const val CancelVoice = "composer-cancel-voice"
    const val Quote = "composer-quote"
}

/** Applies a slash pick to the draft, keeping arguments already typed. */
fun TextFieldState.applySlashCommand(name: String) {
    val completion = slashCompletion(text.toString(), name)
    edit {
        replace(0, length, completion.text)
        placeCursorBeforeCharAt(completion.caret)
    }
}

private val FontSize = 15.sp
private val LineHeight = 21.75.sp
private val KeySlot = 48.dp
private val KeySize = 36.dp

/** A draft this long never fits beside the keys; skip measuring it. */
private const val AlwaysWraps = 200

/**
 * The chat input. The caller owns [draft] (for example `rememberTextFieldState()`), reads it
 * in [onSend] and clears it once the send is accepted; the composer never clears it. IME
 * composition, selection and paste are Compose's native text field behaviour.
 *
 * The caller applies window insets (`imePadding()`), shows the slash palette and pickers,
 * and plays send/stop feedback.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatComposer(
    draft: TextFieldState,
    labels: ChatComposerLabels,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    status: ChatComposerStatus = ChatComposerStatus(),
    attachments: List<ChatComposerAttachment> = emptyList(),
    onRemoveAttachment: (String) -> Unit = {},
    quote: String? = null,
    onRemoveQuote: () -> Unit = {},
    onPlus: (() -> Unit)? = null,
    onSendOptions: (() -> Unit)? = null,
    voice: ChatComposerVoice? = null,
    /** Called with the text after a leading `/`, and with null when it stops being one. */
    onSlashQuery: ((String?) -> Unit)? = null,
    /** Images inserted by the keyboard or clipboard. Read them promptly; the grant is temporary. */
    onReceiveImages: ((List<Uri>) -> Unit)? = null,
    /** Hardware keys go here first (slash or mention picker); return true to consume. */
    onPreviewKey: ((KeyEvent) -> Boolean)? = null,
    focusRequester: FocusRequester? = null,
    placeholder: String? = null,
    runningHint: String? = null,
    waitHint: String? = null,
    maxLines: Int? = null,
    accessory: (@Composable () -> Unit)? = null,
) {
    val style = DshThemeTokens.style
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val voiceState = voice?.state ?: ComposerVoiceState.Unavailable
    val draftEmpty by remember(draft) { derivedStateOf { draft.text.isEmpty() } }
    val draftBlank by remember(draft) { derivedStateOf { draft.text.isBlank() } }
    val controls = composerControls(status, draftBlank, attachments.isNotEmpty(), voiceState)
    val hint = when (composerHint(status, voiceState, waitHint != null)) {
        ComposerHint.Listening -> labels.listening
        ComposerHint.Transcribing -> labels.transcribing
        ComposerHint.Disconnected -> labels.connectToSend
        ComposerHint.Synchronizing -> labels.synchronizing
        ComposerHint.Waiting -> waitHint.orEmpty()
        ComposerHint.Running -> runningHint ?: labels.runningHint
        ComposerHint.Idle ->
            placeholder ?: style.components.composerHint?.resolve(labels.languageCode) ?: labels.hint
    }

    val textStyle = MaterialTheme.typography.bodyLarge.copy(
        fontSize = FontSize,
        lineHeight = LineHeight,
        color = colors.onSurface,
    )
    val lineHeightDp = with(density) { LineHeight.toDp() }
    val verticalPad = ((KeySize - lineHeightDp) / 2).coerceAtLeast(4.dp)
    val ime = WindowInsets.ime
    val screenHeight = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    // Derived, so the keyboard animation recomposes only when the line budget changes.
    val autoLines by remember(ime, density, screenHeight) {
        derivedStateOf {
            composerMaxLines(screenHeight - ime.getBottom(density), with(density) { LineHeight.toPx() })
        }
    }
    val lines = maxLines?.coerceAtLeast(1) ?: autoLines

    val enterSends = LocalChatPreferences.current.hardwareEnterSends
    val keyStatus = if (enterSends && !status.hardwareEnterSends) status.copy(hardwareEnterSends = true) else status
    val keys = remember(draft, keyStatus) { ComposerKeyHandler() }
    val contentResolver = LocalContext.current.contentResolver
    val receiveImages by rememberUpdatedState(onReceiveImages)
    val slashListener by rememberUpdatedState(onSlashQuery)
    LaunchedEffect(draft) {
        snapshotFlow { slashQuery(draft.text) }
            .distinctUntilChanged()
            .collect { slashListener?.invoke(it) }
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val composing = draft.composition?.collapsed == false
        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
        // A forwarded Enter must not let BasicTextField end an active IME composition.
        if (composing && enter) return true
        if (!composing && onPreviewKey?.invoke(event) == true) return true
        if (enter && event.isShiftPressed && !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed) {
            if (event.nativeKeyEvent.repeatCount == 0) draft.edit {
                val start = selection.min
                replace(start, selection.max, "\n")
                placeCursorBeforeCharAt(start + 1)
            }
            return true
        }
        val native = event.nativeKeyEvent
        val action = keys.handle(
            ComposerKeyPress(
                key = when (event.key) {
                    Key.Enter, Key.NumPadEnter -> ComposerKey.Enter
                    Key.Escape -> ComposerKey.Escape
                    else -> ComposerKey.Other
                },
                timeMillis = native.eventTime,
                repeat = native.repeatCount > 0,
                composing = composing,
                ctrlOrMeta = event.isCtrlPressed || event.isMetaPressed,
                shift = event.isShiftPressed,
                alt = event.isAltPressed,
                softKeyboard = native.flags and AndroidKeyEvent.FLAG_SOFT_KEYBOARD != 0,
            ),
            keyStatus,
            draftBlank = draft.text.isBlank(),
            hasAttachments = attachments.isNotEmpty(),
            voice = voiceState,
        )
        when (action) {
            ComposerKeyAction.Pass -> return false
            ComposerKeyAction.Consume -> Unit
            ComposerKeyAction.Send -> onSend()
            ComposerKeyAction.Stop -> onStop()
        }
        return true
    }

    var fieldModifier = Modifier
        .fillMaxWidth()
        .testTag(ChatComposerTags.Field)
        .onFocusChanged { if (!it.isFocused) keys.reset() }
        .onPreviewKeyEvent(::handleKey)
    if (focusRequester != null) fieldModifier = fieldModifier.focusRequester(focusRequester)
    if (onReceiveImages != null) {
        fieldModifier = fieldModifier.contentReceiver { content ->
            val images = mutableListOf<Uri>()
            val rest = content.consume { item ->
                val uri = item.uri
                if (uri != null && isImage(contentResolver, uri)) images.add(uri) else false
            }
            if (images.isNotEmpty()) receiveImages?.invoke(images)
            rest
        }
    }

    val shape = DshShapeTokens.cornerShape(style.composerRadius, style = style.shapes.cornerStyle)
    val chrome = DshThemeTokens.surfaces.chrome
    Column(
        modifier
            .fillMaxWidth()
            .testTag(ChatComposerTags.Root)
            .clip(shape)
            .background(style.composerFill ?: chrome.fallbackFill)
            .border(1.dp, style.composerBorder ?: chrome.hairline, shape),
    ) {
        if (quote != null) QuoteRow(quote, labels, onRemoveQuote)
        if (attachments.isNotEmpty()) AttachmentRow(attachments, labels, onRemoveAttachment)
        ComposerRow(
            draft = draft,
            measureStyle = textStyle,
            horizontalPad = 12.dp,
            multiline = lines > 1,
            leading = {
                if (controls.dictating && voice != null) {
                    SmallKey(DshIcons.Close, labels.cancel, ChatComposerTags.CancelVoice, voice.onCancel)
                } else if (onPlus != null) {
                    SmallKey(ChatComposerIcons.Add, labels.addAttachment, ChatComposerTags.Plus, onPlus)
                } else {
                    Spacer(Modifier.size(width = 6.dp, height = KeySlot))
                }
            },
            field = {
                BasicTextField(
                    state = draft,
                    modifier = fieldModifier,
                    readOnly = controls.readOnly,
                    textStyle = textStyle,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = lines),
                    cursorBrush = SolidColor(colors.primary),
                    decorator = TextFieldDecorator { inner ->
                        Box(Modifier.padding(horizontal = 12.dp, vertical = verticalPad)) {
                            if (draftEmpty) {
                                Text(
                                    hint,
                                    style = textStyle.copy(color = DshThemeTokens.colors.textTertiary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
            },
            trailing = {
                accessory?.invoke()
                PrimaryKey(
                    controls = controls,
                    labels = labels,
                    onSend = onSend,
                    onStop = onStop,
                    onSendOptions = onSendOptions,
                    voice = voice,
                    onVoiceStart = { hold ->
                        // Dictation writes into the field; the keyboard would only cover it.
                        focusManager.clearFocus()
                        voice?.onStart?.invoke(hold)
                    },
                )
            },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChatSendModeSheet(strings: L10n, onDismiss: () -> Unit, onSelect: (steer: Boolean) -> Unit) {
    DshBottomSheet(onDismissRequest = onDismiss, title = strings.chatSendMode) {
        DshSettingsRow(strings.chatQueue, subtitle = strings.chatQueueHint, showChevron = false,
            onClick = { onSelect(false) })
        DshSettingsRow(strings.chatSteer, subtitle = strings.chatSteerHint, showChevron = false,
            onClick = { onSelect(true) })
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChatAttachmentSheet(
    strings: L10n,
    images: ChatImageInput,
    includeFiles: Boolean,
    onDismiss: () -> Unit,
    onGenerate: (() -> Unit)? = null,
    current: () -> Boolean,
) {
    fun pick(action: () -> Unit) {
        if (!current() || images.busy) return
        onDismiss()
        action()
    }
    DshBottomSheet(onDismissRequest = onDismiss, title = if (includeFiles) strings.chatAddAttachment else strings.chatImage,
        modifier = Modifier.testTag("chat-add-attachment")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AttachmentChoice(strings.chatGallery, ChatComposerIcons.Gallery,
                Modifier.weight(1f).testTag("chat-pick-images")) { pick(images::pick) }
            AttachmentChoice(strings.chatTakePhoto, ChatComposerIcons.Camera,
                Modifier.weight(1f).testTag("chat-take-photo")) { pick(images::takePhoto) }
            if (includeFiles) AttachmentChoice(strings.chatFile, ChatComposerIcons.File,
                Modifier.weight(1f).testTag("chat-pick-files")) { pick(images::pickFiles) }
        }
        if (onGenerate != null) TextButton(onClick = { pick(onGenerate) }, modifier = Modifier.fillMaxWidth()) {
            Text(strings.mediaInstallTitle)
        }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().testTag("chat-picker-close")) {
            Text(strings.commonCancel)
        }
    }
}

@Composable
private fun AttachmentChoice(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(DshShapeTokens.radiusMd).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onClick).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

private fun isImage(resolver: ContentResolver, uri: Uri): Boolean =
    resolver.getType(uri) in setOf("image/png", "image/jpeg", "image/gif", "image/webp")

/**
 * Keys beside a one-line draft; once it wraps, the text takes the full width and the keys
 * drop below. The field stays the same node, so focus and the input connection survive.
 */
@Composable
private fun ComposerRow(
    draft: TextFieldState,
    measureStyle: TextStyle,
    horizontalPad: Dp,
    multiline: Boolean,
    leading: @Composable () -> Unit,
    field: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    Layout(
        content = {
            Box(Modifier.layoutId("leading")) { leading() }
            Box(Modifier.layoutId("field")) { field() }
            Row(Modifier.layoutId("trailing"), verticalAlignment = Alignment.CenterVertically) { trailing() }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val start = measurables[0].measure(loose)
        val end = measurables[2].measure(
            loose.copy(maxWidth = (loose.maxWidth - start.width).coerceAtLeast(0)),
        )
        val width = constraints.maxWidth
        val rest = (width - start.width - end.width).coerceAtLeast(0)
        val textWidth = (rest - horizontalPad.roundToPx() * 2).coerceAtLeast(1)
        val text = draft.text
        // A sliver of a split screen keeps the text between the keys.
        val tall = !constraints.hasBoundedHeight || constraints.maxHeight >= 150.dp.roundToPx()
        val expanded = multiline && tall && text.isNotEmpty() && (
            text.length > AlwaysWraps || text.contains('\n') ||
                measurer.measure(
                    text.toString(),
                    style = measureStyle,
                    constraints = Constraints(maxWidth = textWidth),
                ).lineCount > 1
            )
        val fieldWidth = if (expanded) width else rest
        val body = measurables[1].measure(
            Constraints(minWidth = fieldWidth, maxWidth = fieldWidth, maxHeight = constraints.maxHeight),
        )
        val keyRow = maxOf(start.height, end.height)
        val height = if (expanded) body.height + keyRow else maxOf(body.height, keyRow)
        layout(width, height) {
            if (expanded) {
                body.placeRelative(0, 0)
            } else {
                body.placeRelative(start.width, (height - body.height) / 2)
            }
            start.placeRelative(0, height - start.height)
            end.placeRelative(width - end.width, height - end.height)
        }
    }
}

@Composable
private fun PrimaryKey(
    controls: ComposerControls,
    labels: ChatComposerLabels,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onSendOptions: (() -> Unit)?,
    voice: ChatComposerVoice?,
    onVoiceStart: (hold: Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val mode = controls.mode
    val buttonStyle = style.components.sendButtonStyle
    val inkMic = mode == ComposerKeyMode.Mic && buttonStyle == ThemeSendButtonStyle.ink
    val quiet = mode == ComposerKeyMode.Mic || controls.quiet
    val active = controls.enabled || controls.busy
    val fill = when {
        inkMic -> colors.onSurface
        quiet -> colors.onSurface.copy(alpha = 0.06f)
        !active -> colors.onSurface.copy(alpha = 0.12f)
        else -> style.sendButton ?: when (buttonStyle) {
            ThemeSendButtonStyle.outlined -> Color.Transparent
            ThemeSendButtonStyle.tonal -> colors.primaryContainer
            else -> colors.primary
        }
    }
    val ink = when {
        inkMic -> colors.surface
        quiet -> colors.onSurface
        !active -> colors.onSurface.copy(alpha = 0.38f)
        else -> style.onSendButton ?: when (buttonStyle) {
            ThemeSendButtonStyle.outlined -> colors.primary
            ThemeSendButtonStyle.tonal -> colors.onPrimaryContainer
            else -> colors.onPrimary
        }
    }
    val outlined = buttonStyle == ThemeSendButtonStyle.outlined && !quiet && active
    val label = when (mode) {
        ComposerKeyMode.Send -> labels.send
        ComposerKeyMode.StopRun -> if (controls.busy) labels.stopping else labels.stop
        ComposerKeyMode.Mic -> labels.voiceInput
        ComposerKeyMode.StopVoice -> labels.stopVoiceInput
    }
    val icon = when (mode) {
        ComposerKeyMode.Send -> ChatComposerIcons.Send
        ComposerKeyMode.StopRun, ComposerKeyMode.StopVoice -> ChatComposerIcons.Stop
        ComposerKeyMode.Mic -> ChatComposerIcons.Mic
    }
    ComposerKeyBox(
        label = label,
        tag = ChatComposerTags.Primary,
        enabled = controls.enabled,
        onTap = {
            when (mode) {
                ComposerKeyMode.Send -> onSend()
                ComposerKeyMode.StopRun -> onStop()
                ComposerKeyMode.Mic -> onVoiceStart(false)
                ComposerKeyMode.StopVoice -> voice?.onStop?.invoke()
            }
        },
        onHold = when (mode) {
            ComposerKeyMode.Send -> onSendOptions
            ComposerKeyMode.Mic -> ({ onVoiceStart(true) })
            else -> null
        },
        onHoldEnd = if (mode == ComposerKeyMode.Mic) voice?.onRelease else null,
        shape = when (style.components.sendButtonShape) {
            ThemeSendButtonShape.circle -> CircleShape
            ThemeSendButtonShape.squircle -> RoundedCornerShape(12.dp)
            ThemeSendButtonShape.square -> RoundedCornerShape(4.dp)
        },
        fill = fill,
        outline = if (outlined) colors.primary else null,
    ) {
        if (controls.busy) {
            CircularProgressIndicator(Modifier.size(16.dp), color = ink, strokeWidth = 2.dp)
        } else {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = ink)
        }
    }
}

@Composable
private fun SmallKey(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    ComposerKeyBox(
        label = label,
        tag = tag,
        enabled = true,
        onTap = onClick,
        shape = CircleShape,
        fill = ink.copy(alpha = 0.06f),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = ink)
    }
}

/**
 * A 36dp key in a 48dp touch target. The gesture is keyed once, so a press-and-hold keeps
 * its release callback while the key changes underneath it.
 */
@Composable
private fun ComposerKeyBox(
    label: String,
    tag: String,
    enabled: Boolean,
    onTap: () -> Unit,
    shape: Shape,
    fill: Color,
    outline: Color? = null,
    onHold: (() -> Unit)? = null,
    onHoldEnd: ((interrupted: Boolean) -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val isEnabled by rememberUpdatedState(enabled)
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val holdEnd by rememberUpdatedState(onHoldEnd)
    Box(
        Modifier
            .size(KeySlot)
            .testTag(tag)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = label
                if (!enabled) {
                    disabled()
                } else {
                    onClick { tap(); true }
                    if (onHold != null) onLongClick { hold?.invoke(); true }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    if (!isEnabled) return@awaitEachGesture
                    val long = hold
                    val end = holdEnd
                    var settled = false
                    var up = false
                    if (long != null) {
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            up = waitForUpOrCancellation()?.also { it.consume() } != null
                            settled = true
                        }
                    } else {
                        up = waitForUpOrCancellation()?.also { it.consume() } != null
                        settled = true
                    }
                    if (settled) {
                        if (up && isEnabled) tap()
                    } else {
                        long?.invoke()
                        var released = false
                        try {
                            released = awaitLift()
                        } finally {
                            end?.invoke(!released)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        var face = Modifier.size(KeySize).clip(shape).background(fill)
        if (outline != null) face = face.border(1.5.dp, outline, shape)
        Box(face, contentAlignment = Alignment.Center) { content() }
    }
}

/**
 * Waits for the finger to lift wherever it is: starting dictation hides the keyboard, which
 * moves the key away from under it. False when the system cancelled the gesture.
 */
private suspend fun AwaitPointerEventScope.awaitLift(): Boolean {
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.none { it.pressed }) {
            val lifted = event.changes.none { it.isConsumed }
            event.changes.forEach { it.consume() }
            return lifted
        }
    }
}

@Composable
private fun QuoteRow(quote: String, labels: ChatComposerLabels, onRemove: () -> Unit) {
    val description = labels.quote(quote)
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            quote,
            modifier = Modifier
                .weight(1f)
                .testTag(ChatComposerTags.Quote)
                .semantics { contentDescription = description },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        RemoveMark(labels.removeQuote, onRemove)
    }
}

@Composable
private fun AttachmentRow(
    attachments: List<ChatComposerAttachment>,
    labels: ChatComposerLabels,
    onRemove: (String) -> Unit,
) {
    LazyRow(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, end = 6.dp)) {
        items(attachments, key = { it.id }) { attachment ->
            Row(
                Modifier
                    .padding(end = 6.dp)
                    .clip(DshShapeTokens.radiusSm)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (attachment.preview != null) {
                    AsyncImage(
                        model = attachment.preview,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp).clip(DshShapeTokens.radiusXs),
                        contentScale = ContentScale.Crop,
                    )
                }
                Text(
                    attachment.name,
                    modifier = Modifier.padding(start = 6.dp).widthIn(max = 160.dp),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                RemoveMark(labels.removeAttachment(attachment.name)) { onRemove(attachment.id) }
            }
        }
    }
}

@Composable
private fun RemoveMark(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            DshIcons.Close,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
