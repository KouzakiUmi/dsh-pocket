package io.github.kouzakiumi.dsh_pocket.chat

/*
 * Pure composer rules, ported from the Flutter `Composer` (app/lib/ui/chat/composer.dart).
 */

/** Dictation phase; [Unavailable] hides the microphone. */
enum class ComposerVoiceState { Unavailable, Idle, Starting, Listening, Transcribing }

/** What the session allows right now. Defaults describe an idle, ready session. */
data class ChatComposerStatus(
    val connected: Boolean = true,
    /** Ordinary send and stop require an applied session snapshot. */
    val sessionReady: Boolean = true,
    val sendAllowed: Boolean = true,
    /** A turn is generating: an empty composer shows stop. */
    val running: Boolean = false,
    /** Creating or submitting: blocks repeated taps. */
    val busy: Boolean = false,
    val stopping: Boolean = false,
    /** An approval or question is waiting: stop is drawn quietly. */
    val waiting: Boolean = false,
    /** An empty box sends too (the conversation continues). */
    val sendWhenEmpty: Boolean = false,
    /** Physical Enter sends; Shift+Enter and the software keyboard still insert a newline. */
    val hardwareEnterSends: Boolean = false,
)

enum class ComposerKeyMode { Send, StopRun, Mic, StopVoice }

/** A local draft can still be edited offline. Dictation and a pending submission own the field. */
internal fun ChatComposerStatus.canExpandDraft(voice: ComposerVoiceState): Boolean =
    sendAllowed && !busy &&
        (voice == ComposerVoiceState.Idle || voice == ComposerVoiceState.Unavailable)

/** A change of candidate-row height alone must not fold a focused draft. */
internal class ComposerKeyboard {
    private var last = 0
    private var peak = 0
    private var dismissed = false

    fun update(height: Int): Boolean {
        if (height > last) {
            dismissed = false
            peak = maxOf(peak, height)
        } else if (height < peak * 0.5f) {
            dismissed = true
            peak = 0
        }
        last = height
        return dismissed
    }
}

enum class ComposerHint { Listening, Transcribing, Disconnected, Synchronizing, Waiting, Running, Idle }

data class ComposerControls(
    val mode: ComposerKeyMode,
    val enabled: Boolean,
    val busy: Boolean,
    /** Drawn as a secondary key. */
    val quiet: Boolean,
    val readOnly: Boolean,
    val dictating: Boolean,
    /** The primary key sends nothing but still continues the conversation. */
    val emptySend: Boolean,
)

fun composerControls(
    status: ChatComposerStatus,
    draftBlank: Boolean,
    hasAttachments: Boolean,
    voice: ComposerVoiceState,
): ComposerControls = with(status) {
    val dictating = voice == ComposerVoiceState.Listening || voice == ComposerVoiceState.Transcribing
    val empty = draftBlank && !hasAttachments
    val showStop = running && (empty || !sendAllowed) && !dictating
    val micAvailable =
        sendAllowed && !dictating && !showStop && !busy && voice != ComposerVoiceState.Unavailable
    val showMic = micAvailable && empty
    val mode = when {
        dictating -> ComposerKeyMode.StopVoice
        showStop -> ComposerKeyMode.StopRun
        showMic -> ComposerKeyMode.Mic
        else -> ComposerKeyMode.Send
    }
    val keyBusy = busy || (showStop && stopping) ||
        voice == ComposerVoiceState.Transcribing || voice == ComposerVoiceState.Starting
    val ordinary = !busy && connected && sessionReady &&
        (showStop || sendAllowed && (!empty || sendWhenEmpty))
    val enabled = when (mode) {
        ComposerKeyMode.Mic -> true
        ComposerKeyMode.StopVoice -> voice == ComposerVoiceState.Listening
        else -> ordinary
    }
    val emptySend = empty && sendWhenEmpty && !showStop && !showMic && !dictating
    ComposerControls(
        mode = mode,
        enabled = enabled && !keyBusy,
        // Clearing the draft can switch Send to Stop while an upload or model change
        // is pending. Disable the key without announcing an unrequested cancellation.
        busy = keyBusy && (!showStop || stopping),
        quiet = (showStop && waiting && !stopping) || emptySend,
        readOnly = !sendAllowed || dictating || voice == ComposerVoiceState.Starting,
        dictating = dictating,
        emptySend = emptySend,
    )
}

