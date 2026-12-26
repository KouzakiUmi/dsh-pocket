package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.WorkspacePrefs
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
    // A Thursday.
    private val now = Instant.parse("2026-12-24T12:00:00Z")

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

    @Test fun sidebarNeedsAWideAndTallWindow() {
        assertTrue(chatHomeSidebarFits(920f, 480f))
        assertTrue(!chatHomeSidebarFits(919f, 800f))
        assertTrue(!chatHomeSidebarFits(1000f, 479f))
    }
}
