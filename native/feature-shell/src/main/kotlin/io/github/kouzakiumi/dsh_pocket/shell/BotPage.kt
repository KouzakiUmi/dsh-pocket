package io.github.kouzakiumi.dsh_pocket.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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

private class BotDraft {
    val field = TextFieldState()
    var quote by mutableStateOf<String?>(null)
}

private enum class BotSheet { Bot, Room }
private enum class BotScreen { Chat, Details, Record }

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
    val updates = remember(client) { Channel<Unit>(Channel.CONFLATED) }
    val drafts = remember(client) { mutableMapOf<BotAddress, BotDraft>() }
    var selected by remember(client) { mutableStateOf<BotAddress?>(null) }
    var sheet by remember(client) { mutableStateOf<BotSheet?>(null) }
    var team by remember(client) { mutableStateOf<JsonObject?>(null) }
    var revision by remember(client) { mutableIntStateOf(0) }
    var info by remember(client) { mutableStateOf<JsonObject?>(null) }
    var problem by remember(client) { mutableStateOf<String?>(null) }
    var actionError by remember(client) { mutableStateOf<String?>(null) }
    var busy by remember(client) { mutableStateOf(false) }
    var attempt by remember(client) { mutableIntStateOf(0) }
    var connected by remember(client) { mutableStateOf(false) }
    var handshake by remember(client) { mutableStateOf(false) }
    var webOpen by remember(client) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() { updates.trySend(Unit) }
    val target = selected
    val catalog = remember(directory, carrier) { directory ?: SessionDirectory.from(carrier) }
    var screen by remember(client) { mutableStateOf(BotScreen.Chat) }
    val stack = remember(client) { mutableListOf<Pair<BotAddress, BotScreen>>() }
    val photos = remember(client, info?.textValue("boot")) { BotPhotos() }
    fun open(next: BotAddress) {
        if (target != null) stack.add(target to screen)
        selected = next
        screen = BotScreen.Chat
        actionError = null
    }
    suspend fun created(id: String, room: Boolean) {
        try {
            val fresh = client.state(locale)
            if (client.current() && selected === target && handshake) {
                team = fresh
                val next = fresh.addressFor(id, room)
                if (next != null) open(next) else actionError = s.botsDuplicateCreated
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { if (client.current()) actionError = s.botsDuplicateCreated }
    }
    val feed = remember(client, target, info?.textValue("boot")) { target?.let(::BotFeed) }
    val activeFeed by rememberUpdatedState(feed)
    val data = team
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
    val writable = data != null && info != null && readOnly == null && !busy && problem == null && handshake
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
            selected = null
            screen = BotScreen.Chat
            stack.clear()
            sheet = null
            team = null
            drafts.clear()
            actionError = null
        }
        info = hello
    }
    LaunchedEffect(client, attempt, locale, alerts) {
        problem = null
        handshake = false
        connected = false
        try {
            val hello = client.hello()
            if (hello["api"] != JsonPrimitive(1)) {
                problem = s.botsUpdateRequired
                return@LaunchedEffect
            }
            acceptHello(hello)
            team = client.state(locale)
            handshake = true
            connected = alerts?.connected == true
            if (alerts != null && !connected) alerts.retry()
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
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
                        if (kind != "stream") refresh()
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
        for (event in updates) {
            delay(180)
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
                val fresh = client.state(locale)
                if (!handshake) continue
                val now = selected
                if (now != null && now.room) {
                    val next = fresh.addressFor(now.id, true)
                    if (next != null && next != now) selected = next
                }
                team = fresh
                revision++
                problem = null
            } catch (c: CancellationException) { throw c } catch (_: Exception) { problem = s.botsTeamLoadFailed }
        }
    }
    // Re-check the immutable destination and the full approval after the last user interaction.
    // The fresh state may belong to a newly created part even when the Bot id is unchanged.
    fun perform(action: suspend (JsonObject) -> Unit) {
        val expected = info ?: return
        if (!client.current() || selected !== target || !writable || busy || problem != null) return
        busy = true
        actionError = null
        scope.launch {
            try {
                val (_, live) = client.checkedBotState(expected, target, locale) {
                    selected === target && info?.sameBotBoot(expected) == true && problem == null && handshake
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
                if (active() && selected == target) actionError = s.stateSendFailed
            } finally { busy = false; refresh() }
        }
    }
    val member = if (target == null) null else data?.rows(if (target.room) "rooms" else "bots")
        ?.singleOrNull { it.textValue("id") == target.id }
    val title = member?.textValue("name")?.ifBlank { null } ?: if (target?.room == true) s.botsGroupChat else "DS Bot"
    if (webOpen) {
        SessionWeb(web, null, local, relay, s, current = { webOpen && client.current() },
            onClose = { webOpen = false; attempt++ })
        return
    }
    CompositionLocalProvider(LocalBotPhotos provides if (handshake) photos else null) {
        BotContent(client, s, title, target, team, screen, ::leave, { screen = BotScreen.Details }) {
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
        if (failure != null || actionError != null) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(failure ?: actionError.orEmpty(), Modifier.weight(1f))
                TextButton({ actionError = null; if (failure != null) attempt++ else refresh() }) { Text(s.commonRetry) }
            }
        }
        if (data == null) {
            if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            return@BotContent
        }
        if (readOnly != null) Text(readOnly, Modifier.padding(horizontal = 16.dp))
        if (target == null) {
            val main = data.ids("mainBotIds")
            val bots = data.rows("bots").sortedBy { main.indexOf(it.textValue("id")).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
            val rooms = data.rows("rooms")
            LazyColumn(Modifier.fillMaxWidth()) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton({ sheet = BotSheet.Bot }, enabled = writable) { Text(s.botsNewBot) }
                        TextButton({ sheet = BotSheet.Room }, enabled = writable && bots.size >= 2) { Text(s.botsNewGroup) }
                        TextButton(::refresh) { Text(s.webRefresh) }
                    }
                }
                if (bots.isEmpty() && rooms.isEmpty()) item { Text(s.botsNoChats, Modifier.padding(20.dp)) }
                for ((room, rows) in listOf(false to bots, true to rooms)) {
                    if (rows.isEmpty()) continue
                    item { Text(if (room) s.botsGroupChat else s.botsPrivateChat, Modifier.padding(16.dp)) }
                    items(rows) { row ->
                        val id = row.textValue("id") ?: return@items
                        val address = data.addressFor(id, room) ?: return@items
                        DshSettingsRow(row.textValue("name")?.ifBlank { null } ?: id,
                            leading = { if (room) RoomFace(client, row, data) else BotFace(client, row, working = data.botWork(id) != null) },
                            subtitle = when {
                                room -> row.textValue("preview") ?: s.botsMemberCount(address.members.size.toLong())
                                id in main -> s.botsMainBot
                                else -> row.textValue("role")
                            }, enabled = !busy, onClick = { open(address) })
                    }
                }
            }
        } else if (data.addressFor(target.id, target.room) != target) {
            Text(if (target.room) s.botsRoomGone else s.botsFullTextChanged, Modifier.padding(16.dp))
        } else key(target, info?.textValue("boot")) {
            val hello = checkNotNull(info)
            fun onTarget() = selected === target && client.current() && team?.addressFor(target.id, target.room) == target &&
                info?.sameBotBoot(hello) == true && handshake
            val profile = BotProfile(target, data)
            when (screen) {
                BotScreen.Record -> BotRecord(client, checkNotNull(target.part), s) { onTarget() && screen == BotScreen.Record }
                BotScreen.Details -> BotDetails(
                    client, catalog, s, profile, hello, revision, writable, problem == null && handshake, ::perform,
                    current = { onTarget() && screen == BotScreen.Details }, refresh = ::refresh, open = ::open,
                    created = { created(it, false) }, deleted = { selected = null; stack.clear(); screen = BotScreen.Chat },
                    record = { if (onTarget()) screen = BotScreen.Record },
                )
                BotScreen.Chat -> BotThread(client, s, data, revision, target, title,
                    drafts.getOrPut(target) { BotDraft() }, writable, busy, ::perform,
                    feed = checkNotNull(feed), connected = connected, catalog = catalog, open = ::open,
                    current = { onTarget() && screen == BotScreen.Chat },
                    openWeb = { if (onTarget()) webOpen = true })
            }
        }
        }
    }
    val modal = sheet
    if (data != null && modal != null) {
        BotCreation(modal == BotSheet.Room, data, s, writable, { sheet = null }) { payload ->
            perform { fresh ->
                check(sheet == modal)
                val room = modal == BotSheet.Room
                if (room) check(payload.ids("members").all { fresh.addressFor(it, false) != null })
                val result = client.call(if (room) "create-room" else "create-bot", payload) as JsonObject
                check(!result.textValue("id").isNullOrBlank())
                if (sheet == modal) { sheet = null; created(checkNotNull(result.textValue("id")), room) }
            }
        }
    }
}

