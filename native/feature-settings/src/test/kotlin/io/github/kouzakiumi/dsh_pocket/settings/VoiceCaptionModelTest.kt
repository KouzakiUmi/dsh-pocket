package io.github.kouzakiumi.dsh_pocket.settings

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceCaptionModelTest {
    @get:Rule val temporary = TemporaryFolder()
    private val abc = CaptionFile("tokens.txt", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    private val folder get() = File(temporary.root.canonicalFile, "speech/streaming-asr").apply { mkdirs() }
    private fun store(server: MockWebServer) = VoiceCaptionStore(temporary.root.canonicalFile, listOf(abc),
        listOf(server.url("/model/").toString()))

    @Test fun manifestMatchesFlutterAndStaysOutOfUnrelatedPrivateFiles() {
        assertEquals(198270793L, captionFiles.sumOf { it.size })
        assertTrue(captionFiles.all { it.digest.matches(Regex("[0-9a-f]{64}")) && '/' !in it.name })
        assertNull(callImage(temporary.root, File(folder, "backdrop-secret").apply { writeText("x") }.path))
    }

    @Test fun resumedDownloadChecksTheRangeAndDigestBeforePublication() = runBlocking {
        MockWebServer().use { server ->
            val model = store(server)
            File(folder, "tokens.txt.part").writeText("a")
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 1-2/3").setBody("bc"))
            model.download().join()
            val request = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/model/tokens.txt", request.path)
            assertEquals("bytes=1-", request.getHeader("Range"))
            assertEquals(CaptionPhase.Ready, model.state.value.phase)
            assertEquals("abc", File(folder, "tokens.txt").readText())
            assertFalse(File(folder, "tokens.txt.part").exists())
            val other = File(folder, "unrelated").apply { writeText("keep") }
            model.remove().join()
            assertEquals(CaptionPhase.Absent, model.state.value.phase)
            assertEquals("keep", other.readText())
        }
    }

    @Test fun invalidRangeAndBadChecksumCannotBecomeAnInstalledModel() = runBlocking {
        MockWebServer().use { server ->
            val model = store(server)
            File(folder, "tokens.txt.part").writeText("a")
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-1/3").setBody("ab"))
            model.download().join()
            assertEquals(CaptionPhase.Failed, model.state.value.phase)
            assertEquals("a", File(folder, "tokens.txt.part").readText())
            server.enqueue(MockResponse().setBody("bad"))
            model.download().join()
            assertTrue(model.state.value.integrity)
            assertFalse(File(folder, "tokens.txt").exists())
            assertFalse(File(folder, "tokens.txt.part").exists())
            server.enqueue(MockResponse().setBody("abc"))
            model.download().join()
            assertEquals(CaptionPhase.Ready, model.state.value.phase)
        }
    }

    @Test fun onlyOneWriterAndRemovalWaitsForCancellation() = runBlocking {
        MockWebServer().use { server ->
            val model = store(server)
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val writer = model.download()
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertSame(writer, model.download())
            withTimeout(4000) { model.remove().join() }
            assertTrue(writer.isCompleted)
            assertEquals(CaptionPhase.Absent, model.state.value.phase)
        }
    }

    @Test fun failedFirstNativeTrialStaysBlockedUntilExplicitDeletion() = runBlocking {
        val files = (0..3).map { abc.copy(name = "part-$it") }
        files.forEach { File(folder, it.name).writeText("abc") }
        File(folder, ".trial-ort-1.27.0.trying").createNewFile()
        val model = VoiceCaptionStore(temporary.root.canonicalFile, files)
        model.read { fail("A crashed runtime must not be opened again") }
        assertEquals(CaptionPhase.Blocked, model.state.value.phase)
        model.remove().join()
        files.forEach { File(folder, it.name).writeText("abc") }
        model.read { it.passed() }
        assertTrue(File(folder, ".trial-ort-1.27.0.ok").isFile)
    }
}
