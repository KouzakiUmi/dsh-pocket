package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceEngineModelTest {
    @get:Rule val temp = TemporaryFolder()
    private val root get() = temp.root.canonicalFile
    private val prefs = mutableMapOf<String, Boolean>()
    private val request = VoiceRequest(prefs::get) { name, value -> prefs[name] = value; true }
    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val lock get() = File(root, engineVoiceLock)
    private fun asset(name: String, size: Long = 3, hash: String = abc) =
        """{"name":"$name","bytes":$size,"sha256":"$hash"}"""
    private fun manifest(first: String = asset("model.onnx"), tokens: String = asset("tokens.txt"),
                         vad: String = asset("vad.onnx")) =
        """{"models":{"int8":$first},"tokens":$tokens,"vad":$vad}"""
    private fun files(mirror: (EngineAsset) -> String? = { null }): VoiceEngineFiles {
        lock.parentFile!!.mkdirs()
        lock.writeText(manifest())
        return VoiceEngineFiles(root, mirror)
    }

    @Test fun exactEngineLockUsesItsOwnMirrorsAndCannotNameOtherFiles() {
        val assets = checkNotNull(parseEngineVoiceLock(manifest(
            asset("model.int8.onnx", 239233841L, "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
            asset("tokens.txt", 315894L, "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
            asset("silero_vad.onnx", 1807522L, "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28")
        )))
        assertEquals(241357257L, assets.sumOf { it.file.size })
        assertTrue(assets.all { it.url?.startsWith("https://www.modelscope.cn/models/pengzhendong/") == true })
        assertTrue(checkNotNull(parseEngineVoiceLock(manifest())).all { it.url == null })
        for (name in listOf("..", "../model", ".secret", "dir/model", "x:y", "tokens.txt", "x.dsh-go.part")) {
            assertNull(name, parseEngineVoiceLock(manifest(asset(name))))
        }
        assertNull(parseEngineVoiceLock(manifest(asset("model", 0))))
        assertNull(parseEngineVoiceLock(manifest(asset("model", hash = abc.uppercase()))))
        assertNull(parseEngineVoiceLock(manifest().replace(":3", ":\"3\"")))
    }

    @Test fun cacheLinkCannotRedirectWritesOrDeletionOutsideGuest() {
        val local = files()
        val assets = checkNotNull(local.assets())
        val folder = local.path(assets.first()).parentFile!!
        folder.parentFile!!.mkdirs()
        val other = temp.newFolder("unrelated")
        val existing = File(other, "model.onnx").apply { writeText("keep") }
        // Windows CI without permission to create symlinks still runs the lock and range cases.
        org.junit.Assume.assumeTrue(runCatching { Files.createSymbolicLink(folder.toPath(), other.toPath()) }.isSuccess)
        assertTrue(runCatching { local.remove(assets, staged = false) }.isFailure)
        assertEquals("keep", existing.readText())
    }

    @Test fun setupChoiceIsOneShotAndPendingUpgradeSurvivesInterruption() {
        assertFalse(request.load())
        assertTrue(prefs.isEmpty())
        prefs["onboarding_wants_voice"] = true
        assertTrue(request.load())
        assertEquals(true, prefs["voice_model_onboarding_handled"])
        assertEquals(true, prefs["voice_model_wanted"])
        assertTrue(request.load())
        request.save(false)
        assertFalse(request.load())
        prefs["voice_model_wanted"] = true
        assertTrue(request.load())
    }

    @Test fun completePartNeedsNoNetworkAndOtherPartsResumeAtVerifiedOffset(): Unit = runBlocking {
        MockWebServer().use { server ->
            val local = files { server.url("/" + it.file.name).toString() }
            val items = checkNotNull(local.assets())
            local.path(items[0], partial = true).apply { parentFile!!.mkdirs(); writeText("abc") }
            local.path(items[1], partial = true).writeText("a")
            local.path(items[2]).apply { parentFile!!.mkdirs(); writeText("abc") }
            assertEquals(7L, local.present(items))
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 1-2/3").setBody("bc"))
            local.install(items, false, {}) {}
            assertEquals(1, server.requestCount)
            val sent = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("/tokens.txt", sent.path)
            assertEquals("bytes=1-", sent.getHeader("Range"))
            assertTrue(items.all { local.path(it).readText() == "abc" && !local.path(it, partial = true).exists() })
            server.enqueue(MockResponse().setBody("abc"))
            server.enqueue(MockResponse().setBody("bad"))
            val result = runCatching { local.install(items, true, {}) {} }
            assertTrue(result.exceptionOrNull() is VoiceDigestMismatch)
            assertTrue(items.all { local.path(it).readText() == "abc" })
        }
    }

    private class Engine {
        var active = true
        var enabled = false
        var disable = true
        var loseOnList = false
        var phase = "unprepared"
        var selection = "other"
        val stub = PresetTestCarrier { name, args ->
            Json.parseToJsonElement(when (name) {
                "speech/catalog" -> if (enabled)
                    """{"providers":[{"id":"$engineVoiceProvider","location":"host-local","preparation":{"phase":"$phase"}}],"selection":{"providerId":"$selection"}}"""
                    else """{"providers":[]}"""
                "pluginManager/listBundles" -> {
                    if (loseOnList) active = false
                    """[{"name":"$engineVoiceBundle","enabled":$enabled}]"""
                }
                "pluginManager/setBundleEnabled" -> {
                    assertEquals(engineVoiceBundle, args.getValue("name").jsonPrimitive.content)
                    val turnOn = args.getValue("enabled").jsonPrimitive.boolean
                    if (turnOn || disable) {
                        enabled = turnOn
                        """{"application":"applied","enabled":$enabled}"""
                    } else """{"application":"restart-required"}"""
                }
                "speech/prepare" -> { phase = "ready"; "{}" }
                "speech/cancelPreparation" -> { phase = "cancelled"; "{}" }
                "speech/configure" -> {
                    selection = args.getValue("patch").jsonObject.getValue("providerId").jsonPrimitive.content
                    "{}"
                }
                else -> error(name)
            })
        }
        val http = object : DshCarrier by stub { override val kind = "http" }
    }

    private fun CoroutineScope.model(engine: Engine, local: VoiceEngineFiles) =
        VoiceEngineModel(engine.http, request, local, this, { engine.active }, pollMillis = 1)

    @Test fun onlyExplicitChoiceEnablesTheLocalBundleAndDeleteRequiresItsAppliedReceipt(): Unit = runBlocking {
        val local = files()
        val engine = Engine()
        val model = model(engine, local)
        model.refresh()!!.join()
        assertEquals(EngineVoicePhase.Absent, model.state.value.phase)
        assertEquals(listOf("speech/catalog"), engine.stub.calls)
        prefs["onboarding_wants_voice"] = true
        model.refresh()!!.join()
        assertEquals(EngineVoicePhase.Ready, model.state.value.phase)
        assertEquals(engineVoiceProvider, engine.selection)
        assertEquals(1, engine.stub.calls.count { it == "speech/prepare" })
        assertEquals(false, prefs["voice_model_wanted"])
        val installed = local.path(local.assets()!!.first()).apply { parentFile!!.mkdirs(); writeText("abc") }
        val other = File(installed.parentFile, "unrelated").apply { writeText("keep") }
        engine.disable = false
        model.delete()!!.join()
        assertEquals("delete", model.state.value.failure)
        assertEquals("abc", installed.readText())
        engine.disable = true
        model.delete()!!.join()
        model.refresh()!!.join()
        assertFalse(installed.exists())
        assertEquals("keep", other.readText())
        assertFalse(engine.enabled)
        assertEquals(EngineVoicePhase.Absent, model.state.value.phase)
    }

    @Test fun relayAndAReplacedLoginCannotEnableAnythingOrConsumeThePendingRequest(): Unit = runBlocking {
        val engine = Engine()
        val local = files()
        prefs["voice_model_wanted"] = true
        val relay = VoiceEngineModel(engine.stub, request, local, this, { true })
        assertNull(relay.refresh())
        assertTrue(engine.stub.calls.isEmpty())
        engine.loseOnList = true
        model(engine, local).refresh()!!.join()
        assertFalse(engine.enabled)
        assertEquals(true, prefs["voice_model_wanted"])
        assertEquals("pluginManager/listBundles", engine.stub.calls.last())
    }

    @Test fun refreshingAnActivePreparationDoesNotRestartItAndCancelSettlesBeforeRetry(): Unit = runBlocking {
        val engine = Engine().apply { enabled = true; phase = "downloading" }
        val model = model(engine, files())
        val first = model.refresh()
        withTimeout(3000) { while (model.state.value.phase != EngineVoicePhase.Downloading) delay(1) }
        assertSame(first, model.refresh())
        model.cancel()!!.join()
        assertEquals(EngineVoicePhase.Absent, model.state.value.phase)
        assertEquals(1, engine.stub.calls.count { it == "speech/cancelPreparation" })
        assertFalse("speech/prepare" in engine.stub.calls)
        model.download(false)!!.join()
        assertEquals(EngineVoicePhase.Ready, model.state.value.phase)
        assertEquals(1, engine.stub.calls.count { it == "speech/prepare" })
    }
}
