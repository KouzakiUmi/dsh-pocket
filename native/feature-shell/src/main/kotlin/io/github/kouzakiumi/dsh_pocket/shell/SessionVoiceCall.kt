package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.settings.VoiceCallDialog
import io.github.kouzakiumi.dsh_pocket.settings.rememberVoiceSession
import kotlinx.coroutines.*

/** The call stays mounted when the first utterance turns a new draft into a real session. */
@Composable
internal fun SessionVoiceCall(
    model: ChatHostModel, strings: L10n, voiceKey: String, images: ChatImageInput,
    reducedMotion: Boolean, close: () -> Unit,
) {
    val host = model.carrier ?: return
    val chat = model.selection
    fun current() = model.owns(host) && (model.selection?.inputKey ?: model.newChat?.key) == voiceKey
    val voice = rememberVoiceSession(
        strings, owner = voiceKey, localCarrier = host.takeIf { model.managedLocal },
        remoteCarrier = host.takeIf { model.relayHost && !model.agentOnly },
        account = remember(host, voiceKey) { model.voiceAccount(host) }, current = ::current,
        onDraft = { text ->
            if (current() && text.isNotBlank()) {
                model.selection?.let {
                    it.draft = listOf(it.draft.trimEnd(), text).filter(String::isNotBlank).joinToString(" ")
                    it.draftVersion++
                }
            }
        },
        onError = { if (current()) model.error = it },
    )
    VoiceCallDialog(strings, voice, chat?.session?.state?.value?.title.orEmpty().ifBlank { strings.commonNewChat },
        session = {
            withContext(Dispatchers.Main.immediate) {
                val selected = model.selection
                when {
                    !current() -> null
                    selected != null -> model.prepareExistingVoice(selected, strings)
                    else -> model.newChat?.let { model.prepareVoice(it, images, strings)?.session }
                }
            }
        }, reducedMotion = reducedMotion, requests = {
            if (chat != null) CallRequests(model, chat, strings)
        }, onDismiss = close)
}

@Composable
private fun CallRequests(model: ChatHostModel, chat: Conversation, strings: L10n) {
    val frame by chat.session.state.collectAsStateWithLifecycle()
    val actions = frame.actions ?: return
    val pending by actions.pending.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (ticket in model.manualRequests(chat, pending)) key(ticket) {
            ChatRequestCard(
                request = ticket, strings = strings,
                enabled = frame.phase == NativeChatFrame.Phase.READY && !chat.busy && chat.owns(actions),
                draftStore = chat.questionDrafts,
                onQuestionEdit = { scope.launch { model.holdQuestion(chat, actions, ticket) } },
                onHold = { model.holdQuestion(chat, actions, ticket) },
                watchTimeout = { model.watchQuestionTimeout(chat, actions, ticket, it) },
                claimWait = { model.claimQuestionWait(chat, actions, ticket, it) },
                onRespond = {
                    model.reply(chat, actions, ticket, it, if (ticket.event is ApprovalRequestedEvent)
                        strings.stateChatApprovalFailed else strings.stateChatAnswerFailed)
                },
            )
        }
    }
}
