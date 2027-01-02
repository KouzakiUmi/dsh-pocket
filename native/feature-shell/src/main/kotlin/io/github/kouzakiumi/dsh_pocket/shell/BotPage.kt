package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.*
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.settings.PluginWebHost
import io.github.kouzakiumi.dsh_pocket.settings.SessionWeb
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*

internal class BotDraft {
    val field = TextFieldState()
    private var revision = 0L
    private var selectedQuote by mutableStateOf<String?>(null)
    var quote: String?
        get() = selectedQuote
        set(value) { revision++; selectedQuote = value }

    data class Snapshot(val text: String, val quote: String?, val revision: Long)
    fun snapshot() = Snapshot(field.text.toString(), quote, revision)

    /** Take the rendered quote once, after the last address check and before the write yields. */
    suspend fun send(sent: Snapshot, room: Boolean, current: () -> Boolean, dispatch: suspend (String) -> Unit) {
        check(current() && sent.text.isNotBlank() && snapshot() == sent)
        val body = botMessage(sent.quote, sent.text, room)
        quote = null
        val ticket = revision
        field.setTextAndPlaceCursorAtEnd("")
        try {
            dispatch(body)
        } catch (error: Exception) {
            if (error !is CancellationException && current() && ticket == revision && field.text.isEmpty()) {
                quote = sent.quote
                field.setTextAndPlaceCursorAtEnd(sent.text.trim())
            }
            throw error
        }
    }
}

private enum class BotSheet { Bot, Room }
private enum class BotScreen { Chat, Details, Record }

internal fun botSessionWritable(
    hasData: Boolean, hasInfo: Boolean, readOnly: String?, busy: Boolean, fatalProblem: String?, handshake: Boolean,
): Boolean = hasData && hasInfo && readOnly == null && !busy && fatalProblem == null && handshake

// A missing dsBot route leads to installation guidance. A registered bot must answer chat reads.
internal suspend fun BotClient.startupHello(current: () -> Boolean): JsonObject =
    readWhenReady({ this.current() && current() }, optionalRoute = true) { hello() }

internal fun botThreadCanWrite(loaded: Boolean, writable: Boolean): Boolean = loaded && writable

private class BotLogin(val carrier: DshCarrier) {
    override fun equals(other: Any?) = other is BotLogin && other.carrier === carrier
    override fun hashCode() = System.identityHashCode(carrier)
}

@NonRestartableComposable
@Composable
internal fun BotPage(
    carrier: DshCarrier, s: L10n, back: () -> Unit, current: () -> Boolean,
    directory: SessionDirectory? = null, web: PluginWebHost? = null, local: Boolean = false,
    relay: Boolean = false, hostKind: String = "local", alerts: BotAlerts? = null, plugin: () -> Unit,
): Unit = key(BotLogin(carrier)) {
    BotSession(carrier, s, back, current, directory, web, local, relay, hostKind, alerts, plugin)
}