/** [hasWaitHint] means the page supplied its own "waiting for you" text. */
fun composerHint(status: ChatComposerStatus, voice: ComposerVoiceState, hasWaitHint: Boolean): ComposerHint =
    when {
        voice == ComposerVoiceState.Listening -> ComposerHint.Listening
        voice == ComposerVoiceState.Transcribing -> ComposerHint.Transcribing
        !status.connected -> ComposerHint.Disconnected
        !status.sessionReady -> ComposerHint.Synchronizing
        hasWaitHint -> ComposerHint.Waiting
        status.running && !status.waiting -> ComposerHint.Running
        else -> ComposerHint.Idle
    }

enum class ComposerKey { Enter, Escape, Other }

enum class ComposerKeyAction { Pass, Consume, Send, Stop }

/** One key-down from the editor. */
data class ComposerKeyPress(
    val key: ComposerKey,
    val timeMillis: Long,
    val repeat: Boolean = false,
    val composing: Boolean = false,
    val ctrlOrMeta: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
    /** Injected by the software keyboard. */
    val softKeyboard: Boolean = false,
)

/**
 * Ctrl/Meta+Enter sends; optionally plain hardware Enter does too. IME composition never
 * sends. Two Esc presses within 500 ms stop the turn. [reset] on focus or session changes.
 */
class ComposerKeyHandler {
    private var lastEscape: Long? = null

    fun reset() {
        lastEscape = null
    }

    fun handle(
        press: ComposerKeyPress,
        status: ChatComposerStatus,
        draftBlank: Boolean,
        hasAttachments: Boolean,
        voice: ComposerVoiceState,
    ): ComposerKeyAction {
        if (press.composing) {
            reset()
            return ComposerKeyAction.Pass
        }
        if (press.key != ComposerKey.Escape) reset()
        val plainEnterSends =
            status.hardwareEnterSends && !press.shift && !press.alt && !press.softKeyboard
        if (press.key == ComposerKey.Enter && (press.ctrlOrMeta || plainEnterSends)) {
            if (press.repeat) return ComposerKeyAction.Consume
            val draft = !draftBlank || hasAttachments || status.sendWhenEmpty
            val dictating = voice != ComposerVoiceState.Idle && voice != ComposerVoiceState.Unavailable
            val allowed = status.connected && status.sessionReady && status.sendAllowed && !status.busy
            return if (draft && allowed && !dictating) ComposerKeyAction.Send else ComposerKeyAction.Consume
        }
        if (press.repeat) return ComposerKeyAction.Pass
        if (press.key != ComposerKey.Escape || !status.running) {
            reset()
            return ComposerKeyAction.Pass
        }
        if (!status.sessionReady || !status.connected || status.busy || status.stopping) {
            reset()
            return ComposerKeyAction.Consume
        }
        val last = lastEscape
        lastEscape = press.timeMillis
        if (last != null && press.timeMillis - last <= 500) {
            reset()
            return ComposerKeyAction.Stop
        }
        return ComposerKeyAction.Consume
    }
}

/** The text after a leading `/`, or null when the draft is not a slash command. */
fun slashQuery(draft: CharSequence): String? {
    val start = draft.indexOfFirst { !it.isWhitespace() }
    if (start < 0 || draft[start] != '/') return null
    return draft.substring(start + 1)
}

/** A draft after a slash pick, with the caret behind the command and its separator. */
data class SlashCompletion(val text: String, val caret: Int)

/** Replaces the leading `/token` with `/name`, keeping any arguments already typed. */
fun slashCompletion(draft: String, name: String): SlashCompletion {
    val start = draft.indexOfFirst { !it.isWhitespace() }
    val slash = start >= 0 && draft[start] == '/'
    val leading = if (slash) draft.substring(0, start) else ""
    val suffix = if (slash) {
        val space = (start until draft.length).firstOrNull { draft[it].isWhitespace() }
        space?.let { draft.substring(it) }.orEmpty()
    } else {
        ""
    }
    val prefix = "$leading/$name"
    val separator = if (suffix.isEmpty() || !suffix.first().isWhitespace()) " " else ""
    val text = prefix + separator + suffix
    return SlashCompletion(text, (prefix.length + 1).coerceAtMost(text.length))
}

/** Six lines, or as many as fit two fifths of the height above the keyboard, never under two. */
fun composerMaxLines(availableHeight: Float, lineHeight: Float): Int {
    if (lineHeight <= 0f || availableHeight <= 0f) return 2
    return (availableHeight * 0.4f / lineHeight).toInt().coerceIn(2, 6)
}
