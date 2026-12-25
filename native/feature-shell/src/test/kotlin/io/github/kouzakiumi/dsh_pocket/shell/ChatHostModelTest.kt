package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionCreated
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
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
}
