package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaults
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelEntry

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsChange
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsValue
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchField
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchPatch
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchSettings
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import java.time.Instant
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSettingsLogicTest {
    private val host = FakeAgentHost()

    private fun controller(availability: AgentAvailability? = null) =
        AgentSettingsController(host, "en", availability, CoroutineScope(Dispatchers.Unconfined), EmptyCoroutineContext)
            .also { it.load() }

    @Test
    fun pickerKeepsHostOrderWithinAvailableAndConfirmedMissingGroups() {
        fun acp(id: String, installed: Boolean = false) = AgentBackendInfo("acp:" + id, id, true, installed)
        val wrapper = acp("dsh", true)
        val ambiguous = acp("duplicated", true)
        val items = listOf(
            wrapper, acp("old"), acp("agy"), acp("pi").copy(installVersion = "2"), acp("kiro"),
            acp("perch"), acp("devin"), acp("opencode").copy(hint = " detection timed out "),
            acp("qwen").copy(installVersion = "1"), acp("my-qwen").copy(installVersion = "1"),
            acp("other").copy(hint = "detection timed out"), acp("pending").copy(unchecked = true),
            acp("working", true), acp("selected"),
            acp("disabled", true), ambiguous, ambiguous.copy(installed = false),
            AgentBackendInfo("claude", "Claude", false, false),
        )
        val options = agentPickerOptions(items, setOf("acp:disabled"), "acp:selected", hasNativeDsh = true)
        assertTrue(options.nativeDsh)
        assertEquals(listOf("acp:opencode", "acp:other", "acp:pending", "acp:working", "claude"),
            options.featured.map { it.id })
        assertEquals(listOf("acp:old", "acp:agy", "acp:pi", "acp:kiro", "acp:perch", "acp:devin",
            "acp:qwen", "acp:my-qwen", "acp:selected"), options.missing.map { it.id })
        assertEquals("acp:selected", options.selectedMissing)
        assertNull(agentPickerOptions(items, setOf("acp:selected"), "acp:selected", true).selectedMissing)
        val agentOnly = agentPickerOptions(listOf(wrapper), emptySet(), "acp:dsh", hasNativeDsh = false)
        assertTrue(!agentOnly.nativeDsh && agentOnly.featured.single() === wrapper)
        val absent = agentPickerOptions(listOf(acp("dsh")), emptySet(), null, hasNativeDsh = false)
        assertTrue(absent.nativeDsh && absent.featured.isEmpty() && absent.missing.isEmpty())
    }

    @Test
    fun pickerIgnoresHiddenOrAmbiguousSelectionsEvenWithOtherMissingAgents() {
        val visible = AgentBackendInfo("acp:other", "Other", true, false)
        val hidden = listOf(" ", "acp:bad\n", "acp:gemini", "acp:dsh", "acp:duplicate", "acp:duplicate")
        val rows = hidden.map { visible.copy(id = it) } + visible
        for (selected in hidden.distinct() + listOf(null, "acp:removed")) {
            val options = agentPickerOptions(rows, emptySet(), selected, hasNativeDsh = true)
            assertTrue(options.featured.isEmpty())
            assertEquals(listOf(visible), options.missing)
            assertNull(options.selectedMissing)
        }
    }

    @Test
    fun selectedInstallableAgentOnlyExpandsTheGroupAfterConfirmedAbsence() {
        val item = AgentBackendInfo("acp:pi", "Pi", true, false, installVersion = "1")
        fun options(row: AgentBackendInfo) = agentPickerOptions(listOf(row), emptySet(), item.id, true)
        val missing = options(item)
        assertTrue(missing.featured.isEmpty())
        assertEquals(listOf(item), missing.missing)
        assertEquals(item.id, missing.selectedMissing)
        for (row in listOf(item.copy(unchecked = true), item.copy(hint = " detection timed out "), item.copy(installed = true))) {
            val result = options(row)
            assertEquals(listOf(row), result.featured)
            assertTrue(result.missing.isEmpty())
            assertNull(result.selectedMissing)
        }
    }

    @Test
    fun pickerShowsOnlyTheDisplayNameOfAKeyAndGivesInstallationProgressPriority() {
        val s = L10n.of(L10nLocale.En)
        val item = AgentBackendInfo("acp:pi", "Pi", true, true, version = "3", apiKey = buildJsonObject {
            put("name", "Work")
            put("value", "not a display name")
        })
        assertEquals("3 · ACP · API Key · Work", agentPickerSubtitle(s, item, ""))
        assertEquals("Step 2", agentPickerSubtitle(s, item, "Step 2"))
        val empty = AgentBackendInfo("claude", "Claude", false, true)
        assertNull(agentPickerSubtitle(s, empty, null))
        assertNull(agentBackendProblem(s, empty))
        val missing = empty.copy(auth = "missing")
        assertEquals(s.agentBackendNeedsLogin, agentBackendProblem(s, missing))
        assertEquals(s.agentBackendStale, agentBackendProblem(s, missing.copy(stale = true)))
        assertEquals(s.agentBackendInstallComponent, agentBackendProblem(s, missing.copy(stale = true, installVersion = "2")))
        val timeout = missing.copy(installed = false, hint = "detection timed out", installVersion = "2")
        assertEquals(s.agentDetectionTimeout, agentBackendProblem(s, timeout))
        assertEquals(s.agentNotChecked, agentBackendProblem(s, timeout.copy(unchecked = true)))
    }

    @Test fun managerResultsUpdateTheHeaderWithoutOverridingInstallOrLocalLoginState() {
        val s = L10n.of(L10nLocale.En)
        val old = buildJsonObject { put("id", "old"); put("name", "Old key") }
        val row = AgentBackendInfo("codex", "Codex", false, true, version = "1", auth = "ok",
            activeChannel = old, apiKey = old)
        val work = AgentChannelStatus("Work", assigned = true, assignedName = "Work")
        assertEquals("1 · " + s.modelChannelsRunsOn("Work"), agentBackendDetail(s, row, false, work))
        assertEquals("1 · " + s.agentBackendStale, agentBackendDetail(s, row.copy(stale = true), false, work))
        val official = AgentChannelStatus(s.channelOfficial, target = ChannelTarget("Codex", "missing", null, false))
        assertTrue(row.accountFor(official).signInMissing)
        assertNull(row.accountFor(official).apiKey)
        assertEquals("1 · " + s.agentBackendNeedsLogin, agentBackendDetail(s, row, false, official))
        val local = row.copy(id = "acp:qwen", acp = true)
        val configured = official.copy(target = ChannelTarget("Qwen", "missing", null, false, cliConfigured = true))
        assertTrue(local.accountFor(configured).localCliReady)
        assertEquals("1 · " + s.agentCliConfigured, agentBackendDetail(s, local, false, configured))
        assertFalse(local.accountFor(configured.copy(check = ChannelCheck.Failed)).localCliReady)
        assertEquals("1 · " + s.modelChannelsRunsOn("Old key"), agentBackendDetail(s, row, false))
    }

    @Test
    fun liveChoiceRequiresTheFirstSuccessfulEnabledAndKnownDetection(): Unit = runBlocking {
        val prefs = FakePrefs()
        fun visit() = AgentSettingsController(host, "en", AgentAvailability(prefs, "ssh", "box"),
            CoroutineScope(Dispatchers.Unconfined), EmptyCoroutineContext).also { it.select("claude") }
        prefs.values["agent_disabled.ssh.box"] = listOf("claude")
        val disabled = visit()
        assertNull(disabled.detectInitialChoice("claude"))
        prefs.values.clear()
        assertNull(disabled.detectInitialChoice("claude"))
        host.unknown = true
        assertNull(visit().detectInitialChoice("claude"))
        host.unknown = false
        host.listError = DshTransportException("offline")
        val failed = visit()
        assertNull(failed.detectInitialChoice("claude"))
        host.listError = null
        failed.load(refresh = true)
        assertNull(failed.detectInitialChoice("claude"))
        val ready = visit()
        assertEquals("claude", ready.detectInitialChoice("claude")?.id)
        assertNull(ready.detectInitialChoice("claude"))
    }

    @Test
    fun authenticationIsScopedToOneVisitAndRetiredWhenTheHostIsRechecked() {
        val controller = controller()
        controller.select("claude")
        controller.authentication(AgentAuthPage.Choose, direct = true)
        val first = checkNotNull(controller.state.value.authentication)
        controller.authentication(AgentAuthPage.Login)
        assertTrue(controller.state.value.authentication === first)
        controller.checkingChannel(first, true)
        val checking = checkNotNull(controller.state.value.authentication)
        assertTrue(checking !== first && checking.awaitingChannel && checking.direct)
        controller.checkingChannel(first, false)
        assertTrue(controller.state.value.authentication === checking)
        controller.authentication(null)
        controller.authentication(AgentAuthPage.Choose)
        val second = checkNotNull(controller.state.value.authentication)
        assertTrue(second !== first && !second.awaitingChannel)
        controller.load(refresh = true)
        assertNull(controller.state.value.authentication)
    }

    @Test
    fun choosingNeedsAnActualChannelForTheRequestedBackend() {
        val row = ChannelSummary("active", "Work", emptyMap(), emptyList(), setOf("acp:pi"), setOf("claude"), true)
        val target = ChannelTarget("Claude", null, "retired", false)
        fun directory(assigned: ChannelTarget) = ChannelDirectory(listOf(row), mapOf(
            "claude" to assigned, "acp:pi" to ChannelTarget("Pi", null, null, true)))
        assertTrue(!directory(target).hasAgentRoute("claude"))
        assertTrue(!directory(target).hasAgentRoute("codex"))
        assertTrue(!directory(target.copy(active = null)).hasAgentRoute("claude"))
        assertTrue(directory(target.copy(active = "active")).hasAgentRoute("claude"))
        assertTrue(directory(target).hasAgentRoute("acp:pi"))
    }

    @Test
    fun installAndRepairRespectTheAdvertisedInstallerAndTimeout() {
        val missing = AgentBackendInfo("acp:pi", "Pi", acp = true, installed = false, installVersion = "1")
        assertTrue(missing.supports(AgentMaintenance.Install))
        assertTrue(!missing.copy(hint = " detection timed out ").supports(AgentMaintenance.Install))
        assertTrue(!missing.copy(unchecked = true).supports(AgentMaintenance.Install))
        assertTrue(!missing.copy(installVersion = null).supports(AgentMaintenance.Install))
        val managed = missing.copy(canUninstall = true)
        assertTrue(!managed.supports(AgentMaintenance.Install))
        assertTrue(managed.supports(AgentMaintenance.Repair))
        assertTrue(!managed.copy(stale = true).supports(AgentMaintenance.Repair))
        assertTrue(managed.copy(installed = true, stale = true).supports(AgentMaintenance.Update))
        val directCli = AgentBackendInfo("acp:kiro", "Kiro", acp = true, installed = true, stale = true, installVersion = "2")
        assertTrue(directCli.supports(AgentMaintenance.Update))
        assertTrue(!directCli.copy(installVersion = null).supports(AgentMaintenance.Update))
        assertNull(manualAgentInstall("acp:custom-qwen"))
        assertEquals("npm i -g @qwen-code/qwen-code", manualAgentInstall("acp:qwen"))
    }

    @Test
    fun maintenanceRequiresExactOwnerSnapshotAndConfirmationAndNeverRetriesWrites() {
        host.managed = true
        val controller = controller()
        controller.select("claude")
        val shown = controller.state.value
        val target = shown.backends.first()
        fun remove(confirmed: Boolean, current: Boolean = true) =
            controller.maintain(target, shown.detection, AgentMaintenance.Uninstall, confirmed) { current }
        remove(false)
        remove(true, current = false)
        controller.maintain(target.copy(), shown.detection, AgentMaintenance.Uninstall, true) { true }
        assertTrue(host.calls.none { it.first == "uninstall" })
        host.removeError = DshRemoteException("agent-backends/agent-in-use", "busy")
        remove(true)
        assertEquals(AgentMaintenanceResult.InUse, controller.state.value.outcome)
        assertTrue(controller.state.value.detection > shown.detection)
        remove(true)
        assertEquals(buildJsonObject { put("backend", "claude"); put("confirm", true) },
            host.calls.single { it.first == "uninstall" }.second)
        val next = controller.state.value
        host.removeError = DshTransportException("lost")
        controller.maintain(next.backends.first(), next.detection, AgentMaintenance.Uninstall, true) { true }
        assertEquals(AgentMaintenanceResult.UninstallFailed, controller.state.value.outcome)
        assertEquals(2, host.calls.count { it.first == "uninstall" })
    }

    @Test
    fun verificationRequiresExplicitCapabilityAndConfirmationForTheCurrentAgySnapshot() {
        val action = AgentMaintenance.VerifyInstall
        val candidate = AgentBackendInfo("acp:agy", "Antigravity", true, true, canVerifyInstall = true)
        assertTrue(candidate.supports(action))
        assertTrue(!candidate.copy(id = "acp:custom-agy").supports(action))
        assertTrue(!candidate.copy(installed = false).supports(action))
        assertTrue(!candidate.copy(unchecked = true).supports(action))
        assertTrue(!candidate.copy(canUninstall = true).supports(action))
        assertTrue(!AgentBackendInfo.fromJson(buildJsonObject {
            put("id", "acp:agy")
            put("installed", true)
            put("canVerifyInstall", "true")
        }).supports(action))

        host.backend = "acp:agy"
        host.live["claude/1"] = "idle"
        val controller = controller()
        controller.select(host.backend)
        fun verify(page: AgentSettingsState, confirm: Boolean = true, current: Boolean = true) {
            controller.maintain(page.backends.first(), page.detection, action, confirm) { current }
        }
        verify(controller.state.value) // An older host omitted the capability.
        host.canVerifyInstall = true
        controller.load(refresh = true)
        val previous = controller.state.value
        verify(previous, confirm = false)
        verify(previous, current = false)
        controller.load(refresh = true)
        verify(previous)
        assertTrue(host.calls.none { it.first == "verify-install" })

        val readback = CompletableDeferred<Unit>()
        host.listGate = readback
        host.verifyInstall = {
            host.listReply = managedAgySnapshot()
            buildJsonObject { put("ok", true) }
        }
        val fresh = controller.state.value
        verify(fresh)
        verify(fresh)
        assertEquals(AgentMaintenance.VerifyInstall, controller.state.value.maintenance)
        assertTrue(!controller.state.value.refreshing)
        assertNull(controller.state.value.outcome)
        assertEquals(buildJsonObject { put("backend", "acp:agy"); put("confirm", true) },
            host.calls.single { it.first == "verify-install" }.second)
        assertEquals(cachedList, host.calls.last { it.first == "list" }.second)
        readback.complete(Unit)
        val managed = fresh.backends.first().copy(canUninstall = true, canVerifyInstall = false)
        assertEquals(fresh.copy(outcome = AgentMaintenanceResult.Verified, backends = listOf(managed, fresh.backends.last())),
            controller.state.value)
        verify(controller.state.value)
        controller.load(refresh = true)
        assertNull(controller.state.value.outcome)
        assertEquals(1, host.calls.count { it.first == "verify-install" })
    }

    private val cachedList = buildJsonObject {
        put("lang", "en")
        put("refresh", false)
        putJsonArray("only") { }
    }

    // Deliberately omit other agents and live sessions and change auth. Only management flags may be merged.
    private fun managedAgySnapshot(installed: Boolean = true, unknown: Boolean = false, count: Int = 1) = buildJsonObject {
        putJsonArray("backends") {
            repeat(count) {
                addJsonObject {
                    put("id", "acp:agy")
                    put("installed", installed)
                    put("unknown", unknown)
                    put("auth", "missing")
                    put("canUninstall", true)
                }
            }
        }
    }

    @Test
    fun verificationNeverAssumesOwnershipFromASingleReplyOrRetriesTheWrite() {
        host.backend = "acp:agy"
        host.canVerifyInstall = true
        fun checkResult(
            expected: AgentMaintenanceResult = AgentMaintenanceResult.VerifyFailed,
            reply: () -> JsonElement?,
        ) {
            host.managed = false
            host.listError = null
            host.listReply = null
            host.verifyInstall = reply
            val controller = controller()
            controller.select(host.backend)
            val page = controller.state.value
            host.calls.clear()
            controller.maintain(page.backends.first(), page.detection, AgentMaintenance.VerifyInstall, true) { true }
            assertEquals(listOf("verify-install", "list"), host.calls.map { it.first })
            assertEquals(cachedList, host.calls.last().second)
            assertEquals(expected, controller.state.value.outcome)
            assertEquals(page.detection, controller.state.value.detection)
            assertEquals(host.managed, controller.state.value.backends.first().canUninstall)
            assertNull(controller.state.value.maintenance)
            assertNull(controller.state.value.loadError)
            host.listError = null
            host.listReply = null
            controller.load(refresh = true)
            assertTrue(controller.state.value.detection > page.detection)
            assertNull(controller.state.value.outcome)
            assertEquals(1, host.calls.count { it.first == "verify-install" })
        }
        checkResult { buildJsonObject { put("ok", true) } } // Still unmanaged on readback.
        for (invalid in listOf(managedAgySnapshot(installed = false), managedAgySnapshot(unknown = true),
            managedAgySnapshot(count = 0), managedAgySnapshot(count = 2))) {
            checkResult { host.listReply = invalid; buildJsonObject { put("ok", true) } }
        }
        checkResult {
            host.listError = DshTransportException("offline")
            buildJsonObject { put("ok", true) }
        }
        checkResult { buildJsonObject { put("ok", false) } }
        checkResult { host.managed = true; buildJsonObject { } }
        checkResult { host.managed = true; buildJsonObject { put("ok", "true") } }
        checkResult { host.managed = true; throw DshTransportException("reply lost") }
        checkResult { throw DshRemoteException("agent-backends/unmanaged-installation", "different binary") }
        checkResult(AgentMaintenanceResult.InUse) { throw DshRemoteException("agent-backends/agent-in-use", "busy") }
    }

    @Test
    fun lateVerificationReadbackCannotChangeAReopenedAgyDetail() {
        host.backend = "acp:agy"
        host.canVerifyInstall = true
        val controller = controller()
        controller.select(host.backend)
        val page = controller.state.value
        val readback = CompletableDeferred<Unit>()
        host.listGate = readback
        host.verifyInstall = { host.managed = true; buildJsonObject { put("ok", true) } }
        controller.maintain(page.backends.first(), page.detection, AgentMaintenance.VerifyInstall, true) { true }
        assertEquals(cachedList, host.calls.last().second)
        controller.select(null)
        controller.select(host.backend)
        readback.complete(Unit)
        assertEquals(page, controller.state.value)
    }

    @Test
    fun loadShowsBackendsLiveSessionsAndLimits() {
        host.live = mutableMapOf("claude/1" to "idle", "claude/old" to "disposed")
        val state = controller().state.value

        assertEquals(AgentSettingsPhase.Ready, state.phase)
        assertEquals(listOf("claude", "acp:dsh"), state.backends.map { it.id })
        assertEquals(listOf("claude/1"), state.live.map { it.key })
        assertEquals(10, state.limits?.idleMinutes)
        assertNull(state.disabled)
    }

    @Test
    fun hostWithoutAgentsIsUnsupportedAndOtherFailuresCanRetry() {
        host.listError = DshRemoteException("agent-backends/unsupported", "no")
        assertEquals(AgentSettingsPhase.Unsupported, controller().state.value.phase)

        host.listError = DshTransportException("offline")
        val controller = controller()
        assertEquals(AgentSettingsPhase.Failed, controller.state.value.phase)
        assertEquals(0, controller.state.value.detection)
        host.listError = null
        controller.load()
        assertEquals(AgentSettingsPhase.Ready, controller.state.value.phase)
        assertTrue(controller.state.value.detection > 0)
        assertNull(controller.state.value.loadError)
    }

    @Test
    fun piTransportWaitsForReadbackAndBlocksDuplicateWrites() {
        host.backend = "acp:pi"
        host.piTransport = "acp"
        val controller = controller()
        val gate = CompletableDeferred<Unit>()
        host.writeGate = gate
        controller.setPiTransport("rpc")
        controller.setPiTransport("rpc")
        assertEquals(AgentLimit.PiTransport, controller.state.value.saving)
        assertEquals("acp", controller.state.value.limits?.piTransport)
        assertEquals("acp", controller.state.value.backends.first().piTransport)
        gate.complete(Unit)
        assertEquals("rpc", host.writes().single().second.getValue("piTransport").jsonPrimitive.content)
        assertTrue(host.calls.last().let { it.first == "settings" && it.second.isEmpty() })
        assertEquals("rpc", controller.state.value.limits?.piTransport)
        assertEquals("rpc", controller.state.value.backends.first().piTransport)
        assertNull(controller.state.value.notice)
        assertNull(controller.state.value.saving)
    }

    @Test
    fun piTransportMismatchFailureAndMissingConfirmationNeverResend() {
        host.backend = "acp:pi"
        host.piTransport = "rpc"
        val controller = controller()
        host.ignoreWrites = true
        controller.setPiTransport("acp")
        assertEquals(AgentNotice.LimitFailed(""), controller.state.value.notice)
        host.loseWriteReply = true
        controller.setPiTransport("acp")
        assertTrue(controller.state.value.notice is AgentNotice.LimitFailed)
        host.omitTransport = true
        controller.setPiTransport("acp")
        assertEquals(AgentNotice.Unconfirmed, controller.state.value.notice)
        assertEquals("rpc", controller.state.value.limits?.piTransport)
        assertEquals("rpc", controller.state.value.backends.first().piTransport)
        assertEquals(3, host.writes().size)
    }

    @Test
    fun unsupportedUncheckedAndInvalidPiTransportCannotWrite() {
        host.backend = "acp:pi"
        controller().setPiTransport("rpc")
        host.piTransport = "acp"
        host.unknown = true
        controller().setPiTransport("rpc")
        host.unknown = false
        host.settingsUnreadable = true
        controller().setPiTransport("rpc")
        host.settingsUnreadable = false
        val controller = controller()
        assertTrue(runCatching { controller.setPiTransport("auto") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(host.writes().isEmpty())
    }

    @Test
    fun limitIsWrittenOnceAndShownAsTheHostReadsItBack() {
        val controller = controller()
        controller.setIdleMinutes(30)
        assertEquals(30, controller.state.value.limits?.idleMinutes)
        assertNull(controller.state.value.notice)

        host.ignoreWrites = true
        controller.setMaxLive(5)
        assertEquals(2, controller.state.value.limits?.maxLive)
        assertEquals(AgentNotice.LimitFailed(""), controller.state.value.notice)
        assertEquals(2, host.writes().size)
    }

    @Test
    fun lostWriteReplyIsSettledByReadingNotByResending() {
        val controller = controller()
        host.loseWriteReply = true
        controller.setIdleMinutes(30)
        assertEquals(30, controller.state.value.limits?.idleMinutes)
        assertNull(controller.state.value.notice)

        host.settingsUnreadable = true
        controller.setMaxLive(4)
        assertEquals(AgentNotice.Unconfirmed, controller.state.value.notice)
        assertEquals(2, host.writes().size)
    }

    @Test
    fun codexLaunchReadbackIsAuthoritativeAndIgnoresEditorsFromOtherHosts() {
        val controller = controller()
        val docs = CodexLaunchField.ProjectDocs
        val tools = CodexLaunchField.ToolOutput
        for (invalid in listOf("", "1023", "1048577", "1.5", "-1", "1e6", "21474836488")) {
            assertNull(docs.parseBudget(invalid))
        }
        assertEquals(68960, docs.parseBudget("68960"))
        assertEquals(1048576, docs.parseBudget("1048576"))
        assertEquals(512, tools.parseBudget("512"))
        assertNull(tools.parseBudget("65537"))
        fun options() = checkNotNull(controller.state.value.limits?.codexLaunch)
        val original = options()
        val update = CodexLaunchPatch(docs, 131072)
        controller.setCodexLaunch(CodexLaunchSettings(), update)
        assertTrue(host.writes().isEmpty())
        host.loseWriteReply = true
        controller.setCodexLaunch(original, update)
        assertEquals(131072, options()[docs])
        assertNull(controller.state.value.notice)
        controller.setCodexLaunch(original, CodexLaunchPatch(tools, 512))
        assertEquals(1, host.writes().size)
        host.loseWriteReply = false
        host.ignoreWrites = true
        controller.setCodexLaunch(options(), CodexLaunchPatch(docs, null))
        assertEquals(131072, options()[docs])
        assertEquals(AgentNotice.LimitFailed(""), controller.state.value.notice)
        host.ignoreWrites = false
        controller.setCodexLaunch(options(), CodexLaunchPatch(docs, null))
        assertNull(options()[docs])
        assertNull(controller.state.value.notice)
        assertEquals(3, host.writes().size)
    }

    @Test
    fun oldContextPreferenceIsNeverSentBackWithLimits() {
        host.codexContext = true
        controller().setMaxLive(4)
        assertFalse(host.writes().single().second.containsKey("codexExtendedContext"))
    }

    @Test
    fun sessionThatStartedWorkingAfterTheListStillNeedsConfirmation() {
        host.live = mutableMapOf("claude/1" to "idle", "claude/2" to "idle")
        val controller = controller()
        host.live["claude/2"] = "requires-action"

        controller.requestEnd(controller.state.value.live)
        assertEquals(2, controller.state.value.confirmEnd?.size)
        assertTrue(host.closed().isEmpty())

        host.live["claude/new"] = "running"
        controller.confirmEnd()
        assertEquals(listOf("claude/1", "claude/2"), host.closed())
        assertEquals(listOf("claude/new"), controller.state.value.live.map { it.key })
        assertNull(controller.state.value.notice)
    }

    @Test
    fun endingALateRowDoesNotTouchTheNewInstance() {
        host.live = mutableMapOf("claude/1" to "idle")
        val controller = controller()
        val prior = controller.state.value.live.single().copy(instanceId = "earlier-process")
        controller.requestEnd(listOf(prior))
        assertTrue(host.closed().isEmpty())
        assertEquals(AgentNotice.Unconfirmed, controller.state.value.notice)
    }

    @Test
    fun cancelledConfirmationEndsNothing() {
        host.live = mutableMapOf("claude/1" to "running")
        val controller = controller()
        controller.requestEnd(controller.state.value.live.filter { it.key == "claude/1" })
        controller.cancelEnd()

        assertNull(controller.state.value.confirmEnd)
        assertTrue(controller.state.value.ending.isEmpty())
        assertTrue(host.closed().isEmpty())
    }

    @Test
    fun endingReportsOnlySessionsStillAlive() {
        host.live = mutableMapOf("claude/1" to "idle")
        val controller = controller()
        host.closeError = DshRemoteException("agent-backends/failed", "busy")
        controller.requestEnd(controller.state.value.live.filter { it.key == "claude/1" })
        assertEquals(AgentNotice.EndFailed("busy"), controller.state.value.notice)
        assertTrue(controller.state.value.ending.isEmpty())

        host.closeError = DshRemoteException("agent-backends/not-live", "gone")
        host.closeRemoves = true
        controller.requestEnd(controller.state.value.live.filter { it.key == "claude/1" })
        assertNull(controller.state.value.notice)
        assertTrue(controller.state.value.live.isEmpty())
    }

    @Test
    fun switchIsSavedUnderTheDartKeyAndToldToTheHost() {
        val prefs = FakePrefs()
        prefs.values["agent_disabled.ssh.box"] = listOf("codex")
        val controller = controller(AgentAvailability(prefs, "ssh", "box"))

        controller.setEnabled("claude", false)
        assertEquals(listOf("claude", "codex"), prefs.values["agent_disabled.ssh.box"])
        assertEquals(setOf("claude", "codex"), controller.state.value.disabled)
        val sync = host.calls.single { it.first == "hive-availability" }.second
        assertEquals("claude", sync.getValue("backend").jsonPrimitive.content)
        assertEquals("true", sync.getValue("disabled").jsonPrimitive.content)
        assertEquals(listOf("claude", "codex"), sync.getValue("initial").jsonArray.map { it.jsonPrimitive.content })

        controller.setEnabled("claude", true)
        assertEquals(listOf("codex"), prefs.values["agent_disabled.ssh.box"])
    }

    @Test
    fun failedSaveAndProtectedBackendChangeNothingOnTheHost() {
        val prefs = FakePrefs().apply { refuseWrites = true }
        val controller = controller(AgentAvailability(prefs, "local", "local"))

        controller.setEnabled("claude", false)
        assertEquals(AgentNotice.SaveFailed, controller.state.value.notice)
        assertEquals(emptySet<String>(), controller.state.value.disabled)
        controller.setEnabled("acp:dsh", false)
        assertTrue(host.calls.none { it.first == "hive-availability" })
    }

    @Test
    fun olderListReplyCannotReplaceANewerOne() {
        val slow = CompletableDeferred<Unit>()
        host.listGate = slow
        val controller = controller()
        host.listGate = null
        host.live = mutableMapOf("claude/2" to "idle")
        controller.load(refresh = true)
        slow.complete(Unit)

        assertEquals(listOf("claude/2"), controller.state.value.live.map { it.key })
    }

    @Test
    fun rowsDescribeWhatStandsInTheWayOrHowTheAgentSignsIn() {
        val strings = L10n.of(L10nLocale.Zh)
        val ready = AgentBackendInfo("claude", "Claude", acp = false, installed = true, auth = "ok", version = "2.1")
        assertEquals("2.1 · 已用账号登录", agentBackendDetail(strings, ready, false))
        assertEquals("2.1 · 版本过旧", agentBackendDetail(strings, ready.copy(stale = true), false))
        assertEquals("已停用", agentBackendDetail(strings, ready, true))
        assertEquals("未安装", agentBackendDetail(strings, ready.copy(installed = false), false))
        assertEquals(
            "检测超时",
            agentBackendDetail(strings, ready.copy(installed = false, hint = "detection timed out"), false),
        )
    }

    @Test
    fun readLiveUsesEmptyOnlyFilterAndAgyConfigSavesAndReadsBack() {
        host.live = mutableMapOf("claude/1" to "idle")
        val controller = controller()
        controller.requestEnd(controller.state.value.live.filter { it.key == "claude/1" })
        val liveCheck = host.calls.last { it.first == "list" }.second
        assertEquals("[]", liveCheck["only"].toString())

        controller.loadAgyConfig()
        assertEquals("", controller.state.value.agySettings?.planner)
        assertEquals(listOf("gemini-4-neon"), controller.state.value.agyCatalog?.models?.map { it.id })

        controller.saveAgySettings(planner = "gemini-4-neon-high", useG1Credits = true)
        assertEquals("gemini-4-neon-high", controller.state.value.agySettings?.planner)
        assertEquals(true, controller.state.value.agySettings?.useG1Credits)
        assertNull(controller.state.value.notice)
        assertTrue(host.calls.last { it.first == "agy-settings" }.second.isEmpty())
        controller.saveAgySettings(executor = "Gemini Helium (Medium)")
        assertEquals("Gemini Helium (Medium)", controller.state.value.agySettings?.executor)
        assertNull(controller.state.value.notice)
        controller.saveAgySettings(executor = "")
        assertEquals("", controller.state.value.agySettings?.executor)
        assertEquals("gemini-4-neon-high", controller.state.value.agySettings?.planner)
        assertEquals(true, controller.state.value.agySettings?.useG1Credits)
        assertNull(controller.state.value.notice)
        assertTrue(host.calls.last { it.first == "agy-settings" }.second.isEmpty())
        host.ignoreWrites = true
        controller.saveAgySettings(planner = "gemini-4-neon-low")
        assertEquals("gemini-4-neon-high", controller.state.value.agySettings?.planner)
        assertEquals(AgentNotice.Unconfirmed, controller.state.value.notice)
        host.oldAgy = true
        controller.loadAgyConfig(reloadCatalog = true)
        assertNull(controller.state.value.agySettings)
        assertNull(controller.state.value.agyCatalog)
        assertTrue(controller.state.value.agySettingsUnsupported)
        val count = host.calls.size
        controller.saveAgySettings(useG1Credits = false)
        assertEquals(count, host.calls.size)
    }

    @Test
    fun agyRedetectSupersedesPendingReadsAndManualRefreshBypassesHostCache() {
        val controller = controller()
        val prior = CompletableDeferred<Unit>()
        host.agyReadGate = prior
        controller.loadAgyConfig(detection = 1)
        assertFalse(controller.needsAgyLoad(1))
        assertTrue(controller.needsAgyLoad(2))
        assertTrue(host.calls.last { it.first == "agy-models" }.second.isEmpty())

        host.agyReadGate = null
        host.agyPlanner = "gemini-4-neon-high"
        controller.loadAgyConfig(detection = 2)
        assertEquals("true", host.calls.last { it.first == "agy-models" }.second["refresh"].toString())
        prior.complete(Unit)
        assertEquals(2, controller.state.value.agyLoadedDetection)
        assertEquals("gemini-4-neon-high", controller.state.value.agySettings?.planner)
        assertEquals("gemini-4-neon", controller.state.value.agyCatalog?.models?.single()?.id)
        controller.loadAgyConfig(reloadCatalog = true, detection = 2)
        assertEquals(3, host.calls.count { it.first == "agy-models" })
        assertEquals("true", host.calls.last { it.first == "agy-models" }.second["refresh"].toString())
    }

    @Test
    fun agyNeedsLoadTracksDetectionAndReloadPreservesVisibleValuesUntilUnsupported() {
        val controller = controller()
        assertTrue(controller.needsAgyLoad(1))
        controller.loadAgyConfig(reloadCatalog = true, detection = 1)
        assertFalse(controller.needsAgyLoad(1))
        assertTrue(controller.needsAgyLoad(2))
        assertEquals("", controller.state.value.agySettings?.planner)
        assertEquals(listOf("gemini-4-neon"), controller.state.value.agyCatalog?.models?.map { it.id })

        host.agyPlanner = "gemini-4-neon-high"
        controller.loadAgyConfig(reloadCatalog = false, detection = 2)
        assertFalse(controller.needsAgyLoad(2))
        assertEquals("gemini-4-neon-high", controller.state.value.agySettings?.planner)
        assertEquals(listOf("gemini-4-neon"), controller.state.value.agyCatalog?.models?.map { it.id })

        host.oldAgy = true
        controller.loadAgyConfig(reloadCatalog = true, detection = 3)
        assertNull(controller.state.value.agySettings)
        assertNull(controller.state.value.agyCatalog)
        assertTrue(controller.state.value.agySettingsUnsupported)
        assertFalse(controller.needsAgyLoad(3))
        assertTrue(controller.needsAgyLoad(4))
    }

    @Test fun fusionUsesOnlyActualAcpIdsAndRequiresSupportedVersionAndAccount() {
        val devin = AgentBackendInfo("acp:devin", "Devin", true, true, version = "devin 3000.10.20")
        val ordinary = AgentOption("diffusion", "Diffusion")
        val pair = AgentOption("opaque-choice", "Fusion · Lead + Sidekick")
        val defaults = AgentChatDefaults(models = listOf(ordinary, pair, pair))
        assertEquals(listOf(pair), modelPreferences(devin, defaults, null).filter { it.isPair(devin.id) })
        for (unavailable in listOf(devin.copy(version = "3000.10.19"), devin.copy(auth = "missing"))) {
            assertEquals(listOf(ordinary), modelPreferences(unavailable, defaults, null))
        }
    }

    @Test fun agyAddsOnlyCatalogPairsToLearnedModelsAndChecksAccess() {
        val agy = AgentBackendInfo("acp:agy", "AGY", true, true, oauth = "ok")
        val ordinary = AgentOption("learned", "ACP model")
        val fallback = AgentOption("gemini-4-neon", "Gemini Neon")
        val orch = AgentOption("gemini-pro-orchestrator", "Orchestrator")
        val catalog = AgyModelCatalog(listOf(
            AgyModelEntry(fallback.id, fallback.label),
            AgyModelEntry(orch.id, orch.label),
            AgyModelEntry(orch.id, orch.label),
        ))
        assertEquals(listOf(fallback, orch), modelPreferences(agy, AgentChatDefaults(), catalog))
        assertEquals(listOf(orch), modelPreferences(agy, AgentChatDefaults(), catalog, allowOrdinaryCatalogModels = false))
        assertEquals(listOf(ordinary, orch), modelPreferences(agy, AgentChatDefaults(models = listOf(ordinary)), catalog))
        val learned = AgentChatDefaults(models = listOf(orch))
        assertEquals(listOf(orch), modelPreferences(agy, learned, catalog))
        assertTrue(modelPreferences(agy, learned, AgyModelCatalog()).isEmpty())
        assertTrue(modelPreferences(agy, learned, null).isEmpty())
        val missing = agy.copy(oauth = "missing")
        assertEquals(listOf(fallback), modelPreferences(missing, AgentChatDefaults(), catalog))
        assertTrue(modelPreferences(missing, learned, catalog).isEmpty())
        val assigned = missing.copy(activeChannel = buildJsonObject { put("id", "work") })
        assertEquals(listOf(orch), modelPreferences(assigned, learned, catalog))
        val named = AgyModelCatalog(listOf(AgyModelEntry("opaque", "Orchestrator (Neon)")))
        assertTrue(named.offersOrchestrator())
        val opaque = AgentChatDefaults(models = listOf(AgentOption("opaque", "Generic")))
        val pair = modelPreferences(agy, opaque, named).single()
        assertEquals(AgentOption("opaque", "Orchestrator (Neon)"), pair)
        assertTrue(pair.isPair("acp:agy"))
        assertFalse(pair.isPair("acp:devin"))
        assertTrue(AgentOption("vendor/ORCHESTRATOR:neon", "Neon").isPair("acp:agy"))
        assertFalse(AgentOption("orchestrator2", "NonOrchestrator").isPair("acp:agy"))
        assertTrue(modelPreferences(missing, opaque, named).isEmpty())
        val planner = AgentOption("gemini-4-neon-high", "Gemini Neon (High)")
        assertEquals(planner, agyRoleSelection(listOf(planner), "Gemini Neon (High)"))
        assertEquals(planner, agyRoleSelection(listOf(planner), "GEMINI-4-NEON-HIGH"))
    }

    @Test
    fun liveStatusAndFolderNames() {
        val strings = L10n.of(L10nLocale.Zh)
        val now = Instant.parse("2026-01-01T00:05:00Z")
        val idle = AgentLiveSession("k", "claude", "s", "/a/b", "idle", lastActive = now.minusSeconds(180))
        assertEquals("空闲 3 分钟", agentLiveStatus(strings, idle, now))
        assertEquals("空闲", agentLiveStatus(strings, idle.copy(lastActive = null), now))
        assertEquals("等你确认", agentLiveStatus(strings, idle.copy(status = "requires-action"), now))
        assertEquals("dsh-app", folderName("C:\\work\\dsh-app\\"))
        assertNull(folderName("/"))
    }
}

private class FakeAgentHost : AgentChannel {
    val calls = mutableListOf<Pair<String, JsonObject>>()
    var live = mutableMapOf<String, String>()
    var idleMinutes = 10
    var maxLive = 2
    var codexContext: Boolean? = false
    private var docsBudget: Int? = null
    var listError: Exception? = null
    var listReply: JsonObject? = null
    var listGate: CompletableDeferred<Unit>? = null
    var closeError: Exception? = null
    var closeRemoves = false
    var piTransport: String? = null
    var omitTransport = false
    var writeGate: CompletableDeferred<Unit>? = null
    var ignoreWrites = false
    var loseWriteReply = false
    var settingsUnreadable = false
    var backend = "claude"
    var canVerifyInstall: Boolean? = null
    var verifyInstall: () -> JsonElement? = { null }
    var managed = false
    var unknown = false
    var removeError: Exception? = null
    var agyPlanner = ""
    var agyExecutor = ""
    var agyCredits = false
    var oldAgy = false
    var agyReadGate: CompletableDeferred<Unit>? = null

    fun writes() = calls.filter { it.first == "settings" && it.second.isNotEmpty() }

    fun closed() = calls.filter { it.first == "close" }.map { it.second.getValue("key").jsonPrimitive.content }

    override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement? {
        calls += op to args
        if (oldAgy && op.startsWith("agy-")) throw DshRemoteException("agent-backends/unknown-op", "old")
        if (op.startsWith("agy-") && agyReadGate != null) {
            agyReadGate?.await()
            throw DshRemoteException("agent-backends/unknown-op", "late response from previous detection")
        }
        return when (op) {
            "list" -> {
                listError?.let { throw it }
                // The reply is what the Host held when the request arrived.
                val reply = listReply ?: snapshot()
                listGate?.await()
                reply
            }
            "settings" -> settings(args)
            "agy-models" -> buildJsonObject {
                putJsonArray("models") {
                    addJsonObject {
                        put("id", "gemini-4-neon")
                        put("label", "Gemini Neon")
                        putJsonArray("efforts") { add("low"); add("high") }
                    }
                }
            }
            "agy-settings" -> {
                if (!ignoreWrites) args["planner"]?.let { agyPlanner = it.jsonPrimitive.content }
                args["executor"]?.let { agyExecutor = it.jsonPrimitive.content }
                args["useG1Credits"]?.let { agyCredits = it.jsonPrimitive.content.toBoolean() }
                buildJsonObject {
                    put("orchestrator", buildJsonObject {
                        put("planner", agyPlanner)
                        put("executor", agyExecutor)
                    })
                    put("useG1Credits", agyCredits)
                }
            }
            "verify-install" -> verifyInstall()
            "uninstall" -> {
                removeError?.let { throw it }
                buildJsonObject { }
            }
            "close" -> {
                val key = args.getValue("key").jsonPrimitive.content
                if (closeError == null || closeRemoves) live.remove(key)
                closeError?.let { throw it }
                null
            }
            else -> null
        }
    }

    private suspend fun settings(args: JsonObject): JsonElement {
        if (args.isEmpty()) {
            if (settingsUnreadable) throw DshTransportException("offline")
        } else {
            writeGate?.await()
            if (!ignoreWrites) {
                args["piTransport"]?.let { piTransport = it.jsonPrimitive.content }
                args["idleMinutes"]?.let { idleMinutes = it.jsonPrimitive.content.toInt() }
                args["maxLive"]?.let { maxLive = it.jsonPrimitive.content.toInt() }
                (args["codexLaunch"] as? JsonObject)?.get("project_doc_max_bytes")?.let {
                    docsBudget = it.jsonPrimitive.content.toIntOrNull()
                }
            }
            if (loseWriteReply) throw DshTransportException("reply lost")
        }
        return buildJsonObject {
            if (!omitTransport) piTransport?.let { put("piTransport", it) }
            put("idleMinutes", idleMinutes)
            put("maxLive", maxLive)
            codexContext?.let { put("codexExtendedContext", it) }
            put("codexLaunch", buildJsonObject { docsBudget?.let { put("project_doc_max_bytes", it) } })
        }
    }

    private fun snapshot() = buildJsonObject {
        putJsonArray("backends") {
            addJsonObject {
                put("id", backend)
                piTransport?.let { put("piTransport", it) }
                put("label", if (backend == "acp:agy") "Antigravity" else "Claude")
                if (backend.startsWith("acp:")) put("kind", "acp")
                put("installed", true)
                put("canUninstall", managed)
                canVerifyInstall?.let { put("canVerifyInstall", it) }
                if (unknown) put("unknown", true)
            }
            addJsonObject {
                put("id", "acp:dsh")
                put("kind", "acp")
                put("installed", true)
            }
        }
        putJsonArray("live") {
            for ((key, status) in live) {
                addJsonObject {
                    put("key", key)
                    put("backendId", "claude")
                    put("status", status)
                }
            }
        }
    }
}

private class FakePrefs : PrefsStore {
    val values = mutableMapOf<String, List<String>>()
    var refuseWrites = false

    override fun contains(key: String) = key in values
    override fun keys(): Set<String> = values.keys
    override fun value(key: String): PrefsValue? = values[key]?.let { PrefsValue.PrefsStringList(it) }
    override fun snapshot(): Map<String, PrefsValue> = values.mapValues { PrefsValue.PrefsStringList(it.value) }
    override fun boolean(key: String): Boolean? = null
    override fun long(key: String): Long? = null
    override fun double(key: String): Double? = null
    override fun string(key: String): String? = null
    override fun stringList(key: String): List<String>? = values[key]
    override fun putBoolean(key: String, value: Boolean) = false
    override fun putLong(key: String, value: Long) = false
    override fun putDouble(key: String, value: Double) = false
    override fun putString(key: String, value: String) = false
    override fun putStringList(key: String, value: List<String>): Boolean {
        if (refuseWrites) return false
        values[key] = value
        return true
    }
    override fun remove(key: String) = values.remove(key) != null
    override fun clear(): Boolean {
        values.clear()
        return true
    }
    override fun changes(keys: Set<String>?): Flow<PrefsChange> = emptyFlow()
}
