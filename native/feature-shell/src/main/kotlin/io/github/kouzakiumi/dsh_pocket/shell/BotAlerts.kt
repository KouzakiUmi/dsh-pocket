package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.alertContent
import io.github.kouzakiumi.dsh_pocket.core.platform.notifications.computeAlertDelivery
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** The opaque category is the only tap input. One active notification per conversation. */
internal class BotTapRegistry {
    private class Tap(val group: String, val open: () -> Unit)
    private val actions = mutableMapOf<String, Tap>()
    fun register(effect: ShellNotificationEffect.PostSystem, open: () -> Unit) {
        clear(effect.group)
        val tag = ShellNotificationPublisherPolicy.tagFor(effect.alert.kind.attention, effect.group, effect.key)
        actions[tag] = Tap(effect.group, open)
    }
    fun clear(group: String? = null) {
        actions.entries.removeAll { group == null || it.value.group == group }
    }
    fun take(tag: String, active: (String) -> Boolean): (() -> Unit)? =
        actions.remove(tag)?.takeIf { active(tag) }?.open
}

internal fun JsonObject.noticeKind(): ShellAlertKind? = when (textValue("kind")) {
    "approval" -> ShellAlertKind.APPROVAL
    "question", "view" -> ShellAlertKind.QUESTION
    "failed", "error" -> ShellAlertKind.FAILED
    "done", "message", "group" -> ShellAlertKind.DONE
    else -> null
}

internal fun JsonObject.noticeId() = (textValue("roomId") ?: textValue("botId"))?.takeIf { it.isNotBlank() }

internal fun botNotification(login: String, id: String, kind: ShellAlertKind, public: String): ShellNotificationEffect.PostSystem {
    val key = UUID.randomUUID().toString()
    val app = ShellNotificationPublisherPolicy.APP_NAME
    val alert = ShellAlert(login, "dsbot:$id", kind, key, app, public, public)
    val plan = computeAlertDelivery(kind.wireKind, kind.attention, true, false, false, null,
        ShellNotificationAdapter.DEFAULT_ACCENT_COLOR)
    val content = alertContent(true, false, false, app, app, public, null, public, "")
    return ShellNotificationEffect.PostSystem(alert.group, notificationIdOf(key), key, alert, plan,
        content, emptyList(), System.currentTimeMillis(), false)
}

internal fun botCursorKey(profile: String): String = "dsbot_cursor_" + buildJsonObject {
    put("kind", profile.substringBefore(':'))
    put("id", profile.substringAfter(':'))
}

internal class BotInbox {
    private val latest = mutableStateMapOf<String, JsonObject>()
    private val counts = mutableStateMapOf<String, Int>()
    private val sequences = linkedSetOf<Int>()
    var boot: String? = null
        private set
    var cursor = 0
        private set
    var syncing = false
        private set
    private var high = 0

    fun start(id: String, seq: Int) {
        if (boot != id) {
            boot = id
            high = seq
            cursor = seq
            latest.clear()
            counts.clear()
            sequences.clear()
        }
        syncing = true
    }
    fun advance(seq: Int) {
        cursor = maxOf(cursor, seq, high)
        sequences.clear()
        syncing = false
    }
    fun accept(notice: JsonObject, viewing: String?): Boolean {
        val seq = notice.intField("seq") ?: return false
        if (boot == null || seq <= cursor || !sequences.add(seq)) return false
        high = maxOf(high, seq)
        if (!syncing) advance(high)
        val id = notice.noticeId() ?: return false
        if (notice.noticeKind() == null) return false
        val newer = seq > (latest[id]?.intField("seq") ?: 0)
        if (newer) latest[id] = notice
        if (id != viewing) counts[id] = unread(id) + 1
        return newer
    }
    fun last(id: String?) = id?.let { latest[it] }
    fun unread(id: String) = counts[id] ?: 0
    val total get() = counts.values.sum()
    fun seen(id: String) { counts.remove(id) }
}

internal class BotDestination(val boot: String, val id: String, val room: Boolean, val part: String?)

