package io.github.kouzakiumi.dsh_pocket.chat

import android.content.ContentResolver
import android.net.Uri
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import io.github.kouzakiumi.dsh_pocket.core.design.DshBottomSheet
import io.github.kouzakiumi.dsh_pocket.core.design.DshIcons
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshBeat
import io.github.kouzakiumi.dsh_pocket.core.design.LocalDshFeedback
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.design.dshShadows
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeSendButtonShape
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeSendButtonStyle
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAddAttachment
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatGallery
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatImage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTakePhoto
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.mediaGenerateTile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.speechCallTile
import kotlin.math.roundToInt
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
    val partial: String = "",
    val holdToTalk: Boolean = true,
)

object ChatComposerTags {
    const val Root = "composer"
    const val Field = "composer-field"
    const val Primary = "composer-primary"
    const val Plus = "composer-plus"
    const val Fullscreen = "composer-fullscreen"
    const val Done = "composer-done"
    const val Footer = "composer-footer"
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
@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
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
    onExpand: ((Boolean) -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    placeholder: String? = null,
    runningHint: String? = null,
    waitHint: String? = null,
    modeLabel: String? = null,
    maxLines: Int? = null,
    accessory: (@Composable () -> Unit)? = null,
    sendMenu: ChatSendMenu? = null,
    /** The phone model picker joins the bottom row while typing or editing a wrapped draft. */
    footer: (@Composable () -> Unit)? = null,
) {
    val style = DshThemeTokens.style
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val voiceState = voice?.state ?: ComposerVoiceState.Unavailable
    val feedback = LocalDshFeedback.current
    val listening = voiceState == ComposerVoiceState.Listening
    var wasListening by remember(draft) { mutableStateOf(listening) }
    LaunchedEffect(draft, listening) {
        if (listening != wasListening) {
            feedback.emit(if (listening) DshBeat.MicOn else DshBeat.MicOff)
            wasListening = listening
        }
    }
    fun submit() {
        sendMenu?.onDismiss?.invoke()
        feedback.emit(DshBeat.Send, sound = false)
        onSend()
    }
    fun stopReply() {
        feedback.emit(DshBeat.Stopped)
        onStop()
    }
    val draftEmpty by remember(draft) { derivedStateOf { draft.text.isEmpty() } }
    val draftBlank by remember(draft) { derivedStateOf { draft.text.isBlank() } }
    val controls = composerControls(status, draftBlank, attachments.isNotEmpty(), voiceState)
    val hint = when (composerHint(status, voiceState, waitHint != null)) {
        ComposerHint.Listening -> voice?.partial?.takeIf(String::isNotBlank) ?: labels.listening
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
    val requester = focusRequester ?: remember(draft) { FocusRequester() }
    val canExpand = status.canExpandDraft(voiceState)
    // A new session or external voice input must never inherit an open editor.
    val voiceActive = controls.dictating || voiceState == ComposerVoiceState.Starting
    var fullscreen by remember(draft, voiceActive) { mutableStateOf(false) }
    var refocus by remember(draft, voiceActive) { mutableStateOf<TextRange?>(null) }
    var focused by remember(draft) { mutableStateOf(false) }
    var keyboardDown by remember(draft, focused) { mutableStateOf(false) }
    val window = LocalWindowInfo.current
    LaunchedEffect(draft, focused, ime, density, window) {
        if (!focused) return@LaunchedEffect
        val keyboard = ComposerKeyboard()
        snapshotFlow { ime.getBottom(density) }.collect { height ->
            // A model sheet taking the keyboard temporarily should not close its own trigger.
            if (window.isWindowFocused) keyboardDown = keyboard.update(height)
        }
    }
    fun resize(open: Boolean) {
        if (open == fullscreen || (open && !canExpand)) return
        keys.reset()
        refocus = draft.selection
        fullscreen = open
        onExpand?.invoke(open)
    }
    LaunchedEffect(voiceActive) { if (voiceActive) onExpand?.invoke(false) }
    val contentResolver = LocalContext.current.contentResolver
    val receiveImages by rememberUpdatedState(onReceiveImages)
    val slashListener by rememberUpdatedState(onSlashQuery)
    LaunchedEffect(draft, fullscreen) {
        snapshotFlow { if (fullscreen) null else slashQuery(draft.text) }
            .distinctUntilChanged()
            .collect { slashListener?.invoke(it) }
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val composing = draft.composition?.collapsed == false
        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
        // A forwarded Enter must not let BasicTextField end an active IME composition.
        if (composing && enter) return true
        if (fullscreen && event.key == Key.Escape) {
            if (!composing && event.nativeKeyEvent.repeatCount == 0) resize(false)
            return true
        }
        if (!fullscreen && !composing && sendMenu != null && event.key == Key.Escape) {
            keys.reset()
            if (event.nativeKeyEvent.repeatCount == 0) sendMenu.onDismiss()
            return true
        }
        if (!fullscreen && !composing && onPreviewKey?.invoke(event) == true) return true
        val shiftEnter = event.isShiftPressed && !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
        if (enter && (fullscreen || shiftEnter)) {
            if (!controls.readOnly && event.nativeKeyEvent.repeatCount == 0) draft.edit {
                val start = selection.min
                replace(start, selection.max, "\n")
                placeCursorBeforeCharAt(start + 1)
            }
            return true
        }
        if (fullscreen) return false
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
            ComposerKeyAction.Send -> submit()
            ComposerKeyAction.Stop -> stopReply()
        }
        return true
    }

    var fieldModifier = Modifier
        .fillMaxWidth()
        .preferHorizontalChild()
        .testTag(ChatComposerTags.Field)
        .onFocusChanged {
            focused = it.isFocused
            if (!it.isFocused) keys.reset()
        }
        // A hardware key in the dialog can reach the soft keyboard before preview.
        // Let the IME finish any active composition, otherwise own editor shortcuts
        // in both paths (physical keyboard and forwarded/Compose key events).
        .onPreInterceptKeyBeforeSoftKeyboard { event ->
            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
            val hardwareSend = (keyStatus.hardwareEnterSends || event.isCtrlPressed || event.isMetaPressed) && !event.isAltPressed &&
                event.nativeKeyEvent.flags and AndroidKeyEvent.FLAG_SOFT_KEYBOARD == 0
            (fullscreen || sendMenu != null && event.key == Key.Escape ||
                enter && (event.isShiftPressed || hardwareSend)) &&
                draft.composition?.collapsed != false && handleKey(event)
        }
        .hostShortcuts { fullscreen || draft.composition?.collapsed == false }
        .onPreviewKeyEvent(::handleKey)
        .focusRequester(requester)
    if (onReceiveImages != null && !controls.readOnly) {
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

    // Mount one editor at a time. Both placements edit the same caller-owned draft,
    // including pasted content, selection, external changes and the acceptance gate.
    val editor: @Composable (Dp) -> Unit = { inset ->
        BasicTextField(
            state = draft,
            modifier = if (fullscreen) fieldModifier.fillMaxSize() else fieldModifier,
            readOnly = controls.readOnly,
            inputTransformation = if (onPreviewKey != null) referenceInput else null,
            outputTransformation = if (onPreviewKey != null) referenceOutput else null,
            textStyle = textStyle,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            lineLimits = if (fullscreen) TextFieldLineLimits.MultiLine()
                else TextFieldLineLimits.MultiLine(maxHeightInLines = lines),
            cursorBrush = SolidColor(colors.primary),
            decorator = TextFieldDecorator { inner ->
                Box(Modifier.padding(horizontal = inset, vertical = verticalPad)) {
                    if (draftEmpty && !voiceActive) {
                        Text(
                            if (fullscreen) labels.hint else hint,
                            style = textStyle.copy(color = DshThemeTokens.colors.textTertiary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        refocus?.let { range ->
            LaunchedEffect(draft, fullscreen) {
                requester.requestFocus()
                // Detaching a focused field can collapse its selection.
                if (draft.selection != range && draft.composition == null && range.max <= draft.text.length) {
                    draft.edit { selection = range }
                }
                refocus = null
            }
        }
    }
    if (fullscreen) {
        Spacer(modifier.fillMaxWidth().height(KeySlot))
        FullscreenDraft(labels, onDone = { resize(false) }) { editor(0.dp) }
        return
    }

    val showModel = footer != null && !voiceActive
    ComposerSurface(modifier, draft, textStyle, lines > 1, typing = showModel && focused && !keyboardDown) { open, onKeys ->
        sendMenu?.Present()
        if (modeLabel != null) Text(modeLabel, Modifier.testTag("composer-mode")
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        if (voiceActive) {
            val statusText = voice?.partial?.takeIf(String::isNotBlank)
                ?: if (voiceState == ComposerVoiceState.Transcribing) labels.transcribing else labels.listening
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(ChatComposerIcons.Mic, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.primary)
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (quote != null) QuoteRow(quote, labels, onRemoveQuote)
        if (attachments.isNotEmpty()) AttachmentRow(attachments, labels, onRemoveAttachment)
        ComposerRow(
            open = open,
            onKeys = onKeys,
            leading = {
                if (controls.dictating && voice != null) {
                    SmallKey(DshIcons.Close, labels.cancel, ChatComposerTags.CancelVoice, voice.onCancel)
                } else key(draft, canExpand, onPlus != null) {
                    ChatComposerAddKey(labels.addAttachment, ChatComposerTags.Plus, onPlus,
                        onExpand = if (canExpand) ({ resize(true) }) else null,
                        holdLabel = labels.fullscreen, showContext = true)
                }
            },
            field = { editor((2f + 12f * open).dp) },
            footer = if (showModel && open > 0.5f) ({
                Box(
                    Modifier.testTag(ChatComposerTags.Footer)
                        .graphicsLayer { alpha = (open - 0.5f) * 2f }
                        .pointerInput(keyboardDown) {
                            if (keyboardDown) awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                focusManager.clearFocus()
                            }
                        },
                ) { footer?.invoke() }
            }) else null,
            trailing = {
                accessory?.invoke()
                PrimaryKey(
                    controls = controls,
                    labels = labels,
                    onSend = ::submit,
                    onStop = ::stopReply,
                    onSendOptions = onSendOptions ?: if (!status.running && voiceState == ComposerVoiceState.Idle) ({
                        focusManager.clearFocus()
                        voice?.onStart?.invoke(false)
                    }) else null,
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

/** The editor owns Back and Tab traversal while the conversation stays mounted behind it. */
@Composable
private fun FullscreenDraft(labels: ChatComposerLabels, onDone: () -> Unit, editor: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize().testTag(ChatComposerTags.Fullscreen)) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = DshSpace.floatingWidth).fillMaxSize().padding(horizontal = 16.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(labels.edit, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = onDone, modifier = Modifier.testTag(ChatComposerTags.Done)) {
                            Box(
                                Modifier.size(KeySize).background(MaterialTheme.colorScheme.primary, composerKeyShape()),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(ChatComposerIcons.Done, labels.done, Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) { editor() }
                }
            }
        }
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
    tools: (@Composable () -> Unit)? = null,
    onCall: (() -> Unit)? = null,
    pluginTools: List<ChatAttachmentTool> = emptyList(),
    current: () -> Boolean,
) {
    var picked by remember(images) { mutableStateOf(false) }
    val mounted = remember(images) { java.util.concurrent.atomic.AtomicBoolean(false) }
    DisposableEffect(mounted) {
        mounted.set(true)
        onDispose { mounted.set(false) }
    }
    fun pick(action: () -> Unit, available: () -> Boolean = { true }) {
        if (!mounted.get() || picked || !current() || images.busy || !available()) return
        picked = true
        onDismiss()
        action()
    }
    val hasTools = includeFiles || onGenerate != null || onCall != null || pluginTools.isNotEmpty()
    DshBottomSheet(onDismissRequest = onDismiss, title = if (hasTools) strings.chatAddAttachment else strings.chatImage,
        modifier = Modifier.testTag("chat-add-attachment")) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            val builtins = buildList {
                add(ChatAttachmentTool("chat-pick-images", strings.chatGallery, 0xe01b, 0, invoke = images::pick))
                add(ChatAttachmentTool("chat-take-photo", strings.chatTakePhoto, 0xe01a, 2, invoke = images::takePhoto))
                if (includeFiles) add(ChatAttachmentTool("chat-pick-files", strings.chatFile, 0xe01c, 4, invoke = images::pickFiles))
                if (onGenerate != null) add(ChatAttachmentTool("chat-generate", strings.mediaGenerateTile, 0xe0d4, 6, invoke = onGenerate))
                if (onCall != null) add(ChatAttachmentTool("chat-call-tile", strings.speechCallTile, 0xe0e9, 1, invoke = onCall))
            }
            AttachmentGrid(builtins, pluginTools) { pick(it.invoke, it.available) }
            tools?.invoke()
        }
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().testTag("chat-picker-close")) {
            Text(strings.commonCancel)
        }
    }
}

class ChatAttachmentTool(
    val key: String, val label: String, val glyph: Int, val tint: Int = 1,
    val enabled: Boolean = true, val available: () -> Boolean = { true }, val invoke: () -> Unit,
)

// Matches the 2.3.25 native plus grid, including the independent start of the plugin rows.
internal fun plusGridColumns(availableWidthDp: Float, labelSize: Float): Int {
    val maximum = when {
        labelSize >= 24f -> 2
        labelSize >= 17.5f && availableWidthDp < 340f -> 3
        else -> 4
    }
    return ((availableWidthDp + 8f) / 64f).toInt().coerceIn(1, maximum)
}

@Composable
private fun AttachmentGrid(
    builtins: List<ChatAttachmentTool>, plugins: List<ChatAttachmentTool>, onPick: (ChatAttachmentTool) -> Unit,
) {
    val colors = DshThemeTokens.colors
    val label = MaterialTheme.typography.labelLarge
    val labelSize = with(LocalDensity.current) { label.fontSize.toDp().value }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val columns = plusGridColumns(maxWidth.value, labelSize)
        val side = minOf(60.dp, ((maxWidth - 8.dp * (columns - 1)) / columns).coerceAtLeast(1.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (group in listOf(builtins, plugins)) {
                for ((index, row) in group.chunked(columns).withIndex()) {
                    val gap = if (group === plugins && index == 0) 8.dp else 0.dp
                    Row(Modifier.fillMaxWidth().padding(top = gap), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (tile in row) key(tile.key) {
                            val tint = tile.tint.mod(colors.identity.size)
                            Column(Modifier.weight(1f).testTag(tile.key).clip(MaterialTheme.shapes.medium)
                                .clickable(enabled = tile.enabled, role = Role.Button) { onPick(tile) }
                                .padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(side).background(colors.identity[tint], DshThemeTokens.style.groupShape()),
                                    contentAlignment = Alignment.Center) {
                                    ChatGlyph(tile.glyph, size = (side.value * 26 / 60).roundToInt().coerceAtLeast(1),
                                        color = colors.onIdentity[tint])
                                }
                                Text(tile.label, style = label, textAlign = TextAlign.Center,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

private fun isImage(resolver: ContentResolver, uri: Uri): Boolean =
    resolver.getType(uri) in setOf("image/png", "image/jpeg", "image/gif", "image/webp")

/** Measure wrapping against the resting width. Measuring against the animated width can oscillate. */
@Composable
private fun ComposerSurface(
    modifier: Modifier,
    draft: TextFieldState,
    measureStyle: TextStyle,
    multiline: Boolean,
    typing: Boolean,
    content: @Composable (open: Float, onKeys: (Int) -> Unit) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val keyWidth = with(LocalDensity.current) { KeySlot.roundToPx() }
    val fieldPadding = with(LocalDensity.current) { 2.dp.roundToPx() * 2 }
    var trailingWidth by remember(keyWidth) { mutableIntStateOf(keyWidth) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val textWidth = (constraints.maxWidth - keyWidth - trailingWidth - fieldPadding).coerceAtLeast(1)
        val wraps by remember(draft, textWidth, measureStyle, measurer) {
            derivedStateOf {
                val text = draft.text
                text.isNotEmpty() && (text.length > AlwaysWraps || text.contains('\n') ||
                    measurer.measure(text.toString(), style = measureStyle,
                        constraints = Constraints(maxWidth = textWidth), maxLines = 2).lineCount > 1)
            }
        }
        val expanded = maxHeight >= 150.dp && (typing || (multiline && wraps))
        // The original composer shares one 280ms easeInOutCubic transition for all moving parts.
        val open by animateFloatAsState(
            targetValue = if (expanded) 1f else 0f,
            animationSpec = tween(280, easing = CubicBezierEasing(0.645f, 0.045f, 0.355f, 1f)),
            label = "composer",
        )
        Column(Modifier.fillMaxWidth().testTag(ChatComposerTags.Root).chatComposerGlass(open)) {
            content(open) { trailingWidth = it }
        }
    }
}

@Composable
fun Modifier.chatComposerGlass(open: Float = 0f): Modifier {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val glass = style.composerGlass(MaterialTheme.colorScheme, surfaces)
    val radius = style.composerRadius + (style.scaleRadius(DshShapeTokens.lg.value) - style.composerRadius) * open
    val shape = DshShapeTokens.cornerShape(radius, style = style.shapes.cornerStyle)
    return dshGlassSurface(shape, glass, surfaces.blurEnabled)
}

/** Keep the same field node as the keys slide under it, preserving focus and the IME connection. */
@Composable
private fun ComposerRow(
    open: Float,
    onKeys: (Int) -> Unit,
    leading: @Composable () -> Unit,
    field: @Composable () -> Unit,
    footer: (@Composable () -> Unit)?,
    trailing: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box(Modifier.layoutId("leading")) { leading() }
            Box(Modifier.layoutId("field")) { field() }
            Row(Modifier.layoutId("trailing").onSizeChanged { onKeys(it.width) },
                verticalAlignment = Alignment.CenterVertically) { trailing() }
            if (footer != null) Box(Modifier.layoutId("footer")) { footer() }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val start = measurables[0].measure(loose)
        val end = measurables[2].measure(
            loose.copy(maxWidth = (loose.maxWidth - start.width).coerceAtLeast(0)),
        )
        val width = constraints.maxWidth
        val rest = (width - start.width - end.width).coerceAtLeast(0)
        val foot = measurables.getOrNull(3)?.measure(loose.copy(maxWidth = rest))
        val fieldWidth = rest + ((width - rest) * open).roundToInt()
        val keyRow = maxOf(start.height, end.height, foot?.height ?: 0)
        val extra = ((keyRow + 2.dp.roundToPx()) * open).roundToInt()
        val fieldHeight = if (constraints.hasBoundedHeight) {
            (constraints.maxHeight - extra).coerceAtLeast(0)
        } else constraints.maxHeight
        val body = measurables[1].measure(
            Constraints(minWidth = fieldWidth, maxWidth = fieldWidth, maxHeight = fieldHeight),
        )
        val height = maxOf(keyRow, body.height + extra).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            val restTop = (keyRow - body.height).coerceAtLeast(0) / 2
            body.placeRelative((start.width * (1 - open)).roundToInt(), (restTop * (1 - open)).roundToInt())
            fun centered(childHeight: Int) = height - keyRow + (keyRow - childHeight) / 2
            start.placeRelative(0, centered(start.height))
            foot?.placeRelative(start.width, centered(foot.height))
            end.placeRelative(width - end.width, centered(end.height))
        }
    }
}

@Composable
private fun composerKeyShape(): Shape = when (DshThemeTokens.style.components.sendButtonShape) {
    ThemeSendButtonShape.circle -> CircleShape
    ThemeSendButtonShape.squircle -> RoundedCornerShape(12.dp)
    ThemeSendButtonShape.square -> RoundedCornerShape(4.dp)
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
    val mode = controls.mode
    val label = when (mode) {
        ComposerKeyMode.Send -> labels.send
        ComposerKeyMode.StopRun -> if (controls.busy) labels.stopping else labels.stop
        ComposerKeyMode.Mic -> labels.voiceInput
        ComposerKeyMode.StopVoice -> labels.stopVoiceInput
    }
    ChatComposerActionKey(label, ChatComposerTags.Primary, mode, controls.enabled, controls.busy, controls.quiet,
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
            ComposerKeyMode.Mic -> if (voice?.holdToTalk == true) ({ onVoiceStart(true) }) else null
            else -> null
        },
        onHoldEnd = if (mode == ComposerKeyMode.Mic && voice?.holdToTalk == true) voice.onRelease else null,
        holdLabel = if (mode == ComposerKeyMode.Send && onSendOptions != null) labels.sendOptions else null,
    )
}

/** Share the visual and touch target without coupling an embedded editor to the main draft. */
@Composable
fun ChatComposerActionKey(
    label: String, tag: String, mode: ComposerKeyMode, enabled: Boolean, busy: Boolean = false,
    quiet: Boolean = false, onHold: (() -> Unit)? = null, onHoldEnd: ((Boolean) -> Unit)? = null,
    holdLabel: String? = null,
    onTap: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val style = DshThemeTokens.style
    val buttonStyle = style.components.sendButtonStyle
    val inkMic = mode == ComposerKeyMode.Mic && buttonStyle == ThemeSendButtonStyle.ink
    val secondary = mode == ComposerKeyMode.Mic || quiet
    val active = enabled || busy
    val fill = when {
        inkMic -> colors.onSurface
        secondary -> colors.onSurface.copy(alpha = 0.06f)
        !active -> colors.onSurface.copy(alpha = 0.12f)
        else -> style.sendButton ?: when (buttonStyle) {
            ThemeSendButtonStyle.outlined -> Color.Transparent
            ThemeSendButtonStyle.tonal -> colors.primaryContainer
            ThemeSendButtonStyle.ink -> colors.onSurface
            ThemeSendButtonStyle.primary -> colors.primary
        }
    }
    val ink = when {
        inkMic -> colors.surface
        secondary -> colors.onSurface
        !active -> colors.onSurface.copy(alpha = 0.38f)
        else -> style.onSendButton ?: when (buttonStyle) {
            ThemeSendButtonStyle.outlined -> colors.primary
            ThemeSendButtonStyle.tonal -> colors.onPrimaryContainer
            ThemeSendButtonStyle.ink -> colors.surface
            ThemeSendButtonStyle.primary -> colors.onPrimary
        }
    }
    val outlined = buttonStyle == ThemeSendButtonStyle.outlined && !secondary && active
    val icon = when (mode) {
        ComposerKeyMode.Send -> ChatComposerIcons.Send
        ComposerKeyMode.StopRun, ComposerKeyMode.StopVoice -> ChatComposerIcons.Stop
        ComposerKeyMode.Mic -> ChatComposerIcons.Mic
    }
    ComposerKeyBox(
        label = label,
        tag = tag,
        enabled = enabled,
        action = mode,
        onTap = onTap,
        onHold = onHold,
        onHoldEnd = onHoldEnd,
        holdLabel = holdLabel,
        shape = composerKeyShape(),
        fill = fill,
        outline = if (outlined) colors.primary else null,
    ) {
        if (busy) {
            if (currentChatMotion().fluid) FluidLoadingArc(ink)
            else CircularProgressIndicator(Modifier.size(16.dp), color = ink, strokeWidth = 2.dp)
        } else {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = ink)
        }
    }
}

@Composable
fun ChatComposerAddKey(
    label: String, tag: String, onPlus: (() -> Unit)?, onExpand: (() -> Unit)? = null,
    holdLabel: String? = null, showContext: Boolean = false,
) {
    var armed by remember { mutableStateOf(false) }
    val feedback = LocalHapticFeedback.current
    val colors = MaterialTheme.colorScheme
    ComposerKeyBox(
        label = label,
        tag = tag,
        enabled = onPlus != null || onExpand != null,
        onTap = onPlus,
        onHold = onExpand,
        holdLabel = holdLabel,
        preview = { active ->
            armed = active
            if (active) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
        },
        shape = composerKeyShape(),
        fill = if (armed) colors.primaryContainer else colors.onSurface.copy(alpha = 0.06f),
    ) {
        if (showContext) SessionContextRing(composerKeyShape(), Modifier.size(KeySize))
        Icon(
            if (armed) ChatComposerIcons.Expand else ChatComposerIcons.Add,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = when {
                armed -> colors.onPrimaryContainer
                onPlus != null -> colors.onSurface
                else -> colors.onSurface.copy(alpha = 0.38f)
            },
        )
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
        shape = DshThemeTokens.style.pillShape(KeySize.value),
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
    onTap: (() -> Unit)?,
    shape: Shape,
    fill: Color,
    outline: Color? = null,
    onHold: (() -> Unit)? = null,
    onHoldEnd: ((interrupted: Boolean) -> Unit)? = null,
    holdLabel: String? = null,
    preview: ((Boolean) -> Unit)? = null,
    action: ComposerKeyMode? = null,
    content: @Composable () -> Unit,
) {
    // A draft or attachment can change the action while a finger is down.
    // Keep a started mic hold alive so its original release still runs.
    val owner = remember(action, enabled, tag) { Any() }
    val currentOwner by rememberUpdatedState(owner)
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
                    if (onTap != null) onClick {
                        if (currentOwner !== owner) return@onClick false
                        (tap ?: return@onClick false).invoke()
                        true
                    }
                    if (onHold != null) onLongClick(label = holdLabel) {
                        if (currentOwner !== owner) return@onLongClick false
                        // An accessibility action has no matching pointer-up to release the microphone.
                        val perform = if (onHoldEnd != null) tap else hold
                        (perform ?: return@onLongClick false).invoke()
                        true
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (!isEnabled) return@awaitEachGesture
                    val started = currentOwner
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
                    if (currentOwner !== started || !isEnabled) return@awaitEachGesture
                    if (settled) {
                        if (up) tap?.invoke()
                    } else if (preview != null) {
                        // Unlike the microphone, + previews on hold and commits only on lift.
                        preview(true)
                        val released = try {
                            awaitLift(down.position)
                        } finally {
                            preview(false)
                        }
                        if (released && isEnabled && currentOwner === started) hold?.invoke()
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
private suspend fun AwaitPointerEventScope.awaitLift(origin: Offset? = null): Boolean {
    while (true) {
        val event = awaitPointerEvent()
        if (origin != null) {
            val change = event.changes.singleOrNull() ?: return false
            if (change.isConsumed || (change.position - origin).getDistance() > 32.dp.toPx()) return false
        }
        if (event.changes.none { it.pressed }) {
            val lifted = event.changes.none { it.isConsumed }
            event.changes.forEach { it.consume() }
            return lifted
        }
    }
}

@Composable
private fun QuoteRow(quote: String, labels: ChatComposerLabels, onRemove: () -> Unit) {
    // Both visible and spoken text use the preview. The original stays with the draft for sending.
    val line = remember(quote) { chatQuotePreview(quote) }
    val description = labels.quote(line)
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)
            .heightIn(min = 32.dp).background(colors.onSurface.copy(alpha = 0.05f), DshThemeTokens.style.pillShape(32f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ChatComposerIcons.Quote, contentDescription = null, modifier = Modifier.padding(8.dp).size(16.dp),
            tint = colors.onSurfaceVariant)
        Text(
            line,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 6.dp)
                .testTag(ChatComposerTags.Quote)
                .semantics { contentDescription = description },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        RemoveMark(labels.removeQuote, size = 32.dp, onClick = onRemove)
    }
}

@Composable
private fun AttachmentRow(
    attachments: List<ChatComposerAttachment>,
    labels: ChatComposerLabels,
    onRemove: (String) -> Unit,
) {
    LazyRow(
        Modifier.preferHorizontalChild().fillMaxWidth().padding(start = 12.dp, top = 6.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(attachments, key = { it.id }) { attachment ->
            Box(Modifier.height(64.dp)) {
                if (attachment.preview != null) {
                    AsyncImage(
                        model = attachment.preview,
                        contentDescription = attachment.name,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(end = 6.dp)
                            .size(56.dp)
                            .clip(MaterialTheme.shapes.medium),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Row(
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(end = 6.dp)
                            .height(56.dp)
                            .widthIn(max = 200.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatGlyph(0xe08f, size = 20, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            attachment.name,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    onClick = { onRemove(attachment.id) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(24.dp)
                        .semantics { contentDescription = labels.removeAttachment(attachment.name) },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            DshIcons.Close,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoveMark(label: String, size: Dp = 40.dp, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(DshThemeTokens.style.pillShape(size.value))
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
