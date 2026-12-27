package io.github.kouzakiumi.dsh_pocket.hive

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class HiveSeatControlsTest {
    private val here = HiveCandidate("phone", "codex")
    private val far = HiveCandidate("desk", "codex")
    private val dsh = HiveCandidate("phone", "dsh")
    private val host = HiveHostView.empty.copy(
        id = "phone", agents = listOf(HiveHostAgent("dsh", "DSH"), HiveHostAgent("codex", "Codex")),
        neighbours = listOf(HiveHostView.empty.copy(id = "desk", agents = listOf(HiveHostAgent("codex", "Codex")))),
    )

    @Test
    fun choicesUseHostQualifiedAddressesAndKeepStarterOrderWhenRemovingSeats() {
        val plan = HiveRoomSetup().toggle(far).toggle(here).toggle(dsh)
            .startWith(dsh).startWith(here).startWith(far)
        assertEquals(listOf("codex@desk", "codex", "dsh"), plan.seats.map { it.candidate.address(host.id) })
        assertEquals(listOf("auto", "auto", "default"), plan.seats.map { it.mode })
        assertEquals(listOf(here, dsh), plan.starters)
        assertEquals(listOf(dsh), plan.toggle(here).starters)
        assertEquals(listOf(dsh), plan.toggle(here).startWith(dsh).starters)
        assertTrue(plan.copy(each = true).starters.isEmpty())
        assertTrue(plan.copy(each = true).toggle(here).toggle(far).separate)
        val paths = plan.copy(folders = mapOf("desk" to "/work"))
        assertTrue(paths.validFor(host, emptySet(), false))
        assertTrue(paths.toggle(far).folders.isEmpty())
        assertFalse(paths.validFor(host.copy(neighbours = emptyList()), emptySet(), false))
        assertFalse(paths.validFor(host, setOf("codex"), false))
        assertTrue(paths.validFor(host.copy(hasAvailability = true), setOf("codex"), false))
        assertFalse(paths.validFor(host.copy(disabled = setOf("codex")), emptySet(), false))
    }

    @Test
    fun fullAccessRequiresFreshConsentAndARealLocalDshSeat() {
        fun valid(pick: HiveSeatPick, local: Boolean = false) =
            HiveRoomSetup(listOf(pick)).validFor(host, emptySet(), local)
        val full = HiveSeatPick(dsh, "danger-full-access")
        assertFalse(valid(full, true))
        assertFalse(valid(full.copy(riskAccepted = true)))
        assertTrue(valid(full.copy(riskAccepted = true), true))
        val bypass = HiveSeatPick(here, "full-access")
        assertFalse(valid(bypass))
        assertTrue(valid(bypass.copy(riskAccepted = true)))
        val reselected = HiveRoomSetup(listOf(bypass.copy(riskAccepted = true))).toggle(here).toggle(here)
        assertEquals(HiveSeatPick(here), reselected.seats.single())
        assertFalse(valid(HiveSeatPick(here, "unknown", true)))
        assertFalse("danger-full-access" in hiveModes("dsh", false, listOf(AgentOption("danger-full-access", "unsafe"))))
        assertEquals(listOf("default"), hiveModes("acp:perch", false))
        assertTrue(skipsHiveApproval("take_the_wheel"))
        assertTrue(skipsHiveApproval("full_access"))
    }

    @Test
    fun rosterRemovalCannotRedirectRequestsOrKeepLocalPrivilegesAcrossDevices() {
        val sibling = host.neighbours.single()
        val duplicates = host.copy(neighbours = listOf(sibling, sibling, sibling.copy(id = host.id)))
        assertEquals(setOf(dsh, here), duplicates.candidates(emptySet()).keys)
        val plan = HiveRoomSetup(listOf(HiveSeatPick(far), HiveSeatPick(dsh, "danger-full-access", true)))
        assertFalse(plan.validFor(host, emptySet(), true))
        val safe = plan.available(host.candidates(emptySet()).keys, "phone", true)
        assertEquals(HiveSeatPick(dsh), safe.seats.last())
        assertTrue(safe.validFor(host, emptySet(), true))
        val last = safe.copy(first = setOf(far), each = true).available(setOf(dsh), "phone", true)
        assertEquals(listOf(HiveSeatPick(dsh)), last.seats)
        assertTrue(last.separate)
        assertTrue(last.starters.isEmpty())
        assertEquals(listOf(dsh), last.copy(each = false).starters)
    }

    @Test
    fun directFirstDeviceOwnsAddressesButOnlyTheParticipatingActiveDeviceGetsAFolderOverride() {
        val plan = HiveRoomSetup(cwd = "/work").toggle(far).toggle(here).startWith(here)
        val desk = host.neighbours.single().copy(neighbours = listOf(host.copy(neighbours = emptyList())))
        val selected = plan.forHost(host.id, desk.id)
        assertEquals(mapOf(host.id to "/work"), selected.folders)
        assertEquals(listOf("codex", "codex@phone"), selected.starters.map { it.address(desk.id) })
        assertTrue(selected.validFor(desk, emptySet(), false))
        assertTrue(plan.toggle(here).forHost(host.id, desk.id).folders.isEmpty())
        assertTrue(plan.copy(cwd = "").forHost(host.id, desk.id).folders.isEmpty())
        assertTrue(plan.forHost(host.id, host.id).folders.isEmpty())
        assertTrue(runCatching { plan.forHost(host.id, "unrelated") }.isFailure)
        val localFirst = HiveRoomSetup(seats = listOf(HiveSeatPick(dsh, "danger-full-access", true), HiveSeatPick(far)))
        assertFalse(localFirst.validFor(desk, emptySet(), false))
        assertTrue(localFirst.validFor(desk, emptySet(), false, localOwner = "phone"))
        assertTrue(localFirst.forHost(desk.id, host.id).validFor(host, emptySet(), true))
    }

    @Test
    fun previousHostDefaultsNeverRestoreLocalDshFullAccessOrUnknownModes() {
        assertEquals("read-only", savedHiveMode("codex", """{"mode":"read-only"}"""))
        assertNull(savedHiveMode("dsh", """{"mode":"danger-full-access"}"""))
        assertNull(savedHiveMode("codex", """{"mode":"plan"}"""))
        assertNull(savedHiveMode("acp:agy", "corrupt"))
        assertNull(savedHiveMode("acp:agy", """{"mode":7}"""))
    }

    @Test
    fun invalidOrOverlongRoomArgumentsDoNotBecomePartialHostDefaults() {
        val setup = HiveRoomSetup().toggle(dsh)
        assertFalse(setup.copy(seats = setup.seats + setup.seats).validFor(host, emptySet(), false))
        assertFalse(setup.copy(title = "x".repeat(121)).validFor(host, emptySet(), false))
        assertFalse(setup.copy(cwd = "x".repeat(4097)).validFor(host, emptySet(), false))
        assertFalse(setup.copy(folders = mapOf("desk" to "/work")).validFor(host, emptySet(), false))
        val large = host.copy(agents = (1..17).map { HiveHostAgent("a$it", "A $it") })
        val picks = large.candidates(emptySet()).keys.map { HiveSeatPick(it) }
        assertFalse(HiveRoomSetup(picks).validFor(large, emptySet(), false))
        assertEquals(16, picks.fold(HiveRoomSetup()) { state, pick -> state.toggle(pick.candidate) }.seats.size)
    }

    @Test
    fun directSessionRequiresOneMatchingNodeRoomSeatAgentAndKey() {
        val view = seatHost()
        val original = view.sessions.single()
        val target = checkNotNull(view.seatTarget("r", "s"))
        assertEquals("codex/one", target.key)
        assertEquals(original, view.directSession(target))
        for (sessions in listOf(
            listOf(original.copy(room = "another")),
            listOf(original.copy(seat = "another")),
            listOf(original.copy(agent = "claude")),
            listOf(original.copy(key = "claude/one")),
            listOf(original.copy(key = "codex/")),
            listOf(original, original.copy(key = "codex/two")),
            listOf(original, original.copy(room = "second")),
            emptyList(),
        )) {
            assertNull(view.copy(sessions = sessions).seatTarget("r", "s")?.key)
        }
        assertNull(view.copy(id = "desk").seatTarget("r", "s")?.key)
        assertNull(view.seatTarget("other", "s"))
        assertTrue(view.toCanvasState("other").cells.isEmpty())
        val two = view.copy(neighbours = listOf(view.copy(id = "desk")))
        assertEquals(listOf("codex/one", "codex/one@desk"), two.toCanvasState("r").cells.map { it.id })
    }

    @Test
    fun offlineSeatKeepsRoomDeliveryWithoutGrantingManagementOrNewRoomAccess() {
        val host = seatHost(node = "desk")
        val view = host.rooms.getValue("r").view()
        val seat = view.seats.getValue("s")
        val target = HiveWorkTarget("phone", "r", task = "t", revision = "add")
        assertTrue(host.canReceiveInRoom(seat, setOf("codex")))
        assertTrue(target.accepts(host, setOf("codex"), "s"))
        assertFalse(host.canAddress(seat, emptySet()))
        assertTrue(host.candidates(emptySet()).keys.none { it.node == "desk" })
        assertFalse(host.canReceiveInRoom(seat.copy(node = ""), emptySet()))
        val disabled = host.copy(id = "desk", disabled = setOf("codex"))
        val connected = host.copy(neighbours = listOf(disabled))
        assertFalse(connected.canReceiveInRoom(seat, emptySet()))
        assertFalse(target.accepts(connected, emptySet(), "s"))
        assertFalse(host.copy(neighbours = listOf(disabled, disabled)).canReceiveInRoom(seat, emptySet()))
        assertTrue(view.away(host).isEmpty())
        val across = view.copy(seats = view.seats + ("home" to seat.copy(id = "home", node = "phone")))
        assertEquals(listOf(seat), across.away(host))
        assertTrue(across.away(connected).isEmpty())
        assertFalse(across.over)
        val done = across.copy(tasks = across.tasks.mapValues { it.value.copy(state = HiveRoomTaskState.Done) })
        assertTrue(done.over)
        assertFalse(done.allFinished)
    }

    @Test
    fun assignmentRequiresANonDisabledSeatAndTheSameTaskRevision() {
        val host = seatHost()
        val target = HiveWorkTarget("phone", "r", task = "t", revision = "add")
        assertTrue(target.accepts(host, emptySet(), "s"))
        assertFalse(target.accepts(host, emptySet(), null))
        assertFalse(target.accepts(host, setOf("codex"), "s"))
        assertFalse(target.copy(revision = "superseded").accepts(host, emptySet(), "s"))
        assertFalse(target.accepts(host.copy(id = "other"), emptySet(), "s"))
        assertTrue(HiveWorkTarget("phone", "r").accepts(host, emptySet(), null))
    }
}

internal fun seatHost(agent: String = "codex", node: String = "phone"): HiveHostView {
    val log = HiveRoomLog()
    for (raw in listOf(
        """{"id":"open","at":[1],"open":{"title":"Review"}}""",
        """{"id":"member","at":[2],"seat":{"id":"s","agent":"$agent","node":"$node","name":"Member"}}""",
        """{"id":"add","at":[3],"add":{"id":"t","title":"Check"}}""",
    )) log.know(checkNotNull(HiveRoomRecord.fromJson(Json.parseToJsonElement(raw))))
    return HiveHostView.fromJson(Json.parseToJsonElement(
        """{"id":"phone","sessions":[{"key":"$agent/one","agent":"$agent","seat":"s","room":"r","busy":true}]}""",
    ).jsonObject, rooms = mapOf("r" to log))
}
