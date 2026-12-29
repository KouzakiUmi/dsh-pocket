package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.ThemeModePreference
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AutomaticDiagnosticsTest {
    @Test fun clipboardReportUsesVersionFieldsAndCountsButNeverLogsAccountsOrRemoteUrls() {
        val info = mapOf(
            "app" to mapOf("versionName" to "2.3.26", "name" to "private-app"),
            "manifest" to mapOf("dshVersion" to "1.2.3", "nodeVersion" to "22.10.0?token=private-token"),
            "device" to "private-phone", "events" to listOf("private-ime"),
            "error" to "private-error", "launch" to "/private-home/",
        )
        val device = DeviceReport(info, listOf("private-log"))
        val status = EngineReport("running", "arm64-v8a", "1.2", "1.3", false, true, false)
        fun summary(origin: String, engine: EngineReport = status) =
            DiagnosticSummary(device, engine, origin, true, ThemeModePreference.DARK, false, L10n.forTag("en"))
        val local = summary("http://127.0.0.1:2026")
        val copy = local.clipboardText()
        assertFalse(copy.contains("private"))
        val data = Json.parseToJsonElement(copy).jsonObject
        assertEquals("2.3.26", data.getValue("app").jsonPrimitive.content)
        val runtime = data.getValue("runtime").jsonObject
        assertEquals("http://127.0.0.1:2026", runtime.getValue("baseUrl").jsonPrimitive.content)
        assertEquals(1, runtime.getValue("logLines").jsonPrimitive.int)
        assertEquals("1.2.3", runtime.getValue("dshVersion").jsonPrimitive.content)
        assertEquals(JsonNull, runtime.getValue("nodeVersion"))
        val settings = data.getValue("settings").jsonObject
        assertTrue(settings.getValue("hasApiKey").jsonPrimitive.boolean)
        assertEquals("dark", settings.getValue("themeMode").jsonPrimitive.content)
        assertFalse(settings.getValue("autoStartLocal").jsonPrimitive.boolean)
        listOf("http://127.0.0.1:8000/private-path", "http://127.0.0.1:65536",
            "https://private-host", "http://127.0.0.1:22@private-host").forEach {
            val remote = summary(it, status.copy(phase = "private-phase", abi = "private-abi", installed = "private"))
            assertNull(remote.address)
            assertFalse(remote.clipboardText().contains("private"))
        }
    }

    private val origin = object : DshCarrier {
        override val kind = "fake"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected connection")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
            error("unexpected RPC")
    }

    private fun sample(
        at: Long = 12, code: Int = 3, version: String = "2.3.25+1",
        available: Boolean = true, errors: List<Map<String, Any>> = emptyList(), exit: Int = 1,
        stage: String = "failed", phase: String = "running",
    ) = mapOf(
        "version" to version, "app" to mapOf("versionName" to "2.3.25", "versionCode" to 1, "path" to "/private"),
        "device" to mapOf("model" to "phone", "manufacturer" to "https://private", "serial" to "private"),
        "runtime" to mapOf("phase" to phase, "mode" to "normal", "token" to "private",
            "failure" to mapOf("at" to 8L, "kind" to "killed", "summary" to "private", "exitCode" to 9)),
        "logs" to "private", "systemIme" to "private",
        "evidence" to mapOf(
            "availability" to evidenceKinds.associateWith { if (available) "available" else "unavailable" },
            "appErrors" to errors,
            "voiceStages" to listOf(mapOf("at" to at, "stage" to stage, "backend" to "system", "code" to code,
                "audio" to "private", "transcript" to "private")),
            "processExits" to listOf(mapOf("at" to at, "reason" to exit, "status" to 8, "description" to "private")),
        ),
    )

    @Test fun onlyStructuredAllowlistedFactsEnterTheModelOrCheckpoint() {
        val evidence = AutomaticDiagnosticFacts(sample(errors = listOf(
            mapOf("at" to 2, "source" to "platform", "errorType" to "private", "message" to "private",
                "stack" to "package:dsh_app/src/chat.dart:8:1\n/private/name\nio.github.kouzakiumi.dsh_pocket.App(App.kt:9)"),
            mapOf("at" to 4, "source" to "private", "errorType" to "StateError"),
        ), exit = 6), 19)
        val text = evidence.prompt()
        assertFalse(text.contains("private"))
        assertTrue(text.contains("OtherError"))
        assertTrue(text.contains("chat.dart:8:1"))
        assertTrue(text.contains("App.kt:9"))
        assertTrue(text.contains("\"model\":\"phone\""))
        val checkpoint = DiagnosticCheckpoint().advance(evidence, 20, false)
        assertEquals(mapOf("appErrors" to 2L, "voiceStages" to 12L, "processExits" to 12L), checkpoint.through)
        assertEquals(3, checkpoint.fingerprints.size)
        assertTrue(checkpoint.fingerprints.keys.all { it.matches(Regex("[0-9a-f]{64}")) })
        assertFalse(checkpoint.encode().contains("chat.dart"))
        assertFalse(checkpoint.encode().contains("private"))
    }

    @Test fun platformArgumentErrorsKeepOnlyTheAppLocationAndKnownType() {
        val app = "io.github.kouzakiumi.dsh_pocket.agent.AgentRouteKt(AgentRoute.kt:55)"
        val frames = (1..5).map { "androidx.compose.ui.Node(Node.kt:$it)" } + app
        val text = AutomaticDiagnosticFacts(sample(errors = listOf(
            mapOf("at" to 4, "source" to "platform", "errorType" to "IllegalArgumentException",
                "message" to "private key", "stack" to frames.joinToString("\n")),
            mapOf("at" to 5, "source" to "platform", "errorType" to "IllegalArgumentException: private"),
        )), 19).prompt()
        assertTrue(text.contains("IllegalArgumentException"))
        assertTrue(text.contains("OtherError"))
        assertTrue(text.contains(app))
        assertFalse(text.contains("androidx.compose"))
        assertFalse(text.contains("private"))
    }

    @Test fun onlyFailingStagesAppFaultsAndCrashExitsCanTrigger() {
        val session = listOf(mapOf("source" to "session", "errorType" to "StateError", "at" to 60))
        for (reason in 1..11) {
            val facts = AutomaticDiagnosticFacts(sample(errors = session, exit = reason, stage = "listening"), 19)
            assertEquals(if (reason in 3..6) 1 else 0, facts.failures().size)
        }
        assertTrue(AutomaticDiagnosticFacts(sample(stage = "unrecognized"), 20).failures().isEmpty())
        assertFalse(AutomaticDiagnosticFacts(sample(phase = "stopped"), 20).running)
    }

    @Test fun fingerprintWindowTimestampGroupsAndBoundedHistorySurviveRestart() {
        fun attempt(at: Long, code: Int, version: String = "2.3.25+1") =
            AutomaticDiagnosticFacts(sample(at, code, version), 50)
        val first = DiagnosticCheckpoint().advance(attempt(10, 1), 100, false).copy(sessionId = "report")
        val restored = DiagnosticCheckpoint.decode(first.encode())
        assertEquals("cancelled", restored.phase)
        assertEquals("report", restored.sessionId)
        assertSame(restored, restored.advance(attempt(10, 2), 120, false))
        val same = restored.advance(attempt(11, 1), 100 + 86_400_000L, false)
        assertEquals("cancelled", same.phase)
        assertEquals(11L, same.through["voiceStages"])
        assertEquals("analyzing", same.advance(attempt(12, 1), 101 + 86_400_000L, false).phase)
        assertEquals("analyzing", restored.advance(attempt(13, 1, "2.3.26+1"), 130, false).phase)
        var many = restored
        for (i in 1..36) many = many.advance(attempt(i + 100L, i), i + 100L, true)
        assertEquals(32, many.fingerprints.size)
        assertEquals("waiting", many.phase)
        assertTrue(many.fingerprints.values.all { it >= 105L })
    }

    private inner class Fixture : AutomaticDiagnosticHost {
        override val diagnosticForeground = MutableStateFlow<Any?>(Any())
        var active: DshCarrier? = origin
        var enabled = true
        var consentFails = false
        var data = sample()
        var raw: String? = null
        var sendFails = false
        var storageFails = false
        var reads = 0
        var writes = 0
        var submissions = 0
        var duringWrite: () -> Unit = {}
        var duringRead: () -> Unit = {}
        var before: DiagnosticCheckpoint? = null
        var after: DiagnosticCheckpoint? = null
        override fun diagnosticFacts(): Map<String, Any?> {
            reads++
            duringRead()
            return data
        }
        fun coordinator(scope: CoroutineScope) = AutomaticDiagnostics(
            scope, this, DiagnosticStorage(
                { enabled }, { enabled = it; !consentFails }, { raw }, { encoded ->
                    writes++
                    duringWrite()
                    if (!storageFails) raw = encoded
                    !storageFails
                },
            ), { active }, DiagnosticSender { caller, prompt, current, created ->
                check(caller === origin && current() && !prompt.contains("private"))
                submissions++
                before = DiagnosticCheckpoint.decode(raw)
                created("report")
                after = DiagnosticCheckpoint.decode(raw)
                check(!sendFails)
            }, { 60L }, Dispatchers.Unconfined,
        )
    }

    private fun fixture(test: suspend Fixture.(CoroutineScope) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try { Fixture().test(scope) } finally { scope.cancel() }
    }

    @Test fun noOptInNoLocalOwnerOrNoForegroundNeverStartsCollection() = fixture { scope ->
        enabled = false
        val off = coordinator(scope)
        assertTrue(off.loaded)
        assertEquals(0, reads)
        active = null
        off.change(true, origin)
        assertFalse(enabled)
        enabled = true
        coordinator(scope)
        assertEquals(0, reads)
        diagnosticForeground.value = null
        active = origin
        coordinator(scope)
        assertEquals(0, reads)
        assertEquals(0, submissions)
    }

    @Test fun paidRequestWaitsForDurableConsentAndDisablingWorksEvenWhenRemote() = fixture { scope ->
        enabled = false
        consentFails = true
        val model = coordinator(scope)
        model.change(true, origin)
        assertFalse(model.enabled)
        assertTrue(model.preferenceError)
        assertEquals(0, reads)
        consentFails = false
        model.change(true, origin)
        assertTrue(model.enabled)
        assertEquals(1, submissions)
        active = null
        model.change(false, null)
        assertFalse(model.enabled)
        assertFalse(enabled)
    }

    @Test fun persistsBeforeCreateAndBeforePromptAndDoesNotReplayAmbiguousReports() = fixture { scope ->
        sendFails = true
        val model = coordinator(scope)
        assertEquals(1, submissions)
        assertEquals(mapOf("voiceStages" to 12L), before?.through)
        assertNull(before?.sessionId)
        assertEquals("report", after?.sessionId)
        assertEquals("analysis_failed", model.checkpoint.failureCode)
        val restored = coordinator(scope)
        assertEquals("report", restored.checkpoint.sessionId)
        assertEquals(1, submissions)
        sendFails = false
        data = sample(13, code = 4)
        restored.checkOnce(origin) { true }
        assertEquals(2, submissions)
        assertEquals("complete", restored.phase)
    }

    @Test fun revocationDuringCollectionOrFirstCommitCannotSubmit() = fixture { scope ->
        duringRead = { active = null }
        coordinator(scope)
        assertEquals(0, writes)
        active = origin
        duringRead = {}
        duringWrite = { active = null }
        coordinator(scope)
        assertEquals(1, writes)
        assertEquals(0, submissions)
        active = origin
        coordinator(scope)
        assertEquals(0, submissions)
    }

    @Test fun storageFailureLocksPollingAndExplicitRecoveryNeverSendsRetainedEvents() = fixture { scope ->
        storageFails = true
        val model = coordinator(scope)
        assertTrue(model.checkpoint.locked)
        assertEquals(0, submissions)
        storageFails = false
        model.checkOnce(origin) { true }
        assertEquals(1, reads)
        data = sample(14, available = false)
        model.recover(origin) { true }
        assertTrue(model.checkpoint.locked)
        data = sample(15)
        model.recover(origin) { true }
        assertFalse(model.checkpoint.locked)
        assertEquals(15L, model.checkpoint.through["voiceStages"])
        assertEquals(0, submissions)
        data = sample(16)
        model.checkOnce(origin) { true }
        assertEquals(0, submissions)
        data = sample(17, code = 9)
        model.checkOnce(origin) { true }
        assertEquals(1, submissions)
    }

    @Test fun corruptCheckpointRequiresCurrentRouteAndCompleteDurableRebuild() = fixture { scope ->
        raw = "{"
        val model = coordinator(scope)
        assertTrue(model.checkpoint.locked)
        assertEquals(0, reads)
        var onPage = true
        duringWrite = { onPage = false }
        model.recover(origin) { onPage }
        assertTrue(model.checkpoint.locked)
        assertTrue(DiagnosticCheckpoint.decode(raw).locked)
        duringWrite = {}
        storageFails = true
        model.recover(origin) { true }
        assertTrue(model.checkpoint.locked)
        storageFails = false
        model.recover(origin) { true }
        assertFalse(model.checkpoint.locked)
        assertEquals("waiting", model.phase)
        assertEquals(0, submissions)
    }
}
