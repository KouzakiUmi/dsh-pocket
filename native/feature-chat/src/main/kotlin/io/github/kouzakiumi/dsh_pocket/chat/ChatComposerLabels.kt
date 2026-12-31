package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.Immutable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAddAttachment
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatComposerHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatConnectToSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatGeneratingSteerHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatListeningEllipsis
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatMoreActions
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatQuoteSemantics
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatRemoveAttachment
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatRemoveQuote
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatStopGenerating
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatStopVoiceInput
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatTranscribingEllipsis
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatVoiceInput
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonCancel
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonDone
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonEdit
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSend
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonStopping
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateChatSynchronizing
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewAppFullscreen

/** Every string the composer shows or announces. */
@Immutable
data class ChatComposerLabels(
    /** Picks the theme pack's localized composer hint. */
    val languageCode: String,
    val hint: String,
    val runningHint: String,
    val connectToSend: String,
    val synchronizing: String,
    val listening: String,
    val transcribing: String,
    val send: String,
    val stop: String,
    val stopping: String,
    val voiceInput: String,
    val stopVoiceInput: String,
    val cancel: String,
    val addAttachment: String,
    val removeQuote: String,
    val removeAttachment: (name: String) -> String,
    val quote: (text: String) -> String,
    val fullscreen: String = L10n.forTag(languageCode).viewAppFullscreen,
    val edit: String = L10n.forTag(languageCode).commonEdit,
    val done: String = L10n.forTag(languageCode).commonDone,
    val sendOptions: String = L10n.forTag(languageCode).chatMoreActions,
) {
    companion object {
        fun from(l10n: L10n) = ChatComposerLabels(
            languageCode = l10n.locale.tag,
            hint = l10n.chatComposerHint,
            runningHint = l10n.chatGeneratingSteerHint,
            connectToSend = l10n.chatConnectToSend,
            synchronizing = l10n.stateChatSynchronizing,
            listening = l10n.chatListeningEllipsis,
            transcribing = l10n.chatTranscribingEllipsis,
            send = l10n.commonSend,
            stop = l10n.chatStopGenerating,
            stopping = l10n.commonStopping,
            voiceInput = l10n.chatVoiceInput,
            stopVoiceInput = l10n.chatStopVoiceInput,
            cancel = l10n.commonCancel,
            addAttachment = l10n.chatAddAttachment,
            removeQuote = l10n.chatRemoveQuote,
            removeAttachment = { l10n.chatRemoveAttachment(it) },
            quote = { l10n.chatQuoteSemantics(it) },
            sendOptions = l10n.chatMoreActions,
        )
    }
}