@Composable
private fun BotSession(
    carrier: DshCarrier, s: L10n, back: () -> Unit, current: () -> Boolean, directory: SessionDirectory?,
    web: PluginWebHost?, local: Boolean, relay: Boolean, hostKind: String, alerts: BotAlerts?, plugin: () -> Unit,
) {
    val active by rememberUpdatedState(current)
    var present by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { present = false } }
    val client = remember { BotClient(carrier) { present && active() } }
    val locale = s.locale.tag
    val updates = remember(client) { Channel<Boolean>(Channel.CONFLATED) }
    val drafts = remember(client) { mutableMapOf<BotAddress, BotDraft>() }
    var visit by remember(client) { mutableIntStateOf(0) }
    var selected by remember(client) { mutableStateOf<BotAddress?>(null) }
    var sheet by remember(client) { mutableStateOf<BotSheet?>(null) }
    var team by remember(client) { mutableStateOf<JsonObject?>(null) }
    var revision by remember(client) { mutableIntStateOf(0) }
    var info by remember(client) { mutableStateOf<JsonObject?>(null) }
    var problem by remember(client) { mutableStateOf<String?>(null) }
    var refreshError by remember(client) { mutableStateOf<String?>(null) }
    var actionError by remember(client) { mutableStateOf<String?>(null) }
    var busy by remember(client) { mutableStateOf(false) }
    var attempt by remember(client) { mutableIntStateOf(0) }
    var connected by remember(client) { mutableStateOf(false) }
    var handshake by remember(client) { mutableStateOf(false) }
    var webOpen by remember(client) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() { updates.trySend(true) }
    val target = selected
    val entered = visit
    val connection = attempt
    fun ownsVisit() = selected === target && entered == visit && connection == attempt && !webOpen
    fun updateTeam(fresh: JsonObject) {
        // Retire stale actions even when an entity disappears and reappears between frames.
        val now = selected
        if (now != null && (team?.addressFor(now.id, now.room) != fresh.addressFor(now.id, now.room) ||
                team?.textValue("readOnly") != fresh.textValue("readOnly"))) visit++
        drafts.keys.removeAll { fresh.addressFor(it.id, it.room) != it }
        team = fresh
    }
    val catalog = remember(directory, carrier) { directory ?: SessionDirectory.from(carrier) }
    var screen by remember(client) { mutableStateOf(BotScreen.Chat) }
    val stack = remember(client) { mutableListOf<Pair<BotAddress, BotScreen>>() }
    val photos = remember(client, info?.textValue("boot")) { BotPhotos() }
    fun open(next: BotAddress) {
        if (target != null) stack.add(target to screen)
        visit++
        selected = next
        screen = BotScreen.Chat
        actionError = null
    }
    suspend fun created(id: String, room: Boolean) {
        try {
            val fresh = client.state(locale)
            if (client.current() && ownsVisit() && handshake) {
                updateTeam(fresh)
                val next = fresh.addressFor(id, room)
                if (next != null) open(next) else actionError = s.botsDuplicateCreated
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { if (client.current()) actionError = s.botsDuplicateCreated }
    }
    val feed = remember(client, target, entered, connection, info?.textValue("boot")) { target?.let(::BotFeed) }
    val activeFeed by rememberUpdatedState(feed)
    val data = team
    LaunchedEffect(alerts, data, info, handshake) {
        if (handshake && data != null) alerts?.sessions?.observe(info?.textValue("boot"), data)
    }
    val inbox = alerts?.inbox ?: remember(client) { BotInbox() }
    DisposableEffect(alerts, target, webOpen) {
        val viewing = target?.id?.takeUnless { webOpen }
        alerts?.viewing = viewing
        if (viewing != null) alerts?.seen(viewing)
        onDispose { if (alerts?.viewing == viewing) alerts?.viewing = null }
    }
    LaunchedEffect(alerts, alerts?.destination, data != null, handshake) {
        val destination = alerts?.destination
        if (destination != null && data != null && handshake && client.current()) {
            alerts.destination = null
            val next = data.addressFor(destination.id, destination.room)
            if (destination.boot == info?.textValue("boot") && next != null &&
                (destination.room || destination.part == null || destination.part == next.part)) {
                if (next != target) open(next)
                screen = BotScreen.Chat
                webOpen = false
                sheet = null
            } else actionError = s.botsFullTextChanged
        }
    }
    val readOnly = data?.textValue("readOnly") ?: info?.textValue("readOnly")
    val writable = botSessionWritable(data != null, info != null, readOnly, busy, problem, handshake)
    fun leave() {
        if (webOpen) webOpen = false
        else if (sheet != null) sheet = null
        else if (target != null) {
            actionError = null
            when {
                screen == BotScreen.Record -> screen = BotScreen.Details
                screen == BotScreen.Details -> screen = BotScreen.Chat
                stack.isNotEmpty() -> {
                    val previous = stack.removeAt(stack.lastIndex)
                    visit++
                    selected = previous.first
                    screen = previous.second
                }
                else -> selected = null
            }
        }
        else back()
    }
    BackHandler(onBack = ::leave)
    fun acceptHello(hello: JsonObject) {
        if (info?.sameBotBoot(hello) == false) {
            visit++
            selected = null
            screen = BotScreen.Chat
            stack.clear()
            sheet = null
            team = null
            drafts.clear()
            refreshError = null
            actionError = null
        }
        info = hello
    }
    LaunchedEffect(client, attempt, locale, alerts) {
        problem = null
        refreshError = null
        handshake = false
        connected = false
        fun starting() = isActive && client.current() && connection == attempt
        try {
            val hello = client.startupHello(::starting)
            if (hello["api"] != JsonPrimitive(1)) {
                problem = s.botsUpdateRequired
                return@LaunchedEffect
            }
            acceptHello(hello)
            updateTeam(readWhenReady(::starting, optionalRoute = true) { client.state(locale) })
            handshake = true
            connected = alerts?.connected == true
            if (alerts != null && !connected) alerts.retry()
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
            if (!starting()) return@LaunchedEffect
            problem = when {
                e is DshCarrierRefusedException || (e as? DshRemoteException)?.code == "METHOD_NOT_ALLOWED" -> s.botsRelayUnavailable
                (e as? DshRemoteException)?.code in listOf("bot/not-found", "bot/read-only") -> s.botsUpdateRequired
                (e as? DshHttpException)?.statusCode == 404 ||
                    (e as? DshRemoteException)?.code == "gateway/invocation-unavailable" -> s.botsInstallDescription
                else -> s.botsTeamLoadFailed
            }
            return@LaunchedEffect
        }
        launch {
            var retry = 1000L
            while (isActive && active()) {
                try {
                    (alerts?.events ?: client.events()).collect { (kind, payload) ->
                        if (!client.current()) throw CancellationException()
                        if (kind == "lost") {
                            connected = false
                            if (alerts?.missingFeed == true) {
                                handshake = false
                                problem = s.botsUpdateRequired
                            }
                        }
                        if (kind == "hello") {
                            val boot = payload.textValue("boot")
                            val previous = info?.textValue("boot")
                            if (!boot.isNullOrEmpty() && !previous.isNullOrEmpty() && boot != previous) {
                                handshake = false
                                selected = null
                                sheet = null
                                team = null
                                drafts.clear()
                                attempt++
                                throw CancellationException()
                            }
                            retry = 1000L
                            connected = true
                        }
                        activeFeed?.takeIf { it.address === selected }?.event(kind, payload)
                        // Transcript events travel directly to the addressed feed. Team and work
                        // snapshots have their own revision and live signals.
                        when (kind) {
                            "hello" -> refresh()
                            "revision", "live" -> updates.trySend(false)
                            "message" -> if (selected?.id == payload.textValue("botId") &&
                                selected?.part != payload.textValue("sessionId")) refresh()
                        }
                    }
                } catch (c: CancellationException) { throw c } catch (error: Exception) {
                    if ((error as? DshHttpException)?.statusCode == 404 ||
                        (error as? DshRemoteException)?.code == "gateway/invocation-unavailable") {
                        handshake = false
                        problem = s.botsUpdateRequired
                        return@launch
                    }
                } finally {
                    connected = false
                    activeFeed?.resetStream()
                }
                delay(retry)
                retry = minOf(retry * 2, 15000L)
                refresh()
            }
        }
        for (immediate in updates) {
            if (!immediate) {
                delay(150)
                updates.tryReceive() // One snapshot covers the whole burst.
            }
            if (!handshake) continue
            try {
                val prior = team
                if (info?.get("api") != JsonPrimitive(1) || screen == BotScreen.Details ||
                    (prior != null && selected?.pending(prior) != null)) {
                    val next = client.hello()
                    acceptHello(next)
                    if (next["api"] != JsonPrimitive(1)) {
                        problem = s.botsUpdateRequired
                        continue
                    }
                }
                val base = team
                val fresh = client.state(locale, base)
                if (!handshake) continue
                if (team !== base) {
                    refresh()
                    continue
                }
                val now = selected
                updateTeam(fresh)
                if (now != null) {
                    val next = fresh.addressFor(now.id, now.room)
                    if (next != null && next != now && next.createdAt == now.createdAt) {
                        selected = next
                        if (!now.room) screen = BotScreen.Chat
                    }
                }
                revision++
                problem = null
                refreshError = null
            } catch (c: CancellationException) { throw c } catch (_: Exception) { refreshError = s.botsTeamLoadFailed }
        }
    }
    // Re-check the immutable destination and the full approval after the last user interaction.
    // The fresh state may belong to a newly created part even when the Bot id is unchanged.
    fun perform(failureMessage: String = s.stateSendFailed, action: suspend (JsonObject) -> Unit) {
        val expected = info ?: return
        if (!client.current() || !ownsVisit() || !writable || busy || problem != null) return
        busy = true
        actionError = null
        scope.launch {
            try {
                val (_, live) = client.checkedBotState(expected, target, locale) {
                    ownsVisit() && info?.sameBotBoot(expected) == true && problem == null && handshake
                }
                action(live)
            } catch (_: BotProcessChanged) {
                if (client.current()) {
                    selected = null
                    sheet = null
                    team = null
                    drafts.clear()
                    attempt++
                }
            } catch (c: CancellationException) { throw c } catch (_: Exception) {
                if (active() && ownsVisit()) actionError = failureMessage
            } finally { busy = false; refresh() }
        }
    }
    val member = if (target == null) null else data?.rows(if (target.room) "rooms" else "bots")
        ?.singleOrNull { it.textValue("id") == target.id }
    val title = member?.textValue("name")?.ifBlank { null } ?: if (target?.room == true) s.botsGroupChat else "DS Bot"
    if (webOpen) {
        SessionWeb(web, null, local, relay, s, current = { webOpen && client.current() },
            onClose = { webOpen = false; attempt++ }, sidebar = true)
        return
    }
    CompositionLocalProvider(LocalBotPhotos provides if (handshake) photos else null) {
        val modal = sheet
        if (data != null && modal != null && target == null) {
            fun close() { if (sheet == modal && !busy) { sheet = null; actionError = null } }
            fun create(payload: JsonObject) {
                perform(s.commonFailedTryAgain) { fresh ->
                    check(sheet == modal && selected == null)
                    val room = modal == BotSheet.Room
                    if (room) check(payload.ids("members").all {
                        data.addressFor(it, false) != null && data.addressFor(it, false) == fresh.addressFor(it, false) &&
                            data.botRow(it)?.get("createdAt") == fresh.botRow(it)?.get("createdAt")
                    })
                    val result = client.call(if (room) "create-room" else "create-bot", payload) as JsonObject
                    val id = result.textValue("id")
                    check(!id.isNullOrBlank() && fresh.addressFor(id, room) == null)
                    if (sheet == modal) {
                        sheet = null
                        created(id, room)
                    }
                }
            }
            if (modal == BotSheet.Bot) NewBotPage(client, data, catalog, s, writable, busy,
                problem ?: actionError, ::close, ::create)
            else NewRoomSheet(client, data, s, writable, busy, problem ?: actionError, ::close, ::create)
        }
        if (modal != BotSheet.Bot || data == null) BotContent(client, s, title, target, team, feed, screen, ::leave,
            { screen = BotScreen.Details }) {
            val failure = problem
            if (failure == s.botsInstallDescription || failure == s.botsUpdateRequired) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val outdated = failure == s.botsUpdateRequired
                    Text(if (outdated) s.botsMobileUnsupportedTitle else s.botsInstall, style = MaterialTheme.typography.titleLarge)
                    Text(if (outdated) s.botsMobileApiRequired else s.botsMobileApiMissing)
                    Button({ if (client.current()) webOpen = true }, Modifier.testTag("dsbot-open-web")) {
                        Text(s.commonOpenInWeb)
                    }
                    if (!outdated) TextButton(plugin) { Text(s.commonInstall) }
                    TextButton({ attempt++ }, Modifier.testTag("dsbot-recheck-mobile")) { Text(s.commonRetry) }
                }
                return@BotContent
            }
            if (failure != null || refreshError != null || actionError != null) {
                Surface(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = DshThemeTokens.style.cardShape(),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChatGlyph(0xe061, size = 18, color = MaterialTheme.colorScheme.error)
                        Text(failure ?: refreshError ?: actionError.orEmpty(), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer)
                        TextButton({
                            actionError = null
                            refreshError = null
                            if (failure != null) attempt++ else refresh()
                        }) { Text(s.commonRetry) }
                    }
                }
            }
            if (data == null) {
                if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                return@BotContent
            }
            if (readOnly != null) Text(readOnly, Modifier.padding(horizontal = 16.dp))
            if (target == null) {
                BotHome(client, hostKind, data, inbox, s, busy, writable, ::open) { room ->
                    if (client.current() && selected == null) {
                        actionError = null
                        sheet = if (room) BotSheet.Room else BotSheet.Bot
                    }
                }
            } else if (data.addressFor(target.id, target.room) != target) {
                Text(if (target.room) s.botsRoomGone else s.botsBotGone, Modifier.padding(16.dp))
            } else key(target, entered, connection, info?.textValue("boot")) {
                val hello = checkNotNull(info)
                fun onTarget() = ownsVisit() && client.current() && team?.addressFor(target.id, target.room) == target &&
                    info?.sameBotBoot(hello) == true && handshake
                val profile = BotProfile(target, data)
                when (screen) {
                    BotScreen.Record -> BotRecord(client, checkNotNull(target.part), s) { onTarget() && screen == BotScreen.Record }
                    BotScreen.Details -> BotDetails(
                        client, catalog, s, profile, hello, revision, writable, problem == null && handshake,
                        { action -> perform(s.commonSaveFailed, action) },
                        current = { onTarget() && screen == BotScreen.Details }, refresh = ::refresh, open = ::open,
                        created = { created(it, false) }, deleted = { selected = null; stack.clear(); screen = BotScreen.Chat },
                        record = { if (onTarget()) screen = BotScreen.Record },
                        saveError = problem ?: actionError,
                    )
                    BotScreen.Chat -> BotThread(client, s, data, target, title,
                        drafts.getOrPut(target) { BotDraft() }, writable, busy, { perform(action = it) },
                        feed = checkNotNull(feed), connected = connected, catalog = catalog, open = ::open,
                        current = { onTarget() && screen == BotScreen.Chat },
                        saveError = problem ?: actionError,
                        openWeb = { if (onTarget()) webOpen = true })
                }
            }
        }
    }
}

