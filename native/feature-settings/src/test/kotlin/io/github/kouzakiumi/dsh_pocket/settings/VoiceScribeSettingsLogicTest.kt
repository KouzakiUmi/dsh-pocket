package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.VoiceScribeInactive
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class VoiceScribeSettingsLogicTest {
    private val fixture = javaClass.getResourceAsStream("/voice-scribe-0.5.3-get-settings.json")!!
        .bufferedReader().use { it.readText() }
    private fun snapshot(raw: String = fixture) = parseScribe(Json.parseToJsonElement(raw).jsonObject.getValue("value").jsonObject)

    private inner class Memory : ScribeTransport {
        var source = snapshot()
        val writes = mutableListOf<Pair<ScribeField, String>>()
        var writeHook: suspend () -> Unit = {}
        var readHook: suspend () -> ScribeData = { source }
        override suspend fun read(current: () -> Boolean) = readHook()
        override suspend fun write(field: ScribeField, value: String, current: () -> Boolean) {
            writeHook()
            check(current())
            writes += field to value
            source = source.changed(field, value)
        }
    }

    @Test fun publishedFixtureOnlyExposesTheProviderHostAndCredentialPresence() {
        val row = snapshot(fixture.replace("https://api.groq.com", "https://user:private@api.groq.com")
            .replace("transcriptions", "transcriptions?apiKey=PRIVATE")).providers.single()
        assertEquals("api.groq.com", row.host)
        assertEquals("whisper-large-v3", row.model)
        assertFalse(row.hasKey)
        assertEquals(0L, snapshot().rules)
        assertTrue(runCatching { snapshot(fixture.replace("\"rules\": 0", "\"rules\": \"0\"")) }.isFailure)
        assertTrue(runCatching { snapshot(fixture.replace("\"hasKey\": false", "\"hasKey\": 1")) }.isFailure)
        assertFalse(snapshot(fixture.replace("\"error\": \"\"", "\"error\": \"token apiKey=PRIVATE\""))
            .hotwordsError.contains("PRIVATE"))
    }

    @Test fun failedWritesPreserveTheDraftAndAcknowledgedWritesSurviveFailedReadback() = runBlocking {
        val api = Memory()
        val controller = ScribeController(api) { true }
        controller.refresh()
        val first = controller.data!!
        assertFalse(controller.save(first, ScribeField.Prompt, "x".repeat(8001)))
        api.writeHook = { error("PRIVATE") }
        assertFalse(controller.save(first, ScribeField.Language, " zh "))
        assertSame(first, controller.data)
        assertEquals(ScribeError.Write, controller.error)
        api.writeHook = {}
        api.readHook = { error("PRIVATE") }
        assertTrue(controller.save(first, ScribeField.Language, " zh "))
        assertEquals("zh", controller.data!!.language)
        assertEquals(ScribeError.Readback, controller.error)
        assertFalse(controller.save(first, ScribeField.Language, "stale"))
        assertEquals(listOf(ScribeField.Language to "zh"), api.writes)
        controller.refresh()
        assertEquals(ScribeError.Read, controller.error)
        assertEquals("zh", controller.data!!.language)
        api.readHook = { api.source }
        assertTrue(controller.save(controller.data!!, ScribeField.Language, ""))
        assertNull(controller.error)
        assertEquals("", controller.data!!.language)
    }

    @Test fun aRetiredLoginOrPluginNeverAcceptsAnOldEditor() = runBlocking {
        var active = true
        val api = Memory()
        val controller = ScribeController(api) { active }
        controller.refresh()
        val first = controller.data!!
        val wait = CompletableDeferred<Unit>()
        api.writeHook = { wait.await() }
        val save = async(start = CoroutineStart.UNDISPATCHED) { controller.save(first, ScribeField.Language, "en") }
        active = false
        wait.complete(Unit)
        assertFalse(save.await())
        active = true
        assertFalse(controller.save(first, ScribeField.Language, "zh"))
        assertNull(controller.data)
        assertTrue(api.writes.isEmpty())
        val next = ScribeController(api) { true }
        api.readHook = { throw VoiceScribeInactive() }
        next.refresh()
        assertEquals(ScribeError.Read, next.error)
        assertFalse(next.retired)
        api.readHook = { api.source }
        next.refresh()
        api.writeHook = { throw VoiceScribeInactive() }
        assertFalse(next.save(next.data!!, ScribeField.Prompt, "hi"))
        assertTrue(next.retired)
        assertNull(next.data)
    }

    @Test fun anOlderRefreshCannotUndoAnAcknowledgedWrite() = runBlocking {
        val api = Memory()
        val controller = ScribeController(api) { true }
        controller.refresh()
        val old = controller.data!!
        val stale = CompletableDeferred<ScribeData>()
        api.readHook = { stale.await() }
        val read = launch(start = CoroutineStart.UNDISPATCHED) { controller.refresh() }
        api.readHook = { api.source }
        assertTrue(controller.save(old, ScribeField.Prompt, "  Keep words.\n保留原意。 "))
        stale.complete(old)
        read.join()
        assertEquals("Keep words.\n保留原意。", controller.data!!.prompt)
        assertFalse(controller.saving || controller.loading)
    }
}
