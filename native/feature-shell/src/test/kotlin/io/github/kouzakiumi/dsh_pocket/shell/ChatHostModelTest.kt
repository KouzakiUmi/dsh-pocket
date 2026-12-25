package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.AutoAllowGrant
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.HostOutcome
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCreated
import io.github.kouzakiumi.dsh_pocket.nativeclient.ApprovalRequest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHostModelTest {
    @Test fun onlyExplicitlyMissingWorkspaceUsesHostDirectoryOnce(): Unit = runBlocking {
        val calls = mutableListOf<Pair<String?, String?>>()
        val removed = mutableListOf<String>()
        val result = createInWorkspace("gone", { removed.add(it) }) { id, cwd ->
            calls.add(id to cwd)
            if (id != null) throw DshRemoteException("workspace/not-found", "removed")
            SessionCreated("created")
        }
        assertEquals("created", result.sessionId)
        assertEquals(listOf("gone" to null, null to "/root/workspace"), calls)
        assertEquals(listOf("gone"), removed)
    }

    @Test fun changedWorkspaceDuringCreateNeverOpensTheDefaultChat(): Unit = runBlocking {
        val missing = DshRemoteException("workspace/not-found", "removed")
        val calls = mutableListOf<String?>()
        var selected = true
        val error = runCatching {
            createInWorkspace("gone", { error("must not clear another selection") }, { selected }) { id, _ ->
                calls.add(id)
                selected = false
                throw missing
            }
        }.exceptionOrNull()
        assertSame(missing, error)
        assertEquals(listOf("gone"), calls)
    }

    @Test fun unscopedLocalChatUsesTheGuestWorkspace(): Unit = runBlocking {
        createInWorkspace(null, { error("no workspace selected") }) { id, cwd ->
            assertEquals(null, id)
            assertEquals("/root/workspace", cwd)
            SessionCreated("created")
        }
    }

    @Test fun uncertainOrRepeatedFailureNeverReplaysCreation(): Unit = runBlocking {
        val missing = DshRemoteException("workspace/not-found", "removed")
        for ((id, failure) in listOf("w" to DshTransportException("lost"),
            "w" to DshRemoteException("workspace/denied", "denied"), null to missing, "w" to missing)) {
            val calls = mutableListOf<String?>()
            val error = runCatching {
                createInWorkspace(id, { error("failed creation must keep the filter") }) { workspace, _ ->
                    calls.add(workspace)
                    throw failure
                }
            }.exceptionOrNull()
            assertSame(failure, error)
            assertEquals(if (id != null && failure === missing) listOf(id, null) else listOf(id), calls)
        }
    }

    @Test fun retiredHostCannotStartAFallbackCreate(): Unit = runBlocking {
        val calls = mutableListOf<String?>()
        launch {
            createInWorkspace("w", { error("stale callback") }) { workspace, _ ->
                calls.add(workspace)
                cancel()
                throw DshRemoteException("workspace/not-found", "late")
            }
        }.join()
        assertEquals(listOf("w"), calls)
    }

    @Test fun quoteUsesTheSameParagraphAndWhitespaceRulesAsTheComposer() {
        assertEquals("> a\n>\n> b\n\nquestion", withQuote("\r\na  \r\n\n\nb \r", " question "))
        assertEquals("question", withQuote("  ", " question "))
        assertEquals("> 🧭", withQuote(" 🧭 ", ""))
    }

    @Test fun truncationNeverSplitsASurrogatePair() {
        val quote = "🧭".repeat(1200)
        assertEquals("> $quote…\n\nnext", withQuote(quote + "!", "next"))
    }

    @Test fun ambiguousRetryKeepsIdOnlyForUnchangedTextAndAttachments() {
        val first = Attempt("draft", listOf("1"))
        assertEquals(first.requestId, first.forSubmission("draft", listOf("1")).requestId)
        assertNotEquals(first.requestId, first.forSubmission("edited", listOf("1")).requestId)
        assertNotEquals(first.requestId, first.forSubmission("draft", listOf("2")).requestId)
    }

    @Test fun sessionSwitchRestoresDraftAndRetryOnlyOnTheOriginalHost() {
        val firstHost = SessionDrafts()
        val secondHost = SessionDrafts()
        val retry = Attempt("draft", emptyList())
        firstHost.save("same-id", "draft", retry)
        firstHost.save("other", "other text", null)
        assertEquals(null, secondHost.take("same-id"))
        val restored = checkNotNull(firstHost.take("same-id"))
        assertEquals("draft", restored.text)
        assertEquals(retry.requestId, restored.retry.forSubmission("draft", emptyList()).requestId)
        assertEquals("other text", firstHost.take("other")?.text)
        assertEquals(null, firstHost.take("same-id"))
        firstHost.save("same-id", "stale", null)
        firstHost.save("same-id", "", null)
        assertEquals(null, firstHost.take("same-id"))
    }

    @Test fun failedAutoAllowReleasesClaimSoRetrySendsOnlyOnce() {
        val attempts = ApprovalAttempts()
        val grant = AutoAllowGrant("host-1", "s1")
        val request = ApprovalRequest(eventId = "e1", sessionId = "s1", toolName = "bash")
        val pending = listOf(request)

        // Claim before sending dedups in-flight recompositions.
        assertEquals(listOf(request to HostOutcome.AllowOnce),
            attempts.claimAutoAllow("s1", grant, "host-1", pending))
        assertTrue(attempts.claimAutoAllow("s1", grant, "host-1", pending).isEmpty())

        // Failed respond releases only the claim; the card is no longer marked auto-answered.
        // (Old code never released here, so the next claim below stayed empty.)
        attempts.release("s1", "e1")
        assertFalse("e1" in attempts.attempted("s1"))
        assertEquals(listOf(request to HostOutcome.AllowOnce),
            attempts.claimAutoAllow("s1", grant, "host-1", pending))

        // While the retry is in flight — and after it succeeds without release — it never re-sends.
        assertTrue(attempts.claimAutoAllow("s1", grant, "host-1", pending).isEmpty())
        assertEquals(setOf("e1"), attempts.attempted("s1"))
    }

    @Test fun duplicatePendingEntriesAndMismatchedScopeOnlyClaimOnce() {
        val attempts = ApprovalAttempts()
        val grant = AutoAllowGrant("host-1", "s1")
        val first = ApprovalRequest(eventId = "e1", sessionId = "s1", toolName = "bash")
        val sameEvent = ApprovalRequest(eventId = "e1", sessionId = "s1", toolName = "bash")

        assertEquals(1, attempts.claimAutoAllow("s1", grant, "host-1", listOf(first, sameEvent)).size)
        assertTrue(attempts.claimAutoAllow("s1", null, "host-1", listOf(first)).isEmpty())
        assertTrue(attempts.claimAutoAllow("s1", AutoAllowGrant("other-host", "s1"), "host-1", listOf(first)).isEmpty())
        assertTrue(attempts.claimAutoAllow("s2", grant, "host-1",
            listOf(ApprovalRequest(eventId = "e2", sessionId = "s2", toolName = "bash"))).isEmpty())
        assertEquals(emptySet<String>(), attempts.attempted("s2"))
    }

    @Test fun approvalClaimsAreIsolatedPerSessionAndNeverInheritedByAnotherHost() {
        val firstHost = ApprovalAttempts()
        val secondHost = ApprovalAttempts()
        val grant1 = AutoAllowGrant("host-1", "s1")
        val grant2 = AutoAllowGrant("host-1", "s2")
        val inS1 = ApprovalRequest(eventId = "shared-event", sessionId = "s1", toolName = "bash")
        val inS2 = ApprovalRequest(eventId = "shared-event", sessionId = "s2", toolName = "bash")

        // Session s1 claimed and succeeded; session s2 has an unrelated event with the same eventId.
        assertEquals(1, firstHost.claimAutoAllow("s1", grant1, "host-1", listOf(inS1)).size)
        assertEquals(1, firstHost.claimAutoAllow("s2", grant2, "host-1", listOf(inS2)).size)

        // Releasing s1's failed attempt never releases s2's in-flight/succeeded claim.
        firstHost.release("s1", "shared-event")
        assertTrue(firstHost.claimAutoAllow("s2", grant2, "host-1", listOf(inS2)).isEmpty())
        assertEquals(1, firstHost.claimAutoAllow("s1", grant1, "host-1", listOf(inS1)).size)

        // A different Host (or reconnect that replaces Host) does not inherit attempted eventIds.
        assertTrue(secondHost.attempted("s1").isEmpty())
        assertEquals(1, secondHost.claimAutoAllow("s1", AutoAllowGrant("host-2", "s1"), "host-2", listOf(inS1)).size)
    }
}