@Composable
private fun BotThread(
    client: BotClient, s: L10n, state: JsonObject, revision: Int, address: BotAddress, title: String, draft: BotDraft,
    writable: Boolean, busy: Boolean, perform: BotPerform, feed: BotFeed, connected: Boolean,
    catalog: SessionDirectory, open: (BotAddress) -> Unit, current: () -> Boolean, openWeb: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    var pages by remember { mutableIntStateOf(1) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    // Feed updates are hints. Finish a slow HTTP page before reading the latest revision,
    // rather than cancelling every fetch during a streamed answer.
    val latestRevision by rememberUpdatedState(revision)
    LaunchedEffect(client, address) {
        snapshotFlow { Triple(latestRevision, pages, refresh) }.collect { (_, requested, _) ->
            try {
                more = feed.load(requested) { client.chat(address, it) }
                loaded = true
                failed = false
            } catch (c: CancellationException) { throw c } catch (_: Exception) { failed = true }
        }
    }
    val approvals = address.approvals(state)
    val work = state["work"] as? JsonObject
    val ownWork = (work?.get("bots") as? JsonObject)?.get(address.id) as? JsonObject
    val running = if (address.room) (work?.get("rooms") as? JsonObject)?.rows(address.id)?.isNotEmpty() == true
        else ownWork != null && ownWork.textValue("roomId") == null
    LaunchedEffect(feed, connected, running, feed.running) {
        if (address.room && !connected && (running || feed.running)) while (isActive && client.current()) {
            delay(3000)
            refresh++
        }
    }
    val canWrite = loaded && !failed && writable
    val pending = address.pending(state)
    val item = checkNotNull(state.row(address))
    val mentions = remember(draft) { BotMentions(draft.field) }
    var post by remember { mutableStateOf<JsonObject?>(null) }
    var modelPicker by remember { mutableStateOf<BotProfile?>(null) }
    var answered by remember(pending) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding()) {
        if (failed) TextButton({ refresh++ }) { Text(s.botsMessagesReadFailed + " · " + s.commonRetry) }
        else if (!loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (more) TextButton({ pages++ }) { Text(s.hubSessionLoadEarlier) }
        val history = feed.displayRows(!address.room && running)
        val timeline = remember(history, state, s) { botChatItems(history, address.room, state, s) }
        val visual = (timeline.lastOrNull { it is AssistantChatItem || it is UserChatItem } as? AssistantChatItem)
            ?.takeIf { !it.streaming && !address.room && canWrite && !running && pending == null && approvals.isEmpty() }
        if (loaded && !failed && timeline.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (address.room) RoomFace(client, item, state, 64) else BotFace(client, item, 64)
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(if (address.room) item.orderedMembers(state).mapNotNull { it.textValue("name") }.joinToString(" · ")
                else item.textValue("role").orEmpty())
        } else ChatTimeline(timeline, remember(s) { buildChatTimelineLabels(s) }, Modifier.fillMaxWidth().weight(1f),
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
                val text = draft.field.text.toString()
                if (visual != null && client.current() && answer.startsWith("[dsh-ui reply]") &&
                    !text.trimStart().startsWith('/') && !text.endsWith(answer)) {
                    draft.field.setTextAndPlaceCursorAtEnd(if (text.isBlank()) answer else "$text\n\n$answer")
                }
            },
            onQuote = if (canWrite) ({ draft.quote = it }) else null)
        if (approvals.isNotEmpty()) Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            BotApprovals(client, address, state, s, canWrite, perform)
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
            val text = draft.field.text.toString()
            val quote = draft.quote
            if (canWrite && text.isNotBlank()) perform {
                check(text == draft.field.text.toString() && quote == draft.quote)
                val body = botMessage(quote, text, address.room)
                val pendingSend = feed.queued(body)
                try {
                    client.call("send", buildJsonObject { put("sessionId", address.id); put("text", body) })
                } catch (error: Exception) {
                    feed.failed(pendingSend)
                    throw error
                }
                if (text == draft.field.text.toString() && draft.quote == quote) {
                    draft.field.setTextAndPlaceCursorAtEnd("")
                    draft.quote = null
                }
                refresh++
            }
        }, onStop = {
            if (canWrite && running) perform { fresh ->
                val group = if (address.room) "rooms" else "bots"
                fun job(data: JsonObject?) = (data?.get(group) as? JsonObject)?.get(address.id)
                check(job(work) != null && job(work) == job(fresh["work"] as? JsonObject))
                val id = if (address.room) address.id else checkNotNull(address.part)
                check(client.current() && client.carrier.allowsEndpoint("session/cancel"))
                val result = client.carrier.call("session/cancel", buildJsonObject { putJsonObject("request") { put("sessionId", id) } })
                if (result is DshRpcResult.Error) throw result.error
            }
        }, status = ChatComposerStatus(sessionReady = loaded, sendAllowed = canWrite, busy = busy, running = running),
            quote = draft.quote, onRemoveQuote = { draft.quote = null },
            onPreviewKey = keys,
            accessory = if (address.room) ({
                TextButton(mentions::start, enabled = canWrite, modifier = Modifier.testTag("bot-start-mention")) { Text("@") }
            }) else null,
            placeholder = if (address.room) s.botsGroupComposerHint else s.botsComposerHint(title))
    }
    post?.let { BotPostSheet(client, feed, it, s, current) { post = null } }
    modelPicker?.let { profile ->
        NewChatModelSheet(catalog, profile.item.botModel(), s, { modelPicker = null }) { next ->
            perform { fresh ->
                check(current() && modelPicker === profile)
                client.call("update-bot", profile.model(fresh, next))
                modelPicker = null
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
private fun BotCreation(room: Boolean, data: JsonObject, s: L10n, enabled: Boolean, close: () -> Unit, create: (JsonObject) -> Unit) {
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    var instructions by remember { mutableStateOf("") }
    var members by remember { mutableStateOf(emptyList<String>()) }
    AlertDialog(onDismissRequest = close, title = { Text(if (room) s.botsNewGroup else s.botsNewBot) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(name, { name = it }, enabled = enabled, label = { Text(if (room) s.botsGroupNameOptional else s.botsBotName) })
            if (room) {
                Text(s.botsMembersSelected(members.size.toLong()))
                data.rows("bots").forEach { row ->
                    val id = row.textValue("id") ?: return@forEach
                    FilterChip(id in members, onClick = { members = if (id in members) members - id else members + id },
                        label = { Text(row.textValue("name") ?: id) }, enabled = enabled)
                }
            } else {
                OutlinedTextField(role, { role = it }, enabled = enabled, label = { Text(s.botsRole) })
                OutlinedTextField(instructions, { instructions = it }, enabled = enabled, label = { Text(s.botsInstructions) })
            }
        }
    }, confirmButton = {
        TextButton({ create(buildJsonObject {
            if (name.isNotBlank()) put("name", name.trim())
            if (room) {
                putJsonArray("members") { members.forEach { add(it) } }
                put("greet", true)
            } else {
                if (role.isNotBlank()) put("role", role.trim())
                if (instructions.isNotBlank()) put("instructions", instructions.trim())
            }
        }) }, enabled = enabled && if (room) members.size >= 2 else name.isNotBlank()) { Text(s.commonCreate) }
    }, dismissButton = { TextButton(close) { Text(s.commonCancel) } })
}

@Composable
private fun BotContent(
    client: BotClient, s: L10n, title: String, target: BotAddress?, team: JsonObject?, screen: BotScreen,
    back: () -> Unit, details: () -> Unit, body: @Composable ColumnScope.() -> Unit,
) {
    val row = if (target == null) null else team?.row(target)
    if (target == null || row == null || team == null || screen != BotScreen.Chat) {
        SettingsFrame(if (screen == BotScreen.Record) s.botsNamedRecord(title) else title, s, back, "ds-bot", body)
        return
    }
    Column(Modifier.fillMaxSize().testTag("ds-bot").background(MaterialTheme.colorScheme.surface).safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(back) { ChatGlyph(0xe000, s.commonBack) }
            Row(Modifier.weight(1f).testTag("bot-details").clickable(onClick = details), verticalAlignment = Alignment.CenterVertically) {
                if (target.room) RoomFace(client, row, team, 36) else BotFace(client, row, 36)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(title, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                    Text(team.botStatus(target, s), maxLines = 1, style = MaterialTheme.typography.bodySmall)
                }
                ChatGlyph(0xe004, s.commonMore)
            }
        }
        body()
    }
}
