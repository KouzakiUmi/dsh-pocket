package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.activityWaitingAnswer
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.agentLiveWaiting
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionProjections
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHomeShellModelTest {
    @Test fun mirroredDrawerReleasesUseTheSameSpringAndDoNotSnapOnFastLifts() {
        fun at(start: Float, target: Float, speed: Float, ms: Long): Float =
            TargetBasedAnimation(drawerSpring, Float.VectorConverter, start, target,
                initialVelocity = drawerReleaseVelocity(speed, target - start)).getValueFromNanos(ms * 1_000_000)
        for (speed in listOf(0f, 2f, 14f)) {
            for (ms in listOf(16L, 48L, 96L, 160L, 320L)) {
                assertEquals(at(.3f, 1f, speed, ms), 1f - at(.7f, 0f, -speed, ms), .001f)
            }
            assertTrue(at(.3f, 1f, speed, 48) in 0.31f..0.55f)
            assertTrue(at(.3f, 1f, speed, 320) > .95f)
        }
        assertTrue(at(.93f, 1f, 19f, 16) < .95f)
        assertEquals(0f, drawerReleaseVelocity(-1f, .6f), 0f)
    }

    // A Thursday.
    private val now = Instant.parse("2026-12-24T12:00:00Z")

    @Test fun agentHistoryMergesTheCurrentTurnAndUsesOnlyThisBackendAndFolderForOtherRows() {
        val source = ChatAgentDrawerSource(
            Any(), "claude", "/project/", L10n.of(L10nLocale.En), active = { true }, load = { emptyList() },
            onResume = {}, onNew = {}, current = AgentSessionSummary("here", "Updated", "/project", now),
            live = listOf(
                AgentLiveSession("claude/here", "claude", "here", "/project", "running"),
                AgentLiveSession("claude/busy", "claude", "busy", "/project", "requires-action"),
                AgentLiveSession("codex/idle", "codex", "idle", "/project", "running"),
            ),
        )
        val busy = AgentSessionSummary("busy", "Confirm", "/project", now.plusSeconds(5))
        val history = listOf(AgentSessionSummary("here", "Old", "/project", now.minusSeconds(5)),
            AgentSessionSummary("idle", "Idle", "/project/", now.minusSeconds(1)), busy,
            AgentSessionSummary("outside", "Elsewhere", "/project/sub", now),
            AgentSessionSummary("dup", "One", "/project"), AgentSessionSummary("dup", "Two", "/project"),
            AgentSessionSummary("", "Malformed", "/project"))
        val rows = agentDrawerRows(source, history)
        assertEquals(listOf("busy", "here", "idle"), rows.map { it.session.id })
        assertEquals(listOf(true, false, false), rows.map { it.running })
        assertEquals(listOf(source.strings.agentLiveWaiting, null, null), rows.map { it.pending })
        assertTrue(rows[0].session === busy)
        assertEquals(source.current, rows.single { it.current }.session)

        val new = source.copy(current = AgentSessionSummary("new", "", "/project"), running = true)
        assertEquals(AgentDrawerRow(checkNotNull(new.current), true, true), agentDrawerRows(new, history).first())
        val asking = new.copy(pending = source.strings.activityWaitingAnswer)
        assertEquals(source.strings.activityWaitingAnswer, agentDrawerRows(asking, history).first().pending)
        assertTrue(agentDrawerRows(new.copy(workspace = "/other"), history).isEmpty())
        assertTrue(agentDrawerRows(new.copy(workspace = null), history).any { it.session.id == "outside" })
    }

    @Test fun newChatInAConnectedDrawerCreatesOnceAndRejectsTheOldVisit() {
        var current = true
        var creates = 0
        val source = ChatAgentDrawerSource(Any(), "claude", "/project", L10n.of(L10nLocale.En),
            active = { true }, sameVisit = { current }, load = { emptyList() },
            current = AgentSessionSummary("one", "Current", "/project"),
            live = listOf(AgentLiveSession("claude/one", "claude", "one", "/project", "idle")),
            onResume = { error("unexpected resume") }, onNew = { creates++; current = false })
        val drawer = AgentDrawerList(source, AgentDrawerCache(), agentDrawerRows(source, emptyList()))
        assertTrue(drawer.startNew())
        assertTrue(!drawer.startNew())
        assertEquals(1, creates)
    }

    @Test fun aLiveRowBeforeTheFirstHistoryReplyCanOnlyOpenItsDisplayedProcess() {
        val running = AgentLiveSession("claude/one", "claude", "one", "/project", "running", title = "Work", instanceId = "i")
        val ambiguous = running.copy(key = "claude/many", sessionId = "many")
        val selected = mutableListOf<String?>()
        val source = ChatAgentDrawerSource(Any(), "claude", "/project/", L10n.of(L10nLocale.En),
            active = { true }, load = { error("still loading") }, onResume = { error("resume") }, onNew = { error("create") },
            onSelect = { _, _ -> error("unconfirmed saved address") },
            onAttachOnly = { selected.add(it.instanceId) },
            live = listOf(running, ambiguous, ambiguous.copy(instanceId = "j"),
                running.copy(key = "claude/two", sessionId = "two", cwd = "/project/other"),
                running.copy(key = "codex/three", sessionId = "three", backendId = "codex"),
                running.copy(key = "claude/four", sessionId = "four", status = "disposed")))
        val cache = AgentDrawerCache()
        val rows = agentDrawerRows(source, emptyList())
        val list = AgentDrawerList(source, cache, rows)
        assertTrue(rows.single().liveOnly === running)
        assertTrue(list.open(rows.single()))
        assertTrue(cache.page == null)
        val saved = listOf(AgentSessionSummary("one", "Saved", "/project"))
        cache.page = AgentDrawerPage(saved)
        assertTrue(!list.open(rows.single()))
        assertTrue(agentDrawerRows(source, saved).single().session === saved.single())
        assertEquals(listOf("i"), selected)
    }

    @Test fun drawerReadSurvivesVisitChangesButNeverPublishesAcrossRevisions() = kotlinx.coroutines.runBlocking {
        val saved = listOf(AgentSessionSummary("one", "Saved", "/project"))
        var reads = 0
        var saves = 0
        val source = ChatAgentDrawerSource(Any(), "claude", "/project", L10n.of(L10nLocale.En),
            active = { true }, sameVisit = { false }, load = { reads++; saved },
            onResume = {}, onNew = {}, saveSnapshot = { error("retired callback") })
        val current = source.copy(sameVisit = { true }, saveSnapshot = { saves++ })
        val cache = AgentDrawerCache()
        cache.read(source) { current }
        val page = checkNotNull(cache.page)
        cache.read(current)
        assertEquals(1, reads)
        assertEquals(1, saves)
        val next = current.copy(catalogRevision = 1)
        cache.refresh()
        cache.read(current.copy(load = { emptyList() })) { next }
        assertTrue(cache.page === page)
        assertEquals(1, saves)
        cache.read(next.copy(saveSnapshot = { throw java.io.IOException() }))
        assertTrue(cache.page === page && cache.failure == null && !cache.loading)
        assertEquals(2, reads)
    }

    @Test fun switchingUndatedSavedRowsDoesNotReorderOrInvalidateEquivalentRows() {
        val saved = listOf(AgentSessionSummary("one", "First", "/p"), AgentSessionSummary("two", "Second", "/p"))
        var opened = ""
        val source = ChatAgentDrawerSource(Any(), "claude", "/p", L10n.of(L10nLocale.En),
            active = { true }, load = { saved }, onResume = { opened = it.id }, onNew = {}, current = saved.last())
        val cache = AgentDrawerCache().apply { page = AgentDrawerPage(saved) }
        val rows = agentDrawerRows(source, saved)
        assertEquals(saved, rows.map { it.session })
        val list = AgentDrawerList(source, cache, rows)
        assertTrue(list.open(rows.first().copy(session = saved.first().copy())))
        assertEquals("one", opened)
        assertTrue(!list.open(rows.first().copy(session = saved.first().copy(cwd = "/other"))))
    }

    @Test fun openingADrawerRowUsesTheLatestDisplayedLiveRosterAndRejectsAnOldPage() {
        val saved = listOf(AgentSessionSummary("one", "Saved", "/project"))
        val live = AgentLiveSession("claude/one", "claude", "one", "/project", "running", instanceId = "new")
        val selected = mutableListOf<String?>()
        val source = ChatAgentDrawerSource(Any(), "claude", "/project", L10n.of(L10nLocale.En),
            active = { true }, load = { saved }, onResume = { error("stale fallback") }, onNew = { error("create") },
            onSelect = { row, shown ->
                assertTrue(row === saved.single())
                selected.add(shown.single().instanceId)
            }).copy(live = listOf(live))
        val cache = AgentDrawerCache().apply { page = AgentDrawerPage(saved) }
        val rows = agentDrawerRows(source, saved)
        val list = AgentDrawerList(source, cache, rows)
        assertTrue(list.open(rows.single()))
        cache.page = AgentDrawerPage(saved)
        assertTrue(!list.open(rows.single()))
        assertEquals(listOf("new"), selected)
    }

    @Test fun drawerTitlesDisambiguateBlankOrDuplicateLabelsWithoutChangingSessionAddresses() {
        val saved = listOf(AgentSessionSummary("one", " ", "/project", now),
            AgentSessionSummary("two", "", "/project", now))
        val source = ChatAgentDrawerSource(
            Any(), "claude", "/project", L10n.of(L10nLocale.En), active = { true }, load = { saved },
            onResume = {}, onNew = {},
            live = listOf(AgentLiveSession("claude/two", "claude", "two", "/other", "running")),
        )
        val rows = agentDrawerRows(source, saved)
        assertTrue(rows.all { !it.running && it.pending == null })
        assertTrue(rows[0].session === saved[0] && rows[1].session === saved[1])
        assertEquals(listOf("#1  Untitled", "#2  Untitled"),
            agentSessionTitles(rows.map { it.session.title }, "Untitled"))
        assertEquals(listOf("#2  A", "#3  A", "#1  A"), agentSessionTitles(listOf("A", " A ", "#1  A"), "Untitled"))
    }

    @Test fun flutterFoldersStayCompatibleAndUndoOnlyTouchesTheSelectedAssignments() {
        val layout = ChatFolderLayout.decode("""{"sort":"created","folders":[
            {"id":"a","name":" Work ","sessions":["s",42],"tint":0,"collapsed":true},
            {"id":"a","name":"duplicate"},{"id":"bad","name":" "},
            {"id":"b","name":"School","emoji":"📚","sessions":["t"],"tint":10}]}""")
        assertEquals(listOf("Work", "School"), layout.folders.map { it.name })
        assertEquals(0, layout.folders.first().tint)
        assertEquals(null, layout.folders.last().tint)
        assertEquals(layout, ChatFolderLayout.decode(layout.encode()))
        val ids = setOf("s", "t", "new")
        val before = layout.assignments(ids)
        val moved = layout.move(ids, "b").move(setOf("other"), "a")
        assertEquals(listOf("s", "t", "new"), moved.folders.last().sessions)
        val restored = moved.restore(before)
        assertEquals(before, restored.assignments(ids))
        assertEquals("a", restored.assignments(setOf("other"))["other"])
        assertTrue(restored.folders.first().collapsed)
        assertEquals("b", restored.reorder(1, 0).folders.first().id)
    }

    @Test fun collapseFollowsTheStatusFilterAndFolderMembershipUsesTheRealGroupAssignments() {
        val layout = ChatFolderLayout(listOf(
            ChatFolder("work", "Work", sessions = listOf("first", "child", "parent"), collapsed = true),
            ChatFolder("empty", "Empty"),
        ), created = true)
        val index = ChatFolderIndex(layout, listOf("pin", "parent")) { if (it == "child") "parent" else it }
        val rows = listOf(session("first"), session("parent").copy(running = true), session("child"),
            session("pin"), session("recent"))
        fun blocks(filter: ChatHomeFilter, scoped: Boolean = false) = rows.sections(
            "Untitled", now, ZoneOffset.UTC, "", listOf("pin", "parent"), filter, emptySet(), emptySet(),
            layout, index, collapse = { all ->
                if (all.any { it.sessionId == "child" }) all.filterNot { it.sessionId == "parent" } else all
            }, scoped = scoped, created = mapOf("recent" to now.minusSeconds(86400)),
            order = listOf("folders", "yesterday", "pinned"))
        val all = blocks(ChatHomeFilter.All)
        assertEquals(listOf("child", "first"), all.first().sessions.map { it.sessionId })
        assertEquals("empty", all[1].folder?.id)
        assertEquals(listOf("recent", "pin"), all.selectableIds().toList())
        assertEquals(3, blocks(ChatHomeFilter.All, scoped = true).size)
        assertEquals(setOf("parent"), blocks(ChatHomeFilter.Running).selectableIds())
        assertEquals(setOf("child", "parent"), index.folderTargets(setOf("child")))
        assertEquals(setOf("parent"), index.pinTargets(setOf("child")))
    }

    private fun session(
        id: String,
        at: String = "2026-12-24T10:00:00Z",
        title: String? = id,
        blank: Boolean = false,
        origin: String? = null,
    ) = SessionSummary(
        sessionId = id,
        updatedAt = Instant.parse(at),
        running = false,
        blank = blank,
        agentAvailable = true,
        origin = origin,
        projections = title?.let { SessionProjections(1, JsonObject(mapOf("title" to JsonPrimitive(it)))) }
            ?: SessionProjections.empty,
    )

    private fun groups(
        sessions: List<SessionSummary>,
        query: String = "",
        workspaces: List<Workspace> = emptyList(),
        workspaceId: String? = null,
        pinned: List<String> = emptyList(),
        archived: Set<String> = emptySet(),
        zone: ZoneId = ZoneOffset.UTC,
    ) = chatHomeGroups(sessions, "Untitled", now, zone, query, workspaces, workspaceId, pinned, archived)
        .map { group -> group.section to group.sessions.map { it.sessionId } }

    @Test fun hidesBlankSubagentArchivedAndDuplicateRows() {
        val rows = listOf(
            session("keep"),
            session("keep"),
            session("blank", blank = true),
            session("child", origin = "subagent"),
            session("archived"),
        )
        assertEquals(listOf(ChatHomeSection.Today to listOf("keep")), groups(rows, archived = setOf("archived")))
    }

    @Test fun pinnedComeFirstThenDaysNewestFirst() {
        val rows = listOf(
            session("older", "2026-12-20T10:00:00Z"),
            session("monday", "2026-12-21T10:00:00Z"),
            session("yesterday", "2026-12-23T10:00:00Z"),
            session("early", "2026-12-24T01:00:00Z"),
            session("late", "2026-12-24T11:00:00Z"),
            session("second", "2026-12-01T10:00:00Z"),
            session("first", "2026-12-02T10:00:00Z"),
        )
        assertEquals(
            listOf(
                ChatHomeSection.Pinned to listOf("first", "second"),
                ChatHomeSection.Today to listOf("late", "early"),
                ChatHomeSection.Yesterday to listOf("yesterday"),
                ChatHomeSection.ThisWeek to listOf("monday"),
                ChatHomeSection.Earlier to listOf("older"),
            ),
            groups(rows, pinned = listOf("first", "gone", "second", "first")),
        )
    }

    @Test fun daysFollowTheLocalZone() {
        val rows = listOf(session("a", "2026-12-23T20:00:00Z"))
        assertEquals(ChatHomeSection.Yesterday, groups(rows).single().first)
        assertEquals(ChatHomeSection.Today, groups(rows, zone = ZoneOffset.ofHours(8)).single().first)
    }

    @Test fun searchNeedsEveryWordAndIgnoresCase() {
        val rows = listOf(
            session("a", title = "Fix Gradle cache"),
            session("b", title = "Gradle upgrade"),
            session("c", title = null),
        )
        assertEquals(listOf(ChatHomeSection.Results to listOf("a")), groups(rows, query = " cache  GRADLE "))
        assertEquals(listOf(ChatHomeSection.Results to listOf("c")), groups(rows, query = "untit"))
        assertTrue(groups(rows, query = "missing").isEmpty())
    }

    @Test fun workspaceScopeNeverFallsBackToEverything() {
        val rows = listOf(session("a"), session("b"))
        val workspaces = listOf(Workspace("w", "/tmp/w", "W", listOf("b")))
        assertEquals(
            listOf(ChatHomeSection.Today to listOf("b")),
            groups(rows, workspaces = workspaces, workspaceId = "w"),
        )
        assertTrue(groups(rows, workspaces = workspaces, workspaceId = "deleted").isEmpty())
    }

    @Test fun workspaceSectionsPreserveHostOrderAndHidePinsFromTheirGroups() {
        val rows = ('a'..'g').map { Workspace("$it", "/$it", "$it", emptyList()) }
        val prefs = WorkspacePrefs(
            pinned = listOf("e", "a", "e", "missing"),
            groups = mapOf("missing" to "gone", "a" to "work", "e" to "personal", "d" to "work",
                "b" to "study", "f" to "study"),
        )
        fun sections(view: WorkspacePrefs) = workspaceSections(rows, view, "pins", "other")
            .map { it.title to it.rows.map(Workspace::workspaceId) }
        assertEquals(
            listOf("pins" to listOf("a", "e"), "study" to listOf("b", "f"),
                "work" to listOf("d"), "other" to listOf("c", "g")),
            sections(prefs),
        )
        assertEquals("work" to listOf("a", "d"), sections(prefs.copy(pinned = emptyList())).first())
        assertEquals(listOf(null to rows.map(Workspace::workspaceId)), sections(WorkspacePrefs()))
    }

    @Test fun statusFiltersUseOneFlatBlockAfterWorkspaceAndArchiveExclusions() {
        val rows = listOf(
            session("new", title = "Alpha 2"),
            session("old", at = "2026-12-01T02:00:00Z", title = "Alpha").copy(running = true),
            session("other").copy(running = true),
            session("archived").copy(running = true),
            session("sub", origin = "subagent"),
            session("draft", blank = true),
        )
        val ids = rows.map { it.sessionId }
        fun matches(filter: ChatHomeFilter, query: String = "") = chatHomeGroups(
            rows, "Untitled", now, ZoneOffset.UTC,
            query = query,
            workspaces = listOf(Workspace("w", "/tmp/w", "W", ids - "other")),
            workspaceId = "w",
            pinnedIds = listOf("old"),
            archivedIds = setOf("archived"),
            filter = filter,
            pendingIds = ids.toSet(),
            unreadIds = setOf("new", "other", "draft", "sub"),
        ).map { it.section to it.sessions.map(SessionSummary::sessionId) }
        assertEquals(listOf(ChatHomeSection.Results to listOf("old")), matches(ChatHomeFilter.Running))
        assertEquals(listOf(ChatHomeSection.Results to listOf("new", "old")), matches(ChatHomeFilter.Pending))
        assertEquals(listOf(ChatHomeSection.Results to listOf("new")), matches(ChatHomeFilter.Unread))
        assertEquals(listOf(ChatHomeSection.Results to listOf("new")), matches(ChatHomeFilter.Pending, "alpha 2"))
        assertTrue(matches(ChatHomeFilter.Running, "alpha 2").isEmpty())
        assertEquals(ChatHomeSection.Pinned to listOf("old"), matches(ChatHomeFilter.All).first())
    }

    @Test fun unreadUsesTheLoginBaselineAndMarksOnlyTheViewedConversation() {
        val seen = ChatHomeSeen()
        val initial = listOf(session("a"), session("b"))
        assertTrue(seen.update(emptyList(), null).isEmpty())
        assertTrue(seen.update(initial, "a").isEmpty())
        val later = listOf(session("a").copy(updatedAt = now), session("b").copy(updatedAt = now))
        assertTrue(seen.update(later.map { it.copy(running = true) }, "a").isEmpty())
        assertEquals(setOf("b"), seen.update(later, "a"))
        assertTrue(seen.update(later, "b").isEmpty())
        assertTrue(seen.update(later, null).isEmpty())
        val next = later + session("new").copy(updatedAt = now.plusSeconds(1))
        assertEquals(setOf("new"), seen.update(next, null))
        assertTrue(ChatHomeSeen().update(next, null).isEmpty())
    }

    @Test fun seenActivitySurvivesReopeningTheSameProfileButNeverLeaksAcrossProfiles() {
        val initial = listOf(session("a"), session("b"))
        var json: String? = null
        val board = ChatHomeSeen { json = it }
        board.update(initial, "a")
        val recent = initial.map { it.copy(updatedAt = now) }
        assertEquals(setOf("b"), ChatHomeSeen(json).update(recent, "a"))
        board.update(recent, "b")
        assertTrue(ChatHomeSeen(json).update(recent, null).isEmpty())
        assertTrue(ChatHomeSeen("damaged").update(recent, null).isEmpty())
        val restored = ChatHomeSeen("""{"baseline":1,"seen":{"b":${now.toEpochMilli()}}}""")
        assertEquals(setOf("a"), restored.update(recent, null))
    }

    @Test fun workspaceSearchKeepsSectionOrderAndMatchesSavedGroupsOfPinnedRows() {
        val rows = listOf(
            Workspace("a", "/src/first", "Alpha", emptyList()),
            Workspace("b", "/src/shared", "Beta", emptyList()),
            Workspace("c", "/src/gamma", "Gamma", emptyList()),
            Workspace("d", "/else/shared", "Delta", emptyList()),
        )
        val prefs = WorkspacePrefs(pinned = listOf("c"), groups = mapOf("a" to "Team", "b" to "Docs", "c" to "Team"))
        fun search(query: String) = workspaceSections(rows, prefs, "pins", "other", query)
            .map { it.title to it.rows.map(Workspace::workspaceId) }
        assertEquals(listOf("pins" to listOf("c"), "Team" to listOf("a")), search(" teAM "))
        assertEquals(listOf("Docs" to listOf("b"), "other" to listOf("d")), search("/SHARED"))
        assertEquals(listOf("Team" to listOf("a")), search("alp"))
        assertTrue(search("absent").isEmpty())
    }

    @Test fun workspaceAliasesAreSearchableAndLocalPathsDoNotRelabelRemoteDirectories() {
        fun display(path: String, local: Boolean = true) = drawerPath(path, local, "Phone") { "Phone/$it" }
        assertEquals("~", display("/root"))
        assertEquals("~/work", display("/root/work"))
        assertEquals("/root/work", display("/root/work", local = false))
        assertEquals("/rootfs/work", display("/rootfs/work"))
        assertEquals("/sdcard/work", display("/sdcard/work", local = false))
        assertEquals("Phone", display("/sdcard"))
        val rows = listOf(
            Workspace("w", "/root/workspace", "default-workspace", emptyList()),
            Workspace("d", "/sdcard/documents/", " ", emptyList()),
            Workspace("root", "/", "", emptyList()),
        )
        assertEquals(listOf("Default", "documents", "/"), rows.map { it.drawerTitle("Default") })
        fun find(query: String) = workspaceSections(
            rows, WorkspacePrefs(), "Pins", "Other", query,
            titleOf = { it.drawerTitle("Default") }, pathOf = { display(it) },
        ).single().rows.single().workspaceId
        assertEquals("w", find("default"))
        assertEquals("w", find("~/work"))
        assertEquals("d", find("phone/doc"))
        assertEquals("d", find("/sdcard"))
    }

    @Test fun sidebarNeedsAWideAndTallWindow() {
        assertTrue(chatHomeSidebarFits(920f, 480f))
        assertTrue(!chatHomeSidebarFits(919f, 800f))
        assertTrue(!chatHomeSidebarFits(1000f, 479f))
        assertTrue(!chatHomeSidebarFits(1280f, 800f, detailOpen = true))
        assertTrue(chatHomeSidebarFits(1340f, 800f, detailOpen = true))
    }

    @Test fun drawerEmptySpecsSeparateGeneralBiasFromFilterTop56dp() {
        assertEquals(DrawerEmptySpec(centerBiasY = -0.4f, topPaddingDp = null), drawerEmptySpec(ChatHomeFilter.All))
        for (filter in listOf(ChatHomeFilter.Running, ChatHomeFilter.Pending, ChatHomeFilter.Unread)) {
            val spec = drawerEmptySpec(filter)
            assertEquals(56f, spec.topPaddingDp!!)
        }
    }

    private fun engineBackend(id: String, installed: Boolean = true, label: String = id) =
        io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo(
            id = id, label = label, acp = id.startsWith("acp:"), installed = installed,
        )

    @Test fun chatEngineOptionsFollowFlutterDshAndKnownAgentResolution() {
        assertTrue(resolveChatEngineOptions(emptyList(), "DSH", hasNativeDsh = true).isEmpty())
        assertTrue(resolveChatEngineOptions(listOf(engineBackend("acp:dsh")), "DSH", hasNativeDsh = true).isEmpty())

        val agentOnlyDsh = resolveChatEngineOptions(listOf(engineBackend("acp:dsh")), "DSH", hasNativeDsh = false)
        assertEquals(listOf(ChatEngineOption("acp:dsh", "acp:dsh", "DSH")), agentOnlyDsh)

        val mixed = resolveChatEngineOptions(
            listOf(engineBackend("acp:dsh"), engineBackend("claude", label = "Claude"), engineBackend("codex", installed = false),
                engineBackend("acp:gemini", label = "Gemini")),
            dshLabel = "DSH", hasNativeDsh = true, disabled = setOf("acp:qwen"),
        )
        assertEquals(listOf(ChatEngineOption(null, "dsh", "DSH"), ChatEngineOption("claude", "claude", "Claude")), mixed)

        val disabledFiltered = resolveChatEngineOptions(
            listOf(engineBackend("claude"), engineBackend("codex")), "DSH", hasNativeDsh = true, disabled = setOf("codex"),
        )
        assertEquals(listOf<String?>(null, "claude"), disabledFiltered.map { it.backendId })
        assertEquals("agent_backend.local.local", chatEnginePreferenceKey("local", "local"))
        assertEquals("agent_backend.computer.pc-1", chatEnginePreferenceKey("computer", "pc-1"))
    }

    @Test fun chatEngineTonesGiveRequiresActionPriorityOverRunningAndIgnoreIdle() {
        fun live(id: String, backend: String, status: String) = io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession(
            key = "$backend/$id", backendId = backend, sessionId = id, cwd = "/w", status = status,
        )
        val tones = chatEngineTones(listOf(
            live("1", "claude", "running"), live("2", "claude", "requires-action"),
            live("3", "codex", "running"), live("4", "acp:idle", "idle"),
        ))
        assertEquals(mapOf("claude" to ChatEngineTone.Warn, "codex" to ChatEngineTone.Busy), tones)
    }

    @Test fun agentDrawerRowsScopeByProjectOrAllFoldersWhenRequested() {
        val strings = io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n.forTag("en")
        val source = ChatAgentDrawerSource(
            owner = Any(),
            backendId = "claude",
            workspace = "/work/app",
            strings = strings,
            active = { true },
            load = { emptyList() },
            onResume = {},
            onNew = {},
        )
        val history = listOf(
            io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary("in-app", "In App", "/work/app"),
            io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary("other", "Other", "/work/other"),
        )
        assertEquals(listOf("in-app"), agentDrawerRows(source, history, allProjects = false).map { it.session.id })
        assertEquals(listOf("in-app", "other"), agentDrawerRows(source, history, allProjects = true).map { it.session.id })
    }
}
