package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.chat.QueuedChatAttachments
import io.github.kouzakiumi.dsh_pocket.chat.ChatDraftSubmission
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentDelivery
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Stored only for this authenticated login. A saved entry never schedules work. */
internal class AgentInput(
    val text: String, val quote: String? = null, val media: QueuedChatAttachments? = null,
) {
    // The editor can distinguish the direct receipt from another send with identical contents.
    private val submission = ChatDraftSubmission(text, quote, media?.attachments.orEmpty())
    fun snapshot() = submission
    val preview get() = (media?.attachments.orEmpty().map { it.name } + text).joinToString(" ").trim().ifBlank { quote.orEmpty() }
}

internal enum class DeliveryPhase { Sending, Unknown, Queued, Saved, Withdrawn, Refused, Confirmed }

/** A retry is a second attempt of exactly the same prompt, on exactly the
 * same turn. Keep only small identity fields, never a second copy of the input. */
internal class AgentRejection(
    chat: AgentChat,
    val notice: AgentNotice.Failed,
    val selectedTurn: AgentWorkId?,
    val steer: Boolean,
) {
    private val attachment = chat.activity.attachment
    private val turn = chat.activity.inputTurn
    private val running = chat.timeline.running
    private val model = chat.capabilities.model
    private val effort = chat.capabilities.effort
    private val mode = chat.currentMode
    private val account = chat.timeline.usage.accountRevision
    private val revision = chat.timeline.usage.revision
    private val scope = chat.quotaScope

    fun owns(chat: AgentChat): Boolean =
        chat.connection == AgentConnection.Connected && chat.activity.attachment === attachment &&
            chat.activity.inputTurn === turn && chat.timeline.running == running &&
            chat.capabilities.model == model && chat.capabilities.effort == effort && chat.currentMode == mode &&
            chat.timeline.usage.accountRevision == account && chat.timeline.usage.revision == revision &&
            chat.quotaScope == scope && chat.takesInputNow && !chat.stopping && !chat.configuring &&
            chat.timeline.questions.isEmpty() && chat.timeline.permissions.isEmpty()
}

internal class DeliveryRow(
    var storage: String, val input: AgentInput,
    val id: String? = null, var instance: String? = null, val visit: String? = null,
    val message: String = input.text,
) {
    var phase by mutableStateOf(if (id == null) DeliveryPhase.Saved else DeliveryPhase.Sending)
    var checking by mutableStateOf(false)
    var retired by mutableStateOf(false)
        private set
    var proof: AgentDelivery? = null
    var queued = false
    // Codex and Claude acknowledge insertion into their private queues before
    // announcing an item. Their initial accepted receipt cannot prove a claim.
    var nativeQueue = false
    var claimed = false
    // Only this editor is still allowed to consume a late acknowledgement.
    var linked by mutableStateOf(true)
    var rejection by mutableStateOf<AgentRejection?>(null)

    fun ownsRetry(chat: AgentChat): Boolean =
        id != null && id == chat.lastSubmissionId && visit == chat.draftKey && matches(chat) &&
            phase == DeliveryPhase.Refused && !checking && !claimed && linked &&
            (proof == null || proof == AgentDelivery.Refused) && rejection?.owns(chat) == true

    fun matches(chat: AgentChat) = !retired && storage == chat.storageKey && instance == chat.instanceId

    fun canWithdraw(chat: AgentChat) = phase == DeliveryPhase.Queued && matches(chat) &&
        instance != null && chat.capabilities.withdrawQueued

    // A dead queue proves neither delivery nor withdrawal. Keep the original
    // local input, and never let another process answer for this receipt.
    fun retire() {
        if (phase !in listOf(DeliveryPhase.Queued, DeliveryPhase.Unknown, DeliveryPhase.Sending)) return
        retired = true
        checking = false
        proof = AgentDelivery.Unknown
        phase = DeliveryPhase.Unknown
    }
}

/** Keep the original text, quote and local bytes together. Never store uploaded paths as drafts. */
internal class AgentOutbox {
    private val rows = mutableStateListOf<DeliveryRow>()
    private val localQueue = linkedSetOf<Triple<String, String?, String>>()
    fun tracked(chat: AgentChat, id: String) = Triple(chat.storageKey, chat.instanceId, id) in localQueue
    fun rememberQueued(row: DeliveryRow) {
        val id = row.id ?: return
        localQueue += Triple(row.storage, row.instance, id)
        while (localQueue.size > 256) localQueue.remove(localQueue.first())
    }
    // UI capture precedes uploads. Never consume a newer editor or snapshot for another visit.
    var capture: Pair<String, AgentInput>? = null
    private var closed = false
    fun shown(chat: AgentChat) = rows.filter { it.storage == chat.storageKey &&
        (it.phase != DeliveryPhase.Sending || it.visit != chat.draftKey) }
    fun pending(chat: AgentChat) = rows.filter { it.storage == chat.storageKey &&
        (it.phase == DeliveryPhase.Unknown || it.phase == DeliveryPhase.Sending) }
    fun duplicate(chat: AgentChat, message: String, input: AgentInput?) = rows.firstOrNull {
        it.storage == chat.storageKey && it.message == message &&
            it.input.media?.attachments?.map { part -> part.id } == input?.media?.attachments?.map { part -> part.id } &&
            (it.phase == DeliveryPhase.Unknown || it.phase == DeliveryPhase.Sending ||
                it.linked && (it.phase == DeliveryPhase.Confirmed || it.phase == DeliveryPhase.Queued))
    }
    fun linked(chat: AgentChat) = rows.lastOrNull { it.storage == chat.storageKey && it.id != null && it.linked }
    fun unlinkPrevious(chat: AgentChat, next: DeliveryRow) {
        rows.filter { it !== next && it.storage == chat.storageKey }.forEach { it.linked = false }
    }
    fun reattached(chat: AgentChat) {
        for (row in shown(chat)) {
            if (row.phase == DeliveryPhase.Queued && !row.matches(chat)) row.retire()
        }
    }
    fun retire(chat: AgentChat) {
        for (row in rows) if (row.matches(chat)) row.retire()
    }
    fun has(row: DeliveryRow) = row in rows
    fun forget(row: DeliveryRow) { rows.remove(row) }
    fun clear() { rows.clear(); localQueue.clear(); capture = null; closed = true }