/** Only a feed hello starts catch-up. A slow history read must never hold up message deltas or
 * room changes, and an older boot must stop updating this inbox as soon as a new hello arrives. */
internal suspend fun Flow<Pair<String, JsonObject>>.collectBotFeed(
    catchUp: suspend (JsonObject) -> Unit,
    live: suspend (String, JsonObject) -> Unit,
) = coroutineScope {
    var backlog: Job? = null
    try {
        collect { (kind, data) ->
            if (kind == "hello") backlog?.cancel()
            live(kind, data)
            if (kind == "hello") backlog = launch { catchUp(data) }
        }
    } finally {
        backlog?.cancel()
    }
}

/** Owned by the login, not by a detail route. The chat and notifications share one feed. */
internal class BotAlerts(
    private val client: BotClient, private val login: String, private val profile: String?,
    private val store: PrefsStore, private val publisher: ShellNotificationPublisher,
    private val strings: () -> L10n, private val prefs: () -> ShellNotificationPrefs,
) {
    val inbox = BotInbox()
    val sessions = BotSessionIndex()
    val events = MutableSharedFlow<Pair<String, JsonObject>>()
    var connected by mutableStateOf(false)
        private set
    var missingFeed by mutableStateOf(false)
        private set
    var viewing: String? = null
    var destination by mutableStateOf<BotDestination?>(null)
    var pendingOpen by mutableStateOf(false)
    var generation by mutableIntStateOf(0)
        private set
    var foreground by mutableStateOf(true)
        private set
    private val posted = mutableMapOf<String, ShellAlertKind>()
    private var closed = false

    fun visible(value: Boolean) {
        foreground = value
        if (value) viewing?.let(::seen)
    }
    fun retry() { generation++ }
    suspend fun followSessions() = sessions.follow(client) { strings().locale.tag }
    fun seen(id: String) {
        inbox.seen(id)
        clear(id)
    }
    private fun clear(id: String) {
        if (posted.remove(id) != null) publisher.publish(listOf(
            ShellNotificationEffect.CancelGroup(ShellSessionTarget(login, "dsbot:$id").group)))
    }
    fun updatePrefs() {
        for ((id, kind) in posted.toMap()) if (!prefs().allows(kind)) clear(id)
    }
    fun dispose() {
        closed = true
        posted.keys.toList().forEach(::clear)
        destination = null
    }
    private fun notice(item: JsonObject) {
        if (!inbox.accept(item, viewing.takeIf { foreground }) || foreground) return
        val id = item.noticeId() ?: return
        val kind = item.noticeKind() ?: return
        val boot = inbox.boot ?: return
        if (!prefs().allows(kind)) return
        val public = if (kind == ShellAlertKind.FAILED) strings().stateAlertPublicFailed else strings().stateBotNewMessage
        val target = BotDestination(boot, id, item.textValue("roomId") != null, item.textValue("sessionId"))
        posted[id] = kind
        publisher.postBot(botNotification(login, id, kind, public)) {
            if (!closed && client.current() && boot == inbox.boot && prefs().allows(kind)) {
                destination = target
                pendingOpen = true
                seen(id)
            }
        }
    }

    private val cursorWrite = Mutex()
    private suspend fun persist() = cursorWrite.withLock {
        val key = profile?.let(::botCursorKey) ?: return@withLock
        if (closed || !client.current()) return@withLock
        val value = buildJsonObject { put("boot", inbox.boot); put("seq", inbox.cursor) }.toString()
        withContext(Dispatchers.IO) { runCatching { store.putString(key, value) } }
        Unit
    }

    private suspend fun beginSync(data: JsonObject) {
        val boot = data.textValue("boot")?.takeIf { it.isNotBlank() } ?: return
        val seq = data.intField("seq") ?: 0
        if (inbox.boot != boot) {
            posted.keys.toList().forEach(::clear)
            destination = null
            val saved = profile?.let { profile ->
                withContext(Dispatchers.IO) {
                    runCatching { store.string(botCursorKey(profile))?.let { Json.parseToJsonElement(it).jsonObject } }.getOrNull()
                }
            }
            inbox.start(boot, saved?.takeIf { it.textValue("boot") == boot }?.intField("seq") ?: seq)
        } else inbox.start(boot, inbox.cursor)
    }

    private suspend fun sync(data: JsonObject) {
        val boot = data.textValue("boot")?.takeIf { it == inbox.boot } ?: return
        val seq = data.intField("seq") ?: 0
        if (seq > inbox.cursor) {
            val result = try {
                client.call("notices", buildJsonObject { put("boot", boot); put("since", inbox.cursor) }) as JsonObject
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { return } // keep the cursor before the gap until the next hello
            currentCoroutineContext().ensureActive()
            if (closed || !client.current() || inbox.boot != boot || result.textValue("boot") != boot) return
            if (!result.flag("reset")) result.rows("notices").forEach(::notice)
            inbox.advance(result.intField("seq") ?: seq)
        } else inbox.advance(seq)
        persist()
    }

    suspend fun run() {
        missingFeed = false
        var backoff = 1000L
        while (client.current() && !closed) {
            var found = false
            try {
                val hello = client.hello()
                if (hello["api"] != JsonPrimitive(1)) return
                sessions.hello(hello)
                found = true
                client.events().collectBotFeed(::sync) { type, data ->
                    if (!client.current() || closed) throw CancellationException()
                    if (type == "hello") {
                        sessions.hello(data)
                        connected = true
                        backoff = 1000L
                    }
                    events.emit(type to data)
                    when (type) {
                        "hello" -> beginSync(data)
                        "revision" -> sessions.refresh(data)
                        "notice" -> {
                            val before = inbox.cursor
                            notice(data)
                            if (before != inbox.cursor) persist()
                        }
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (error is DshCarrierRefusedException || (error as? DshRemoteException)?.code in
                    listOf("bot/not-found", "bot/read-only", "METHOD_NOT_ALLOWED", "gateway/invocation-unavailable") ||
                    (error as? DshHttpException)?.statusCode in listOf(401, 403, 404)) {
                    missingFeed = found && (error as? DshHttpException)?.statusCode == 404
                    return
                }
            } finally {
                connected = false
                events.emit("lost" to JsonObject(emptyMap()))
            }
            delay(backoff)
            backoff = minOf(backoff * 2, 15000L)
        }
    }
}

@Composable
internal fun rememberBotAlerts(
    carrier: DshCarrier, login: String?, profile: String?, enabled: Boolean, strings: L10n, prefs: ShellNotificationPrefs,
    publisher: ShellNotificationPublisher, activity: Lifecycle, current: () -> Boolean, navigate: () -> Unit,
): BotAlerts? {
    if (!enabled || login == null) return null
    val context = LocalContext.current.applicationContext
    val active by rememberUpdatedState(current)
    val settings by rememberUpdatedState(prefs)
    val labels by rememberUpdatedState(strings)
    val alerts = remember(login, publisher, profile, carrier) {
        BotAlerts(BotClient(carrier) { active() }, login, profile, FlutterSharedPrefsStore(context),
            publisher, { labels }, { settings })
    }
    DisposableEffect(alerts, activity) {
        fun update() = alerts.visible(activity.currentState.isAtLeast(Lifecycle.State.STARTED))
        val observer = LifecycleEventObserver { _, event ->
            update()
            if (event == Lifecycle.Event.ON_RESUME && !alerts.connected && !alerts.missingFeed) alerts.retry()
        }
        activity.addObserver(observer)
        update()
        onDispose { activity.removeObserver(observer) }
    }
    DisposableEffect(alerts) { onDispose { alerts.dispose() } }
    LaunchedEffect(alerts, prefs) { alerts.updatePrefs() }
    LaunchedEffect(alerts) { alerts.followSessions() }
    LaunchedEffect(alerts, alerts.generation) { alerts.run() }
    LaunchedEffect(alerts, alerts.foreground, alerts.pendingOpen) {
        if (alerts.pendingOpen && alerts.foreground && current()) {
            alerts.pendingOpen = false
            if (alerts.destination != null) navigate()
        }
    }
    return alerts
}
