package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionCapabilities
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentControlsTest {
    @Test fun piModelReadbackUsesTheFullKeyAndNeverSelectsAnImplicitModel() {
        val caps = AgentSessionCapabilities.fromJson(Json.parseToJsonElement(
            """{"models":{"current":"lab/m","options":[
                {"id":"other/m","label":"other/Model"},
                {"id":"lab/m","label":"lab/Model"}
            ]}}"""))
        val chat = AgentChat("acp:pi", capabilities = caps)
        assertEquals("lab", chat.modelChannel(emptyList()))
        assertEquals("lab · Model", chat.modelRoute(caps.model, null))
        assertEquals("lab/Model", controlOptionLabel(caps.models, caps.model))
        assertEquals("lab/m", caps.models.single { it.id == caps.model }.id)

        val unknown = chat.copy(capabilities = caps.copy(model = "third/org/m"))
        assertEquals("third · org/m", unknown.modelRoute(unknown.capabilities.model, null))
        assertEquals("third/org/m", controlOptionLabel(caps.models, unknown.capabilities.model))
        val missing = chat.copy(capabilities = caps.copy(model = null))
        assertNull(missing.modelChannel(emptyList()))
        assertNull(missing.modelRoute(missing.capabilities.model, "lab"))
        assertNull(controlOptionLabel(caps.models, missing.capabilities.model))
    }

    @Test fun slashPicksKeepSuffixesAndExplicitAppCommandsNeverFallThroughToThePrompt() {
        assertEquals(SlashDisposition.Ignore, slashDisposition("", AgentCommandKind.Unknown, false))
        assertEquals(SlashDisposition.Execute, slashDisposition("model ", AgentCommandKind.App, false))
        assertEquals(SlashDisposition.Reject, slashDisposition("model other", AgentCommandKind.App, false))
        assertEquals(SlashDisposition.Reject, slashDisposition("model", AgentCommandKind.Unsupported, false))
        assertEquals(SlashDisposition.Insert, slashDisposition("mo old", AgentCommandKind.App, true))
        assertEquals(SlashDisposition.Insert, slashDisposition("review", AgentCommandKind.Argument, true))
        assertEquals(SlashDisposition.Insert, slashDisposition("name ", AgentCommandKind.Argument, false))
        assertEquals(SlashDisposition.Insert, slashDisposition("comp", AgentCommandKind.OptionalArgument, true))
        assertEquals(SlashDisposition.Insert, slashDisposition("compact", AgentCommandKind.OptionalArgument, true))
        assertEquals(SlashDisposition.Execute, slashDisposition("compact", AgentCommandKind.OptionalArgument, false))
        assertEquals(SlashDisposition.Execute, slashDisposition("steering  ", AgentCommandKind.OptionalArgument, false))
        assertEquals(SlashDisposition.Prompt, slashDisposition("follow-up all", AgentCommandKind.OptionalArgument, false))
        assertEquals(SlashDisposition.Prompt, slashDisposition("review PR 37", AgentCommandKind.Argument, false))
        assertEquals(SlashDisposition.Prompt, slashDisposition("tmp/example", AgentCommandKind.Unknown, false))
        assertEquals(SlashDisposition.Insert, slashDisposition("reviewXYZ", AgentCommandKind.Vendor, true, true))
        assertEquals("/review viewXYZ", agentCompletion("/reviewXYZ", 3, "review", false).text)
        assertEquals("/review existing draft", agentCompletion("/existing draft", 1, "review", false).text)
        val known = agentCompletion("  /model  后续内容", 5, "review", true)
        assertEquals("  /review  后续内容", known.text)
        assertEquals(10, known.caret)
    }

    private val sent = mutableListOf<String>()
    private val replies = mutableMapOf<String, suspend () -> String>()
    private val pushes = MutableSharedFlow<AgentPush>(extraBufferCapacity = 64)
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())

    private val channel = object : AgentChannel {
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            sent += op
            return Json.parseToJsonElement(replies[op]?.invoke() ?: "{}")
        }
    }

    private val controller by lazy {
        AgentController(AgentOperations(channel), pushes, scope, "zh", { "id" }, longArrayOf(0))
    }

    @After fun tearDown() = scope.cancel()

    private val chat get() = controller.state.value.chat!!
    private val notice get() = controller.state.value.notice
    private fun ops(name: String) = sent.count { it == name }

    private fun capabilities(model: String = "m1", effort: String = "low", mode: String = "default") =
        """{"models":{"current":"$model","options":[{"id":"m1"},{"id":"m2"}]},
            "effort":{"current":"$effort","levels":[{"id":"low"},{"id":"high"}]},
            "modes":{"current":"$mode","options":[{"id":"default"},{"id":"plan"},{"id":"bypassPermissions"}]}}"""

    private fun open(backend: String = "claude") {
        replies["open"] = {
            """{"key":"$backend/s1","backendId":"$backend","capabilities":${capabilities()},"events":[]}"""
        }
        controller.startNew(backend)
    }

    private fun push(event: String, backend: String = "claude") {
        pushes.tryEmit(AgentPush.Events("$backend/s1", listOf(Json.parseToJsonElement(event).jsonObject)))
    }

    @Test fun piSwitchReadsTheSelectedProviderBackWithoutSendingTheDraft() {
        fun piCaps(model: String) = """{"models":{"current":"$model","options":[
            {"id":"one/m","label":"one/Model"},{"id":"two/m","label":"two/Model"}
        ]}}"""
        replies["open"] = {
            """{"key":"acp:pi/s1","backendId":"acp:pi","capabilities":${piCaps("one/m")},"events":[]}"""
        }
        replies["model"] = { """{"kind":"switched"}""" }
        replies["capabilities"] = { piCaps("two/m") }
        controller.startNew("acp:pi")
        val draftKey = chat.draftKey
        val before = sent.size
        controller.setModel("two/m")
        controller.setModel("two/m")
        assertEquals(listOf("model", "capabilities"), sent.drop(before))
        assertEquals("two/m", chat.capabilities.model)
        assertEquals("two/Model", controlOptionLabel(chat.capabilities.models, chat.capabilities.model))
        assertEquals(draftKey, chat.draftKey)
        assertNull(notice)
    }

    @Test fun claudeTrustsAnAcceptedSwitchAndCodexReadsItBack() {
        open()
        replies["model"] = { """{"kind":"switched"}""" }
        controller.setModel("m2")
        assertEquals("m2", chat.capabilities.model)
        assertEquals(0, ops("capabilities"))
        assertNull(notice)

        controller.leaveChat()
        open("codex")
        replies["capabilities"] = { capabilities(model = "m1") }
        controller.setModel("m2")
        assertEquals("m1", chat.capabilities.model)
        assertEquals(AgentNotice.ConfigUnconfirmed("codex", AgentSetting.MODEL), notice)
    }

    @Test fun refusedAndLostSwitchesClaimNothing() {
        open()
        replies["model"] = { """{"kind":"refused"}""" }
        controller.setModel("m2")
        assertEquals(AgentNotice.ModelRefused, notice)
        replies["effort"] = { throw DshTransportException("lost") }
        controller.setEffort("high")
        assertEquals(AgentNotice.ConfigUnconfirmed("claude", AgentSetting.EFFORT), notice)
        replies["mode"] = { throw DshRemoteException("agent-backends/failed", "no") }
        controller.setMode("plan")
        assertEquals(AgentNotice.Failed("no"), notice)
        assertEquals("m1" to "low", chat.capabilities.model to chat.capabilities.effort)
        assertEquals("default", chat.capabilities.mode)
        assertFalse(chat.configuring)
    }

    @Test fun emptyModelListCanRecoverOnTheFirstPickerTapWithoutSendingOrReopening() {
        replies["open"] = {
            """{"key":"codex/s1","backendId":"codex","capabilities":{"models":{"options":[]},
                "effort":{"levels":[]},"modes":{"options":[{"id":"default"}]}},"events":[]}"""
        }
        replies["capabilities"] = { capabilities() }
        controller.startNew("codex")
        assertTrue(chat.hasModelPicker)
        assertTrue(chat.needsModelOptions)
        val controls = controller.controlActions()
        controls.onOpenMode()
        assertEquals(0, ops("capabilities"))
        controls.onOpen()
        assertEquals(listOf("m1", "m2"), chat.capabilities.models.map { it.id })
        assertFalse(chat.needsModelOptions)
        controller.controlActions().onOpen()
        assertEquals(1, ops("capabilities"))
        assertEquals(1, ops("open"))
        assertEquals(0, ops("submit"))
        assertEquals(0, ops("model"))
    }

    @Test fun aDelayedPickerReadCannotReplaceTheReattachedInventoryOrSendTwice() {
        val delayed = CompletableDeferred<String>()
        val empty = """{"key":"codex/s1","backendId":"codex","capabilities":{
            "models":{"current":"before","options":[]}},"events":[]}"""
        replies["open"] = { empty }
        replies["attach"] = { empty }
        replies["capabilities"] = { delayed.await() }
        controller.startNew("codex")
        val controls = controller.controlActions()
        controls.onOpen()
        controls.onOpen()
        assertTrue(chat.configuring)
        assertEquals(1, ops("capabilities"))
        pushes.tryEmit(AgentPush.Down)
        assertEquals(1, ops("attach"))
        assertTrue(chat.hasModelPicker)
        controls.onOpen()
        assertEquals(1, ops("capabilities"))
        replies["capabilities"] = { capabilities(model = "m2") }
        controller.controlActions().onOpen()
        delayed.complete(capabilities(model = "m1"))
        assertEquals(2, ops("capabilities"))
        assertEquals("m2", chat.capabilities.model)
        assertFalse(chat.configuring)
        assertEquals(1, ops("open"))
        assertEquals(0, ops("submit"))
    }

    @Test fun aRetiredPickerCannotInstallOptionsOrErrorsAfterTheHostChanges() {
        replies["open"] = { """{"key":"codex/s1","backendId":"codex","capabilities":{"models":{"current":"before","options":[]}},"events":[]}""" }
        controller.startNew("codex")
        for (failure in listOf(false, true)) {
            var current = true
            val read = CompletableDeferred<String>()
            replies["capabilities"] = { read.await() }
            controller.controlActions { current }.onOpen()
            assertTrue(chat.configuring)
            current = false
            if (failure) read.completeExceptionally(DshRemoteException("unauthorized", "retired"))
            else read.complete(capabilities())
            assertFalse(chat.configuring)
            assertTrue(chat.needsModelOptions)
            assertEquals("before", chat.capabilities.model)
            assertNull(notice)
        }
    }

    @Test fun acpModelCommandMayReadLateOptionsOnlyOnAnExistingAttachment() {
        replies["open"] = { """{"key":"acp:test/s1","backendId":"acp:test","capabilities":{"models":null},"events":[]}""" }
        replies["capabilities"] = { capabilities() }
        assertFalse(AgentChat("acp:test").offersModelCommand)
        controller.startNew("acp:test")
        assertFalse(chat.hasModelPicker)
        assertTrue(chat.offersModelCommand)
        controller.controlActions().onOpenMode()
        assertEquals(0, ops("capabilities"))
        controller.controlActions().onOpen()
        assertTrue(chat.hasModelPicker)
        assertEquals(1, ops("capabilities"))
        assertEquals(1, ops("open"))
        assertEquals(0, ops("submit"))
    }

    @Test fun openingUsesAttachmentAndOnlyAnExplicitRefreshReportsReadFailure() {
        open()
        replies["capabilities"] = { throw DshRemoteException("unauthorized", "expired") }
        val controls = controller.controlActions()
        controls.onOpen()
        assertEquals(0, ops("capabilities"))
        controls.onRefresh()
        assertEquals(1, ops("capabilities"))
        assertEquals(AgentNotice.ConfigReadFailed, notice)
        assertEquals("m1", chat.capabilities.model)
        assertFalse(chat.configuring)
        controller.leaveChat()
        open()
        controls.onRefresh()
        controls.onModel("m2")
        assertEquals(1, ops("capabilities"))
        assertEquals(0, ops("model"))
    }

    @Test fun acceptedWriteWithFailedReadbackReportsTheRightSettingWithoutRepeatingWrites() {
        open("acp:test")
        replies["model"] = { """{"kind":"switched"}""" }
        replies["capabilities"] = { throw DshRemoteException("unauthorized", "expired") }
        controller.setModel("m2")
        assertEquals(AgentNotice.ConfigUnconfirmed("acp:test", AgentSetting.MODEL), notice)
        controller.setEffort("high")
        assertEquals(AgentNotice.ConfigUnconfirmed("acp:test", AgentSetting.EFFORT), notice)
        replies["mode"] = { """{"mode":"default"}""" }
        controller.setMode("plan")
        assertEquals(AgentNotice.ConfigUnconfirmed("acp:test", AgentSetting.MODE), notice)
        assertEquals(1, ops("model"))
        assertEquals(1, ops("effort"))
        assertEquals(1, ops("mode"))
        assertEquals(2, ops("capabilities"))
    }

    @Test fun aLivePushConfirmsAnAcceptedSwitchEvenWhenTheReadbackIsStale() {
        open("codex")
        val reply = CompletableDeferred<String>()
        replies["model"] = { """{"kind":"switched"}""" }
        replies["capabilities"] = { reply.await() }
        controller.setModel("m2")
        push("""{"type":"model.changed","model":"m2"}""", "codex")
        reply.complete(capabilities("m1"))
        assertNull(notice)
        assertEquals("m2", chat.capabilities.model)
        assertFalse(chat.configuring)
    }

    @Test fun aSecondChoiceAndAMessageWaitForTheSwitch() {
        open()
        val reply = CompletableDeferred<String>()
        replies["model"] = { reply.await() }
        controller.setModel("m2")
        controller.setEffort("high")
        controller.send("hello")
        assertTrue(chat.configuring)
        assertEquals(0, ops("effort") + ops("submit"))
        reply.complete("""{"kind":"switched"}""")
        assertFalse(chat.configuring)
    }

    @Test fun aLateReplyCannotConfirmAnotherConversation() {
        open()
        val reply = CompletableDeferred<String>()
        replies["model"] = { reply.await() }
        controller.setModel("m2")
        controller.leaveChat()
        open()
        reply.complete("""{"kind":"switched"}""")
        assertEquals("m1", chat.capabilities.model)
        assertFalse(chat.configuring)
        assertNull(notice)
    }

    @Test fun aPushDuringTheReadIsNewerThanItsReply() {
        open()
        val reply = CompletableDeferred<String>()
        replies["capabilities"] = { reply.await() }
        controller.refreshCapabilities()
        push("""{"type":"mode.changed","mode":"plan"}""")
        assertEquals("plan", chat.capabilities.mode)
        reply.complete(capabilities(model = "m2", mode = "default"))
        assertEquals("m2" to "plan", chat.capabilities.model to chat.capabilities.mode)
    }

    @Test fun skippingPromptsNeedsAnExplicitYes() {
        open()
        replies["mode"] = { """{"mode":"bypassPermissions","synthetic":true}""" }
        controller.setMode("bypassPermissions")
        controller.setMode("unoffered", riskAccepted = true)
        assertEquals(0, ops("mode"))
        controller.setMode("bypassPermissions", riskAccepted = true)
        assertTrue(chat.capabilities.syntheticBypass)
        push("""{"type":"mode.changed","mode":"default"}""")
        assertFalse(chat.capabilities.syntheticBypass)
    }

    @Test fun snapshotHistoryDoesNotRewindTheConfiguration() {
        replies["open"] = {
            """{"key":"claude/s1","capabilities":${capabilities(model = "m2")},
                "events":[{"type":"model.changed","model":"m1"}]}"""
        }
        controller.startNew("claude")
        assertEquals("m2", chat.capabilities.model)
    }
}