    // Reuse this slot only once the replacement is ready to go on the wire. A
    // failed upload or cancellation leaves the original receipt and local bytes intact.
    fun replace(row: DeliveryRow, next: DeliveryRow): Boolean {
        val index = rows.indexOf(row)
        if (closed || index < 0 || row.input !== next.input) return false
        rows[index] = next
        return true
    }

    /** Moving an existing draft transfers ownership, without accepting another
     * upload or copying its bytes. It still counts against normal hold/send limits. */
    fun recover(storage: String, input: AgentInput) {
        if (!closed) rows.add(DeliveryRow(storage, input))
    }

    fun add(row: DeliveryRow): Boolean {
        if (closed || rows.size >= 30 ||
            rows.sumOf { it.input.media?.byteCount?.toLong() ?: 0L } + (row.input.media?.byteCount ?: 0) > 32L * 1024 * 1024
        ) return false
        rows.add(row)
        return true
    }

    fun observe(chat: AgentChat, events: List<JsonObject>) {
        val tracked = rows.filter { it.id != null && it.matches(chat) && it.phase in
            setOf(DeliveryPhase.Unknown, DeliveryPhase.Sending, DeliveryPhase.Queued, DeliveryPhase.Refused) }
        if (tracked.isEmpty()) return
        for (event in events) {
            if (event.text("parentCallId") != null) continue
            when (event.text("type")) {
                "input.delivery" -> tracked.firstOrNull { it.id == event.text("clientMessageId") }?.let { row ->
                    val read = AgentDelivery.read(event, row.id!!) ?: return@let
                    val delivery = if (read == AgentDelivery.Accepted && row.nativeQueue && !row.claimed)
                        AgentDelivery.Queued else read
                    // Old Hosts also append the original queued receipt after replaying the
                    // terminal pending.changed. Never resurrect a rejected or claimed item.
                    if (row.claimed && delivery != AgentDelivery.Accepted) return@let
                    if (delivery == AgentDelivery.Queued &&
                        (row.claimed || row.proof != null && row.proof != AgentDelivery.Queued)) return@let
                    if (delivery == AgentDelivery.Unknown && row.proof in
                        listOf(AgentDelivery.Refused, AgentDelivery.Withdrawn)) return@let
                    row.proof = delivery
                    row.queued = delivery == AgentDelivery.Queued
                    if (row.queued) rememberQueued(row)
                    if (delivery == AgentDelivery.Accepted && tracked(chat, row.id) && !row.nativeQueue) row.claimed = true
                }
                "user.message" -> tracked.firstOrNull { it.id == event.text("id") }?.let {
                    it.claimed = true
                    it.proof = AgentDelivery.Accepted
                }
                "pending.changed" -> {
                    for (item in event["items"] as? JsonArray ?: JsonArray(emptyList())) {
                        val id = (item as? JsonObject)?.text("id") ?: continue
                        tracked.firstOrNull { it.id == id }?.let {
                            if (!it.claimed) {
                                it.queued = true
                                it.proof = AgentDelivery.Queued
                                rememberQueued(it)
                            }
                        }
                    }
                    for (row in tracked) {
                        fun removed(key: String) = (event[key] as? JsonArray)?.contains(JsonPrimitive(row.id)) == true
                        when {
                            removed("claimed") -> {
                                row.claimed = true
                                row.proof = AgentDelivery.Accepted
                            }
                            removed("dropped") && !row.claimed -> {
                                rememberQueued(row)
                                row.proof = AgentDelivery.Refused
                            }
                            removed("discarded") && !row.claimed && row.proof !in
                                listOf(AgentDelivery.Withdrawn, AgentDelivery.Refused) -> {
                                row.queued = false
                                row.proof = AgentDelivery.Unknown
                            }
                        }
                    }
                }
            }
        }
    }

    fun moved(from: String, to: String) {
        for (i in rows.indices) {
            val row = rows[i]
            if (row.storage == from && row.id == null) rows[i] = DeliveryRow(to, row.input)
        }
    }
}
