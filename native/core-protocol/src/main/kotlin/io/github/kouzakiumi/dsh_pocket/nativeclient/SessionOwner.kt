package io.github.kouzakiumi.dsh_pocket.nativeclient

import io.github.kouzakiumi.dsh_pocket.core.protocol.ForkOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.RetiredSessionOperation
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCommands
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionActions
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionControls
import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Engine-scoped lifecycle for passive read-only sessions.
 * [attach] starts a fresh lifetime and retires every registration, socket and
 * page of the previous one; [detach] closes the current lifetime but leaves
 * the owner ready for the next attach, while [close] is terminal (engine
 * shutdown). Every call names its lifetime and a mismatch throws
 * [StaleLifetimeException] without running; every callback carries the
 * lifetime and is dropped once that lifetime is retired.
 * The monitor protects registrations, not the transcript: only the transport
 * queue reads that, copying the cursor before posting to the UI queue. */
class SessionOwner(
    private val publishExecutor: ((() -> Unit) -> Unit)? = null,
    private val onPublish: (Published) -> Unit = {},
    private val onAuthRequired: (lifetime: Int, generation: Int) -> Unit = { _, _ -> },
    private val onStopped: (Stopped) -> Unit = {},
    private val loopbackOnly: Boolean = true,
) : Closeable {
    data class Attached(val lifetime: Int, val generation: Int)
    data class Opened(val generation: Int, val registration: Int)
    data class Published(
        val lifetime: Int, val generation: Int, val session: String, val cursor: Int, val registration: Int,
    )
    data class Stopped(
        val lifetime: Int, val generation: Int, val session: String, val registration: Int,
        val reason: SessionWatch.Reason,
        val code: String? = null,
    )

    /** The call named a lifetime other than the attached one. Nothing ran. */
    class StaleLifetimeException : IllegalStateException("Stale native session lifetime")

    /** One holder of a session. Reopening keeps the watch but takes a new id,
     * so an older holder's close cannot cancel the newer holder's follow. */
    private class Registration(val watch: SessionWatch, var id: Int, var quiet: Boolean, var attempt: Int?) {
        val turns = NativeTurnTracker()
        var activation: NativeGoalActivation? = null
        var running: Boolean? = null
    }

    private var controls: SessionControls? = null
    internal var onFrame: ((NativeChatFrame) -> Unit)? = null
    internal var onHostWork: ((HostEvent?) -> Unit)? = null
    internal var onInterrupted: (() -> Unit)? = null

    /** Passive plugin owners have no writer. Require a fresh snapshot on every socket. */
    @Synchronized
    internal fun actions(life: Int, session: String, registration: Int): SessionActions? {
        checkLifetime(life)
        val current = sessions[session] ?: return null
        if (current.id != registration || current.watch.terminal || !foreground || paused) return null
        return controls?.actions(session)
    }

    /** Typed scrollback avoids both the channel budget and a second history reader. */
    internal suspend fun prepend(actions: SessionActions, before: Int): Boolean {
        if (before <= 0) return false
        val result = CompletableDeferred<Boolean>()
        synchronized(this) {
            val reader = transport ?: throw RetiredSessionOperation()
            val holder = sessions[actions.sessionId] ?: throw RetiredSessionOperation()
            val watch = holder.watch
            fun current() = synchronized(this) {
                attached && foreground && !paused && controls?.actions(actions.sessionId) === actions
            }
            if (!current()) throw RetiredSessionOperation()
            reader.readRows(watch) { readable ->
                if (readable == null || !current() || readable.awaitingSnapshot ||
                    readable.transcript.oldestSeq != before || !readable.transcript.hasMoreHistory
                ) {
                    result.complete(false)
                    return@readRows
                }
                synchronized(this) {
                    if (!current()) result.cancel(RetiredSessionOperation())
                    else reader.history(watch, before, watch.transcript.cursor, HistoryMode.SCROLLBACK) { page ->
                        if (!current()) {
                            result.cancel(RetiredSessionOperation())
                        } else if (page == null || watch.awaitingSnapshot || watch.transcript.oldestSeq != before) {
                            result.complete(false)
                        } else {
                            watch.transcript.prependHistory(page)
                            synchronized(this) {
                                if (current()) publishFrame(actions.sessionId, watch)
                            }
                            result.complete(true)
                        }
                    }
                }
            }
        }
        return result.await()
    }

    private data class Cut(val seq: Int, val title: String?, val bumpTitle: Boolean)

    /** Resolve the cut on the current reader. A prompt at the loaded boundary needs a
     * lookup-only page, which must never prepend records or move the live cursor. */
    internal suspend fun forkFrom(actions: SessionActions, seq: Int): ForkOutcome? {
        require(seq >= 0)
        val session = actions.sessionId
        val result = CompletableDeferred<Cut?>()
        synchronized(this) {
            val reader = transport ?: throw RetiredSessionOperation()
            val holder = sessions[session] ?: throw RetiredSessionOperation()
            val registration = holder.id
            fun current() = synchronized(this) {
                attached && foreground && !paused && sessions[session]?.id == registration &&
                    controls?.actions(session) === actions
            }
            if (!current()) throw RetiredSessionOperation()
            reader.readRows(holder.watch) { watch ->
                if (watch == null || watch.awaitingSnapshot || !current()) {
                    result.cancel(RetiredSessionOperation())
                    return@readRows
                }
                val log = watch.transcript
                val title = log.title
                when (val item = log.eventAt(seq)) {
                    is AssistantMessageEvent -> {
                        val cut = SessionCommands.forkPointAfterReply(log.eventsFrom(seq), seq)
                        result.complete(cut?.let { Cut(it, title, true) })
                    }
                    is UserMessageEvent -> {
                        if (!item.isHumanPrompt || seq == 0) {
                            result.complete(null)
                            return@readRows
                        }
                        val cut = SessionCommands.previousCut(seq, log::eventAt)
                        if (cut != null) {
                            result.complete(Cut(cut, title, false))
                        } else synchronized(this) {
                            if (!current()) result.cancel(RetiredSessionOperation())
                            else reader.history(watch, seq, seq, HistoryMode.FORK) { page ->
                                val earlier = page?.let { SessionCommands.forkPointBeforePrompt(it.events, seq) }
                                if (!current()) result.cancel(RetiredSessionOperation())
                                else result.complete(earlier?.let { Cut(it, title, false) })
                            }
                        }
                    }
                    else -> result.complete(null)
                }
            }
        }
        val cut = result.await() ?: return null
        // SessionControls checks this exact holder again at each HTTP enqueue.
        return actions.commands.forkAt(cut.seq, cut.title, cut.bumpTitle)
    }

    private val sessions = mutableMapOf<String, Registration>()
    private var host: HttpUrl? = null
    private var carrier: DshCarrier? = null
    private var binding: Int? = null
    private var hostHeader: String? = null
    private var transport: SessionTransport? = null
    private var lifetime = 0
    private var attached = false
    private var closed = false
    private var generation = 0
    private var registrations = 0
    private var foreground = true
    private var paused = false
    private var cordisRevision = 0L
    private var directoryRevision = 0L
    private var scheduleRevision = 0L
    private var refreshOnReconnect = false
    private var epoch = 0L
    private var connectionEpoch = -1L
    private var connections = 0
    private var pages = 0
    private var pagesCanceled = 0
    private var publishes = 0
    private var staleDrops = 0
    private var authPauses = 0

    /** Retires the current lifetime (if any) and starts the next one, as a
     * freshly constructed owner: generation 0, foreground, counters cleared.
     * Throws [IllegalStateException] once the owner is [close]d. */
    @Synchronized
    fun attach(): Attached {
        check(!closed) { "SessionOwner is closed" }
        retire()
        lifetime++
        attached = true
        generation = 0
        registrations = 0
        foreground = true
        paused = false
        connectionEpoch = -1L
        connections = 0
        pages = 0
        pagesCanceled = 0
        publishes = 0
        staleDrops = 0
        authPauses = 0
        return Attached(lifetime, generation)
    }

    /** Closes the current lifetime. A retired caller cannot close its successor. */
    @Synchronized
    fun detach(life: Int) {
        checkLifetime(life)
        retire()
    }

    /** [binding] and [hostHeader] are host identity: a change switches hosts
     * even for the same URL. A new cookie under the same binding is ignored
     * (use [resume]). [quiet] disables assistant streaming for a newly opened
     * follow. */
    @Synchronized
    fun open(
        life: Int,
        binding: Int,
        host: String,
        hostHeader: String?,
        cookie: String?,
        session: String,
        quiet: Boolean = false,
        attempt: Int? = null,
    ): Opened {
        val url = host.toHttpUrl()
        val loopback = url.host in LOOPBACK
        if (loopbackOnly) require(loopback)
        require(url.isHttps || loopback)
        require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
        require(session.isNotBlank())
        require(attempt == null || attempt > 0)
        require(cookie == null || (cookie.isNotBlank() && cookie.all { it in ' '..'~' }))
        return register(life, binding, url, hostHeader, cookie, null, session, quiet, attempt)
    }

    /** Authenticated tunnel identities can only enter through an interactive native owner. */
    @Synchronized
    internal fun openCarrier(life: Int, binding: Int, carrier: DshCarrier, session: String): Opened {
        require(!loopbackOnly && controls != null && binding > 0 && session.isNotBlank())
        require(carrier.allowsEndpoint("\$events") && carrier.allowsEndpoint("session/follow"))
        return register(life, binding, null, null, null, carrier, session, false, null)
    }

    private fun register(
        life: Int, binding: Int, url: HttpUrl?, hostHeader: String?, cookie: String?,
        carrier: DshCarrier?, session: String, quiet: Boolean, attempt: Int?,
    ): Opened {
        checkLifetime(life)
        if (carrier !== this.carrier || url != this.host || binding != this.binding || hostHeader != this.hostHeader) {
            // SessionTransport validates the forwarded authority against the socket URL.
            // Build first: a rejected candidate must not retire the live one.
            val candidate = createTransport(url, hostHeader, cookie, carrier, life, generation + 1)
            // Never move a watch between transport queues, even for identical IDs.
            controls?.disconnect()
            transport?.close()
            sessions.clear()
            paused = false
            this.host = url
            this.carrier = carrier
            this.binding = binding
            this.hostHeader = hostHeader
            generation++
            transport = candidate
        }
        val id = ++registrations
        val current = sessions[session]
        if (current != null && !current.watch.terminal) {
            controls?.retire(session, keepSnapshot = true)
            current.id = id
            current.quiet = quiet
            current.watch.quiet = quiet
            current.attempt = attempt
        } else {
            controls?.retire(session)
            val watch = SessionWatch(session, quiet = quiet)
            sessions[session] = Registration(watch, id, quiet, attempt)
            if (foreground) transport!!.subscribe(watch)
        }
        return Opened(generation, id)
    }

    /** Returns false, without cancelling, unless [registration] is the session's current holder. */
    @Synchronized
    fun close(life: Int, session: String, registration: Int): Boolean {
        require(session.isNotBlank())
        checkLifetime(life)
        val current = sessions[session]
        if (current == null || current.id != registration) return false
        sessions.remove(session)
        controls?.forget(session)
        transport!!.cancel(current.watch)
        return true
    }

    /** Closes the session only if its current holder belongs to [attempt]. */
    @Synchronized
    fun abandon(life: Int, session: String, attempt: Int): Boolean {
        require(session.isNotBlank())
        require(attempt > 0)
        checkLifetime(life)
        val current = sessions[session] ?: return false
        if (current.attempt != attempt) return false
        return close(life, session, current.id)
    }

    @Synchronized
    fun background(life: Int) {
        checkLifetime(life)
        if (!foreground) return
        foreground = false
        epoch++
        controls?.disconnect()
        // cancel and subsequent subscribe run FIFO on the same transport.
        sessions.values.forEach { transport!!.cancel(it.watch) }
    }

    @Synchronized
    fun foreground(life: Int) {
        checkLifetime(life)
        if (foreground) return
        foreground = true
        sessions.values.forEach { transport!!.subscribe(it.watch) }
    }

    @Synchronized
    fun resume(life: Int, cookie: String) {
        require(cookie.isNotBlank() && cookie.all { it in ' '..'~' })
        checkLifetime(life)
        if (!paused) return
        transport!!.resume(cookie)
        paused = false
    }

    /** Only the current holder can attribute an unreadable sync to this transport's
     * auth pause. A late callback for a replaced watch is still just stale. */
    @Synchronized
    fun pausedGeneration(life: Int, session: String, registration: Int): Int? =
        if (attached && lifetime == life && paused && sessions[session]?.id == registration) generation else null

    /** Engine shutdown: closes whichever lifetime is attached and refuses any
     * later attach, so every call afterwards is stale. Idempotent. */
    @Synchronized
    override fun close() {
        closed = true
        retire()
    }

    @Synchronized
    fun stats(life: Int): Map<String, Any> {
        checkLifetime(life)
        return stats()
    }

    /** Diagnostic counters of the current or last lifetime, without the lifetime gate. */
    @Synchronized
    fun stats(): Map<String, Any> = mapOf(
        "generation" to generation, "foreground" to foreground, "sessions" to sessions.keys.toList(),
        "subscriptions" to if (foreground && !paused) sessions.size else 0,
        "connections" to connections, "pages" to pages, "pagesCanceled" to pagesCanceled,
        "publishes" to publishes, "staleDrops" to staleDrops, "authPauses" to authPauses,
    )

    /** The quiet flag applied by the session's latest open, or null when not
     * registered. */
    @Synchronized
    fun quiet(session: String): Boolean? = sessions[session]?.quiet

    /** Copies rows on the transport queue, then applies the same lifetime,
     * generation and subscription fence as published events before delivering
     * to the caller. A stale lifetime throws instead of calling back. */
    fun rows(life: Int, session: String, onRows: (Map<String, Any>?) -> Unit) {
        var rejected = false
        // Enqueue while holding the monitor so readRows and close stay ordered.
        synchronized(this) {
            checkLifetime(life)
            val watch = sessions[session]?.watch
            val source = generation
            val subscription = connectionEpoch
            if (watch == null || !foreground || paused || transport == null) {
                rejected = true
            } else {
                transport!!.readRows(watch) { readable ->
                    val snapshot = readable?.let {
                        SessionRows.snapshot(source, session, it.transcript, it.revision, it.ready)
                    }
                    deliver {
                        val allowed = synchronized(this) {
                            live(life, source) && foreground && !paused &&
                                subscription == epoch && sessions[session]?.watch === watch
                        }
                        // Callback encoding can be large; never run it under the owner monitor.
                        onRows(if (allowed) snapshot else null)
                    }
                }
            }
        }
        if (rejected) deliver { onRows(null) }
    }

    /** Load a user-requested prefix without advancing the live cursor. A
     * retained Dart transcript can already have older rows than a new watch.
     * Only extend the native log when the returned page is contiguous to it. */
    fun history(
        life: Int, session: String, registration: Int, before: Int, through: Int,
        mode: HistoryMode = HistoryMode.SCROLLBACK,
        transfer: String? = null, offset: Int = 0,
        onHistory: (Map<String, Any?>?) -> Unit,
    ) {
        require(session.isNotBlank() && registration > 0)
        require(if (transfer == null) offset == 0 else transfer.isNotBlank() && offset > 0)
        when (mode) {
            HistoryMode.SCROLLBACK -> require(before >= 0 && through >= before)
            HistoryMode.FORK -> require(before > 0 && before == through)
            HistoryMode.RECEIPTS -> require(before > 0 && through >= before - 1)
        }
        synchronized(this) {
            checkLifetime(life)
            val holder = sessions[session]
            val reader = transport
            if (holder != null && holder.id == registration && foreground && !paused && reader != null) {
                val source = generation
                val subscription = connectionEpoch
                val watch = holder.watch
                fun current() = synchronized(this) {
                    live(life, source) && foreground && !paused && subscription == epoch &&
                        sessions[session] === holder && holder.id == registration
                }
                fun project(received: HistoryPage?) {
                    if (!current() || watch.awaitingSnapshot || (received == null && transfer == null)) {
                        deliver { onHistory(null) }
                        return
                    }
                    if (transfer == null) watch.sync.clearHistory(mode)
                    val window = received?.let { SessionSync.historyWindow(it, mode, session) }
                    val response = if (window != null) SessionSync.history(window) to window
                    else watch.sync.historyPart(received, mode, registration, before, through, transfer, offset)
                    val result = response?.first?.let {
                        linkedMapOf<String, Any?>(
                            "generation" to source, "session" to session, "registration" to registration,
                            "beforeSeq" to before,
                        ).apply { putAll(it) }
                    }
                    // Commit once, after the last part, only on the transport queue.
                    val page = response?.second
                    if (page != null && mode == HistoryMode.SCROLLBACK && current() && watch.transcript.oldestSeq == before) {
                        watch.transcript.prependHistory(page)
                    }
                    deliver { onHistory(if (current()) result else null) }
                }
                if (transfer == null) {
                    reader.history(watch, before, through, mode, ::project)
                } else {
                    reader.readRows(watch) { readable ->
                        if (readable === watch) project(null) else deliver { onHistory(null) }
                    }
                }
                return
            }
        }
        deliver { onHistory(null) }
    }

    /** Atomically drains durable events after [sinceSeq] and copies the live
     * draft tail on the transport queue. Both entry and delivery are fenced by
     * the lifetime, generation, subscription epoch, watch and registration. */
    fun sync(
        life: Int,
        session: String,
        registration: Int,
        sinceSeq: Int,
        baseline: Boolean = false,
        onAwaitingSnapshot: (() -> Unit)? = null,
        onSync: (Map<String, Any?>?) -> Unit,
    ) {
        require(session.isNotBlank())
        require(sinceSeq >= -1)
        var rejected = false
        synchronized(this) {
            checkLifetime(life)
            val holder = sessions[session]
            val watch = holder?.watch
            val source = generation
            val subscription = connectionEpoch
            if (watch == null || holder.id != registration || !foreground || paused || transport == null) {
                rejected = true
            } else {
                transport!!.readRows(watch) { readable ->
                    // The Dart mux can recover before this socket. Distinguish
                    // a valid holder waiting for its snapshot from stale reads
                    // and unrepresentable drafts on an established snapshot.
                    val awaiting = readable?.awaitingSnapshot == true
                    val synced = readable?.readSync(sinceSeq, baseline)
                    val snapshot = synced?.let {
                        mapOf("generation" to source, "registration" to registration) + it
                    }
                    deliver {
                        val allowed = synchronized(this) {
                            live(life, source) && foreground && !paused &&
                                subscription == epoch && sessions[session]?.watch === watch &&
                                sessions[session]?.id == registration
                        }
                        // As with rows, codec encoding stays outside the monitor.
                        if (allowed && awaiting && onAwaitingSnapshot != null) onAwaitingSnapshot()
                        else onSync(if (allowed) snapshot else null)
                    }
                }
            }
        }
        if (rejected) deliver { onSync(null) }
    }

    private fun retire() {
        attached = false
        controls?.disconnect()
        foreground = false
        sessions.clear()
        transport?.close()
        transport = null
        host = null
        carrier = null
        binding = null
        hostHeader = null
    }

    private fun checkLifetime(life: Int) {
        if (!attached || life != lifetime) throw StaleLifetimeException()
    }

    private fun live(life: Int, source: Int) = attached && life == lifetime && source == generation

    private fun createTransport(
        url: HttpUrl?, authority: String?, cookie: String?, carrier: DshCarrier?, life: Int, source: Int,
    ) = SessionTransport(
        url?.toString(), cookie, hostHeader = authority, carrier = carrier,
        onConnectionStarted = {
            synchronized(this) {
                if (live(life, source)) {
                    connections++
                    connectionEpoch = epoch
                }
            }
        },
        // Counters describe the current lifetime only.
        onPageStarted = { synchronized(this) { if (life == lifetime) pages++ } },
        onPageCanceled = { synchronized(this) { if (life == lifetime) pagesCanceled++ } },
        onPublish = { watch -> publish(life, source, watch, watch.transcript.cursor) },
        onAuthRequired = { authRequired(life, source) },
        onStopped = { watch, reason, code -> stopped(life, source, watch, reason, code) },
    ).also { reader ->
        val control = controls ?: return@also
        reader.onHostEvent = { event, unary, opener ->
            synchronized(this) {
                if (live(life, source) && foreground && !paused && connectionEpoch == epoch) {
                    onHostWork?.invoke(event)
                    control.host(event, unary, opener) { it in sessions }
                    if (event == null) onInterrupted?.invoke()
                    if (event is HostReadyEvent) sessions.values.forEach { it.activation = null }
                    val name = (event as? UnknownHostEvent)?.event
                    // Login and explicit foreground resume already own a list request.
                    // A new mux ready only needs another list after a transport outage.
                    val directoryChange = (event is HostReadyEvent && refreshOnReconnect) ||
                        event is SessionStatusEvent || name == "api-session/added" || name == "api-session/removed"
                    if (event == null) refreshOnReconnect = true
                    if (event is HostReadyEvent) refreshOnReconnect = false
                    val cordisChange = event is HostReadyEvent || when (name) {
                        "cordis/dynamic-package", "cordis/dynamic-retract", "cordis/request-run",
                        "cordis/request-run-resolved" -> true
                        else -> false
                    }
                    val scheduleChange = event is HostReadyEvent || name == "schedule/changed"
                    if (onFrame != null && (directoryChange || cordisChange || scheduleChange)) {
                        if (scheduleChange) scheduleRevision++
                        if (directoryChange) directoryRevision++
                        if (cordisChange) cordisRevision++
                        sessions.forEach { (id, holder) ->
                            if ((event !is SessionStatusEvent || id != event.sessionId) &&
                                !holder.watch.awaitingSnapshot && !holder.watch.terminal) publishFrame(id, holder.watch)
                        }
                    }
                    if (event is UnknownHostEvent && onFrame != null) {
                        NativeGoalActivation.parse(event)?.let { edge ->
                            val holder = sessions[edge.sessionId]
                            if (holder != null && !holder.watch.awaitingSnapshot && !holder.watch.terminal) {
                                holder.activation = edge
                                publishFrame(edge.sessionId, holder.watch)
                            }
                        }
                    }
                    if (event is SessionStatusEvent && onFrame != null) {
                        val watch = sessions[event.sessionId]?.watch
                        if (watch != null && !watch.awaitingSnapshot && !watch.terminal) {
                            watch.transcript.apply(event)
                            publishFrame(event.sessionId, watch)
                        }
                    }
                }
            }
        }
        reader.onFollowLost = { watch ->
            synchronized(this) {
                if (live(life, source) && connectionEpoch == epoch) {
                    sessions.entries.firstOrNull { it.value.watch === watch }?.let {
                        control.retire(it.key)
                        onInterrupted?.invoke()
                    }
                }
            }
        }
    }

    private fun deliver(action: () -> Unit) {
        val task = { action() }
        if (publishExecutor == null) task() else publishExecutor.invoke(task)
    }

    private fun publishFrame(session: String, watch: SessionWatch) {
        val emit = onFrame ?: return
        val holder = sessions[session]?.takeIf { it.watch === watch } ?: return
        val log = watch.transcript
        val actions = controls?.actions(session)
        val phase = when {
            log.header?.origin == "subagent" -> NativeChatFrame.Phase.CHILD
            actions == null -> NativeChatFrame.Phase.REFUSED
            else -> NativeChatFrame.Phase.READY
        }
        val turns = holder.turns.takeIf { phase == NativeChatFrame.Phase.READY }
        // A turn transition can arm/disarm an active goal even on hosts without an edge.
        if (holder.running != log.running || turns == null) holder.activation = null
        holder.running = log.running
        val turnEnd = turns?.advance(log)
        val pending = if (phase == NativeChatFrame.Phase.READY) log.inbox.filter {
            it.id.isNotBlank() && it.message.role == MessageRole.USER
        } else emptyList()
        val inbox = pending.filter { it.message.source.isHuman }
        val tasks = pending.mapNotNull { row ->
            val source = row.message.source
            if (source.kind != "tool-jobs") null
            else NativeBackgroundTask(row.id, row.requestId, jStr(source.raw, "form"), row.text)
        }
        emit(NativeChatFrame(session, log.title, log.items, log.running, log.oldestSeq,
            log.hasMoreHistory, actions, phase, turnEnd, turns?.transportRetry, inbox,
            cwd = log.header?.cwd, presentedFiles = log.presentedFiles,
            backgroundTasks = tasks,
            artifactLog = if (phase == NativeChatFrame.Phase.READY) log.artifactLog else null,
            commands = if (phase == NativeChatFrame.Phase.READY) log.commands else emptyList(),
            progress = if (turns != null) log.progress else NativeChatProgress(),
            goalActivation = holder.activation, cordisRevision = cordisRevision, directoryRevision = directoryRevision,
            scheduleRevision = scheduleRevision))
    }

    @Synchronized
    private fun publish(life: Int, source: Int, watch: SessionWatch, cursor: Int) {
        val session = sessions.entries.firstOrNull { it.value.watch === watch }?.key
        // A quick background/foreground pair can complete before the old
        // transport queue has reached cancel. Only a fresh socket may publish.
        val subscription = connectionEpoch
        if (!live(life, source) || session == null || !foreground || subscription != epoch) {
            staleDrops++
            return
        }
        if (controls != null && !watch.awaitingSnapshot && !watch.terminal) {
            controls?.snapshot(session, watch.transcript.header)
            controls?.projections(session, watch.transcript.projections)
            publishFrame(session, watch)
        }
        deliver {
            val registration = synchronized(this) {
                val holder = sessions[session]?.takeIf { it.watch === watch }
                if (holder == null || !live(life, source) || subscription != epoch) {
                    // Retired lifetimes are counted too: they are drops seen by this owner.
                    staleDrops++
                    null
                } else {
                    publishes++
                    // A reopen keeps the watch, so report its current holder.
                    holder.id
                }
            }
            if (registration != null) {
                onPublish(Published(life, source, session, cursor, registration))
            }
        }
    }

    @Synchronized
    private fun authRequired(life: Int, source: Int) {
        if (!live(life, source)) return
        paused = true
        controls?.disconnect()
        val pause = ++authPauses
        deliver {
            val allowed = synchronized(this) {
                live(life, source) && paused && pause == authPauses
            }
            if (allowed) onAuthRequired(life, source)
        }
    }

    @Synchronized
    private fun stopped(
        life: Int,
        source: Int,
        watch: SessionWatch,
        reason: SessionWatch.Reason,
        code: String?,
    ) {
        if (!live(life, source)) return
        val entry = sessions.entries.firstOrNull { it.value.watch === watch } ?: return
        if (!foreground || connectionEpoch != epoch) {
            // Only the old foreground interval stopped. The still-registered
            // watch may reattach on the same queue after this callback exits.
            watch.terminal = false
            return
        }
        val session = entry.key
        val registration = entry.value.id
        sessions.remove(session)
        controls?.forget(session)
        deliver {
            val allowed = synchronized(this) {
                live(life, source) && session !in sessions
            }
            if (allowed) onStopped(Stopped(life, source, session, registration, reason, code))
        }
    }

    companion object {
        /** For a native-only owner. The Flutter bridge always uses the passive constructor.
         * [eligible] checks current host selection and routing, including known subagents.
         * It must be a non-blocking lookup, also safe on the transport queue. */
        internal fun interactive(
            eligible: (String) -> Boolean,
            onPublish: (Published) -> Unit,
            onAuthRequired: (Int, Int) -> Unit = { _, _ -> },
            onStopped: (Stopped) -> Unit = {},
            loopbackOnly: Boolean = true,
            controlRetryBaseMs: Long = SessionControls.DEFAULT_CONTROL_RETRY_BASE_MS,
        ): SessionOwner = SessionOwner(
            onPublish = onPublish, onAuthRequired = onAuthRequired,
            onStopped = onStopped, loopbackOnly = loopbackOnly,
        ).also { it.controls = SessionControls(it, eligible, controlRetryBaseMs) }

        private val LOOPBACK = setOf("127.0.0.1", "::1", "localhost")
    }
}
