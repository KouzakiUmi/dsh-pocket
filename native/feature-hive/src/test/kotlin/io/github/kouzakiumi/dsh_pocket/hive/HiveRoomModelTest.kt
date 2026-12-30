package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.hiveStill
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiveRoomModelTest {
    @Test fun chronicleAxisStopsAtTheLastVisibleGapButExtendsToMore() {
        fun line(at: Long) = HiveLine("id:$at", at, "you", "words")
        val groups = listOf(line(0), line(1_800_000), line(3_599_999), line(3_600_010).copy(privateChat = true)).chronicle()
        assertEquals(3, groups.size)
        assertEquals(ChronicleAxis(false, true, null), groups.axis(0, 2))
        assertEquals(ChronicleAxis(true, true, null), groups.axis(1, 2))
        assertEquals(ChronicleAxis(true, true, 1_800_000L), groups.axis(1, 3))
        assertEquals(ChronicleAxis(true, false, null), groups.axis(2, 3))
        assertEquals(ChronicleAxis(false, false, null), groups.take(1).axis(0, 1))
    }

    private fun record(json: String, host: String? = "host-a"): HiveRoomRecord =
        HiveRoomRecord.fromJson(Json.parseToJsonElement(json)) { host }!!

    @Test fun roomStopRequiresLiveWorkOrAFreshClaimAndNeverBorrowsAnotherSession() {
        val log = HiveRoomLog().apply {
            know(record("""{"id":"o","at":[1],"open":{"title":"Work"}}"""))
            know(record("""{"id":"s","at":[2],"seat":{"id":"s","agent":"codex","node":"host-a"}}"""))
            know(record("""{"id":"a","at":[3],"time":50,"add":{"id":"t","title":"Inspect"}}"""))
        }
        val busy = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"host-a","sessions":[{"key":"codex/one","agent":"codex","seat":"s","room":"r","busy":true}]}
        """).jsonObject, rooms = mapOf("r" to log))
        val session = busy.sessions.single()
        val idle = busy.copy(sessions = listOf(session.copy(busy = false)))
        fun scope(host: HiveHostView, now: Long = 100) = log.view().stopScope(host, "r", now)
        assertNull(scope(idle))
        assertNull(scope(busy.copy(sessions = listOf(session.copy(room = "foreign")))))
        assertNull(scope(busy.copy(sessions = listOf(session.copy(agent = "dsh")))))
        assertNull(scope(busy.copy(sessions = listOf(session, session.copy(seat = "duplicate")))))
        val before = checkNotNull(scope(busy))
        assertTrue(before != scope(busy.copy(sessions = listOf(session.copy(key = "codex/replacement")))))
        log.know(record("""{"id":"claim","at":[4],"time":100,"on":"a","change":{"state":"doing","who":"s"}}"""))
        assertNotNull(scope(idle))
        assertNull(scope(idle.copy(id = "other-host")))
        assertNull(scope(idle, 100 + HIVE_STALL_MS))
        assertNotNull(scope(busy, 100 + HIVE_STALL_MS))
        log.know(record("""{"id":"done","at":[5],"time":120,"on":"claim","change":{"state":"done"}}"""))
        assertNull(scope(idle))
        assertNotNull(scope(busy))
        log.know(record("""{"id":"finished","at":[6],"time":150,"finished":1}"""))
        assertNull(scope(idle))
        log.know(record("""{"id":"more","at":[7],"by":"you","say":"One more question"}"""))
        assertTrue(before != checkNotNull(scope(busy)))
        log.know(record("""{"id":"pause","at":[8],"by":"you","paused":true}"""))
        assertNull(scope(busy))
    }

    private class Saved(
        val strings: Map<String, String> = emptyMap(),
        val lists: Map<String, List<String>> = emptyMap(),
    ) : PrefsStore {
        override fun contains(key: String) = key in strings || key in lists
        override fun keys() = strings.keys + lists.keys
        override fun string(key: String) = strings[key]
        override fun stringList(key: String) = lists[key]
        override fun value(key: String): PrefsValue? = error("unexpected read")
        override fun snapshot(): Map<String, PrefsValue> = error("unexpected read")
        override fun boolean(key: String): Boolean? = error("unexpected read")
        override fun long(key: String): Long? = error("unexpected read")
        override fun double(key: String): Double? = error("unexpected read")
        override fun putBoolean(key: String, value: Boolean): Boolean = error("write")
        override fun putLong(key: String, value: Long): Boolean = error("write")
        override fun putDouble(key: String, value: Double): Boolean = error("write")
        override fun putString(key: String, value: String): Boolean = error("write")
        override fun putStringList(key: String, value: List<String>): Boolean = error("write")
        override fun remove(key: String): Boolean = error("write")
        override fun clear(): Boolean = error("write")
        override fun changes(keys: Set<String>?) = emptyFlow<PrefsChange>()
    }

    private class SyncChannel(val after: (String) -> Unit = {}) : AgentChannel {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement? {
            calls += op to args
            after(op)
            return null
        }
    }

    @Test
    fun preferencesUseOnlyTheDirectHostAndPreserveBackendCompatibilityBeforeLearning(): Unit = runBlocking {
        val prefs = Saved(mapOf(
            "agent_defaults.local.local.codex" to """{"mode":"full-access"}""",
            "agent_defaults.ssh.pc.codex" to """{"model":"model","mode":"auto","effort":"max"}""",
            "agent_defaults.ssh.pc.claude" to """{"model":"old","mode":"plan","effort":"old"}""",
            "agent_defaults.ssh.pc.custom" to """{"learned":true,"model":"custom","effort":"high","images":true}""",
            "agent_defaults.ssh.pc.acp:pi" to """{"model":"dsh-go-plan","effort":"mid"}""",
            "agent_defaults.ssh.pc.acp:agy" to """{"model":"agy","effort":"low"}""",
            "agent_defaults.ssh.pc.acp:opencode" to """{"model":"open","effort":"x"}""",
            "agent_defaults.ssh.pc.broken" to "invalid",
        ), mapOf("agent_disabled.local.local" to listOf("claude")))
        val channel = SyncChannel()
        syncHivePreferences(prefs, "ssh.pc", channel, listOf(
            "codex", "claude", "custom", "acp:pi", "acp:agy", "acp:opencode", "broken", "dsh",
            "codex@neighbour", "acp:gemini", "codex",
        )) { true }
        assertEquals("peer-defaults", channel.calls.single().first)
        assertEquals(Json.parseToJsonElement("""
            {"defaults":{
                "codex":{"model":"model","mode":"auto"},"claude":{"mode":"plan"},
                "custom":{"model":"custom","effort":"high"},"acp:pi":{"model":"dsh-go-plan","effort":"mid"},
                "acp:agy":{"model":"agy","effort":"low"},"acp:opencode":{"model":"open"},"dsh":{}
            }}
        """), channel.calls.single().second)
    }

    @Test
    fun availabilityMigratesEvenWithoutAgentsOrPeerDefaultsSupportAndOnlyIfSaved(): Unit = runBlocking {
        val prefs = Saved(lists = mapOf(
            "agent_disabled.local.local" to listOf("codex", "claude", "codex"),
            "agent_disabled.computer.pc" to emptyList(),
        ))
        val channel = SyncChannel { if (it == "peer-defaults") throw DshRemoteException("agent-backends/unsupported", "") }
        syncHivePreferences(prefs, "local.local", channel, listOf("codex")) { true }
        syncHivePreferences(prefs, "computer.pc", channel, emptyList()) { true }
        syncHivePreferences(prefs, "ssh.pc", channel, emptyList()) { true }
        assertEquals(listOf("peer-defaults", "hive-availability", "hive-availability"), channel.calls.map { it.first })
        assertEquals(Json.parseToJsonElement("""{"initial":["claude","codex"]}"""), channel.calls[1].second)
        assertEquals(Json.parseToJsonElement("""{"initial":[]}"""), channel.calls.last().second)
    }

    @Test
    fun staleOrCancelledSyncCannotIssueAnotherRequest(): Unit = runBlocking {
        val prefs = Saved(lists = mapOf("agent_disabled.local.local" to listOf("codex")))
        var current = true
        val stale = SyncChannel { current = false }
        syncHivePreferences(prefs, "local.local", stale, listOf("dsh")) { current }
        syncHivePreferences(prefs, "local.local", stale, listOf("dsh")) { current }
        assertEquals("peer-defaults", stale.calls.single().first)
        val cancelled = SyncChannel { throw CancellationException() }
        val result = runCatching {
            syncHivePreferences(prefs, "local.local", cancelled, listOf("dsh")) { true }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals("peer-defaults", cancelled.calls.single().first)
    }

    @Test
    fun roomAndPickerUseAgentNamesWithoutReplacingPersonalMemberNames() {
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"phone","agents":[{"id":"dsh","label":"DSH, the DeepSeek agent of this host"},
                {"id":"codex","label":"Codex CLI"},{"id":"other","label":"Helper"}]}
        """).jsonObject)
        assertEquals(listOf("DSH", "Codex", "Helper"), host.candidates(emptySet()).values.toList())
        val seat = HiveRoomSeat("s", "claude", "phone", "Claude Code", "Reader")
        assertEquals("Reader", seat.displayName)
        assertEquals("Claude", seat.copy(name = "").displayName)
    }

    @Test
    fun rosterPreferencesAreScopedToAuthenticatedDevicesNotRepeatedBackendNames() {
        val candidates = listOf("phone", "pc", "neighbour").map { HiveCandidate(it, "codex") }
        val prefs = Saved(mapOf(
            "agent_defaults.local.local.codex" to """{"mode":"read-only"}""",
            "agent_defaults.ssh.box.codex" to """{"mode":"auto"}""",
            "agent_defaults.local.local.dsh" to """{"mode":"danger-full-access"}""",
        ), mapOf("agent_disabled.ssh.box" to listOf("codex")))
        val saved = readHiveRoomPreferences(
            prefs, mapOf("phone" to "local.local", "pc" to "ssh.box"),
            candidates.toSet() + HiveCandidate("phone", "dsh"),
        )
        assertEquals(mapOf(candidates[0] to "read-only", candidates[1] to "auto"), saved.modes)
        assertEquals(setOf(candidates[1]), saved.disabled)
    }

    @Test
    fun onlyExplicitOneTimePermissionOptionsCanBeBatched() {
        val always = HiveAskOption("save", "Save", "allow-always")
        val once = HiveAskOption("yes", "OK", "allow_once")
        val ask = HiveHostAsk("a", "permission", "Read?", null, listOf(always, once), false)
        assertEquals(once, ask.allowOnce)
        assertNull(ask.copy(kind = "question").allowOnce)
        assertNull(ask.copy(options = listOf(always)).allowOnce)
        assertNull(ask.copy(options = listOf(always.copy(kind = "allow"))).allowOnce)
        assertNull(ask.copy(options = listOf(once.copy(id = ""))).allowOnce)
    }

    @Test
    fun toolStatusUsesSharedLabelsBasenamesRetriesAndStillPrecedence() {
        val s = L10n.of(L10nLocale.En)
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"phone","sessions":[
                {"key":"dsh/a","doing":{"name":"edit","args":{"path":"C:/work/only.kt"}}},
                {"key":"dsh/b","doing":{"name":"peer.retry","args":{"attempt":2,"limit":5}}}
            ]}
        """).jsonObject)
        val first = host.sessions.first()
        assertTrue(s.hiveNowText(first)!!.endsWith(" only.kt"))
        assertFalse(s.hiveNowText(first)!!.contains("C:/work"))
        val args = Json.parseToJsonElement("""{"argv":["cat","a__b c"]}""").jsonObject
        val shell = first.copy(doing = HiveHostDoing("exec_command", args, "truncated title"))
        assertTrue(s.hiveNowText(shell)!!.endsWith(" cat 'a__b c'"))
        assertTrue(s.hiveNowText(host.sessions.last())!!.endsWith(" 2/5"))
        assertEquals(s.hiveStill(2), s.hiveNowText(first.copy(still = 1L), now = 120_001L))
    }

    @Test
    fun overviewKeepsIdleAgentsAndBusyHiddenOnesAndMergesReadOnlyCopiesForReplay() {
        val log = HiveRoomLog().apply {
            know(record("""{"id":"1","at":[1],"time":10,"say":"start","by":"you","open":{"title":"Work"}}"""))
        }
        val replica = HiveRoomLog().apply {
            know(log.all.first())
            know(record("""{"id":"2","at":[2],"time":20,"say":"progress","by":"s"}"""))
        }
        val peer = HiveHostView.empty.copy(id = "b", rooms = mapOf("work" to replica, "elsewhere" to log))
        val owner = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"a","agents":[{"id":"codex"},{"id":"dsh"},{"id":"other"}],
            "sessions":[{"key":"codex/open","busy":true},{"key":"codex/idle"}]}
        """).jsonObject, rooms = mapOf("work" to log), neighbours = listOf(peer))
        val display = owner.withNeighbourRooms()
        val disabled = setOf("codex", "other")
        val live = display.overview(disabled)
        assertEquals(listOf("dsh", "codex"), live.members.map { it.agent })
        assertEquals("codex/open", live.members.last().session?.key)
        assertEquals(2, live.rooms.getValue("work").records.size)
        assertEquals("progress", live.activity.first().text)
        val replay = display.overview(disabled, until = 15)
        assertTrue(replay.members.none { it.session != null })
        assertEquals(1, replay.rooms.getValue("work").records.size)
        assertTrue("elsewhere" in replay.rooms)
        assertFalse("elsewhere" in owner.rooms)
        assertEquals(1, owner.rooms.getValue("work").size)
    }

    @Test
    fun roomFailoverRequiresTheSameOpeningAndRecipientOnTheDestination() {
        val original = seatHost(node = "desk")
        val room = original.rooms.getValue("r")
        val visit = HiveVisit()
        visit.showing("r", original.id, room.view())
        val from = visit.editor(original.id)
        from.drafts["r"] = "do not broadcast"
        from.recipients["r"] = "s"
        val other = HiveRoomLog().apply {
            know(record("""{"id":"different","at":[1],"open":{"title":"Review"}}"""))
            know(record("""{"id":"member","at":[2],"seat":{"id":"s","node":"desk","agent":"codex"}}"""))
        }
        val destination = original.copy(id = "desk")
        assertFalse(visit.follow("r", destination.copy(rooms = emptyMap())))
        assertFalse(visit.follow("r", destination.copy(rooms = mapOf("r" to other))))
        assertFalse(visit.follow("r", seatHost(node = "unrelated").copy(id = "desk")))
        assertFalse(visit.follow("r", seatHost(agent = "dsh", node = "desk").copy(id = "desk")))
        assertTrue(visit.editor("desk").drafts.isEmpty())
        assertTrue(visit.follow("r", destination))
        assertTrue(from.drafts.isEmpty())
        assertTrue(from.recipients.isEmpty())
        assertEquals("do not broadcast", visit.editor("desk").drafts["r"])
        assertEquals("s", visit.editor("desk").recipients["r"])
    }

    @Test
    fun dormantSeatOnlyFollowsAnExplicitlyCreatedSessionOnItsOwnDirectHost() {
        val room = HiveRoomLog().apply {
            know(record("""{"id":"o","at":[1],"time":10,"open":{"title":"Work"}}"""))
            know(record("""{"id":"s","at":[2],"time":11,"seat":{"id":"seat","node":"h","agent":"codex"}}"""))
        }
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"h","agents":[{"id":"codex","label":"Codex"}],"sessions":[{"key":"codex/history"}]}
        """).jsonObject, rooms = mapOf("r" to room))
        val move = HiveTransfer("computer.test", "h", "codex", null, "r", "seat", "r")
        assertTrue(move.canStart(host))
        assertFalse(move.canStart(host, setOf("codex")))
        assertFalse(move.canStart(host.copy(id = "elsewhere")))
        assertFalse(move.canStart(host.copy(rooms = emptyMap())))
        val live = host.sessions.single().copy(room = "r", seat = "seat")
        assertFalse(move.canStart(host.copy(sessions = listOf(live))))
        assertFalse(move.canStart(host.copy(sessions = listOf(live, live))))

        val log = HivePrivateLog()
        for (stale in listOf("dsh/new", "codex/history", "codex/")) {
            log.enterFresh(host, move)
            assertFalse(log.bindFresh(stale))
            assertNull(log.pendingAgent)
            assertFalse(log.bindFresh("codex/new"))
        }
        log.enterFresh(host, move)
        val old = log.visitId
        assertEquals("codex", log.pendingAgent)
        log.leave()
        assertFalse(log.bindFresh("codex/new"))
        log.enterFresh(host, move)
        assertTrue(old != log.visitId)
        val key = "codex/new"
        val items = listOf(UserChatItem(20, 20L, "text", emptyList(), emptyList(), "local"),
            AssistantChatItem("a", "answer", "", time = 25L))
        log.sent(key, "local", "not bound")
        log.update(key, items, false, false)
        assertTrue(log.lines(host, "r", room.view()).isEmpty())
        val visit = log.visitId
        assertTrue(log.bindFresh(key))
        assertEquals(visit, log.visitId)
        assertEquals(key, log.activeKey)
        assertNull(log.pendingAgent)
        assertFalse(log.bindFresh("codex/other"))
        log.sent(key, "local", "prompt")
        val tail = checkNotNull(log.dismiss(key))
        assertNull(log.activeKey)
        assertFalse(tail.take(items, false, false))
        val expected = listOf("prompt", "answer")
        assertEquals(expected, log.lines(host, "r", room.view()).map { it.text })
        assertTrue(log.lines(host, "other", room.view()).isEmpty())
        val awake = host.copy(sessions = listOf(live))
        assertEquals(expected, log.lines(awake, "r", room.view()).map { it.text })
        val holder = host.copy(id = "other", neighbours = listOf(awake))
        assertTrue(log.lines(holder, "r", room.view()).isEmpty())
        assertEquals(expected, log.lines(holder, "r", room.view(), setOf("h")).map { it.text })
        val unrelated = HiveRoomLog().apply {
            know(record("""{"id":"not-ours","at":[1],"time":10,"open":{"title":"Work"}}"""))
            know(record("""{"id":"s","at":[2],"time":11,"seat":{"id":"seat","node":"h","agent":"codex"}}"""))
        }
        assertTrue(log.lines(holder, "r", unrelated.view(), setOf("h")).isEmpty())
        assertTrue(log.lines(holder.copy(neighbours = listOf(awake.copy(rooms = emptyMap()))),
            "r", room.view(), setOf("h")).isEmpty())
    }

    @Test
    fun privateRoomEchoRequiresTheDirectMemberAnExactNewLocalPromptAndItsFinishedReply() {
        val room = HiveRoomLog().apply {
            know(record("""{"id":"o","at":[1],"time":10,"open":{"title":"Work"}}"""))
            know(record("""{"id":"s","at":[2],"time":11,"seat":{"id":"seat","node":"h","agent":"codex"}}"""))
        }
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"h","sessions":[{"key":"codex/live","room":"r","seat":"seat"}]}
        """).jsonObject, rooms = mapOf("r" to room))
        val log = HivePrivateLog()
        val member = host.sessions.single()
        val key = member.key
        val user = UserChatItem(20, 20L, "visible and internal annotations", emptyList(), emptyList(), "local")
        val reply = AssistantChatItem("a", "answer", "", time = 25L)
        val exchange = listOf(user, reply)
        fun rows() = log.lines(host, "r", room.view())
        log.enter(host, member)
        log.update(key, exchange, false, false)
        log.sent("codex/other", "local", "not ours")
        log.update(key, exchange, false, false)
        assertTrue(rows().isEmpty())
        log.sent(key, "bad", "injected")
        log.update(key, listOf(UserChatItem(1, 22L, "bad", emptyList(), emptyList(), "bad", "injected")),
            false, false)
        log.sent(key, "local", "visible")
        assertTrue(rows().isEmpty())
        log.update(key, exchange, true, false)
        assertEquals(listOf("visible"), rows().map { it.text })
        log.update(key, exchange, false, true)
        log.update(key, listOf(user, AssistantChatItem("a", "partial", "", interrupted = true)), false, false)
        assertEquals(1, rows().size)
        log.update(key, exchange, false, false)
        log.update(key, exchange, false, false)
        assertEquals(listOf("visible", "answer"), rows().map { it.text })
        assertTrue(rows().all { it.privateChat })
        assertTrue(log.lines(host.copy(id = "other"), "r", room.view()).isEmpty())
        assertTrue(log.lines(host, "other", room.view()).isEmpty())
        assertEquals(2, room.size)
        assertTrue(room.view().lines(host, "r").isEmpty())
        log.leave()
        log.sent(key, "after", "after")
        log.update(key, listOf(UserChatItem(3, 40L, "after", emptyList(), emptyList(), "after")), false, false)
        assertEquals(2, rows().size)
        log.clear()
        assertTrue(rows().isEmpty())
    }

    @Test
    fun missingAgentTimestampsKeepBothSidesOfAnAcceptedPrivateExchange() {
        val room = HiveRoomLog().apply {
            know(record("""{"id":"o","at":[1],"time":10,"open":{"title":"Work"}}"""))
            know(record("""{"id":"s","at":[2],"time":11,"seat":{"id":"seat","node":"h","agent":"codex"}}"""))
        }
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"h","sessions":[{"key":"codex/live","room":"r","seat":"seat"}]}
        """).jsonObject, rooms = mapOf("r" to room))
        val log = HivePrivateLog()
        val member = host.sessions.single()
        log.enter(host, member)
        log.sent(member.key, "local", "hello-seat")
        val prompt = UserChatItem(1, 0L, "hello-seat", emptyList(), emptyList(), "local")
        val reply = AssistantChatItem("reply", "received", "", time = 0L)
        log.update(member.key, listOf(prompt, reply), false, false)
        val lines = log.lines(host, "r", room.view())
        assertEquals(listOf("hello-seat", "received"), lines.map { it.text })
        assertTrue(lines.all { it.time > 10 && it.privateChat })
        assertTrue(room.view().lines(host, "r").isEmpty())
    }

    @Test
    fun dismissedVisitOnlyFinishesTheAcceptedTurnAndTransferRechecksIdentity() {
        val room = HiveRoomLog().apply {
            know(record("""{"id":"o","at":[1],"time":10,"open":{"title":"Work"}}"""))
            know(record("""{"id":"s","at":[2],"time":11,"seat":{"id":"seat","node":"h","agent":"codex"}}"""))
        }
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"h","sessions":[{"key":"codex/live","room":"r","seat":"seat"}]}
        """).jsonObject, rooms = mapOf("r" to room))
        val member = host.sessions.single()
        val transfer = HiveTransfer("computer.test", "h", "codex", member.key, "r", "seat", "r")
        assertEquals(member, transfer.resolve(host))
        assertNull(transfer.resolve(host.copy(id = "different")))
        assertNull(transfer.resolve(host.copy(sessions = listOf(member.copy(seat = "new")))))
        assertNull(transfer.resolve(host.copy(sessions = listOf(member, member))))
        assertNull(transfer.resolve(host.copy(rooms = emptyMap())))
        val user = UserChatItem(20, 20L, "prompt", emptyList(), emptyList(), "before")
        val later = UserChatItem(21, 21L, "another", emptyList(), emptyList(), "after")
        val reply = AssistantChatItem("a", "done", "", time = 25L)
        val log = HivePrivateLog()
        log.enter(host, member)
        log.sent(member.key, "before", "prompt")
        val tail = checkNotNull(log.dismiss(member.key))
        log.sent(member.key, "after", "another")
        assertTrue(tail.take(listOf(user), true, false))
        assertFalse(tail.take(listOf(user, reply), false, false))
        assertFalse(tail.take(listOf(user, later, reply), false, false))
        assertEquals(listOf("prompt", "done"), log.lines(host, "r", room.view()).map { it.text })
        log.enter(host, member)
        log.sent(member.key, "after", "another")
        tail.close()
        assertTrue(log.waitingFor(member.key))
        val pending = checkNotNull(log.dismiss(member.key))
        log.clear()
        assertFalse(pending.take(listOf(later, reply), false, false))
        assertTrue(log.lines(host, "r", room.view()).isEmpty())
    }

    @Test
    fun timelineKeepsQuotesAndDirectTalkLocalToCurrentRoomAndSkipsCompletedClaims() {
        val log = HiveRoomLog()
        fun insert(body: String) { log.know(record(body)) }
        insert("""{"id":"o","at":[1],"time":10,"by":"you","open":{"title":"Plan"},"say":"Start"}""")
        insert("""{"id":"s","at":[2],"time":11,"seat":{"id":"s","node":"phone","agent":"codex"}}""")
        insert("""{"id":"d","at":[3],"time":11,"seat":{"id":"d","node":"phone","agent":"dsh"}}""")
        insert("""{"id":"a","at":[4],"time":12,"by":"s","say":"Question","to":["d"],"kind":"ask","ask":"q"}""")
        insert("""{"id":"b","at":[5],"time":13,"by":"d","say":"Answer","to":["s"],"ask":"q"}""")
        insert("""{"id":"add","at":[6],"time":14,"by":"s","add":{"id":"t","title":"Write"}}""")
        insert("""{"id":"claim","at":[7],"time":15,"by":"s","task":"t","on":"add","change":{"state":"doing","who":"s"}}""")
        insert("""{"id":"done","at":[8],"time":16,"by":"s","task":"t","on":"claim","change":{"state":"done","result":"OK"}}""")
        val exchange = HiveHostTalk(12, "codex/live", "dsh/live", "note", "visible", null)
        val host = HiveHostView.fromJson(Json.parseToJsonElement("""
            {"id":"phone","sessions":[
                {"key":"codex/live","seat":"s","room":"r"},
                {"key":"dsh/live","seat":"d","room":"r"},
                {"key":"dsh/other","seat":"d","room":"other"}
            ]}
        """).jsonObject, rooms = mapOf("r" to log), talk = listOf(exchange, exchange,
            exchange.copy(time = 9, text = "before"), exchange.copy(to = "dsh/other", text = "outside")))
        val rows = log.view().lines(host, "r")
        assertEquals("visible", rows.single { it.memberChat }.text)
        assertEquals("Question", rows.single { it.id == "b" }.quote)
        assertEquals("done", rows.last().event)
        assertTrue(rows.none { it.id == "claim" })
        assertEquals(8, log.size)
        assertEquals("Headline", hiveHeadline("\n## **Headline**\nbody"))
    }

    @Test
    fun newRoomDefaultsToThreeOnTheLargestAvailableDeviceAndTheCurrentWorkspace() {
        val desk = HiveHostView.empty.copy(id = "desk", agents = listOf("a", "b", "c", "d").map { HiveHostAgent(it, it) })
        val phone = HiveHostView.empty.copy(id = "phone", agents = listOf(HiveHostAgent("dsh", "DSH")),
            neighbours = listOf(desk))
        val initial = phone.initialSetup(emptySet(), "/work")
        assertEquals(listOf("a@desk", "b@desk", "c@desk"), initial.seats.map { it.candidate.address(phone.id) })
        assertEquals("/work", initial.cwd)
        assertEquals(listOf(HiveCandidate("desk", "a")), initial.starters)
        assertTrue(initial.seats.none { it.riskAccepted || skipsHiveApproval(it.mode) })
        assertEquals("dsh", phone.copy(neighbours = emptyList()).initialSetup(emptySet(), null).seats.single().candidate.agent)
    }

    @Test
    fun newRoomRosterHonoursHostOverridesAndExcludesIndirectOrDuplicateIds() {
        val roster = listOf("dsh", "codex", "other", "other", "agent@peer").map { HiveHostAgent(it, it) }
        val view = HiveHostView.empty.copy(agents = roster)
        assertEquals(listOf("dsh", "other"), view.roomCandidates(setOf("dsh", "codex")).map { it.id })
        val explicit = view.copy(hasAvailability = true, disabled = setOf("other"))
        assertEquals(listOf("dsh", "codex"), explicit.roomCandidates(setOf("codex")).map { it.id })
    }

    @Test
    fun roomLogMaterializesSeatsModesBranchingTasksFilesAndSettledState() {
        val log = HiveRoomLog()
        val rOpen = record(
            """{"id":"r1","at":[1],"time":100,"by":"you","open":{"title":"Release","cwd":"/repo","each":false},"say":"Ship it","files":[{"id":"f1","name":"spec.png","mediaType":"image/png","size":42,"width":10,"height":20,"host":"host-a"},{"id":"f2","name":"other.txt","host":"host-b"}]}""",
        )
        assertTrue(log.know(rOpen))
        assertFalse(log.know(rOpen)) // deduplicated by id
        assertTrue(rOpen.files[0].here)
        assertFalse(rOpen.files[1].here)

        log.know(record("""{"id":"r2","at":[2],"time":110,"by":"host","seat":{"id":"s1","agent":"codex","node":"n1","label":"Codex","name":"Blueberry","mode":"ask"}}"""))
        log.know(record("""{"id":"r3","at":[3],"time":120,"by":"host","seatMode":{"seat":"s1","mode":"auto"}}"""))
        log.know(record("""{"id":"r4","at":[4],"time":130,"by":"s1","add":{"id":"t1","title":"Build","steps":["a","b","c"],"needs":[]}}"""))
        // Branch A (longer but not done)
        log.know(record("""{"id":"r5","at":[5],"time":140,"by":"s1","on":"r4","change":{"state":"doing","who":"s1","step":1}}"""))
        log.know(record("""{"id":"r6","at":[6],"time":150,"by":"s1","on":"r5","change":{"state":"need","question":"Deploy?","options":["Yes","No"]}}"""))
        // Branch B (shorter but done -> wins!)
        log.know(record("""{"id":"r7","at":[7],"time":160,"by":"s1","on":"r4","change":{"state":"done","result":"Built ok","made":[{"path":"out.apk","size":1024,"host":"host-a"}]}}"""))
        val firstFinish = log.view(hostId = { "host-a" }).tasks.getValue("t1")
        assertEquals("Built ok", firstFinish.result)
        assertTrue(firstFinish.made.single().here)
        // Once both branches are done, Dart chooses the longer path and keeps the other finish.
        log.know(record("""{"id":"r8","at":[8],"time":170,"by":"s2","on":"r6","change":{"state":"done","result":"Alt ok"}}"""))

        val midView = log.view(until = 150)
        assertEquals(HiveRoomTaskState.Need, midView.tasks.getValue("t1").state)
        assertEquals("Deploy?", midView.tasks.getValue("t1").question)
        assertEquals("s1", midView.held("s1")?.who)

        val now = log.view(hostId = { "host-a" })
        assertEquals("Release", now.title)
        assertEquals("auto", now.seats.getValue("s1").mode)
        assertEquals("Blueberry", now.seats.getValue("s1").displayName)
        val task = now.tasks.getValue("t1")
        assertEquals(HiveRoomTaskState.Done, task.state)
        assertEquals("Alt ok", task.result)
        assertEquals(1f, task.progress, 0.0001f)
        assertTrue(task.made.isEmpty())
        assertEquals(listOf(HiveRoomOtherResult("s1", "Built ok")), task.others)
        assertFalse(now.allFinished)
        assertFalse(now.settled)

        log.know(record("""{"id":"r9","at":[9],"time":180,"by":"s1","finished":1}"""))
        assertTrue(log.view().allFinished)
        assertFalse(log.view().settled)

        log.know(record("""{"id":"r10","at":[10],"time":190,"by":"s1","to":["you"],"say":"All done"}"""))
        assertTrue(log.view().settled)

        val extra = HiveRoomLog()
        extra.know(record("""{"id":"r11","at":[11],"time":200,"by":"you","paused":true}"""))
        val merged = HiveRoomLog.merged(listOf(log, extra))
        assertTrue(merged.view().paused)
        assertEquals(11, merged.size)
    }

    @Test
    fun hostViewFromJsonFiltersRetiredAgentsSortsRoomsAndBuildsCanvasState() {
        val olderRoom = HiveRoomLog().apply {
            know(record("""{"id":"o1","at":[1],"time":100,"by":"you","open":{"title":"Old"},"say":"hi"}"""))
        }
        val newerRoom = HiveRoomLog().apply {
            know(record("""{"id":"n1","at":[1],"time":500,"by":"you","open":{"title":"Active"},"say":"go"}"""))
            know(record("""{"id":"n2","at":[2],"time":510,"by":"s1","add":{"id":"t1","title":"Check","steps":["1","2"]}}"""))
            know(record("""{"id":"n3","at":[3],"time":520,"by":"s1","on":"n2","change":{"state":"doing","who":"s1","step":1}}"""))
        }
        val here = Json.parseToJsonElement(
            """
            {
              "id": "host-a",
              "name": "Phone",
              "phone": true,
              "disabled": ["acp:codex"],
              "agents": [
                {"id": "acp:gemini", "label": "Retired"},
                {"id": "dsh", "label": "DSH"}
              ],
              "files": {"maxFiles": 4, "maxFileBytes": 1000, "maxMessageBytes": 2000},
              "sessions": [
                {
                  "key": "dsh/1",
                  "agent": "dsh",
                  "label": "Lemon",
                  "title": "Main",
                  "cwd": "/repo",
                  "busy": true,
                  "waiting": true,
                  "room": "room-new",
                  "seat": "s1",
                  "asks": [
                    {
                      "id": "ask-1",
                      "kind": "permission",
                      "title": "Run tests",
                      "text": "pytest",
                      "free": true,
                      "options": [{"id": "allow", "label": "Allow", "kind": "allow-once"}]
                    }
                  ],
                  "doing": {"name": "bash", "args": {"command": "ls"}, "title": "List files"}
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val peer = HiveHostView.fromJson(
            Json.parseToJsonElement("""{"id":"host-b","name":"Desktop","sessions":[{"key":"dsh/2","label":"Pear","busy":false}]}""").jsonObject,
        )
        val host = HiveHostView.fromJson(
            here = here,
            rooms = mapOf("room-old" to olderRoom, "room-new" to newerRoom),
            neighbours = listOf(peer),
        )

        assertEquals(listOf(HiveHostAgent("dsh", "DSH")), host.agents)
        assertTrue(host.isPhone)
        assertTrue(host.hasAvailability)
        assertEquals(setOf("acp:codex"), host.disabled)
        assertEquals(4, host.attachments?.maxFiles)
        assertEquals(listOf("room-new", "room-old"), host.rooms.keys.toList())

        val summaries = host.roomSummaries()
        assertEquals("Active", summaries.first().title)
        assertEquals(1, summaries.first().activeTaskCount)

        val canvas = host.toCanvasState(selectedRoomId = "room-new", selectedCellId = "dsh/1")
        assertEquals(2, canvas.devices.size)
        assertEquals(1, canvas.links.size)
        assertTrue(canvas.links.single().active)
        val cell = canvas.cells.first { it.id == "dsh/1" }
        assertEquals(HiveCellStatus.Waiting, cell.status)
        assertEquals(0.5f, cell.progress, 0.0001f)

        val talk = HiveHostView.parseTalk(
            Json.parseToJsonElement("""{"time":12,"from":"dsh/1","to":"dsh/2","kind":"ask","text":"ping","ask":"a1"}"""),
        )
        assertNotNull(talk)
        assertNull(HiveHostView.parseTalk(Json.parseToJsonElement("""{"from":"only"}""")))

        for (locale in L10nLocale.entries) {
            val labels = hiveCanvasLabels(L10n.of(locale))
            assertTrue(labels.emptyTitle.isNotBlank())
            assertTrue(labels.canvasDescription.isNotBlank())
            for (status in HiveCellStatus.entries) {
                assertTrue(labels.statusLabel(status).isNotBlank())
            }
        }
    }
}