@Composable
private fun BotThread(
    client: BotClient, s: L10n, state: JsonObject, address: BotAddress, title: String, draft: BotDraft,
    writable: Boolean, busy: Boolean, perform: BotPerform, feed: BotFeed, connected: Boolean,
    catalog: SessionDirectory, open: (BotAddress) -> Unit, current: () -> Boolean, openWeb: () -> Unit,
    saveError: String?,
) {
    var more by remember { mutableStateOf(false) }
    var pages by remember { mutableIntStateOf(1) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    // Feed updates are hints. Finish a slow HTTP page before reading the latest revision,
    // rather than cancelling every fetch during a streamed answer.
    LaunchedEffect(client, feed) {
        snapshotFlow { Triple(feed.reload, pages, refresh) }.collect { (_, requested, _) ->
            try {
                val next = feed.load(requested) { cursor ->
                    readWhenReady({ client.current() && current() }) { client.chat(address, cursor) }
                }
                if (!client.current() || !current()) return@collect
                more = next
                loaded = true
                failed = false
            } catch (c: CancellationException) { throw c } catch (_: Exception) {
                if (isActive && client.current() && current()) failed = true
            }
        }
    }
    val approvals = address.approvals(state)
    val hostApprovals = address.hostApprovals(state)
    val work = state["work"] as? JsonObject
    val ownWork = (work?.get("bots") as? JsonObject)?.get(address.id) as? JsonObject
    val run = feed.run
    val running = if (address.room) feed.running
        else ownWork != null && ownWork.textValue("roomId") == null
    LaunchedEffect(feed, connected, running) {
        if (address.room && !connected && running) while (isActive && client.current()) {
            delay(3000)
            refresh++
        }
    }
    val canWrite = botThreadCanWrite(loaded, writable)
    val pending = address.pending(state)
    val item = checkNotNull(state.row(address))
    val mentions = remember(draft) { BotMentions(draft.field) }
    var post by remember { mutableStateOf<JsonObject?>(null) }
    var modelPicker by remember { mutableStateOf<BotProfile?>(null) }
    var answered by remember(pending) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        if (failed) Surface(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            shape = DshThemeTokens.style.cardShape(),
            color = MaterialTheme.colorScheme.errorContainer,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChatGlyph(0xe060, size = 18, color = MaterialTheme.colorScheme.error)
                Text(
                    s.botsMessagesReadFailed,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                TextButton({ refresh++ }) { Text(s.commonRetry) }
            }
        }
        else if (!loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (more) TextButton({ pages++ }) { Text(s.hubSessionLoadEarlier) }
        val history = feed.displayRows(!address.room && running)
        val timeline = remember(history, state, s) { botChatItems(history, address.room, state, s) }
        val visual = (timeline.lastOrNull { it is AssistantChatItem || it is UserChatItem } as? AssistantChatItem)
            ?.takeIf { !it.streaming && !address.room && canWrite && !running && pending == null &&
                approvals.isEmpty() && hostApprovals.isEmpty() }
        if (loaded && !failed && timeline.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (address.room) RoomFace(client, item, state, 64) else BotFace(client, item, 64)
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(if (address.room) item.orderedMembers(state).mapNotNull { it.textValue("name") }.joinToString(" · ")
                else item.textValue("role").orEmpty())
        } else CompositionLocalProvider(LocalVisualReplyImmediate provides !address.room) {
            ChatTimeline(timeline, remember(s) { buildChatTimelineLabels(s) }, Modifier.fillMaxWidth().weight(1f),
                replyActions = { reply ->
                    val row = reply.seq?.let { history.getOrNull(it) }
                    if (address.room && row != null) {
                        val sender = row.textValue("botId")?.let { state.addressFor(it, false) }
                        if (sender != null) IconButton({ if (current()) open(sender) }) {
                            state.botRow(sender.id)?.let { BotFace(client, it, 28) }
                        }
                        if (row.botFile() != null) TextButton({ if (current()) post = row },
                            Modifier.testTag("room-show-all")) { Text(s.botsShowAll) }
                    }
                },
                visualOwner = visual, onVisualDraft = { answer ->
                    val owner = visual?.seq?.let { history.getOrNull(it) }
                    if (owner != null && current() && answer.startsWith("[dsh-ui reply]")) perform { fresh ->
                        val latest = client.chat(address)
                        check(current() && feed.canReply(owner, fresh, latest))
                        feed.send(client, answer)
                        refresh++
                    }
                },
                onQuote = if (canWrite) ({ if (current()) draft.quote = it }) else null)
        }
        state.speaker(address, feed.speaking)?.let { speaker ->
            val name = speaker.textValue("name") ?: "Bot"
            val job = speaker.textValue("id")?.let { state.botWork(it) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("room-typing"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BotFace(client, speaker, 28)
                Text(s.botsNamedActivity(name, job?.workLabel(s) ?: s.botsTyping), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, color = DshThemeTokens.colors.textTertiary,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (approvals.isNotEmpty() || hostApprovals.isNotEmpty()) Column(
            Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
        ) {
            BotApprovals(client, address, state, s, canWrite, perform)
            if (hostApprovals.isNotEmpty()) BotHostApprovals(client, address, hostApprovals, s, canWrite, current, perform)
        }
        if (!address.room && item.flag("waiting") && (writable || busy)) DshSettingsRow(s.botsChooseModelFor(title),
            subtitle = s.botsModelGreeting, value = s.botsChooseModel, enabled = canWrite,
            onClick = { modelPicker = BotProfile(address, state) })
        val paused = item.pausedCalls()
        if (address.room && paused.isNotEmpty()) key(paused) {
            var continued by remember { mutableStateOf(false) }
            var visible by remember { mutableStateOf(true) }
            DisposableEffect(Unit) { onDispose { visible = false } }
            DshSettingsRow(s.commonPaused, Modifier.testTag("room-paused"), trailing = {
                Button({
                    perform { fresh ->
                        check(visible && !continued && current() && fresh.row(address)?.pausedCalls() == paused)
                        client.call("room-continue", buildJsonObject { put("roomId", address.id) })
                        continued = true
                    }
                }, Modifier.testTag("room-continue"), enabled = canWrite && !continued) { Text(s.commonContinue) }
            })
        }
        if (pending != null) key(pending) {
            var shown by remember { mutableStateOf(true) }
            DisposableEffect(Unit) { onDispose { shown = false } }
            val respond: (JsonObject?) -> Unit = { answer ->
                if (canWrite && !answered) perform { live ->
                    check(shown && !answered && pending == address.pending(live))
                    val (endpoint, payload) = pending.request(address, answer)
                    client.call(endpoint, payload)
                    answered = true
                }
            }
            if (pending.question) BotQuestion(pending.raw, s, canWrite && !answered, respond)
            else BotViewCard(pending.raw, s, canWrite && !answered, openWeb, respond)
        }
        val keys = if (address.room) mentions.Picker(client, s, item, state, canWrite) else null
        ChatComposer(draft.field, ChatComposerLabels.from(s), onSend = {
            val sent = draft.snapshot()
            if (canWrite && current() && sent.text.isNotBlank()) perform {
                draft.send(sent, address.room, current) { feed.send(client, it) }
                refresh++
            }
        }, onStop = {
            if (canWrite && running) perform { fresh ->
                val group = if (address.room) "rooms" else "bots"
                fun job(data: JsonObject?) = (data?.get(group) as? JsonObject)?.get(address.id)
                check(current() && job(work) == job(fresh["work"] as? JsonObject))
                if (address.room) check(run != null && run === feed.run) else check(job(work) != null)
                val id = if (address.room) address.id else checkNotNull(address.part)
                check(client.current() && client.carrier.allowsEndpoint("session/cancel"))
                val result = client.carrier.call("session/cancel", buildJsonObject { putJsonObject("request") { put("sessionId", id) } })
                if (result is DshRpcResult.Error) throw result.error
            }
        }, status = ChatComposerStatus(sessionReady = loaded, sendAllowed = canWrite, busy = busy, running = running),
            quote = draft.quote, onRemoveQuote = { if (current()) draft.quote = null },
            onPreviewKey = keys,
            accessory = if (address.room) ({
                TextButton(mentions::start, enabled = canWrite, modifier = Modifier.testTag("bot-start-mention")) { Text("@") }
            }) else null,
            placeholder = if (address.room) s.botsGroupComposerHint else s.botsComposerHint(title))
    }
    post?.let { BotPostSheet(client, feed, it, s, current) { post = null } }
    modelPicker?.let { profile ->
        NewChatModelSheet(catalog, profile.item.botModel(), s, { modelPicker = null },
            readOnly = !canWrite, saveError = saveError) { next ->
            perform { fresh ->
                check(current() && modelPicker === profile)
                client.call("update-bot", profile.model(fresh, next))
                if (modelPicker === profile) modelPicker = null
            }
        }
    }
}

@Composable
private fun BotQuestion(question: JsonObject, s: L10n, enabled: Boolean, answer: (JsonObject?) -> Unit) {
    var choices by remember(question) { mutableStateOf(emptyList<String>()) }
    var text by remember(question) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(question.textValue("question").orEmpty())
        question.textValue("detail")?.let { Text(it) }
        question.rows("options").forEach { option ->
            val label = option.textValue("label") ?: return@forEach
            FilterChip(label in choices, onClick = {
                choices = if (label in choices) choices - label else if (question.flag("multiSelect")) choices + label else listOf(label)
            }, label = { Text(label) }, enabled = enabled)
        }
        if (question.flag("allowCustom")) OutlinedTextField(text, { text = it }, enabled = enabled)
        Row {
            TextButton({ answer(null) }, enabled = enabled) { Text(s.botsSkipAnswer) }
            TextButton({
                answer(buildJsonObject {
                    putJsonArray("selected") { choices.forEach { add(it) } }
                    if (text.isNotBlank()) put("custom", text)
                })
            }, enabled = enabled && (choices.isNotEmpty() || text.isNotBlank())) { Text(s.commonSend) }
        }
    }
}

@Composable
private fun BotContent(
    client: BotClient, s: L10n, title: String, target: BotAddress?, team: JsonObject?, feed: BotFeed?, screen: BotScreen,
    back: () -> Unit, details: () -> Unit, body: @Composable ColumnScope.() -> Unit,
) {
    val row = if (target == null) null else team?.row(target)
    if (target == null || row == null || team == null || screen != BotScreen.Chat ||
        team.addressFor(target.id, target.room) != target) {
        SettingsFrame(if (screen == BotScreen.Record) s.botsNamedRecord(title) else title, s, back, "ds-bot", body)
        return
    }
    val surfaces = DshThemeTokens.surfaces
    Box(Modifier.fillMaxSize().testTag("ds-bot").dshBackdrop()) {
        LocalDshBackdropOverlay.current?.invoke()
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(back) { ChatGlyph(0xe000, s.commonBack) }
                val activity = team.botStatus(target, s, feed?.speaking, feed?.running == true)
                val colors = DshThemeTokens.colors
                val color = when {
                    activity.warning -> colors.warning
                    activity.busy -> MaterialTheme.colorScheme.primary
                    else -> colors.success
                }
                Row(Modifier.weight(1f, fill = false).heightIn(min = 44.dp)
                    .dshGlassSurface(CircleShape, surfaces.chrome, surfaces.blurEnabled)
                    .testTag("bot-details")
                    .clickable(role = Role.Button, onClickLabel = s.botsViewDetails, onClick = details)
                    .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (target.room) RoomFace(client, row, team, 36) else BotFace(client, row, 36)
                    Column(Modifier.weight(1f, fill = false).padding(start = 8.dp)) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            ChatStatusDot(activity.busy, color, Modifier.size(6.dp))
                            Text(activity.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (activity.warning) color else colors.textTertiary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            body()
        }
    }
}
