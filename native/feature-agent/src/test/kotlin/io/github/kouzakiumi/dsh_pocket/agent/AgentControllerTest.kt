package io.github.kouzakiumi.dsh_pocket.agent

import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentChannel
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.chat.ChatFileDraft
import io.github.kouzakiumi.dsh_pocket.chat.AgentSessionCatalog
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOperations
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPermissionDecision
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentPush
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentSessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentWatchException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.nativeclient.AssistantChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentControllerTest {
    @Test fun agentDraftKeysTrackSavedAndLiveConversationsWithoutReusingAnotherBackendOrMainChat() {
        val pending = AgentChat("claude")
        val saved = AgentChat("claude", sessionId = "s1")
        val attached = AgentChat("claude", key = "claude/s1")
        assertEquals(saved.storageKey, attached.storageKey)
        assertEquals(saved.draftOrigin, saved.copy(key = "alternate").draftOrigin)
        assertEquals(pending.draftOrigin, pending.copy(key = "claude/s1").draftOrigin)
        assertTrue(pending.storageKey != attached.storageKey)
        assertTrue(pending.storageKey != AgentChat("claude", key = "new").storageKey)
        assertTrue(attached.storageKey != AgentChat("other", key = "claude/s1").storageKey)
        assertTrue(AgentChat("a:b", key = "c").storageKey != AgentChat("a", key = "b:c").storageKey)
        assertTrue(attached.storageKey != attached.key)
    }

    private val sent = mutableListOf<Pair<String, JsonObject>>()
    private val replies = mutableMapOf<String, suspend () -> String>()
    private val pushes = MutableSharedFlow<AgentPush>(extraBufferCapacity = 64)
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private var ids = 0

    private val channel = object : AgentChannel {
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            sent += op to args
            return Json.parseToJsonElement(replies[op]?.invoke() ?: "{}")
        }
    }

    private val controller by lazy {
        AgentController(AgentOperations(channel), pushes, scope, "zh", { "id${ids++}" }, longArrayOf(0))
    }

    @After fun tearDown() = scope.cancel()

    private val chat get() = controller.state.value.chat!!
    private fun ops(name: String) = sent.count { it.first == name }
    private fun attachment(backend: String = "claude", events: String = "[]") =
        """{"key":"$backend/s1","backendId":"$backend","sessionId":"s1","instanceId":"i",
            "capabilities":{},"events":$events}"""

    private fun inWork(instance: String = "i", events: String = "[]") = attachment(events = events)
        .replace("\"instanceId\":\"i\"", "\"instanceId\":\"$instance\",\"cwd\":\"/work\"")

    private fun scopedWork(scope: String, instance: String = "i") =
        inWork(instance).dropLast(1) + ""","catalogScope":"$scope"}"""

    private fun events(vararg events: String, key: String = "claude/s1", turn: String? = null) =
        AgentPush.Events(
            key,
            events.map { Json.parseToJsonElement(it).jsonObject },
            turn = turn?.let { Json.parseToJsonElement(it).jsonObject },
        )

    private fun message(id: String) = """{"type":"user.message","id":"$id","text":"$id"}"""
    private fun texts() = chat.timeline.items.map { (it as UserChatItem).text }

    private fun open(backend: String = "claude") {
        replies["open"] = { attachment(backend) }
        controller.startNew(backend)
    }

    @Test fun modelProviderBelongsOnlyToItsLiveTurnSourceAndSurvivesMatchingReads() {
        open("codex")
        fun push(event: String) = pushes.tryEmit(events(event, key = "codex/s1"))
        push("""{"type":"model.changed","model":"m","provider":"Work"}""")
        push("""{"type":"model.changed","model":"m","provider":"Child","parentCallId":"c"}""")
        assertEquals("Work · m", chat.modelRoute(chat.capabilities.model, null))
        assertEquals("Child · m", chat.timeline.lanes.single().modelRoute(chat.backendId))
        replies["capabilities"] = { """{"models":{"current":"m","options":[]}}""" }
        controller.refreshCapabilities()
        assertEquals("Work", chat.capabilities.modelProvider)
        push("""{"type":"model.changed","model":"<synthetic>"}""")
        assertEquals("Work · m", chat.modelRoute(chat.capabilities.model, null))
        push("""{"type":"model.changed","model":"new"}""")
        assertEquals("new", chat.modelRoute(chat.capabilities.model, null))
        push("""{"type":"model.changed","model":"new","provider":"Work"}""")
        push("""{"type":"account.changed"}""")
        assertNull(chat.capabilities.modelProvider)
    }

    @Test fun liveGoalsRespectCapabilitiesAndIgnoreOldControlsAndNestedEvents() {
        val goal = """{"type":"goal.change","goal":{"objective":"port","phase":"active","budget":{"tokensUsed":4,"tokenBudget":80}}}"""
        open()
        pushes.tryEmit(events(goal))
        controller.goal(chat, AgentGoalAction.Pause, null)
        assertEquals(0, ops("goal"))
        replies["open"] = { attachment().replace("\"capabilities\":{}", "\"capabilities\":{\"goals\":true}") }
        controller.startNew("claude")
        controller.goal(chat, AgentGoalAction.Set, "  port  ")
        assertEquals("port", sent.last().second["objective"]!!.jsonPrimitive.content)
        assertNull(chat.timeline.goal)
        pushes.tryEmit(events(goal, """{"type":"todo.write","items":[{"content":"work","status":"in_progress"}]}"""))
        val shown = chat
        assertEquals(80L, chat.timeline.goal?.budget)
        assertEquals("work", chat.timeline.todos.single().content)
        pushes.tryEmit(events("""{"type":"goal.change","operation":"clear","parentCallId":"c"}"""))
        assertEquals("port", chat.timeline.goal?.objective)
        controller.goal(shown, AgentGoalAction.Pause, null)
        assertEquals("pause", sent.last().second["action"]!!.jsonPrimitive.content)
        pushes.tryEmit(events(goal.replace("active", "blocked")))
        controller.goal(shown, AgentGoalAction.Clear, null)
        assertEquals(2, ops("goal"))
        controller.goal(chat, AgentGoalAction.Resume, null)
        assertEquals("resume", sent.last().second["action"]!!.jsonPrimitive.content)
        pushes.tryEmit(events("""{"type":"session.reset"}"""))
        assertTrue(chat.timeline.todos.isEmpty())
        assertNull(chat.timeline.goal)
    }

    @Test fun quotaUsesTheAttachedScopeAndFollowsOnlyLiveChangesAndNewGrants(): Unit = runBlocking {
        val inventory = AgentCommandInventory()
        fun defaults(grant: AgentCommandInventory = inventory) =
            AgentModeDefaults("ssh.office", { null }, { _, _ -> false }, Dispatchers.Unconfined, grant)
        controller.modeDefaults = defaults()
        val first = "a32e169c-a4bb-4133-a9b7-7564ecf94509"
        val next = "b32e169c-a4bb-4133-a9b7-7564ecf94509"
        replies["open"] = { """{"key":"codex/s1","backendId":"codex","sessionId":"s1",
            "instanceId":"3aee4768-d3f7-486e-a15a-000000000001","quotaScope":"$first",
            "capabilities":{"accountQuota":true},"events":[{"type":"account.changed","quotaScope":"historic"}]}""" }
        replies["account-quota"] = { """{"kind":"ok","buckets":[{"balance":"${ops("account-quota")}"}]}""" }
        controller.startNew("codex")
        suspend fun balance(): String? {
            controller.activity.open(chat, AgentPanel.Usage)
            return controller.activity.quota(chat)?.value?.buckets?.single()?.balance
        }
        assertEquals("1", balance())
        assertEquals(first, sent.last { it.first == "account-quota" }.second["quotaScope"]?.jsonPrimitive?.content)
        controller.modeDefaults = null
        controller.modeDefaults = defaults()
        assertEquals("1", balance())
        assertEquals(1, ops("account-quota"))
        pushes.tryEmit(events("""{"type":"account.changed","quotaScope":"$next"}""", key = "codex/s1"))
        assertNull(chat.activity.panel)
        assertNull(controller.activity.peekQuota(chat))
        assertEquals("2", balance())
        assertEquals(next, sent.last { it.first == "account-quota" }.second["quotaScope"]?.jsonPrimitive?.content)
        controller.modeDefaults = null
        controller.modeDefaults = defaults(AgentCommandInventory())
        assertNull(controller.activity.peekQuota(chat))
        assertEquals("3", balance())
        assertEquals(3, ops("account-quota"))
    }

    @Test fun inventoryRetriesOnlyTransientReadsForTheSameAttachment(): Unit = runBlocking {
        open()
        replies["inventory"] = {
            if (ops("inventory") == 1) throw DshRemoteException("gateway/not-ready", "starting")
            """{"skills":[{"name":"first"}]}"""
        }
        assertEquals("first", controller.activity.inventory(chat)?.skills?.single()?.name)
        assertEquals(2, ops("inventory"))
        replies["inventory"] = { throw DshRemoteException("agent-backends/unsupported", "unsupported") }
        // A normal reopen uses the successful first result. A manual refresh
        // must reach the Host and stop immediately on a non-transient error.
        assertEquals("first", controller.activity.inventory(chat)?.skills?.single()?.name)
        assertEquals(2, ops("inventory"))
        val refused = runCatching { controller.activity.inventory(chat, refresh = true) }.exceptionOrNull()
        assertEquals("agent-backends/unsupported", (refused as? DshRemoteException)?.code)
        assertEquals(3, ops("inventory"))
        val before = chat
        open()
        assertNull(controller.activity.inventory(before))
        assertEquals(3, ops("inventory"))
    }

    @Test fun inventoryActionsRequireTheListedRowAndTheSameConnectedOwner() = runBlocking {
        replies["open"] = { attachment().replace("\"capabilities\":{}", "\"capabilities\":{\"mcpReconnect\":true,\"mcpToggle\":true}") }
        replies["inventory"] = { """{
            "mcpServers":[{"name":"off","status":"disabled"},{"name":"available","toolCount":2}],
            "skills":[{"name":"review"},{"skip":true}],"subagents":[{"name":"worker"}],
            "instructionFiles":[{"path":"/work/CLAUDE.md","exists":true},{"path":"../../unlisted"}]
        }""" }
        replies["instruction-file"] = { """{"text":"old text"}""" }
        controller.startNew("claude")
        val activity = controller.activity
        val inventory = checkNotNull(activity.inventory(chat))
        val (off, active) = inventory.servers
        assertEquals("review", inventory.skills.single().name)
        assertEquals("worker", inventory.subagents.single().name)
        assertTrue(!activity.server(chat, inventory, off, true))
        assertTrue(activity.server(chat, inventory, off, false))
        assertEquals("true", sent.last().second["enabled"]!!.jsonPrimitive.content)
        assertTrue(activity.server(chat, inventory, active, true))
        assertEquals(1, ops("mcp-reconnect"))
        assertTrue(!inventory.canManage(chat.copy(backendId = "acp:test"), active, false))
        val file = inventory.files.single()
        assertEquals("old text", activity.instruction(chat, inventory, file))
        assertTrue(!activity.saveInstruction(chat, inventory, AgentInstruction(file.path, true, file.scope), "fake"))
        assertTrue(activity.saveInstruction(chat, inventory, file, "new text"))
        controller.startNew("claude")
        assertTrue(!activity.server(chat, inventory, active, true))
        assertNull(activity.instruction(chat, inventory, file))
        assertTrue(!activity.saveInstruction(chat, inventory, file, "stale"))
        assertEquals(1, ops("mcp-reconnect"))
        assertEquals(1, ops("instruction-file-save"))
    }

    @Test fun keyRowsMaskDetailsAndCannotBeReusedAfterRefreshOrSignOut() = runBlocking {
        var signedIn = true
        val store = AgentKeyStore(channel, "codex") { signedIn }
        val json = """{"backend":"codex","active":"one","keys":[{"name":"OpenAI","id":"one","keyTail":"masked1234","model":"m[1m]"}]}"""
        replies["api-keys"] = { json }
        replies["api-key-use"] = { json.replace("\"active\":\"one\"", "\"active\":null") }
        val first = store.load()
        assertEquals("API Key …1234 · m", first.rows.single().detail)
        val current = store.load()
        assertTrue(runCatching { store.remove(first, first.rows.single()) }.isFailure)
        assertTrue(runCatching { store.remove(current, first.rows.single()) }.isFailure)
        val selected = store.use(current, null)
        assertEquals("null", sent.last().second["keyId"].toString())
        signedIn = false
        assertTrue(runCatching { store.remove(selected, selected.rows.single()) }.isFailure)
        assertEquals(0, ops("api-key-remove"))
    }

    @Test fun piEndpointEditsPreserveValidPicksAndOnlyRetireTheDeletedProvidersChoices(): Unit = runBlocking {
        val key = "agent_defaults.ssh.office.acp:pi"
        val other = "agent_defaults.local.local.acp:pi"
        val original = """{"model":"dsh-go-id/a","effort":"high","mode":"ask","images":true,
            "models":[{"id":"dsh-go-id/a"},{"id":"dsh-go-id/b"},{"id":"dsh-go-id2/f"}]}"""
        val records = mutableMapOf(key to original, other to original)
        val defaults = AgentModeDefaults("ssh.office", records::get, { k, v -> records[k] = v; true }, Dispatchers.Unconfined)
        fun prefs() = Json.parseToJsonElement(records.getValue(key)).jsonObject
        fun endpoint(models: String) = """{"backend":"acp:pi","keys":[{"id":"id","name":"id","model":"$models"}]}"""
        replies["api-keys"] = { endpoint("a,b") }
        replies["api-key-save"] = { endpoint("a,c") }
        replies["api-key-remove"] = { """{"backend":"acp:pi","keys":[]}""" }
        val store = AgentKeyStore(channel, "acp:pi", defaults) { true }
        val before = store.load()
        val saved = store.save(before, "id", "https://example.org/v1", "test", "a,c", "openai-responses",
            replacing = before.rows.single())
        assertEquals("dsh-go-id/a", prefs()["model"]!!.jsonPrimitive.content)
        assertNull(prefs()["effort"])
        assertEquals(Json.parseToJsonElement("""[{"id":"dsh-go-id/a"},{"id":"dsh-go-id2/f"}]"""), prefs()["models"])
        replies["api-keys"] = { endpoint("a,c") }
        store.remove(saved, saved.rows.single())
        assertNull(prefs()["model"])
        assertEquals("ask", prefs()["mode"]!!.jsonPrimitive.content)
        assertEquals("true", prefs()["images"]!!.jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement("""[{"id":"dsh-go-id2/f"}]"""), prefs()["models"])
        assertEquals(original, records[other])
        records[key] = original
        assertFalse(defaults.reconcilePi("dsh-go-id", emptySet(), emptySet()) { false })
        assertEquals(original, records[key])
        assertTrue(defaults.reconcilePi("dsh-go-id2", emptySet(), emptySet()) { true })
        assertEquals("high", prefs()["effort"]!!.jsonPrimitive.content)
        assertEquals("dsh-go-id/a", prefs()["model"]!!.jsonPrimitive.content)
    }

    @Test fun apiKeyTargetRulesAndPiModelRequirementsAreEnforcedBeforeSaving() = runBlocking {
        val pi = AgentKeyStore(channel, "acp:pi") { true }
        replies["api-keys"] = { """{"backend":"acp:pi","keys":[]}""" }
        replies["api-key-save"] = { """{"backend":"acp:pi","keys":[{"id":"example-org","name":"example.org","model":"a,b"}]}""" }
        val endpoints = pi.load()
        suspend fun save(url: String, model: String) = pi.save(endpoints, "", url, "demo value", model, "openai-responses")
        assertTrue(runCatching { save("https://example.org/v1", "") }.isFailure)
        assertTrue(runCatching { save("https://somebody@example.org", "m") }.isFailure)
        assertTrue(runCatching { pi.use(endpoints, null) }.isFailure)
        assertEquals(0, ops("api-key-save"))
        save("https://example.org/v1", "a,b")
        val request = sent.last().second
        assertEquals("example.org", request["name"]!!.jsonPrimitive.content)
        assertEquals("demovalue", request["key"]!!.jsonPrimitive.content)
        assertEquals("a,b", request["model"]!!.jsonPrimitive.content)
        assertEquals("openai-responses", request["api"]!!.jsonPrimitive.content)
    }

    @Test fun signInOnlyOpensTheExpectedBackendChallenge() {
        fun page(backend: String, url: String, method: String, extra: String): String? {
            val job = AgentLogin(Json.parseToJsonElement("""{"backend":"$backend","state":"waiting","loginId":"j1",
                "url":"$url","method":"$method",$extra}""").jsonObject)
            assertNull(agentLoginPage("other", job))
            return agentLoginPage(backend, job)
        }
        val code = """"code":"code""""
        val paste = """"input":"code""""
        val url = "https://auth.openai.com/codex/device"
        assertEquals(url, page("codex", url, "device-code", code))
        assertNull(page("codex", "$url?other=1", "device-code", code))
        assertNull(page("codex", url, "device-code", paste))
        assertNull(page("claude", "https://claude.ai@elsewhere.test/login", "paste-code", paste))
        assertNull(page("claude", "https://claude.ai:444/login", "paste-code", paste))
        assertNull(page("claude", "https://elsewhere.test/claude.ai", "paste-code", paste))
        assertNull(page("acp:kiro", "https://xn--foo.awsapps.com/start", "device-code", code))
        assertNull(page("acp:kiro", "https://app.kiro.dev/other", "paste-code", paste))
        val kiro = "https://app.kiro.dev/signin?locale=en"
        assertEquals(kiro, page("acp:kiro", kiro, "paste-code", paste))
    }

    @Test fun retiringAStartingLoginCancelsOnlyItsOwnLateReceiptAndNeverSubmitsACode() = runBlocking {
        val login = AgentLoginClient(channel, "codex") { true }
        val reply = CompletableDeferred<String>()
        replies["auth"] = { reply.await() }
        val starting = async(start = CoroutineStart.UNDISPATCHED) { runCatching { login.start(false) } }
        val retiring = async(start = CoroutineStart.UNDISPATCHED) { login.release() }
        reply.complete("""{"backend":"codex","state":"starting","loginId":"late"}""")
        assertTrue(starting.await().isFailure)
        retiring.await()
        assertEquals(listOf("login", "cancel"), sent.map { it.second["action"]!!.jsonPrimitive.content })
        assertEquals("late", sent.last().second["loginId"]!!.jsonPrimitive.content)
        assertTrue(sent.none { "key" in it.second || "force" in it.second || "code" in it.second })
    }

    @Test fun aPollCannotAdoptAnotherLoginOrLeakCodesToAConversation() = runBlocking {
        val login = AgentLoginClient(channel, "claude") { true }
        replies["auth"] = { """{"backend":"claude","state":"waiting","loginId":"x","input":"code",
            "url":"https://claude.ai/oauth","method":"paste-code"}""" }
        val request = login.start(false)
        replies["auth"] = { """{"backend":"claude","state":"completed","loginId":"different"}""" }
        assertTrue(runCatching { login.update(request) }.isFailure)
        login.release()
        assertEquals("x", sent.last().second["loginId"]!!.jsonPrimitive.content)
        assertTrue(sent.all { it.first == "auth" && "key" !in it.second })
    }

    @Test fun piMayOnlySignInToListedServicesAndCannotRemoveAHostCredential() = runBlocking {
        val login = AgentLoginClient(channel, "acp:pi") { true }
        replies["auth"] = { """{"backend":"acp:pi","method":"providers","providers":[
            {"id":"local","name":"local","via":"api_key","state":"ready","source":"env"},
            {"id":"choice","name":"choice","signIn":"browser"},
            {"id":"saved","name":"saved","state":"ready","source":"stored"}
        ]}""" }
        val old = login.status().providers[1]
        val (env, row, stored) = login.status().providers
        assertTrue(runCatching { login.disconnect(env) }.isFailure)
        assertTrue(runCatching { login.start(false, old) }.isFailure)
        assertTrue(runCatching { login.start(false, row, "api_key") }.isFailure)
        assertEquals(2, ops("auth"))
        val current = login.disconnect(stored)
        assertEquals("logout", sent.last().second["action"]!!.jsonPrimitive.content)
        replies["auth"] = { """{"backend":"acp:pi","method":"providers","provider":"choice","state":"waiting",
            "loginId":"j","prompt":{"type":"select","options":[{"id":"personal","label":"Account"}]}}""" }
        val pending = login.start(false, current.providers[1])
        assertEquals("oauth", sent.last().second["type"]!!.jsonPrimitive.content)
        assertTrue(runCatching { login.update(pending, "not-listed") }.isFailure)
        assertEquals(4, ops("auth"))
        replies["auth"] = { """{"backend":"acp:pi","provider":"choice","state":"done","loginId":"j"}""" }
        assertEquals("done", login.update(pending, "personal").state)
        login.release()
        assertEquals(5, ops("auth"))
    }

    @Test fun loginIsACapabilityBoundActionAndDoesNotSubmitAPrompt() {
        replies["open"] = { attachment().replace("\"capabilities\":{}", "\"capabilities\":{\"auth\":{\"login\":true}}") }
        controller.startNew("claude")
        controller.send("/login")
        assertEquals(1, ops("auth"))
        assertEquals(0, ops("submit"))
        assertEquals(1, chat.acceptedCount)
        replies["auth"] = { throw DshTransportException("offline") }
        controller.send("/login")
        assertEquals(0, ops("submit"))
        assertEquals(AgentNotice.LoginFailed, controller.state.value.notice)
        assertEquals(1, chat.acceptedCount)
    }

    @Test fun commandHintsAreScopedToOneLoginAndAnExplicitEmptyInventoryWithdrawsThem() {
        val login = AgentCommandInventory()
        fun defaults(owner: AgentCommandInventory = login, host: String = "ssh.office") =
            AgentModeDefaults(host, { null }, { _, _ -> error("must not persist command hints") }, Dispatchers.Unconfined, owner)
        controller.modeDefaults = defaults()
        replies["open"] = { attachment().replace("\"capabilities\":{}",
            """"capabilities":{"commands":[{"name":"review","argumentHint":"private path",
            "description":"private account"}]}""") }
        controller.startNew("claude")
        assertTrue(chat.capabilities.commandsDeclared)
        controller.modeDefaults = null
        open()
        assertTrue(chat.capabilities.commands.isEmpty())
        controller.modeDefaults = defaults()
        assertEquals("review", chat.capabilities.commands.single().name)
        assertEquals("…", chat.capabilities.commands.single().argumentHint)
        assertNull(chat.capabilities.commands.single().description)
        assertFalse(chat.capabilities.commandsDeclared)
        controller.refreshCapabilities()
        assertEquals("review", chat.capabilities.commands.single().name)
        controller.modeDefaults = defaults(AgentCommandInventory())
        assertTrue(chat.capabilities.commands.isEmpty())
        controller.modeDefaults = defaults(host = "ssh.other")
        assertTrue(chat.capabilities.commands.isEmpty())
        controller.modeDefaults = defaults()
        open("codex")
        assertTrue(chat.capabilities.commands.isEmpty())
        open()
        assertEquals("review", chat.capabilities.commands.single().name)
        val secondRoute = checkNotNull(defaults().commands("claude"))
        val snapshot = secondRoute.value
        secondRoute.value = emptyList()
        assertTrue(chat.capabilities.commands.isEmpty())
        secondRoute.value = snapshot
        assertEquals("review", chat.capabilities.commands.single().name)
        replies["commands"] = { """{"commands":[]}""" }
        pushes.tryEmit(events("""{"type":"commands.changed"}"""))
        assertTrue(chat.capabilities.commandsDeclared)
        assertTrue(chat.capabilities.commands.isEmpty())
        assertTrue(secondRoute.value.isEmpty())
        controller.modeDefaults = defaults()
        open()
        assertTrue(chat.capabilities.commands.isEmpty())
    }

    @Test fun renewedCommandGrantRejectsPendingDirectoryAndConfigurationReplies() {
        fun grant() = AgentModeDefaults("ssh.office", { null }, { _, _ -> false }, Dispatchers.Unconfined, AgentCommandInventory())
        val original = grant()
        controller.modeDefaults = original
        open()
        val changed = """{"type":"commands.changed"}"""
        replies["commands"] = { """{"commands":[{"name":"first"}]}""" }
        pushes.tryEmit(events(changed))
        assertEquals("first", chat.capabilities.commands.single().name)
        val commands = CompletableDeferred<String>()
        val config = CompletableDeferred<String>()
        replies["commands"] = { commands.await() }
        replies["capabilities"] = { config.await() }
        pushes.tryEmit(events(changed))
        controller.refreshCapabilities()
        assertEquals(2, ops("commands"))
        assertEquals(1, ops("capabilities"))
        // DisposableEffect on the same carrier disposes the old defaults before rebinding.
        controller.modeDefaults = null
        assertTrue(chat.capabilities.commands.isEmpty())
        val replacement = grant()
        replies["commands"] = { """{"commands":[{"name":"fresh"}]}""" }
        controller.modeDefaults = replacement
        commands.complete("""{"commands":[{"name":"stale-command"}]}""")
        config.complete("""{"commands":[{"name":"stale-capability"}]}""")
        assertFalse(chat.configuring)
        assertEquals("fresh", chat.capabilities.commands.single().name)
        assertEquals("fresh", replacement.commands("claude")!!.value.single().name)
        assertEquals("first", original.commands("claude")!!.value.single().name)

        // A previous capabilities response must also stay retired if the new
        // command directory is not ready and no newer row has arrived yet.
        val pending = CompletableDeferred<String>()
        replies["capabilities"] = { pending.await() }
        controller.refreshCapabilities()
        replies["commands"] = { """{"commandsDeclared":false}""" }
        val waiting = grant()
        controller.modeDefaults = waiting
        pending.complete("""{"commands":[{"name":"another-stale-row"}]}""")
        assertTrue(chat.capabilities.commands.isEmpty())
        assertTrue(waiting.commands("claude")!!.value.isEmpty())
    }

    @Test fun renewalDuringOpenReadsCommandsFromTheNewGrantOnly() {
        fun grant() = AgentModeDefaults("ssh.office", { null }, { _, _ -> false }, Dispatchers.Unconfined, AgentCommandInventory())
        controller.modeDefaults = grant()
        val opening = CompletableDeferred<String>()
        replies["open"] = { opening.await() }
        controller.startNew("claude")
        val replacement = grant()
        controller.modeDefaults = replacement
        replies["commands"] = { """{"commands":[{"name":"fresh"}]}""" }
        opening.complete(attachment().replace("\"capabilities\":{}", """"capabilities":{"commands":[{"name":"stale"}]}"""))
        assertEquals(1, ops("open"))
        assertEquals(1, ops("commands"))
        assertEquals("fresh", chat.capabilities.commands.single().name)
        assertEquals("fresh", replacement.commands("claude")!!.value.single().name)
    }

    @Test fun codexReadsOnceOnlyForAnExplicitlyPendingDirectoryAndRespectsOldHostsAndWithdrawals() {
        replies["commands"] = { """{"commands":[{"name":"review"}]}""" }
        open("codex")
        assertEquals(0, ops("commands"))
        assertFalse(chat.capabilities.commandsPending)
        replies["open"] = { attachment("codex").replace("\"capabilities\":{}",
            """"capabilities":{"commandsDeclared":false,"commands":[]}""") }
        controller.startNew("codex")
        assertEquals(1, ops("commands"))
        assertEquals("review", chat.capabilities.commands.single().name)
        assertTrue(chat.capabilities.commandsDeclared)
        assertFalse(chat.capabilities.commandsPending)
        replies["commands"] = { throw DshRemoteException("agent-backends/unavailable", "skills not ready") }
        controller.startNew("codex")
        assertEquals(2, ops("commands"))
        assertEquals(AgentConnection.Connected, chat.connection)
        assertFalse(chat.capabilities.commandsDeclared)
        assertTrue(chat.capabilities.commandsPending)
        replies["open"] = { attachment("codex").replace("\"capabilities\":{}", """"capabilities":{"commands":[]}""") }
        controller.startNew("codex")
        assertEquals(2, ops("commands"))
        assertTrue(chat.capabilities.commandsDeclared)
        assertTrue(chat.capabilities.commands.isEmpty())
    }

    @Test fun resetRequeriesTheFilteredCommandSourceOnTheReplacementAttachment() {
        open()
        val pending = CompletableDeferred<String>()
        replies["commands"] = { pending.await() }
        val changed = """{"type":"commands.changed","commands":[{"name":"raw"}]}"""
        pushes.tryEmit(events(changed))
        replies["commands"] = { """{"commands":[{"name":"safe"}]}""" }
        pushes.tryEmit(events(changed).copy(reset = true))
        assertEquals(2, ops("commands"))
        pending.complete("""{"commands":[{"name":"stale"}]}""")
        assertEquals("safe", chat.capabilities.commands.single().name)
    }

    @Test fun standaloneResetReissuesThePendingCommandReadAndKeepsAnExplicitWithdrawal() {
        open()
        val changed = """{"type":"commands.changed"}"""
        replies["commands"] = { """{"commands":[{"name":"rev"}]}""" }
        pushes.tryEmit(events(changed))
        assertEquals("rev", chat.capabilities.commands.single().name)
        val pending = CompletableDeferred<String>()
        replies["commands"] = { pending.await() }
        pushes.tryEmit(events(changed))
        replies["commands"] = { """{"commands":[]}""" }
        pushes.tryEmit(events("""{"type":"session.reset"}""", """{"type":"session.ready"}"""))
        assertEquals(3, ops("commands"))
        assertTrue(chat.capabilities.commandsDeclared)
        assertTrue(chat.capabilities.commands.isEmpty())
        pending.complete("""{"commands":[{"name":"retired"}]}""")
        assertTrue(chat.capabilities.commands.isEmpty())
    }

    @Test fun onlyTheLatestCommandInventoryOnTheSameAttachmentIsApplied() {
        open()
        val changed = """{"type":"commands.changed"}"""
        pushes.tryEmit(events("""{"type":"commands.changed","parentCallId":"child"}"""))
        assertEquals(0, ops("commands"))
        val first = CompletableDeferred<String>()
        replies["commands"] = { first.await() }
        pushes.tryEmit(events(changed, changed))
        assertEquals(1, ops("commands"))
        replies["commands"] = { """{"commands":[{"name":"review"}]}""" }
        pushes.tryEmit(events(changed))
        first.complete("""{"commands":[{"name":"old"}]}""")
        assertEquals("review", chat.capabilities.commands.single().name)
        val second = CompletableDeferred<String>()
        replies["commands"] = { second.await() }
        pushes.tryEmit(events(changed))
        open()
        second.complete("""{"commands":[{"name":"previous"}]}""")
        assertTrue(chat.capabilities.commands.isEmpty())
    }

    @Test fun oldComposerActionsCannotReachAnIdenticalSessionKeyOnAnotherVisit() {
        open()
        var login = true
        val actions = controller.actions(current = { login }, onBack = {})
        val previous = chat
        assertTrue(actions.ownsComposer(previous))
        open()
        assertEquals(previous.key, chat.key)
        assertFalse(actions.ownsComposer(previous))
        assertTrue(actions.ownsComposer(chat))
        login = false
        assertFalse(actions.ownsComposer(chat))
        login = true
        controller.activity.foreground(false)
        assertFalse(actions.ownsComposer(chat))
        controller.activity.foreground(true)
        assertTrue(actions.ownsComposer(chat))
        controller.leaveChat()
        assertFalse(actions.ownsComposer(previous))
        assertEquals(0, ops("submit"))
    }

    @Test fun initAndCompactMustStillBelongToTheDisplayedAgent() {
        replies["open"] = { attachment().replace("\"capabilities\":{}", "\"capabilities\":{\"init\":true,\"compact\":true}") }
        controller.startNew("claude")
        val old = chat
        controller.startNew("claude")
        controller.initialize(old)
        controller.activity.askCompact(old)
        assertEquals(0, ops("init"))
        assertNull(chat.activity.panel)
        controller.initialize(chat)
        assertEquals(1, ops("init"))
        controller.activity.askCompact(chat)
        assertEquals(AgentPanel.Usage, chat.activity.panel)
        assertTrue(chat.activity.confirmation is AgentAction.Compact)
        assertEquals(0, ops("compact"))
        controller.activity.confirm(chat)
        assertEquals(1, ops("compact"))
        assertEquals(0, ops("submit"))
    }

    @Test fun reusingARequestIdCannotCarryAnApprovalOrAnswerToTheNewCard() {
        open()
        val request = """{"type":"permission.request","request":{"requestId":"r","toolName":"shell"}}"""
        pushes.tryEmit(events(request))
        val first = chat.timeline.permissions.single()
        assertTrue(controller.activity.ownsRequest(first.ticket))
        controller.respond("r", AgentPermissionDecision.ALLOW_ALWAYS)
        assertEquals(0, ops("permission"))
        controller.respond("r", AgentPermissionDecision.ALLOW_ONCE)
        assertTrue("r" in chat.answering)
        pushes.tryEmit(events(request))
        assertTrue(!controller.activity.ownsRequest(first.ticket))
        assertTrue("r" !in chat.answering)
        assertTrue(controller.activity.ownsRequest(chat.timeline.permissions.single().ticket))
    }

    @Test fun fileOnlyMessagesAndMixedPromptsUseThePathsFromTheLiveAgent() {
        open()
        val file = ChatFileDraft("i", "notes.txt", byteArrayOf(1, 2))
        replies["put-file"] = { """{"path":"/work/upload/notes.txt"}""" }
        replies["submit"] = { """{"accepted":true}""" }
        controller.sendAttachments(null, false, "", emptyList(), listOf(file))
        val first = sent.last { it.first == "submit" }.second
        assertEquals("Attached file: /work/upload/notes.txt", first["input"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(1, chat.acceptedCount)
        controller.sendAttachments(null, false, "review", emptyList(), listOf(file))
        val second = sent.last { it.first == "submit" }.second
        assertEquals("review\n\nAttached file: /work/upload/notes.txt",
            second["input"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(2, chat.acceptedCount)
    }

    @Test fun onlyAnAcceptedLocalPromptReturnsItsWireIdAndUserTextToTheCurrentRoute() {
        open()
        val delivered = mutableListOf<Triple<String, String, String>>()
        controller.onAcceptedText = { key, id, text -> delivered.add(Triple(key, id, text)) }
        replies["submit"] = { """{"accepted":false}""" }
        controller.send("rejected")
        replies["submit"] = { """{"accepted":true,"dropped":true}""" }
        controller.send("dropped")
        assertTrue(delivered.isEmpty())
        replies["put-file"] = { """{"path":"/private/upload.txt"}""" }
        replies["submit"] = { """{"accepted":true}""" }
        val file = ChatFileDraft("i", "note.txt", byteArrayOf(1, 2))
        controller.sendAttachments(null, false, "visible", emptyList(), listOf(file))
        val input = sent.last { it.first == "submit" }.second.getValue("input").jsonObject
        val id = input.getValue("clientMessageId").jsonPrimitive.content
        assertEquals(listOf(Triple("claude/s1", id, "visible")), delivered)
        val deferred = CompletableDeferred<String>()
        replies["submit"] = { deferred.await() }
        controller.send("old")
        controller.onAcceptedText = { _, _, _ -> error("changed route") }
        deferred.complete("""{"accepted":true}""")
        assertEquals(1, delivered.size)
    }

    @Test fun aFailedUploadOrChangedVisitNeverSubmitsOrAcknowledgesTheDraft() {
        open()
        val file = ChatFileDraft("i", "notes.txt", byteArrayOf(1, 2))
        replies["put-file"] = { "{}" }
        controller.sendAttachments(null, false, "", emptyList(), listOf(file))
        assertEquals(AgentNotice.UploadFailed, controller.state.value.notice)
        assertEquals(0, chat.acceptedCount)
        val receipt = CompletableDeferred<String>()
        replies["put-file"] = { receipt.await() }
        controller.sendAttachments(null, false, "text", emptyList(), listOf(file))
        controller.leaveChat()
        open()
        receipt.complete("""{"path":"/work/upload/notes.txt"}""")
        assertEquals(0, ops("submit"))
        assertEquals(0, chat.acceptedCount)
    }

    @Test fun onlySuccessfulRosterReadsAdvanceDetectionForTheHost() {
        assertEquals(0, controller.state.value.detection)
        replies["list"] = { """{"backends":[{"id":"codex","installed":true}]}""" }
        controller.refresh()
        val detected = controller.state.value.detection
        assertTrue(detected > 0)
        replies["list"] = { throw DshRemoteException("agent-backends/failed", "offline") }
        controller.refresh()
        assertTrue(controller.state.value.listFailed)
        assertEquals(detected, controller.state.value.detection)
        assertEquals("codex", controller.state.value.backends.single().id)
    }

    @Test fun drawerCreationPinsTheDisplayedPathAndOtherwiseUsesTheLatestHostDefault() {
        controller.newChatCwd = { "/default" }
        replies["open"] = { attachment() }
        controller.startNew("claude", "/chosen")
        assertEquals("/chosen", chat.cwd)
        controller.startNew("claude")
        assertEquals("/default", chat.cwd)
        assertEquals(listOf("/chosen", "/default"), sent.filter { it.first == "open" }
            .map { it.second.getValue("target").jsonObject.text("cwd") })
    }

    @Test fun allCreateEntrancesResolveTheLatestFolderWhileResumeUsesOnlyTheSavedFolder() {
        var folder: String? = "/drawer"
        controller.newChatCwd = { folder }
        replies["list"] = { """{"backends":[{"id":"claude","installed":true},{"id":"codex","installed":true}]}""" }
        replies["open"] = { attachment() }
        controller.loadList(null, target = AgentEntryTarget("claude") { true })
        assertEquals("/drawer", chat.cwd)
        folder = "/project"
        controller.startNew("claude")
        folder = "/handoff"
        replies["open"] = { attachment("codex") }
        assertTrue(controller.continueInAgent(chat, "codex", "draft"))
        controller.resume(AgentSessionSummary("s1", "Saved", "/saved"), "codex")
        assertFalse(chat.canChooseWorkspace)
        controller.resume(AgentSessionSummary("s1", "Host default", ""), "codex")
        folder = "  "
        controller.startNew("codex")
        val targets = sent.filter { it.first == "open" }.map { it.second.getValue("target").jsonObject }
        assertEquals(listOf("create", "create", "create", "resume", "resume", "create"), targets.map { it.text("kind") })
        assertEquals(listOf("/drawer", "/project", "/handoff", "/saved", null, null), targets.map { it.text("cwd") })
        assertTrue(targets.takeLast(2).none { "cwd" in it })
        assertEquals(0, ops("submit"))
    }

    @Test fun onlyTheSameUnusedAttachmentCanReopenInANewDirectory() {
        open()
        val first = chat
        controller.selectWorkspace(first, "/new")
        assertEquals(first.draftKey, chat.draftKey)
        assertEquals("/new", chat.cwd)
        assertTrue(first.activity.attachment !== chat.activity.attachment)
        controller.selectWorkspace(first, "/stale")
        controller.selectWorkspace(chat, "/new")
        val beforeMessage = chat
        pushes.tryEmit(events(message("now used")))
        controller.selectWorkspace(beforeMessage, "/later")
        assertEquals(2, ops("open"))
        assertEquals(listOf("now used"), texts())
        assertEquals(0, ops("close"))
    }

    @Test fun historyDistinguishesAnUnsupportedHostFromTemporaryReadFailure() {
        replies["sessions"] = { throw DshRemoteException("agent-backends/unsupported", "no history") }
        controller.openHistory("claude")
        val unavailable = checkNotNull(controller.state.value.history)
        assertTrue(unavailable.unsupported)
        assertFalse(unavailable.loading || unavailable.failed)
        replies["sessions"] = { throw DshRemoteException("agent-backends/failed", "offline") }
        controller.openHistory("claude")
        val retryable = checkNotNull(controller.state.value.history)
        assertTrue(retryable.failed)
        assertFalse(retryable.loading || retryable.unsupported)
    }

    @Test fun aLateDetectionAndAnOldDenialCannotOverrideTheNewerLiveRosterOrStartAProcess() {
        val prefs = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PrefsStore::class.java)) { _, _, _ ->
            error("roster reads must not access disk")
        } as PrefsStore
        val directory = AgentSessionCatalog(prefs, "test")
        controller.sessionSnapshots = directory
        val quick = """{"backends":[{"id":"claude","catalogScope":"a","unknown":true}],"live":[${scopedWork("a", "new")}]}"""
        val checked = """{"backends":[{"id":"claude","catalogScope":"a","installed":true}],"live":[${scopedWork("a", "old")}]}"""
        for (denied in listOf(false, true)) {
            val late = CompletableDeferred<String>()
            replies["list"] = { late.await() }
            controller.refresh()
            replies["list"] = { quick }
            controller.refreshCatalog()
            if (denied) late.completeExceptionally(DshRemoteException("unauthorized", "old"))
            else late.complete(checked)
            val accepted = controller.state.value
            assertFalse(accepted.loading || accepted.listFailed)
            assertTrue(accepted.backends.single().installed)
            assertEquals("new", accepted.live.single().instanceId)
            assertEquals(accepted.live, directory["claude"]?.live)
        }
        val oldSelection = CompletableDeferred<String>()
        replies["list"] = { oldSelection.await() }
        controller.loadList(null, target = AgentEntryTarget("claude") { true })
        replies["list"] = { """{"backends":[{"id":"claude","installed":true,"catalogScope":"b"}],"live":[]}""" }
        controller.refreshCatalog()
        oldSelection.complete(checked)
        assertEquals("b", controller.state.value.backends.single().catalogScope)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertNull(controller.state.value.chat)
        replies["list"] = { throw DshRemoteException("unauthorized", "expired") }
        controller.refresh()
        assertNull(directory["claude"])
        assertTrue(controller.state.value.live.isEmpty())
        assertTrue(controller.state.value.listFailed)
        assertEquals(0, ops("open"))
        assertEquals(0, ops("attach"))
    }

    @Test fun repeatedLiveRecordsResolveOnlyTheExactProcessAndFolder() {
        val saved = AgentSessionSummary("s1", "Saved", "/work/")
        val live = AgentLiveSession("claude/s1", "claude", "s1", "/work", "running", instanceId = "i")
        replies["attach"] = { inWork() }
        controller.selectSession(saved, "claude", listOf(live.copy(status = "disposed", instanceId = "old"),
            live.copy(key = "invalid"), live.copy(backendId = "codex"), live.copy(cwd = "/other"),
            live, live.copy(title = "Recently updated", status = "idle")))
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals("i", chat.instanceId)
        assertEquals(1, ops("attach"))
        assertEquals(0, ops("open"))
        assertNull(controller.state.value.notice)
    }

    @Test fun aVisibleRunningHistoryRowOnlyAttachesToTheSelectedInstanceEvenAfterItEnds() {
        val saved = AgentSessionSummary("s1", "Saved", "/work/")
        val live = AgentLiveSession("claude/s1", "claude", "s1", "/work", "running", instanceId = "i")
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.selectSession(saved, "claude", listOf(live))
        assertEquals(AgentConnection.Disconnected, chat.connection)
        controller.reconnect()
        assertEquals(2, ops("attach"))
        assertEquals(0, ops("open"))
        assertEquals(0, ops("resume-retired"))
        replies["attach"] = { inWork("replacement") }
        controller.reconnect()
        assertNull(controller.state.value.chat)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        controller.selectSession(saved, "claude", listOf(live, live.copy(instanceId = "replacement")))
        controller.selectSession(saved, "claude", listOf(live.copy(cwd = "/other")))
        assertEquals(3, ops("attach"))
        assertEquals(0, ops("open"))
        replies["attach"] = { inWork() }
        controller.selectSession(saved, "claude", listOf(live))
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals("i", chat.instanceId)
    }

    @Test fun lostWatchAndTerminalCloseCannotPromoteAnUnsavedInstanceToAnOpenOrSend() {
        val row = AgentSessionSummary("s1", "Running", "/work")
        val live = AgentLiveSession("claude/s1", "claude", "s1", "/work", "running", instanceId = "i", catalogScope = "a")
        replies["attach"] = { scopedWork("a") }
        controller.selectSession(row, "claude", listOf(live), liveOnly = true)
        assertTrue(chat.liveOnly)
        controller.confirmSaved("codex", listOf(row))
        controller.confirmSaved("claude", listOf(row.copy(cwd = "/other")))
        assertTrue(chat.liveOnly)
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        pushes.tryEmit(AgentPush.Down)
        controller.retryCurrentSession()
        assertEquals(3, ops("attach"))
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        replies["attach"] = { scopedWork("a") }
        controller.reconnect()
        assertEquals(AgentConnection.Connected, chat.connection)
        pushes.tryEmit(AgentPush.Closed(live.key, "ended"))
        assertEquals(AgentConnection.Disconnected, chat.connection)
        controller.send("private")
        controller.selectSession(row, "claude", emptyList(), liveOnly = true)
        assertEquals(0, ops("open"))
        assertEquals(0, ops("resume-retired"))
        assertEquals(0, ops("submit"))
    }

    @Test fun historyConfirmedDuringAttachBelongsToThatOpeningOnly() {
        val row = AgentSessionSummary("s1", "Saved", "/work")
        val live = AgentLiveSession("claude/s1", "claude", "s1", "/work", "running", instanceId = "i")
        val gate = CompletableDeferred<String>()
        replies["attach"] = { gate.await() }
        controller.selectSession(row, "claude", listOf(live), liveOnly = true)
        controller.confirmSaved("claude", listOf(row))
        assertTrue(chat.liveOnly)
        gate.complete(inWork())
        assertEquals(AgentConnection.Connected, chat.connection)
        assertFalse(chat.liveOnly)
        controller.selectSession(row, "claude", listOf(live), liveOnly = true)
        assertTrue(chat.liveOnly)
    }

    @Test fun aConfirmedSavePermitsResumeButNeverSendsToTheSameIdUnderAnotherAccount() {
        val row = AgentSessionSummary("s1", "Saved", "/work")
        val live = AgentLiveSession("claude/s1", "claude", "s1", "/work", "running", instanceId = "i", catalogScope = "a")
        replies["attach"] = { scopedWork("a") }
        controller.selectSession(row, "claude", listOf(live), liveOnly = true)
        controller.confirmSaved("claude", listOf(row))
        assertFalse(chat.liveOnly)
        replies["open"] = { scopedWork("a", "j") }
        replies["submit"] = { """{"accepted":true}""" }
        pushes.tryEmit(AgentPush.Closed(live.key, "ended"))
        controller.send("again")
        assertEquals(1, ops("submit"))
        assertEquals("j", chat.instanceId)
        replies["open"] = { scopedWork("b", "k") }
        pushes.tryEmit(AgentPush.Closed(live.key, "ended"))
        controller.send("private")
        assertEquals(2, ops("open"))
        assertTrue(sent.filter { it.first == "open" }.all { it.second.text("catalogScope") == "a" })
        assertEquals(1, ops("submit"))
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
    }

    @Test fun manualRecoveryAndReattachStayPinnedToTheLaunchCatalog() {
        replies["open"] = { scopedWork("old") }
        controller.startNew("claude")
        replies["attach"] = { scopedWork("new") }
        pushes.tryEmit(AgentPush.Down)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals("old", chat.catalogScope)
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.reconnect()
        replies["resume-retired"] = { scopedWork("new", "replacement") }
        controller.retryCurrentSession()
        assertEquals("old", sent.single { it.first == "resume-retired" }.second.text("catalogScope"))
        assertEquals(AgentConnection.Disconnected, chat.connection)
        controller.send("private")
        assertEquals(0, ops("submit"))
    }

    @Test fun resumingAnIdResolvedInADifferentDirectoryCannotAdoptTheOtherConversation() {
        replies["open"] = { inWork(events = "[${message("different project")}]") }
        controller.selectSession(AgentSessionSummary("s1", "Saved", "/different"), "claude", emptyList())
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertTrue(chat.timeline.items.isEmpty())
        assertEquals(1, ops("detach"))
        assertEquals(0, ops("submit"))
    }

    @Test fun duplicateAgyUriAndResolvedRosterRowsJoinTheSameProcessOnlyOnce() {
        val backend = "acp:agy"
        replies["list"] = { """{"backends":[{"id":"acp:agy","installed":true,"catalogScope":"a"}]}""" }
        controller.refresh()
        val row = AgentSessionSummary("s1", "Saved", "/tmp/Team%20A")
        val live = AgentLiveSession("$backend/s1", backend, "s1", "/tmp/Team A", "running",
            instanceId = "i", catalogScope = "a")
        replies["attach"] = { attachment(backend).dropLast(1) + ""","cwd":"/tmp/Team A","catalogScope":"a"}""" }
        controller.selectSession(row, backend, listOf(live.copy(cwd = row.cwd), live.copy(catalogScope = "b"), live))
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(live.cwd, chat.cwd)
        assertEquals(1, ops("attach"))
        assertEquals(0, ops("open"))
    }

    @Test fun agyOnlyAcceptsAnOldDriveUriResolvedByTheSameCatalogToTheSameSession() {
        val cached = "/d%3A/Team%20A/%E5%89%8D%E7%AB%AF+a"
        val directory = """D:\Team A\前端+a"""
        fun select(raw: String, expectedScope: String?, actualScope: String?, actual: String, backend: String = "acp:agy") {
            fun field(scope: String?) = scope?.let { ",\"catalogScope\":\"$it\"" }.orEmpty()
            replies["list"] = { """{"backends":[{"id":"$backend","installed":true${field(expectedScope)}}]}""" }
            controller.refresh()
            val cwd = kotlinx.serialization.json.JsonPrimitive(actual)
            replies["open"] = {
                attachment(backend).dropLast(1) + ""","cwd":$cwd${field(actualScope)}}"""
            }
            controller.selectSession(AgentSessionSummary("s1", "Saved", raw), backend, emptyList())
        }
        select(cached, "a", "a", directory)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(directory, chat.cwd)
        assertEquals(cached, sent.single { it.first == "open" }.second["target"]?.jsonObject?.text("cwd"))
        select(cached, "a", "a", """D:\Team A\other""")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        select(cached, "a", "b", directory)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        select(cached, null, null, directory)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        select(cached, "a", "a", directory, backend = "claude")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        select("/D%3A/Team%20A%2Fother", "a", "a", """D:\Team A\other""")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        select("/tmp/Team%20A", "a", "a", "/tmp/Team A")
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(0, ops("submit"))
    }

    @Test fun missingAgyFolderExplainsTheRecoveryAndOnlyRetriesTheSelectedAddress() {
        val cached = AgentSessionSummary("s1", "Saved", "/work")
        replies["open"] = { throw DshRemoteException("agent-backends/cwd-unavailable", "host details") }
        controller.resume(cached, "acp:agy")
        val failed = controller.state.value.notice as AgentNotice.Failed
        assertTrue(agentFailureText(failed.message, L10n.forTag("zh")).contains("工作目录"))
        replies["open"] = { inWork().replace("claude", "acp:agy") }
        controller.retryCurrentSession()
        assertEquals(AgentConnection.Connected, chat.connection)
        val opens = sent.filter { it.first == "open" }
        assertEquals(2, opens.size)
        assertEquals(opens.first().second, opens.last().second)
        assertEquals(0, ops("submit"))
    }

    @Test fun changedLoginDuringHistoryRefreshReadsTheNewRosterOnceWithoutOpeningASession() {
        val prefs = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PrefsStore::class.java)) { _, _, _ ->
            null
        } as PrefsStore
        controller.sessionSnapshots = AgentSessionCatalog(prefs, "temporary")
        replies["list"] = {
            val owner = if (ops("list") == 1) "a" else "b"
            """{"backends":[{"id":"claude","installed":true,"catalogScope":"$owner"}]}"""
        }
        replies["sessions"] = {
            if (ops("sessions") == 1) throw DshRemoteException("agent-backends/catalog-stale", "switched")
            """{"sessions":[{"id":"later","cwd":"/work","title":"For B"}]}"""
        }
        controller.refresh()
        controller.openHistory("claude")
        val rows = checkNotNull(controller.state.value.history)
        assertEquals("later", rows.sessions.single().id)
        assertFalse(rows.failed || rows.loading)
        assertEquals(listOf("a", "b"), sent.filter { it.first == "sessions" }.map { it.second.text("catalogScope") })
        replies["sessions"] = { throw DshRemoteException("agent-backends/catalog-stale", "switched again") }
        controller.openHistory("claude", force = true)
        assertEquals(4, ops("sessions"))
        assertEquals(3, ops("list"))
        val stopped = checkNotNull(controller.state.value.history)
        assertTrue(stopped.failed && stopped.sessions.isEmpty() && !stopped.loading)
        assertEquals(0, ops("open"))
    }

    @Test fun aBusyHistoryReadUsesTheAttachedTurnBeforeTheLiveRosterCatchesUp() {
        replies["open"] = { inWork(events = """[{"type":"turn.start"}]""") }
        controller.startNew("claude")
        replies["sessions"] = { throw DshRemoteException("agent-backends/busy", "working") }
        controller.openHistory("claude")
        val history = checkNotNull(controller.state.value.history)
        assertFalse(history.loading || history.failed)
        assertEquals(1, ops("open"))
    }

    @Test fun rejectedResumeKeepsTheSelectedListDuringRefreshButDropsItWhenTheGrantChanges() {
        replies["sessions"] = { """{"sessions":[{"id":"s1","cwd":"/work","title":"Saved"}]}""" }
        controller.openHistory("claude")
        val slow = CompletableDeferred<String>()
        replies["sessions"] = { slow.await() }
        controller.openHistory("claude", force = true)
        val shown = checkNotNull(controller.state.value.history)
        assertTrue(shown.loading)
        replies["open"] = { throw DshRemoteException("agent-backends/session-changed", "changed") }
        controller.actions {}.onResume(shown.sessions.single(), "claude")
        slow.complete("""{"sessions":[]}""")
        val restored = checkNotNull(controller.state.value.history)
        assertFalse(restored.loading)
        assertEquals("Saved", restored.sessions.single().title)
        replies["open"] = { throw DshRemoteException("agent-backends/catalog-stale", "changed") }
        controller.actions {}.onResume(restored.sessions.single(), "claude")
        val expired = checkNotNull(controller.state.value.history)
        assertTrue(expired.failed && expired.sessions.isEmpty())
        controller.reconnect()
        assertEquals(2, ops("open"))
    }

    @Test fun anExistingProcessOnTheOldAccountOffersManagementAndNoReplay() {
        replies["open"] = { throw DshRemoteException("agent-backends/session-account-in-use", "private details") }
        controller.resume(AgentSessionSummary("s1", "New account", "/work"), "claude")
        assertNull(controller.state.value.chat)
        assertEquals(AgentNotice.PreviousAccountRunning, controller.state.value.notice)
        controller.retryCurrentSession()
        assertEquals(1, ops("open"))
        assertEquals(0, ops("close"))
    }

    @Test fun openingStaleHistoryReturnsToTheRosterAndCannotRepeatTheOldOpen() {
        replies["list"] = { """{"backends":[{"id":"claude","installed":true,"catalogScope":"current"}]}""" }
        replies["open"] = { throw DshRemoteException("agent-backends/catalog-stale", "changed") }
        controller.resume(AgentSessionSummary("s1", "Private", "/work"), "claude")
        assertNull(controller.state.value.chat)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        controller.reconnect()
        assertEquals(1, ops("open"))
        assertEquals(0, ops("create"))
    }

    @Test fun aRetainedProcessBlockingAnotherAccountReturnsToItsVerifiedHistoryWithoutRetrying() {
        replies["list"] = { """{"backends":[{"id":"claude","installed":true,"catalogScope":"b"}]}""" }
        replies["sessions"] = { """{"sessions":[{"id":"s1","cwd":"/work","title":"B"}]}""" }
        replies["open"] = { throw DshRemoteException("agent-backends/session-changed", "session-changed") }
        controller.refresh()
        controller.openHistory("claude")
        val shown = checkNotNull(controller.state.value.history)
        controller.actions {}.onResume(shown.sessions.single(), "claude")
        assertNull(controller.state.value.chat)
        assertTrue(controller.state.value.history === shown)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        controller.reconnect()
        assertEquals("b", sent.single { it.first == "open" }.second.text("catalogScope"))
        assertEquals(0, ops("submit"))
    }

    @Test fun scopedHistoryCarriesTheVerifiedGuardOnReadsOpensAndChanges() {
        replies["list"] = { """{"backends":[{"id":"claude","installed":true,"catalogScope":"current"}]}""" }
        replies["sessions"] = { """{"sessions":[{"id":"s1","cwd":"/work","title":"Saved"}]}""" }
        replies["session-rename"] = { """{"id":"s1","title":"Updated"}""" }
        replies["session-delete"] = { """{"action":"deleted"}""" }
        replies["open"] = { scopedWork("current") }
        controller.refresh()
        controller.openHistory("claude")
        val row = checkNotNull(controller.state.value.history).sessions.single()
        controller.renameSession("claude", row.id, "Updated", row.cwd, null)
        controller.deleteSession("claude", row.id, row.cwd, null, inactiveOnly = false)
        controller.resume(row, "claude")
        for (op in listOf("sessions", "open", "session-rename", "session-delete")) {
            assertTrue(ops(op) > 0)
            assertTrue(sent.filter { it.first == op }.all { it.second["catalogScope"]?.jsonPrimitive?.content == "current" })
        }
    }

    @Test fun historyScopesTheHostQueryRejectsLateResultsAndAllowsAllFolders() {
        controller.newChatCwd = { "/work/" }
        val rows = """{"sessions":[{"id":"a","cwd":"/work"},{"id":"b","cwd":"/other"},{"id":"c","cwd":"/worker"}]}"""
        replies["sessions"] = { rows }
        controller.openHistory("claude")
        assertEquals("/work/", sent.last().second.text("cwd"))
        val filtered = checkNotNull(controller.state.value.history)
        assertEquals(listOf("a"), filtered.sessions.map { it.id })
        val late = CompletableDeferred<String>()
        replies["sessions"] = { late.await() }
        controller.filterHistory(filtered, true)
        assertFalse("cwd" in sent.last().second)
        replies["sessions"] = { rows }
        controller.filterHistory(checkNotNull(controller.state.value.history), false)
        late.complete(rows)
        assertEquals(filtered, controller.state.value.history)
        controller.filterHistory(filtered, true) // stale instance of an identical query
        assertEquals(3, ops("sessions"))
        controller.filterHistory(checkNotNull(controller.state.value.history), true)
        assertEquals(3, controller.state.value.history?.sessions?.size)
    }

    @Test fun aDraftEditMustStillBelongToThisPromptAndCannotBecomeAnAnswer() {
        replies["open"] = { attachment(events = "[${message("one")}]") }
        controller.startNew("claude")
        val shown = chat
        val item = shown.timeline.items.single() as UserChatItem
        assertTrue(controller.activity.ownsDraftEdit(shown, item))
        pushes.tryEmit(events("""{"type":"permission.request","request":{"requestId":"r","kind":"tool"}}"""))
        assertFalse(controller.activity.ownsDraftEdit(shown, item))
        controller.startNew("claude")
        assertFalse(controller.activity.ownsDraftEdit(shown, item))
        assertFalse(controller.activity.ownsDraftEdit(chat, item))
        val latest = chat.timeline.items.single() as UserChatItem
        pushes.tryEmit(events("""{"type":"question.request","request":{"requestId":"q","questions":[{"question":"Name?"}]}}"""))
        assertFalse(controller.activity.ownsDraftEdit(chat, latest))
    }

    @Test fun replyActionsRejectAnOldInstanceEvenWhenTheBackendReusesItsKey() {
        val reply = """{"type":"assistant.message","attemptId":"same","blocks":[{"type":"text","text":"reply"}]}"""
        replies["open"] = { attachment(events = "[$reply]") }
        controller.startNew("claude")
        val shown = chat
        val item = shown.timeline.items.single() as AssistantChatItem
        val actions = controller.actions {}
        assertTrue(actions.ownsReply(shown, item))
        controller.startNew("claude")
        assertFalse(actions.ownsReply(shown, item))
        assertFalse(actions.ownsReply(chat, item))
    }

    @Test fun handoffChecksTheLiveVisitAndEligibilityAndNeverSubmitsThePreview() = runBlocking {
        replies["list"] = {
            """{"backends":[
                {"id":"claude","installed":true},{"id":"codex","installed":true},
                {"id":"other","installed":true,"stale":true},
                {"id":"installing","installed":true,"install":{"version":"1"}}
            ]}"""
        }
        controller.refresh()
        open()
        val first = chat
        for (target in listOf("claude", "other", "installing", "missing")) {
            assertNull(controller.activity.handoff(first, target))
            assertTrue(!controller.continueInAgent(first, target, "private"))
        }
        assertEquals(0, ops("handoff"))
        replies["handoff"] = { """{"goals":[{"objective":"fix"}]}""" }
        assertEquals("fix", controller.activity.handoff(first, "codex")?.goal)
        controller.activity.foreground(false)
        controller.activity.foreground(true)
        assertTrue(!controller.continueInAgent(first, "codex", "stale"))
        val current = chat
        replies["open"] = { attachment("codex") }
        assertTrue(controller.continueInAgent(current, "codex", "editable"))
        assertTrue(!controller.continueInAgent(current, "codex", "duplicate"))
        assertEquals("codex", chat.backendId)
        assertEquals("editable", chat.initialDraft)
        assertEquals(2, ops("open"))
        assertEquals(0, ops("submit"))
    }

    @Test fun sessionMetadataUsesTheAttachedChannelAndFolder() {
        replies["open"] = {
            """{"key":"claude/s1","backendId":"claude","sessionId":"s1","cwd":"C:\\Work\\Demo\\",
                "activeChannel":{"name":"Private"},"capabilities":{},"events":[]}"""
        }
        controller.startNew("claude")
        assertEquals("Demo", chat.folder)
        assertEquals("Private", chat.channelName)
        assertEquals("project", chat.copy(cwd = "/home/me/project/").folder)
        assertNull(chat.copy(cwd = "/").folder)
        assertEquals("antigravity", agentMarkName("acp:agy", "Agy"))
        assertNull(agentMarkName("acp:../../other", "Custom"))
    }

    @Test fun answeringFromTheComposerRequiresTheSameLiveQuestionAndAHostReply() {
        open()
        fun ask(text: String) = pushes.tryEmit(events(
            """{"type":"question.request","request":{"requestId":"q","questions":[{"question":"$text"}]}}""",
        ))
        ask("old")
        val old = checkNotNull(chat.timeline.composerQuestion)
        ask("current")
        var accepted = 0
        controller.answerFromComposer(old, "ignore") { accepted++ }
        assertEquals(0, ops("question"))
        val current = checkNotNull(chat.timeline.composerQuestion)
        replies["question"] = { throw DshTransportException("lost") }
        controller.answerFromComposer(current, "try") { accepted++ }
        assertEquals(0, accepted)
        assertTrue(chat.answering.isEmpty())
        val receipt = CompletableDeferred<String>()
        replies["question"] = { receipt.await() }
        controller.answerFromComposer(current, "  yes  ") { accepted++ }
        controller.answerFromComposer(current, "duplicate") { accepted++ }
        assertEquals(2, ops("question"))
        assertEquals(0, accepted)
        assertEquals(Json.parseToJsonElement("""{"answers":[{"selected":[],"custom":"yes"}]}"""),
            sent.last().second["answers"])
        receipt.complete("{}")
        assertEquals(1, accepted)
        assertEquals(0, ops("submit"))
        assertEquals(0, chat.acceptedCount)
    }

    @Test fun pushesDuringTheAttachFollowTheSnapshot() {
        val reply = CompletableDeferred<String>()
        replies["open"] = { reply.await() }
        controller.startNew("claude")
        pushes.tryEmit(events(message("after")))
        pushes.tryEmit(events(message("other"), key = "claude/other"))
        reply.complete(attachment(events = "[${message("before")}]"))
        assertEquals(listOf("before", "after"), texts())
        assertEquals(AgentConnection.Connected, chat.connection)
    }

    @Test fun aReplyForALeftConversationIsDroppedAndDetached() {
        val reply = CompletableDeferred<String>()
        replies["open"] = { reply.await() }
        controller.startNew("claude")
        controller.leaveChat()
        reply.complete(attachment())
        assertNull(controller.state.value.chat)
        assertEquals("claude/s1", sent.first { it.first == "detach" }.second["key"].toString().trim('"'))
    }

    @Test fun onlyAnAcceptedMessageReleasesTheDraft() {
        open()
        replies["submit"] = { """{"accepted":true}""" }
        controller.send("one")
        assertEquals(1, chat.acceptedCount)
        replies["submit"] = { """{"accepted":false,"reason":"no"}""" }
        controller.send("two")
        assertEquals(1, chat.acceptedCount)
        assertEquals(AgentNotice.Failed("no"), controller.state.value.notice)
        replies["submit"] = { throw DshRemoteException("agent-backends/failed", "refused") }
        controller.send("three")
        assertEquals(AgentNotice.Failed("refused"), controller.state.value.notice)
    }

    @Test fun aLostSubmitStaysUnknownAndReconnectingNeverResends() {
        open()
        replies["submit"] = { throw DshTransportException("lost") }
        controller.send("once")
        assertEquals(AgentNotice.SubmitUnsure, controller.state.value.notice)
        replies["attach"] = { attachment(events = "[${message("once")}]") }
        pushes.tryEmit(AgentPush.Down)
        runBlocking { kotlinx.coroutines.delay(50) }
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(listOf("once"), texts())
        assertEquals(1, ops("attach"))
        assertEquals(1, ops("submit"))
    }

    @Test fun unknownDeliveryOffersAStatusCheckWithoutResending() {
        open("acp:pi")
        replies["submit"] = { throw DshRemoteException("agent-backends/submission-unknown", "pending") }
        replies["submission"] = {
            val id = requireNotNull(chat.lastSubmissionId)
            """{"type":"input.delivery","clientMessageId":"$id","state":"unknown"}"""
        }
        controller.send("keep")
        assertEquals(AgentNotice.SubmitUnsure, controller.state.value.notice)
        controller.send("keep")
        assertEquals(2, ops("submission"))
        assertEquals(1, ops("submit"))
        assertEquals(0, chat.acceptedCount)
    }

    @Test fun anExpiredPiSubmitOffersOnlyManualRecoveryOfItsOwnProcess() {
        fun pi(instance: String) = scopedWork("original", instance).replace("claude", "acp:pi")
        replies["open"] = { pi("old") }
        controller.startNew("acp:pi")
        val draft = chat.draftKey
        replies["submit"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.send("keep")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(0, chat.acceptedCount)
        assertTrue(controller.outbox.shown(chat).isEmpty())
        controller.send("keep")
        assertEquals(0, ops("resume-retired"))
        replies["resume-retired"] = { pi("replacement") }
        controller.reconnect()
        val request = sent.single { it.first == "resume-retired" }.second
        assertEquals("old", request.text("instanceId"))
        assertEquals("original", request.text("catalogScope"))
        assertEquals(draft, chat.draftKey)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(1, ops("open"))
        assertEquals(1, ops("submit"))
    }

    @Test fun lateNotLiveCannotUndoAnExactReceiptOrDisconnectAReplacementWatch() {
        replies["open"] = { inWork() }
        controller.startNew("claude")
        val first = CompletableDeferred<String>()
        replies["submit"] = { first.await() }
        controller.send("accepted")
        pushes.tryEmit(events(message(requireNotNull(chat.lastSubmissionId))))
        first.completeExceptionally(DshRemoteException("agent-backends/not-live", "gone"))
        assertEquals(1, chat.acceptedCount)
        assertEquals("accepted", chat.acceptedDraft?.text)
        val second = CompletableDeferred<String>()
        replies["submit"] = { second.await() }
        controller.send("pending")
        replies["attach"] = { inWork() }
        pushes.tryEmit(AgentPush.Down)
        second.completeExceptionally(DshRemoteException("agent-backends/not-live", "gone"))
        assertEquals(AgentConnection.Connected, chat.connection)
        assertNull(controller.state.value.notice)
        assertEquals(2, ops("submit"))
        assertEquals(0, ops("resume-retired"))
    }

    @Test fun lostSubmissionQueriesOnlyItsOwnReceiptAndNeverDispatchesAgain() {
        open()
        replies["submit"] = { throw DshTransportException("lost") }
        replies["submission"] = { """{"type":"input.delivery","clientMessageId":"different","state":"accepted","result":{"accepted":true}}""" }
        controller.send("same words")
        val id = sent.first { it.first == "submit" }.second["input"]!!.jsonObject["clientMessageId"]!!.jsonPrimitive.content
        val request = sent.last { it.first == "submission" }.second
        assertEquals("i", request["instanceId"]!!.jsonPrimitive.content)
        assertEquals(id, request["clientMessageId"]!!.jsonPrimitive.content)
        assertEquals(0, chat.acceptedCount)
        pushes.tryEmit(events("""{"type":"user.message","id":"wrong","text":"same words"}"""))
        assertEquals(0, chat.acceptedCount)
        replies["submission"] = { """{"type":"input.delivery","clientMessageId":"$id","state":"accepted","result":{"accepted":true}}""" }
        controller.send("same words")
        assertEquals(1, ops("submit"))
        assertEquals(2, ops("submission"))
        assertEquals(1, chat.acceptedCount)
        assertNull(controller.state.value.notice)
        assertTrue(controller.outbox.shown(chat).isEmpty())
        pushes.tryEmit(events(message(id)))
        assertEquals(1, chat.acceptedCount)
    }

    @Test fun exactPushBeatsALostReplyAndAReadThatCompletesAfterANewerDraft() {
        open()
        replies["submit"] = { throw DshRemoteException("agent-backends/submission-unknown", "pending") }
        val answer = CompletableDeferred<String>()
        replies["submission"] = { answer.await() }
        controller.send("first")
        val id = controller.outbox.pending(chat).single().id!!
        pushes.tryEmit(events(message(id)))
        assertEquals("first", chat.acceptedDraft?.text)
        assertEquals(1, chat.acceptedCount)
        answer.complete("{}")
        assertEquals(1, chat.acceptedCount)
        assertEquals(1, ops("submit"))
        assertNull(controller.state.value.notice)
        replies["submission"] = { "{}" }
        controller.send("second")
        val second = controller.outbox.pending(chat).single().id!!
        replies["submit"] = { """{"accepted":false}""" }
        controller.send("third")
        pushes.tryEmit(events(message(second)))
        assertEquals(1, chat.acceptedCount)
        assertTrue(controller.outbox.pending(chat).isEmpty())
    }

    @Test fun queuedAcknowledgementBeforePushRetainsItsDraftUntilExplicitWithdrawal() {
        replies["open"] = { attachment("acp:agy").replace("\"capabilities\":{}", """ "capabilities":{"queues":true,"withdrawQueued":true}""") }
        controller.startNew("acp:agy")
        replies["submit"] = { """{"accepted":true,"queued":true}""" }
        controller.send("later")
        val row = controller.outbox.shown(chat).single()
        assertEquals(DeliveryPhase.Queued, row.phase)
        replies["withdraw-input"] = { """{"type":"input.delivery","clientMessageId":"${row.id}","state":"withdrawn","result":{"accepted":false,"dropped":true}}""" }
        controller.deliveryAction(chat, row.id!!, true)
        assertEquals(DeliveryPhase.Withdrawn, row.phase)
        assertEquals("later", row.input.text)
        assertEquals(1, ops("withdraw-input"))
        assertEquals(1, ops("submit"))
        assertEquals(1, chat.acceptedCount)
    }

    @Test fun confirmationWhileAwayGuardsTheOriginalEditorAcrossReentry() {
        for (queued in listOf(false, true)) {
            open()
            val response = CompletableDeferred<String>()
            replies["submit"] = { response.await() }
            val text = "during navigation $queued"
            controller.send(text)
            controller.leaveChat()
            response.complete("""{"accepted":true,"queued":$queued}""")
            open()
            val row = controller.outbox.shown(chat).single()
            assertEquals(if (queued) DeliveryPhase.Queued else DeliveryPhase.Confirmed, row.phase)
            val before = ops("submit")
            controller.send(text)
            assertEquals(before, ops("submit"))
            assertEquals(AgentNotice.AlreadyAccepted, controller.state.value.notice)
            controller.outbox.forget(row)
        }
    }

    @Test fun aQueueCheckDoesNotPretendTheCliClaimedItAndTheOriginalReceiptCannotOverrideADrop() {
        open()
        replies["submit"] = { throw DshTransportException("lost") }
        controller.send("queued")
        val row = controller.outbox.pending(chat).single()
        val id = row.id!!
        val initial = """{"type":"input.delivery","clientMessageId":"$id","state":"accepted","result":{"accepted":true,"queued":true}}"""
        replies["submission"] = { initial }
        controller.deliveryAction(chat, id, false)
        assertEquals(DeliveryPhase.Queued, row.phase)
        pushes.tryEmit(events("""{"type":"pending.changed","items":[],"dropped":["$id"]}""", initial))
        assertEquals(DeliveryPhase.Refused, row.phase)
        assertTrue(controller.activity.locallyTracked(chat, id))
        assertTrue(controller.outbox.has(row))
        assertEquals(1, ops("submit"))
    }

    @Test fun anInterruptedQueueWithNoFinalResultStaysUncertainUntilItsOwnProofArrives() {
        open()
        replies["submit"] = { """{"accepted":true,"queued":true}""" }
        controller.send("uncertain")
        val row = controller.outbox.shown(chat).single()
        val id = row.id!!
        pushes.tryEmit(events("""{"type":"pending.changed","items":[],"discarded":["$id"]}""",
            """{"type":"input.delivery","clientMessageId":"$id","state":"unknown"}"""))
        assertEquals(DeliveryPhase.Unknown, row.phase)
        replies["submission"] = { """{"type":"input.delivery","clientMessageId":"$id","state":"refused","result":{"accepted":false,"dropped":true}}""" }
        controller.deliveryAction(chat, id, false)
        assertEquals(DeliveryPhase.Refused, row.phase)
        assertEquals("uncertain", row.input.text)
        assertEquals(1, ops("submit"))
    }

    @Test fun nativeFollowupsStayRecoverableEvenWithoutAnInitialPendingItemsEvent() {
        for (backend in listOf("claude", "codex")) {
            open(backend)
            replies["submit"] = { """{"accepted":true}""" }
            val key = "$backend/s1"
            pushes.tryEmit(events("""{"type":"turn.start"}""", key = key))
            controller.send("saved during work")
            val row = controller.outbox.shown(chat).single()
            val id = row.id!!
            assertEquals(DeliveryPhase.Queued, row.phase)
            val stale = """{"type":"input.delivery","clientMessageId":"$id","state":"accepted","result":{"accepted":true}}"""
            pushes.tryEmit(events(stale, key = key))
            assertEquals(DeliveryPhase.Queued, row.phase)
            pushes.tryEmit(events("""{"type":"pending.changed","items":[],"dropped":["$id"]}""", stale, key = key))
            assertEquals(DeliveryPhase.Refused, row.phase)
            assertEquals("saved during work", row.input.text)
            controller.send("next")
            val second = controller.outbox.shown(chat).last()
            pushes.tryEmit(events("""{"type":"pending.changed","items":[],"claimed":["${second.id}"]}""", key = key))
            assertFalse(controller.outbox.has(second))
        }
    }

    @Test fun closingAQueueKeepsTheLocalInputAndALateWithdrawalCannotReachItsReplacement() {
        val key = "acp:pi/s1"
        fun pi(instance: String) = inWork(instance).replace("claude", "acp:pi")
            .replace("\"capabilities\":{}", "\"capabilities\":{\"queues\":true,\"withdrawQueued\":true}")
        replies["open"] = { pi("old") }
        controller.startNew("acp:pi")
        val input = AgentInput("keep", "quoted")
        controller.outbox.capture = chat.draftKey to input
        replies["submit"] = { """{"accepted":true,"queued":true}""" }
        controller.send("> quoted\n\nkeep")
        val row = controller.outbox.shown(chat).single()
        val id = requireNotNull(row.id)
        val late = CompletableDeferred<String>()
        replies["withdraw-input"] = { late.await() }
        controller.deliveryAction(chat, id, true)
        assertTrue(row.checking)
        pushes.tryEmit(AgentPush.Closed(key, "ended"))
        assertEquals(AgentConnection.Ended, chat.connection)
        assertTrue(chat.timeline.queue.isEmpty())
        assertTrue(row.retired && !row.checking && !row.canWithdraw(chat))
        assertTrue(row.input === input)
        controller.deliveryAction(chat, id, false)
        replies["open"] = { pi("next") }
        controller.startNew("acp:pi")
        late.complete("""{"type":"input.delivery","clientMessageId":"$id","state":"withdrawn"}""")
        assertEquals(DeliveryPhase.Unknown, row.phase)
        assertTrue(controller.outbox.shown(chat).single() === row)
        assertNull(controller.state.value.notice)
        assertEquals(0, ops("submission"))
        assertEquals(1, ops("withdraw-input"))
        assertEquals(1, ops("submit"))
    }

    @Test fun aTransientDisconnectKeepsAQueueUntilAReadConfirmsItsInstanceIsGone() {
        replies["open"] = { inWork() }
        controller.startNew("claude")
        replies["submit"] = { """{"accepted":true,"queued":true}""" }
        controller.send("queued")
        val row = controller.outbox.shown(chat).single()
        replies["attach"] = { throw DshTransportException("offline") }
        pushes.tryEmit(AgentPush.Down)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(DeliveryPhase.Queued, row.phase)
        replies["attach"] = { inWork() }
        controller.reconnect()
        assertTrue(row.matches(chat) && !row.retired)
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        pushes.tryEmit(AgentPush.Down)
        assertEquals(DeliveryPhase.Unknown, row.phase)
        assertTrue(row.retired && controller.outbox.has(row))
        assertEquals(1, ops("submit"))
        assertEquals(0, ops("withdraw-input"))
    }

    @Test fun checkingAnUnknownReceiptDuringApprovalCannotReplayItOrAnswerTheRequest() {
        replies["open"] = { inWork() }
        controller.startNew("claude")
        replies["submit"] = { throw DshTransportException("lost") }
        controller.send("uncertain")
        val row = controller.outbox.pending(chat).single()
        pushes.tryEmit(events("""{"type":"permission.request","request":{"requestId":"r","toolName":"shell"}}"""))
        replies["submission"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.deliveryAction(chat, requireNotNull(row.id), false)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertTrue(row.retired && !row.checking && controller.outbox.has(row))
        assertEquals(2, ops("submission"))
        assertEquals(1, ops("submit"))
        assertEquals(0, ops("permission"))
        assertEquals(0, ops("resume-retired"))
    }

    @Test fun lostWithdrawalIsReconciledWithOneReadAndNoSecondMutation() {
        replies["open"] = { attachment("acp:agy").replace("\"capabilities\":{}", """ "capabilities":{"queues":true,"withdrawQueued":true}""") }
        controller.startNew("acp:agy")
        replies["submit"] = { """{"accepted":true,"queued":true}""" }
        controller.send("kept")
        val row = controller.outbox.shown(chat).single()
        replies["withdraw-input"] = { throw DshTransportException("lost") }
        replies["submission"] = { """{"type":"input.delivery","clientMessageId":"${row.id}","state":"withdrawn","result":{"accepted":false,"dropped":true}}""" }
        controller.deliveryAction(chat, row.id!!, true)
        assertEquals(DeliveryPhase.Withdrawn, row.phase)
        assertEquals(1, ops("withdraw-input"))
        assertEquals(1, ops("submission"))
        assertEquals(1, ops("submit"))
    }

    @Test fun fullDraftStoreRejectsBeforeUploadOrSubmissionAndNeverEvictsAnEntry() {
        open()
        repeat(30) { assertTrue(controller.outbox.add(DeliveryRow(chat.storageKey, AgentInput("draft $it")))) }
        controller.send("one more")
        assertEquals(0, ops("submit"))
        assertEquals(30, controller.outbox.shown(chat).size)
        assertEquals(AgentNotice.HoldFull, controller.state.value.notice)
    }

    @Test fun restoringAnOlderPendingMessageAfterSendingANewerOneConsumesOnlyTheRestoredDraft() {
        open()
        replies["submit"] = { throw DshTransportException("lost") }
        controller.send("early")
        val row = controller.outbox.pending(chat).single()
        row.linked = false
        replies["submit"] = { """{"accepted":true}""" }
        controller.send("later")
        assertEquals("later", chat.acceptedDraft?.text)
        row.linked = true
        replies["submission"] = { """{"type":"input.delivery","clientMessageId":"${row.id}","state":"accepted","result":{"accepted":true}}""" }
        controller.deliveryAction(chat, row.id!!, false)
        assertEquals(DeliveryPhase.Confirmed, row.phase)
        assertTrue(controller.outbox.has(row))
        controller.send("early")
        assertEquals(2, ops("submit"))
        assertEquals(AgentNotice.AlreadyAccepted, controller.state.value.notice)
    }

    @Test fun aLegacyWatchMayOmitTheIdButCannotDisagreeWithItsOriginalBackendAndKey() {
        val minimal = """{"key":"codex/s1","backendId":"codex","capabilities":{},"events":[]}"""
        replies["open"] = { minimal }
        replies["attach"] = { minimal }
        controller.startNew("codex")
        pushes.tryEmit(AgentPush.Down)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertNull(chat.sessionId)
        for (wrong in listOf(minimal.replace("codex/s1", "codex/s2"),
            minimal.replace("\"codex\"", "\"claude\""), minimal.dropLast(1) + ""","sessionId":"s2"}""")) {
            replies["attach"] = { wrong }
            controller.reconnect()
            assertEquals(AgentConnection.Disconnected, chat.connection)
            assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        }
        assertEquals(1, ops("open"))
        assertEquals(0, ops("submit"))
    }

    @Test fun aRefusedReattachStopsAtDisconnected() {
        open()
        replies["attach"] = { throw DshRemoteException("agent-backends/no-session", "gone") }
        pushes.tryEmit(AgentPush.Down)
        runBlocking { kotlinx.coroutines.delay(50) }
        assertEquals(AgentConnection.Disconnected, chat.connection)
        controller.send("nothing")
        assertEquals(0, ops("submit"))
    }

    @Test fun retryingAnOpeningWithoutAKeyUsesTheOriginalResumeAndKeepsItsDraft() {
        replies["open"] = { throw DshTransportException("lost") }
        controller.resume(AgentSessionSummary("s1", "saved", "/work"), "claude")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertNull(chat.key)
        val draft = chat.draftKey
        val receipt = CompletableDeferred<String>()
        replies["open"] = { receipt.await() }
        controller.reconnect()
        controller.reconnect()
        assertEquals(AgentConnection.Opening, chat.connection)
        assertTrue(chat.awaitingHistory)
        receipt.complete(attachment())
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(draft, chat.draftKey)
        val opens = sent.filter { it.first == "open" }
        assertEquals(2, opens.size)
        assertEquals(opens[0].second, opens[1].second)
        assertEquals(0, ops("submit"))
    }

    private val savedCodex = AgentSessionSummary("s1", "old", "/work")
    private val copyOffer = """{"token":"531b4a0f-aebe-4033-bcc1-e73eff58ff58","providerLabel":"Office 2"}"""
    private val copyReceipt = """{"sessionId":"s2","cwd":"/work"}"""
    private fun codexAttachment(id: String = "s1") = inWork().replace("claude", "codex").replace("s1", id)
    private fun mismatch(): Nothing = throw DshRemoteException("agent-backends/codex-provider-mismatch", "private details")

    private fun openMismatch() {
        replies["open"] = { mismatch() }
        replies["preview"] = { """{"events":[${message("saved")}]}""" }
        replies["codex-fork-offer"] = { copyOffer }
        controller.resume(savedCodex, "codex")
    }

    @Test fun changedAccountRetiresThePreviewAndTheConfirmedCopyEvenWithTheSameSessionId() {
        var account = "a"
        replies["list"] = { """{"backends":[{"id":"codex","installed":true,"catalogScope":"$account"}]}""" }
        controller.refresh()
        openMismatch()
        val perform = checkNotNull(controller.actions {}.onCodexCopy)
        perform(chat, CodexCopyAction.Request)
        val ready = chat
        assertEquals(CopyPhase.Confirm, ready.codexCopy?.phase)
        assertEquals(listOf("saved"), texts())
        assertEquals("a", sent.single { it.first == "preview" }.second.text("catalogScope"))
        assertEquals("a", sent.single { it.first == "codex-fork-offer" }.second.text("catalogScope"))
        account = "b"
        controller.refresh()
        perform(ready, CodexCopyAction.Confirm)
        assertTrue(texts().isEmpty())
        assertTrue(chat.previewExpired)
        assertNull(chat.codexCopy)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(0, ops("codex-fork"))
        openMismatch()
        perform(chat, CodexCopyAction.Request)
        replies["codex-fork"] = { copyReceipt }
        replies["open"] = { codexAttachment("s2").dropLast(1) + ""","catalogScope":"b"}""" }
        perform(chat, CodexCopyAction.Confirm)
        assertEquals("b", sent.single { it.first == "codex-fork" }.second.text("catalogScope"))
        assertEquals("s2", chat.sessionId)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(0, ops("submit"))
    }

    @Test fun browsingHistoryDoesNotRevokeTheCurrentVisitOrRestartItsPreview() {
        val delayed = CompletableDeferred<String>()
        replies["open"] = { mismatch() }
        replies["preview"] = { delayed.await() }
        replies["sessions"] = { """{"sessions":[]}""" }
        controller.resume(savedCodex, "codex")
        controller.openHistory("codex")
        controller.closeHistory()
        delayed.complete("""{"events":[${message("saved")}]}""")
        assertEquals(listOf("saved"), texts())
        assertFalse(chat.previewExpired)
        assertEquals(1, ops("open"))
        assertEquals(1, ops("preview"))
        assertEquals(0, ops("submit"))
    }

    @Test fun anOlderPreviewCannotShowOrOfferACopyAfterTheDirectoryIsReplacedWithTheSameScope() {
        val prefs = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PrefsStore::class.java)) { _, _, _ ->
            null
        } as PrefsStore
        controller.sessionSnapshots = AgentSessionCatalog(prefs, "temporary")
        replies["list"] = { """{"backends":[{"id":"codex","installed":true,"catalogScope":"a"}]}""" }
        controller.refresh()
        val delayed = CompletableDeferred<String>()
        replies["open"] = { mismatch() }
        replies["preview"] = { delayed.await() }
        controller.resume(savedCodex, "codex")
        val original = chat
        controller.sessionSnapshots = AgentSessionCatalog(prefs, "temporary")
        controller.refresh()
        delayed.complete("""{"events":[${message("previous")}]}""")
        controller.codexCopy(original, CodexCopyAction.Request) { true }
        assertTrue(texts().isEmpty())
        assertNull(chat.codexCopy)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(0, ops("codex-fork-offer"))
        assertEquals(0, ops("submit"))
    }

    @Test fun aDeniedPreviewNeverFallsBackToAnUnguardedReadOrAProviderCopy() {
        replies["open"] = { mismatch() }
        replies["preview"] = { throw DshRemoteException("agent-backends/forbidden", "private") }
        controller.resume(savedCodex, "codex")
        assertTrue(texts().isEmpty())
        assertNull(chat.codexCopy)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(listOf("open", "preview"), sent.map { it.first })
    }

    @Test fun providerMismatchKeepsReadOnlyHistoryAndNormalRetryOnlyResumesTheSource() {
        openMismatch()
        val original = chat
        assertEquals(CopyPhase.Missing, original.codexCopy?.phase)
        assertEquals(AgentConnection.Disconnected, original.connection)
        assertEquals(listOf("saved"), texts())
        assertNull(controller.state.value.notice)
        controller.send("draft")
        replies["open"] = { codexAttachment() }
        controller.retryCurrentSession()
        assertEquals(original.draftKey, chat.draftKey)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertNull(chat.codexCopy)
        assertEquals(sent.first().second, sent.last { it.first == "open" }.second)
        assertEquals(0, ops("codex-fork-offer"))
        assertEquals(0, ops("codex-fork"))
        assertEquals(0, ops("submit"))

        replies["open"] = { mismatch() }
        controller.resume(savedCodex, "claude")
        assertNull(chat.codexCopy)
        replies["open"] = { throw DshRemoteException("agent-backends/resume-failed", "codex-provider-mismatch") }
        controller.resume(savedCodex, "codex")
        assertNull(chat.codexCopy)
    }

    @Test fun copyRequiresTheCurrentOfferAndOneExplicitConfirmationThenOpensOnlyTheNewId() {
        openMismatch()
        val original = chat
        val perform = checkNotNull(controller.actions {}.onCodexCopy)
        val offerReply = CompletableDeferred<String>()
        replies["codex-fork-offer"] = { offerReply.await() }
        perform(original, CodexCopyAction.Request)
        perform(original, CodexCopyAction.Request)
        perform(chat, CodexCopyAction.Confirm)
        controller.reconnect()
        assertEquals(1, ops("codex-fork-offer"))
        assertEquals(1, ops("open"))
        assertEquals(0, ops("codex-fork"))
        offerReply.complete(copyOffer)
        val cancelled = chat
        assertEquals("Office 2", cancelled.codexCopy?.offer?.providerLabel)
        perform(cancelled, CodexCopyAction.Cancel)
        perform(chat, CodexCopyAction.Request)
        perform(cancelled, CodexCopyAction.Confirm)
        assertEquals(0, ops("codex-fork"))

        val copyReply = CompletableDeferred<String>()
        replies["codex-fork"] = { copyReply.await() }
        val ready = chat
        perform(ready, CodexCopyAction.Confirm)
        perform(ready, CodexCopyAction.Confirm)
        controller.retryCurrentSession()
        assertEquals(1, ops("codex-fork"))
        replies["open"] = { codexAttachment("s2") }
        copyReply.complete(copyReceipt)
        assertEquals("codex/s2", chat.key)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertTrue(chat.draftKey != original.draftKey)
        assertTrue(chat.storageKey != original.storageKey)
        assertEquals("", chat.initialDraft)
        assertEquals(Json.parseToJsonElement("""{"kind":"resume","sessionId":"s2","cwd":"/work"}"""),
            sent.last { it.first == "open" }.second["target"])
        assertEquals(0, ops("submit"))
    }

    @Test fun copyCannotCrossAHostRenewalOrLateNavigationEvenToAnotherVisitOfTheSameSession() {
        fun grant() = AgentModeDefaults("ssh.office", { null }, { _, _ -> false }, Dispatchers.Unconfined, AgentCommandInventory())
        controller.modeDefaults = grant()
        openMismatch()
        var current = false
        val perform = checkNotNull(controller.actions(current = { current }) {}.onCodexCopy)
        perform(chat, CodexCopyAction.Request)
        assertEquals(0, ops("codex-fork-offer"))
        current = true
        perform(chat, CodexCopyAction.Request)
        val prior = chat
        controller.modeDefaults = grant()
        perform(prior, CodexCopyAction.Confirm)
        assertEquals(CopyPhase.Expired, chat.codexCopy?.phase)
        assertEquals(0, ops("codex-fork"))
        controller.retryCurrentSession()
        val pending = CompletableDeferred<String>()
        replies["codex-fork"] = { pending.await() }
        perform(chat, CodexCopyAction.Request)
        perform(chat, CodexCopyAction.Confirm)
        openMismatch()
        val latest = chat.id
        pending.complete(copyReceipt)
        assertEquals(latest, chat.id)
        assertEquals("s1", chat.sessionId)
        assertEquals(3, ops("open"))
        assertEquals(1, ops("codex-fork"))
    }

    @Test fun unconfirmedCopiesMustBeCheckedInHistoryAndExpiredOffersNeedANewResume() {
        val perform = checkNotNull(controller.actions {}.onCodexCopy)
        for ((error, expected) in listOf(
            DshTransportException("lost") to CopyPhase.Unknown,
            DshRemoteException("agent-backends/codex-fork-failed", "private") to CopyPhase.Unknown,
            DshRemoteException("agent-backends/codex-fork-expired", "expired") to CopyPhase.Expired,
        )) {
            openMismatch()
            replies["codex-fork"] = { throw error }
            perform(chat, CodexCopyAction.Request)
            perform(chat, CodexCopyAction.Confirm)
            assertEquals(expected, chat.codexCopy?.phase)
            assertNull(controller.state.value.notice)
            perform(chat, CodexCopyAction.Confirm)
            perform(chat, CodexCopyAction.Request)
            assertEquals("s1", chat.sessionId)
        }
        assertEquals(3, ops("open"))
        assertEquals(3, ops("codex-fork-offer"))
        assertEquals(3, ops("codex-fork"))
        assertEquals(0, ops("submit"))
    }

    @Test fun failureOpeningAnAlreadyCopiedSessionRetriesTheReadWithoutCopyingAgain() {
        openMismatch()
        val perform = checkNotNull(controller.actions {}.onCodexCopy)
        replies["codex-fork"] = { copyReceipt }
        replies["open"] = { throw DshTransportException("lost") }
        perform(chat, CodexCopyAction.Request)
        perform(chat, CodexCopyAction.Confirm)
        assertEquals("s2", chat.sessionId)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        replies["open"] = { codexAttachment("s2") }
        controller.retryCurrentSession()
        assertEquals("codex/s2", chat.key)
        assertEquals(1, ops("codex-fork"))
        assertEquals(3, ops("open"))
        assertEquals(0, ops("submit"))
    }

    @Test fun endedCodexSendAndChannelRestartBothStopBeforeDispatchOnProviderMismatch() {
        for (restart in listOf(false, true)) {
            replies["open"] = { codexAttachment() }
            controller.resume(savedCodex, "codex")
            val visit = chat
            replies["open"] = { mismatch() }
            if (restart) {
                val live = AgentLiveSession("codex/s1", "codex", "s1", "/work", "idle", instanceId = "i")
                replies["list"] = { if (ops("close") == 0) """{"live":[${codexAttachment()}]}""" else """{"live":[]}""" }
                controller.restartForChannel(visit, listOf(live), "Office 2") { true }
                assertEquals(1, ops("close"))
            }
            pushes.tryEmit(AgentPush.Closed("codex/s1", "ended"))
            if (!restart) controller.send("private draft")
            // A deliberate restart on another channel must not carry the old editor.
            if (restart) {
                assertTrue(visit.draftKey != chat.draftKey)
                assertTrue(visit.storageKey != chat.storageKey)
            } else assertEquals(visit.draftKey, chat.draftKey)
            val recovery = chat
            assertEquals(0, chat.acceptedCount)
            assertEquals(CopyPhase.Missing, chat.codexCopy?.phase)
            assertEquals(AgentConnection.Disconnected, chat.connection)
            assertFalse(chat.configuring || chat.sending)
            assertNull(controller.state.value.notice)
            replies["open"] = { codexAttachment() }
            controller.retryCurrentSession()
            assertEquals(AgentConnection.Connected, chat.connection)
            assertEquals(recovery.draftKey, chat.draftKey)
            assertEquals(recovery.storageKey, chat.storageKey)
        }
        assertEquals(0, ops("codex-fork-offer"))
        assertEquals(0, ops("codex-fork"))
        assertEquals(0, ops("submit"))
    }

    @Test fun rejectedHistoryOffersOnlyTheOriginalReadOnlyTranscriptAndRetriesWithoutSending() {
        replies["open"] = { throw DshRemoteException("agent-backends/failed", "refused") }
        replies["preview"] = { """{"events":[{"type":"assistant.message","attemptId":"a","blocks":[{"type":"text","text":"Saved."}]}]}""" }
        controller.resume(AgentSessionSummary("s1", "saved", "/work"), "claude")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(1, chat.timeline.items.size)
        val draft = chat.draftKey
        controller.send("do not send")
        assertEquals(0, ops("submit"))
        replies["open"] = { attachment() }
        controller.retryCurrentSession()
        controller.retryCurrentSession()
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(draft, chat.draftKey)
        assertEquals(2, ops("open"))
        assertEquals(1, ops("preview"))
        assertEquals(sent.first { it.first == "open" }.second, sent.last { it.first == "open" }.second)
        assertEquals(0, ops("submit"))
    }

    @Test fun cannotWriteASavedDraftIntoAnotherSessionWhenTheCliFallsBackToNew() {
        replies["open"] = { attachment().replace("s1", "other") }
        controller.resume(AgentSessionSummary("s1", "saved", "/work"), "claude")
        assertEquals("s1", chat.sessionId)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        controller.send("private")
        assertEquals(0, ops("submit"))
        replies["open"] = { attachment() }
        controller.retryCurrentSession()
        assertEquals("claude/s1", chat.key)
        pushes.tryEmit(AgentPush.Closed("claude/s1", "ended"))
        controller.retryCurrentSession()
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(3, ops("open"))
        assertEquals(0, ops("submit"))
    }

    @Test fun aConfirmedCreateWithInterruptedHistoryRetriesOnlyTheWatchAndPreservesTheDraft() {
        val confirmed = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "i")
        replies["open"] = { throw AgentWatchException(confirmed, DshTransportException("interrupted")) }
        controller.startNew("claude")
        val draft = chat.draftKey
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.Failed("interrupted"), controller.state.value.notice)
        assertEquals(0, ops("attach"))
        replies["attach"] = { throw DshTransportException("still down") }
        controller.reconnect()
        assertEquals(AgentConnection.Disconnected, chat.connection)
        replies["attach"] = { attachment(events = "[${message("old")}]") }
        controller.reconnect()
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(draft, chat.draftKey)
        assertEquals(listOf("old"), texts())
        assertEquals(listOf("open", "attach", "attach"), sent.map { it.first })
        assertTrue(sent.drop(1).all { it.second["key"]?.jsonPrimitive?.content == confirmed.key })
    }

    @Test fun aConfirmedResumeCannotAdoptAnotherProcessOnRetry() {
        val confirmed = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "original")
        replies["open"] = { throw AgentWatchException(confirmed, DshTransportException("lost")) }
        controller.resume(AgentSessionSummary("s1", "saved", "/work"), "claude")
        replies["attach"] = { attachment() }
        controller.reconnect()
        assertNull(controller.state.value.chat)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(listOf("open", "attach", "detach"), sent.map { it.first })
    }

    @Test fun lostWatchOnlyArmsManualRecoveryOfTheOriginalInstanceAndFolder() {
        replies["open"] = { inWork(events = "[" + message("saved") + "]") }
        controller.startNew("claude")
        val draft = chat.draftKey
        val stale = controller.actions {}.onReconnect
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        pushes.tryEmit(AgentPush.Down)
        pushes.tryEmit(AgentPush.Down)
        stale()
        controller.actions(current = { false }) {}.onReconnect()
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(listOf("open", "attach"), sent.map { it.first })
        controller.newChatCwd = { "/elsewhere" }
        val pending = CompletableDeferred<String>()
        replies["resume-retired"] = { pending.await() }
        val retry = controller.actions {}.onReconnect
        retry()
        retry()
        controller.retryCurrentSession()
        controller.send("never dispatch while recovering")
        assertEquals(AgentConnection.Opening, chat.connection)
        assertEquals(listOf("saved"), texts())
        assertEquals(listOf("open", "attach", "resume-retired"), sent.map { it.first })
        val request = sent.last().second
        assertEquals("claude", request.getValue("backend").jsonPrimitive.content)
        assertEquals("i", request.getValue("instanceId").jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement("""{"kind":"resume","sessionId":"s1","cwd":"/work"}"""), request["target"])
        assertFalse(request.containsKey("mode"))
        pending.complete(inWork("resumed"))
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals("resumed", chat.instanceId)
        assertEquals(draft, chat.draftKey)
        assertFalse(chat.canChooseWorkspace)
        assertEquals(0, ops("submit"))
    }

    @Test fun interruptedCreateOnlyChangesToGuardedRecoveryAfterAConfirmedNotLive() {
        val confirmed = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "i")
        replies["open"] = { throw AgentWatchException(confirmed, DshTransportException("lost")) }
        controller.startNew("claude")
        val draft = chat.draftKey
        replies["attach"] = { throw DshRemoteException("agent-backends/no-session", "not-live") }
        controller.retryCurrentSession()
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.retryCurrentSession()
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(listOf("open", "attach", "attach"), sent.map { it.first })
        replies["resume-retired"] = { inWork("renewed") }
        controller.retryCurrentSession()
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals("renewed", chat.instanceId)
        assertEquals("/work", chat.cwd)
        assertEquals(draft, chat.draftKey)
        assertEquals(listOf("open", "attach", "attach", "resume-retired"), sent.map { it.first })
    }

    @Test fun retiredSessionStaysReadOnlyIfTheHostRefusesOrReturnsTheWrongIdentity() {
        val confirmed = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "i")
        replies["open"] = { throw AgentWatchException(confirmed, DshRemoteException("agent-backends/not-live", "gone")) }
        controller.resume(AgentSessionSummary("s1", "saved", "/work"), "claude")
        val draft = chat.draftKey
        for (code in listOf("unknown-op", "session-changed", "catalog-stale")) {
            replies["resume-retired"] = { throw DshRemoteException("agent-backends/$code", "refused") }
            controller.retryCurrentSession()
            pushes.tryEmit(AgentPush.Closed("claude/s1", "late close"))
            controller.send("private")
            assertEquals(AgentConnection.Disconnected, chat.connection)
            assertEquals(draft, chat.draftKey)
        }
        for (wrong in listOf(inWork(), inWork(""), inWork("new").replace("/work", "/other"),
            inWork("new").replace("s1", "other"), inWork("new").replace("claude", "codex"))) {
            replies["resume-retired"] = { wrong }
            controller.retryCurrentSession()
            assertEquals(AgentConnection.Disconnected, chat.connection)
            assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
            controller.send("private")
        }
        assertEquals(1, ops("open"))
        assertEquals(8, ops("resume-retired"))
        assertEquals(0, ops("submit"))
        assertEquals(draft, chat.draftKey)
    }

    @Test fun lateRecoveryCannotTakeOverANewGrantOrVisit() {
        fun grant() = AgentModeDefaults("ssh.office", { null }, { _, _ -> false }, Dispatchers.Unconfined, AgentCommandInventory())
        controller.modeDefaults = grant()
        val expected = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "i")
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.attach(expected)
        val first = CompletableDeferred<String>()
        replies["resume-retired"] = { first.await() }
        controller.retryCurrentSession()
        controller.modeDefaults = grant()
        first.complete(inWork("stale"))
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        val second = CompletableDeferred<String>()
        replies["resume-retired"] = { second.await() }
        controller.retryCurrentSession()
        replies["open"] = { attachment("codex") }
        controller.startNew("codex")
        val current = chat
        second.complete(inWork("late"))
        assertEquals(current, chat)
        assertEquals(2, ops("resume-retired"))
        assertEquals(0, ops("submit"))
    }

    @Test fun confirmedChannelRestartWaitsForThisVisitsCloseAndNeverSubmitsText() {
        replies["open"] = { attachment().replace("\"capabilities\"", "\"cwd\":\"/work\",\"capabilities\"") }
        controller.startNew("claude")
        val shown = chat
        val confirmed = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "i")
        replies["list"] = { if (ops("close") == 0) """{"live":[${attachment()}]}""" else """{"live":[]}""" }
        controller.restartForChannel(shown, listOf(confirmed), "Work") { true }
        assertEquals(1, ops("close"))
        assertEquals(0, ops("close-all"))
        assertEquals(1, ops("open"))
        pushes.tryEmit(AgentPush.Closed("other/session", "ended"))
        assertEquals(1, ops("open"))
        pushes.tryEmit(AgentPush.Closed("claude/s1", "ended"))
        assertEquals(2, ops("open"))
        assertEquals(
            Json.parseToJsonElement("""{"kind":"resume","sessionId":"s1","cwd":"/work"}"""),
            sent.last { it.first == "open" }.second["target"],
        )
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(AgentNotice.ChannelRestarted("Work"), controller.state.value.notice)
        assertEquals(0, ops("submit"))
    }

    @Test fun draftsAndHeldMessagesAreIsolatedBeforeTheOpenReplyAndAfterReattach() {
        val a = AgentChat("claude", sessionId = "same", cwd = "/alpha", catalogScope = "a", instanceId = "i")
        val b = a.copy(catalogScope = "b")
        val folder = a.copy(cwd = "/beta")
        val stored = mutableMapOf(a.storageKey to "only A", b.storageKey to "only B", folder.storageKey to "only beta")
        val drafts = AgentDrafts(stored::get) { key, value -> stored[key] = value }
        val aEditor = drafts.editor(a)
        aEditor.quote.value = "quote A"
        assertEquals("only A", aEditor.field.text.toString())
        val row = DeliveryRow(a.storageKey, AgentInput("only A"), "same", "i", a.draftKey)
        drafts.outbox.add(row)
        drafts.outbox.rememberQueued(row)
        assertEquals("only B", drafts.editor(b).field.text.toString())
        assertNull(drafts.editor(b).quote.value)
        assertTrue(drafts.outbox.shown(b).isEmpty() && drafts.outbox.pending(b).isEmpty())
        assertNull(drafts.outbox.duplicate(b, "only A", null))
        assertTrue(!drafts.outbox.tracked(b, "same") && !drafts.outbox.tracked(a.copy(instanceId = "next"), "same"))
        assertEquals("only beta", drafts.editor(folder.copy(draftKey = "other")).field.text.toString())
        assertTrue(drafts.outbox.shown(folder).isEmpty())
        val back = a.copy(cwd = "/alpha/", draftKey = "back", key = "claude/same")
        assertEquals(a.storageKey, back.storageKey)
        assertEquals("only A", drafts.editor(back).field.text.toString())
        assertEquals("quote A", drafts.editor(back).quote.value)
        assertTrue(drafts.outbox.tracked(back, "same"))
        drafts.close()
    }

    @Test fun longPathsAndLegacyAgentLoginsNeverShareDraftSlots() {
        val a = AgentChat("claude", sessionId = "same", cwd = "/a".repeat(400), catalogScope = "a")
        assertTrue(a.storageKey.length <= 512)
        assertTrue(a.storageKey != a.copy(cwd = a.cwd + "b").storageKey)
        val memory = a.copy(catalogScope = null, legacyDraftScope = "old")
        val drafts = AgentDrafts({ error("read outside login") }, { _, _ -> error("wrote unverified draft") })
        drafts.editor(memory).quote.value = "old"
        assertNull(drafts.editor(memory.copy(legacyDraftScope = "another")).quote.value)
        assertEquals("old", drafts.editor(memory).quote.value)
        drafts.close()
    }

    @Test fun aCreateThatResolvesBeforeFirstFrameUsesTheOriginalBlankDraftAndDefaultDirectory() {
        val unbound = AgentChat("claude", catalogScope = "a")
        val bound = unbound.copy(cwd = "/default", key = "claude/one", sessionId = "one")
        val stored = mutableMapOf(unbound.storageKey to "unsent")
        val drafts = AgentDrafts(stored::get) { id, text -> stored[id] = text }
        val editor = drafts.editor(bound)
        assertEquals("unsent", editor.field.text.toString())
        drafts.move(editor, bound.storageKey)
        assertEquals("unsent", stored[bound.storageKey])
        assertEquals("", stored[unbound.storageKey])
        drafts.close()
    }

    @Test fun aDifferentDirectoryCannotClaimTheBlankEditorDuringCreate() {
        controller.newChatCwd = { "/alpha" }
        replies["open"] = { inWork() }
        controller.startNew("claude")
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertEquals("/alpha", chat.cwd)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(0, ops("submit"))
    }

    @Test fun createUsesTheAccountSelectedBeforeOpeningAndRejectsAnotherAccountsAttachment() {
        replies["list"] = { """{"backends":[{"id":"claude","installed":true,"catalogScope":"a"}]}""" }
        controller.refresh()
        val other = CompletableDeferred<String>()
        replies["open"] = { other.await() }
        controller.startNew("claude")
        assertEquals("a", sent.single { it.first == "open" }.second.text("catalogScope"))
        assertEquals("a", chat.catalogScope)
        assertTrue(chat.storageKey != chat.copy(catalogScope = "b").storageKey)
        other.complete(scopedWork("b"))
        assertTrue(controller.state.value.chat?.connection != AgentConnection.Connected)
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(0, ops("submit"))
    }

    @Test fun anExplicitChannelRestartUsesTheConfirmedNewCatalog() {
        replies["open"] = { scopedWork("old") }
        controller.startNew("claude")
        val confirmed = AgentLiveSession("claude/s1", "claude", "s1", "/work", "idle", instanceId = "i", catalogScope = "old")
        replies["list"] = {
            val live = if (ops("close") == 0) scopedWork("old") else ""
            """{"backends":[{"id":"claude","installed":true,"catalogScope":"new"}],"live":[$live]}"""
        }
        val original = chat
        replies["open"] = { scopedWork("new", "next") }
        controller.restartForChannel(chat, listOf(confirmed), "Work") { true }
        pushes.tryEmit(AgentPush.Closed(confirmed.key, "ended"))
        assertEquals(2, ops("open"))
        assertEquals("new", sent.last { it.first == "open" }.second.text("catalogScope"))
        assertEquals("new", chat.catalogScope)
        assertTrue(original.draftKey != chat.draftKey && original.storageKey != chat.storageKey)
        assertEquals(AgentConnection.Connected, chat.connection)
        assertEquals(0, ops("submit"))
    }

    @Test fun channelRestartCannotCloseANewProcessOrANewTurnOnTheSameKey() {
        open()
        val expected = AgentLiveSession("claude/s1", "claude", "s1", "", "idle", instanceId = "i")
        replies["list"] = { """{"live":[${attachment().replace("\"i\"", "\"new\"")}]}""" }
        controller.restartForChannel(chat, listOf(expected), "Work") { true }
        assertEquals(AgentNotice.ChannelRestartFailed, controller.state.value.notice)
        replies["list"] = { """{"live":[${attachment().dropLast(1)},"status":"running"}]}""" }
        controller.restartForChannel(chat, listOf(expected), "Work") { true }
        assertEquals(AgentNotice.ChannelRestartFailed, controller.state.value.notice)
        assertEquals(0, ops("close"))
        assertEquals(0, ops("close-all"))
        assertEquals(1, ops("open"))
    }

    @Test fun anEndedSessionIsResumedByTheNextMessage() {
        open()
        pushes.tryEmit(AgentPush.Closed("claude/s1", "ended"))
        assertEquals(AgentConnection.Ended, chat.connection)
        replies["submit"] = { """{"accepted":true}""" }
        controller.send("again")
        assertEquals(listOf("open", "open", "submit"), sent.map { it.first }.filter { it != "list" })
        assertEquals(1, chat.acceptedCount)
    }

    @Test fun queuedAndSteeredInputsBelongToTheTurnThatOfferedThem() {
        open()
        replies["submit"] = { """{"accepted":true}""" }
        val start = """{"type":"turn.start"}"""
        pushes.tryEmit(events(start))
        val turn = requireNotNull(chat.sendModeOwner)
        controller.send("tap")
        controller.sendWithMode(turn, true, "now", emptyList())
        controller.sendWithMode(turn, false, "later", emptyList())
        pushes.tryEmit(events("""{"type":"turn.end"}""", start))
        controller.sendWithMode(turn, true, "expired", emptyList())
        assertEquals(listOf("followup", "steer", "followup"), sent.filter { it.first == "submit" }.map {
            it.second["placement"].toString().trim('"')
        })
        assertEquals(3, chat.acceptedCount)
    }

    @Test fun interruptWaitsForTheMatchingAcpTurnAndSendsThePreparedFilesAfterIdle() {
        open("acp:qwen")
        val key = "acp:qwen/s1"
        pushes.tryEmit(events("""{"type":"turn.start"}""", key = key, turn = """{"instanceId":"i","turnToken":4}"""))
        assertNull(chat.sendModeOwner)
        val owner = requireNotNull(chat.interruptOwner)
        replies["put-file"] = { """{"path":"/work/message.txt"}""" }
        replies["cancel"] = { """{"outcome":"confirmed"}""" }
        replies["submit"] = { """{"accepted":true}""" }
        controller.interruptAndSend(owner, "review", emptyList(), listOf(ChatFileDraft("a", "message.txt", byteArrayOf(1)))) { true }
        assertEquals(listOf("put-file", "cancel"), sent.map { it.first }.filter { it == "cancel" || it == "put-file" })
        assertEquals("i", sent.single { it.first == "put-file" }.second["instanceId"]!!.jsonPrimitive.content)
        assertEquals("4", sent.last { it.first == "cancel" }.second["target"]!!.jsonObject["turnToken"].toString())
        assertTrue(chat.sending && chat.stopping)
        assertEquals(0, ops("submit"))
        pushes.tryEmit(events("""{"type":"turn.end","parentCallId":"child"}""", key = key))
        assertEquals(0, ops("submit"))
        pushes.tryEmit(events("""{"type":"turn.end"}""", key = key))
        val submit = sent.single { it.first == "submit" }.second
        assertEquals("i", submit["instanceId"]!!.jsonPrimitive.content)
        assertEquals("turn", submit["placement"]!!.jsonPrimitive.content)
        assertEquals("review\n\nAttached file: /work/message.txt", submit["input"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(1, chat.acceptedCount)
        controller.interruptAndSend(owner, "stale", emptyList(), emptyList()) { true }
        assertEquals(1, ops("cancel"))
    }

    @Test fun aCancelReceiptWithoutTheMatchingIdleEventNeverQueuesTheDraft() {
        val pi = AgentController(AgentOperations(channel), pushes, scope, "zh", stopWaitMs = 0)
        val key = "acp:pi/s1"
        replies["open"] = { attachment("acp:pi").replace("\"capabilities\":{}", "\"capabilities\":{\"queues\":true}") }
        replies["cancel"] = { """{"outcome":"confirmed"}""" }
        pi.startNew("acp:pi")
        pushes.tryEmit(events("""{"type":"turn.start"}""", key = key, turn = """{"instanceId":"i","turnToken":1}"""))
        pi.interruptAndSend(requireNotNull(pi.state.value.chat?.interruptOwner), "keep this", emptyList(), emptyList()) { true }
        val active = requireNotNull(pi.state.value.chat)
        assertEquals(1, ops("cancel"))
        assertEquals(0, ops("submit"))
        assertEquals(AgentNotice.StopUnconfirmed, pi.state.value.notice)
        assertTrue(active.timeline.running && !active.stopping && !active.sending)
        assertTrue(pi.outbox.shown(active).isEmpty())
        pushes.tryEmit(events("""{"type":"turn.end"}""", key = key))
        assertNull(pi.state.value.notice)
        assertEquals(0, pi.state.value.chat?.acceptedCount)
        assertEquals(0, ops("submit"))
    }

    @Test fun anInterruptedDraftCannotCrossATurnOrAReplacedVisitEvenWhenCancelRepliesLate() {
        open()
        val start = """{"type":"turn.start"}"""
        val end = """{"type":"turn.end"}"""
        val target = """{"instanceId":"i","turnToken":5}"""
        pushes.tryEmit(events(start, turn = target))
        val first = CompletableDeferred<String>()
        replies["cancel"] = { first.await() }
        controller.interruptAndSend(requireNotNull(chat.interruptOwner), "old", emptyList(), emptyList()) { true }
        pushes.tryEmit(events(end, start, end))
        first.complete("""{"outcome":"confirmed"}""")
        assertEquals(0, ops("submit"))
        pushes.tryEmit(events(start, turn = target))
        val second = CompletableDeferred<String>()
        replies["cancel"] = { second.await() }
        controller.interruptAndSend(requireNotNull(chat.interruptOwner), "again", emptyList(), emptyList()) { true }
        controller.leaveChat()
        open()
        second.complete("""{"outcome":"confirmed"}""")
        assertEquals(2, ops("cancel"))
        assertEquals(0, ops("submit"))
        assertEquals(0, chat.acceptedCount)
    }

    @Test fun anUnreadyAttachmentOrFailedCancelNeverStartsAnotherPrompt() {
        open()
        pushes.tryEmit(events("""{"type":"turn.start"}""", turn = """{"instanceId":"i","turnToken":6}"""))
        val owner = requireNotNull(chat.interruptOwner)
        val file = ChatFileDraft("x", "missing.txt", byteArrayOf(1))
        replies["put-file"] = { "{}" }
        controller.interruptAndSend(owner, "new", emptyList(), listOf(file)) { true }
        controller.interruptAndSend(owner, "old host", emptyList(), emptyList()) { false }
        assertEquals(0, ops("cancel"))
        replies["cancel"] = { """{"outcome":"failed"}""" }
        controller.interruptAndSend(owner, "new", emptyList(), emptyList()) { true }
        assertTrue(controller.state.value.notice is AgentNotice.Failed)
        assertEquals(0, ops("submit"))
        assertEquals(0, chat.acceptedCount)
        assertTrue(!chat.sending && !chat.stopping)
    }

    @Test fun anAcpAgentTakesNothingMidTurn() {
        open("acp:qwen")
        pushes.tryEmit(events("""{"type":"turn.start"}""", key = "acp:qwen/s1"))
        assertNull(chat.sendModeOwner)
        controller.send("wait")
        assertEquals(AgentNotice.Busy, controller.state.value.notice)
        assertEquals(0, ops("submit"))
    }

    @Test fun aPermissionIsAnsweredOnceAndAFailureReenablesIt() {
        open()
        pushes.tryEmit(events("""{"type":"permission.request","request":{"requestId":"r","toolName":"shell"}}"""))
        val reply = CompletableDeferred<String>()
        replies["permission"] = { reply.await() }
        controller.respond("r", AgentPermissionDecision.ALLOW_ONCE)
        controller.respond("r", AgentPermissionDecision.ALLOW_ONCE)
        controller.respond("unknown", AgentPermissionDecision.ALLOW_ONCE)
        assertEquals(1, ops("permission"))
        assertEquals(setOf("r"), chat.answering)
        reply.completeExceptionally(DshTransportException("lost"))
        assertTrue(chat.answering.isEmpty())
        assertEquals(1, chat.timeline.permissions.size)
    }

    private fun askPermission(options: String = """[{"id":"yes","kind":"allow-once"},{"id":"rule","kind":"allow-always"}]"""): AgentPermissionRequest {
        pushes.tryEmit(events(
            """{"type":"permission.request","request":{"requestId":"r","toolName":"shell","options":$options}}""",
            key = chat.key!!,
        ))
        return chat.timeline.permissions.single()
    }

    @Test fun savingTheCurrentModePreservesTheHostCatalogAndOnlyNewSessionsInheritIt() {
        val key = "agent_defaults.ssh.example.org.claude"
        val other = "agent_defaults.local.local.claude"
        val catalog = """{"learned":true,"model":"a","effort":"high","commands":[{"name":"tool"}],"extra":1}"""
        val saved = mutableMapOf(key to catalog, other to """{"mode":"default"}""")
        var writes = 0
        controller.modeDefaults = AgentModeDefaults("ssh.example.org", saved::get, { k, v ->
            writes++
            saved[k] = v
            true
        }, Dispatchers.Unconfined)
        open()
        replies["capabilities"] = { """{"mode":"plan"}""" }
        controller.controlActions().onRefresh()
        assertEquals(AgentModeDefault(), chat.modeDefault)
        val action = controller.controlActions().onDefaultMode
        action("default", false)
        assertEquals(0, writes)
        action("plan", false)
        action("plan", false)
        assertEquals(1, writes)
        val record = Json.parseToJsonElement(saved.getValue(key)).jsonObject
        assertEquals("plan", record.getValue("mode").jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement(catalog).jsonObject.toMap(), record - "mode")
        assertEquals("""{"mode":"default"}""", saved[other])
        assertEquals(AgentModeDefault("plan"), chat.modeDefault)
        assertEquals(0, ops("mode"))
        controller.resume(AgentSessionSummary("s1", "restored", "/work"), "claude")
        assertNull(sent.last { it.first == "open" }.second["mode"])
        open("codex")
        assertNull(sent.last { it.first == "open" }.second["mode"])
        replies["open"] = { attachment().replace("\"capabilities\":{}",
            """"capabilities":{"modes":{"current":"default","options":[{"id":"plan","label":"Plan"}]}}""") }
        controller.newChatCwd = { "/mine" }
        controller.startNew("claude")
        val args = sent.last { it.first == "open" }.second
        assertEquals("plan", args.getValue("mode").jsonPrimitive.content)
        assertEquals("/mine", args.getValue("target").jsonObject.getValue("cwd").jsonPrimitive.content)
        assertEquals(1, ops("mode")) // Legacy open ignored the mode, then advertised support for it.
        assertEquals("plan", chat.capabilities.mode)
        assertEquals(0, ops("send"))
    }

    @Test fun defaultBypassRequiresFreshConfirmationAndTheExactActiveHostAndAttachment() {
        var writes = 0
        var value: String? = null
        val preferences = AgentModeDefaults("local.local", { value }, { _, next ->
            writes++
            value = next
            true
        }, Dispatchers.Unconfined)
        controller.modeDefaults = preferences
        replies["capabilities"] = { """{"mode":"bypassPermissions","syntheticBypass":true}""" }
        fun show() {
            open()
            controller.controlActions().onRefresh()
        }
        show()
        val mode = "bypassPermissions"
        val first = controller.controlActions().onDefaultMode
        first(mode, false)
        controller.controlActions { false }.onDefaultMode(mode, true)
        pushes.tryEmit(events("""{"type":"mode.changed","mode":"default"}"""))
        first(mode, true)
        show()
        first(mode, true)
        val retired = controller.controlActions().onDefaultMode
        controller.modeDefaults = AgentModeDefaults("ssh.pc", { null }, { _, _ -> error("retired host") }, Dispatchers.Unconfined)
        retired(mode, true)
        controller.modeDefaults = preferences
        show()
        assertEquals(0, writes)
        controller.controlActions().onDefaultMode(mode, true)
        assertEquals(1, writes)
        assertEquals(mode, chat.modeDefault?.mode)
        assertEquals(0, ops("mode"))
        replies["open"] = { attachment().replace("\"capabilities\":{}", """"capabilities":{"mode":"bypassPermissions"}""") }
        controller.startNew("claude")
        assertEquals(mode, sent.last { it.first == "open" }.second.getValue("mode").jsonPrimitive.content)
        assertEquals(0, ops("mode"))
    }

    @Test fun onlyTheAttachedChannelGetsItsDefaultEvenWhenEveryChannelOffersTheSameId() {
        var saved = """{"mode":"plan","busySend":"queue","model":"same","effort":"high",
            "modelChannelDefaults":{"work":{"model":"same","effort":"medium"}}}"""
        controller.modeDefaults = AgentModeDefaults("ssh.office", { saved }, { _, next ->
            saved = next
            true
        }, Dispatchers.Unconfined)
        val caps = """{"mode":"plan","models":{"current":"base","options":[{"id":"base"},{"id":"same"}]},
            "effort":{"current":"low","levels":[{"id":"medium"},{"id":"high"}]}}"""
        fun start(route: String) {
            replies["open"] = { attachment().replace("\"capabilities\":{}", """"viaGateway":false,
                "activeChannel":$route,"capabilities":$caps""") }
            controller.startNew("claude")
            assertEquals("plan", sent.last { it.first == "open" }.second["mode"]?.jsonPrimitive?.content)
        }
        replies["model"] = { """{"kind":"switched"}""" }
        start("""{"id":"home","name":"Twin"}""")
        start("""{"name":"Twin"}""")
        assertEquals(0, ops("model"))
        assertEquals(0, ops("effort"))
        start("""{"id":"work","name":"Twin"}""")
        assertEquals("same", chat.capabilities.model)
        assertEquals("medium", chat.capabilities.effort)
        start("null")
        assertEquals("high", chat.capabilities.effort)
        start("""{"id":"home","name":"Twin"}""")
        assertEquals("base", chat.capabilities.model)
        assertEquals("low", chat.capabilities.effort)
        assertEquals(2, ops("model"))
        assertEquals(2, ops("effort"))
        assertEquals(0, ops("submit"))
    }

    @Test fun firstPiSendWaitsForTheLateCatalogAndConfirmationOfTheSavedModel() {
        val id = "acp:pi"
        val options = """{"models":{"current":"base","options":[{"id":"base"},{"id":"saved"}]}}"""
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"saved"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val inventory = CompletableDeferred<String>()
        val confirmation = CompletableDeferred<String>()
        replies["capabilities"] = { inventory.await() }
        replies["model"] = { """{"kind":"switched"}""" }
        open(id)
        val draft = chat.draftKey
        assertTrue(chat.configuring)
        controller.send("keep")
        assertEquals(0, ops("submit"))
        replies["capabilities"] = { confirmation.await() }
        inventory.complete(options)
        assertEquals("saved", sent.single { it.first == "model" }.second.text("model"))
        assertTrue(chat.configuring)
        controller.send("keep")
        confirmation.complete(options.replaceFirst("base", "saved"))
        assertFalse(chat.configuring)
        assertEquals(draft, chat.draftKey)
        assertEquals("saved", chat.capabilities.model)
        assertEquals(2, ops("capabilities"))
        assertEquals(0, ops("submit"))
        replies["submit"] = { """{"accepted":true}""" }
        controller.send("keep")
        assertEquals(1, ops("submit"))
        assertEquals(1, chat.acceptedCount)
    }

    @Test fun aFirstModelConfirmationCannotReplaceALiveChoiceOrConfigureAnotherTurn() {
        val id = "acp:pi"
        val caps = """{"models":{"current":"base","options":[{"id":"base"},{"id":"saved"}]},
            "effort":{"current":"low","levels":[{"id":"high"}]}}"""
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"saved","effort":"high"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val inventory = CompletableDeferred<String>()
        replies["capabilities"] = { inventory.await() }
        open(id)
        pushes.tryEmit(events("""{"type":"model.changed","model":"live"}""", key = "$id/s1"))
        inventory.complete(caps)
        assertEquals("live", chat.capabilities.model)
        assertFalse(chat.configuring)
        assertEquals(0, ops("model"))
        replies["open"] = { attachment(id).replace("\"capabilities\":{}", "\"capabilities\":$caps") }
        replies["model"] = { """{"kind":"switched"}""" }
        for (event in listOf("""{"type":"model.changed","model":"live"}""", """{"type":"turn.start"}""",
            """{"type":"account.changed"}""")) {
            val reply = CompletableDeferred<String>()
            replies["capabilities"] = { reply.await() }
            controller.startNew(id)
            assertTrue(chat.configuring)
            pushes.tryEmit(events(event, key = "$id/s1"))
            reply.complete(caps.replaceFirst("base", "saved"))
            assertFalse(chat.configuring)
            assertEquals(if ("model.changed" in event) "live" else "base", chat.capabilities.model)
            assertEquals(0, ops("effort"))
        }
        assertEquals(0, ops("submit"))
    }

    @Test fun noDefaultNeverChoosesForTheUserAndDisabledPiModelsDoNotOfferBlindRetry() {
        controller.modeDefaults = AgentModeDefaults("ssh.office", { null }, { _, _ -> true }, Dispatchers.Unconfined)
        open("acp:pi")
        assertFalse(chat.configuring)
        assertEquals(0, ops("capabilities"))
        replies["submit"] = { """{"accepted":false,"dropped":true,"reason":"Select an enabled Pi channel model before sending"}""" }
        controller.send("keep")
        assertEquals(AgentNotice.ModelUnavailable, controller.state.value.notice)
        controller.retryFailedSend(requireNotNull(chat.lastSubmissionId))
        assertEquals(1, ops("submit"))
        assertEquals(0, ops("model"))
        assertEquals(0, chat.acceptedCount)
    }

    @Test fun aWithdrawnRefusedOrOverruledPairNeverAppliesItsEffortToTheWrongModel() {
        val id = "acp:devin"
        val caps = """{"models":{"current":"base","options":[{"id":"base"},{"id":"pair"}]},
            "effort":{"current":"low","levels":[{"id":"high"}]}}"""
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"pair","effort":"high"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val missing = AgentNotice.ConfigUnconfirmed(id, AgentSetting.MODEL)
        open(id)
        assertEquals(missing, controller.state.value.notice)
        assertEquals(0, ops("model"))
        replies["open"] = { attachment(id).replace("\"capabilities\":{}", "\"capabilities\":$caps") }
        replies["model"] = { """{"kind":"refused"}""" }
        controller.startNew(id)
        assertEquals(AgentNotice.ModelRefused, controller.state.value.notice)
        replies["model"] = { """{"kind":"switched"}""" }
        replies["capabilities"] = { caps }
        controller.startNew(id)
        assertEquals("base", chat.capabilities.model)
        assertEquals(missing, controller.state.value.notice)
        assertEquals(0, ops("effort"))
        replies["capabilities"] = { caps.replaceFirst("base", "pair").replace("low", "high") }
        controller.startNew(id)
        assertEquals("pair", chat.capabilities.model)
        assertNull(controller.state.value.notice)
        assertEquals(0, ops("submit"))
    }

    @Test fun onlyAgyCanRequestAnUnlistedOrchestratorAndItMustConfirmThePair() {
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"gemini-pro-orchestrator","effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val base = """{"models":{"current":"base","options":[{"id":"base"}]}}"""
        replies["capabilities"] = { base }
        replies["model"] = { """{"kind":"switched"}""" }
        open("acp:devin")
        assertEquals(0, ops("model"))
        assertEquals(AgentNotice.ConfigUnconfirmed("acp:devin", AgentSetting.MODEL), controller.state.value.notice)
        open("acp:agy")
        assertEquals(1, ops("model"))
        assertEquals(AgentNotice.ConfigUnconfirmed("acp:agy", AgentSetting.MODEL), controller.state.value.notice)
        replies["capabilities"] = { base.replaceFirst("base", "gemini-pro-orchestrator") }
        controller.startNew("acp:agy")
        assertEquals("gemini-pro-orchestrator", chat.capabilities.model)
        assertEquals(2, ops("model"))
        assertNull(controller.state.value.notice)
        assertEquals(0, ops("effort"))
    }

    @Test fun savedOpaquePairNeedsExactConfirmationAndNeverRestoresStandaloneEffort() {
        val id = "acp:agy"
        val saved = """{"model":"opaque","effort":"low","models":[{"id":"opaque","label":"Orchestrator (Neon)"}]}"""
        controller.modeDefaults = AgentModeDefaults("ssh.office", { saved }, { _, _ -> true }, Dispatchers.Unconfined)
        replies["model"] = { """{"kind":"switched"}""" }
        replies["capabilities"] = { """{"models":{"current":"base"}}""" }
        open("acp:devin")
        assertEquals(0, ops("model"))
        open(id)
        assertEquals(1, ops("model"))
        assertEquals(AgentNotice.ConfigUnconfirmed(id, AgentSetting.MODEL), controller.state.value.notice)
        replies["capabilities"] = { """{"models":{"current":"opaque"},"effort":{"levels":[{"id":"low"}]}}""" }
        controller.startNew(id)
        assertEquals(2, ops("model"))
        assertEquals("opaque", chat.capabilities.model)
        assertNull(controller.state.value.notice)
        assertEquals(0, ops("agy-models"))
        assertEquals(0, ops("effort"))
    }

    @Test fun opaquePairFromCatalogMustMatchTheMissingIdAndSurviveReadbackWithoutLabels() {
        val id = "acp:agy"
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"opaque","effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        replies["capabilities"] = {
            if (ops("model") == 0) """{"models":{"current":"base"}}""" else """{"models":{"current":"opaque"}}"""
        }
        replies["model"] = { """{"kind":"switched"}""" }
        replies["agy-models"] = { """{"models":[{"id":"other","label":"Orchestrator"},{"id":"opaque","label":"Neon"}]}""" }
        open(id)
        assertEquals(0, ops("model"))
        assertEquals(AgentNotice.ConfigUnconfirmed(id, AgentSetting.MODEL), controller.state.value.notice)
        replies["agy-models"] = { """{"models":[{"id":"opaque","label":"Orchestrator (Neon)"}]}""" }
        controller.startNew(id)
        assertEquals(2, ops("agy-models"))
        assertEquals(1, ops("model"))
        assertEquals("opaque", chat.capabilities.model)
        assertNull(controller.state.value.notice)
        assertEquals(0, ops("effort"))
    }

    @Test fun delayedAgyCatalogCannotOverrideAPushedModel() {
        val id = "acp:agy"
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"opaque"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val catalog = CompletableDeferred<String>()
        replies["agy-models"] = { catalog.await() }
        open(id)
        assertEquals(1, ops("agy-models"))
        pushes.tryEmit(events("""{"type":"model.changed","model":"live"}""", key = "$id/s1"))
        catalog.complete("""{"models":[{"id":"opaque","label":"Orchestrator"}]}""")
        assertEquals("live", chat.capabilities.model)
        assertEquals(0, ops("model"))
        assertFalse(chat.configuring)
    }

    @Test fun delayedAgyCatalogCannotOverwriteALiveEffort() {
        val id = "acp:agy"
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val caps = """{"models":{"current":"opaque"},"effort":{"levels":[{"id":"low"},{"id":"high"}]}}"""
        replies["open"] = { attachment(id).replace("\"capabilities\":{}", "\"capabilities\":$caps") }
        val catalog = CompletableDeferred<String>()
        replies["agy-models"] = { catalog.await() }
        controller.startNew(id)
        assertTrue(chat.configuring)
        pushes.tryEmit(events("""{"type":"effort.changed","effort":"high"}""", key = "$id/s1"))
        catalog.complete("""{"models":[{"id":"opaque","label":"Neon"}]}""")
        assertEquals("high", chat.capabilities.effort)
        assertEquals(0, ops("effort"))
        assertFalse(chat.configuring)
        assertNull(controller.state.value.notice)
    }

    @Test fun missingAgyModelCannotSwitchAfterCatalogFailureOrTurnStart() {
        val id = "acp:agy"
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"opaque","effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        replies["agy-models"] = { error("catalog unavailable") }
        open(id)
        assertEquals(AgentNotice.ConfigUnconfirmed(id, AgentSetting.MODEL), controller.state.value.notice)
        assertFalse(chat.configuring)
        val catalog = CompletableDeferred<String>()
        replies["agy-models"] = { catalog.await() }
        controller.startNew(id)
        assertTrue(chat.configuring)
        pushes.tryEmit(events("""{"type":"turn.start"}""", key = "$id/s1"))
        catalog.complete("""{"models":[{"id":"opaque","label":"Orchestrator"}]}""")
        assertEquals(2, ops("agy-models"))
        assertEquals(0, ops("model"))
        assertEquals(0, ops("effort"))
        assertFalse(chat.configuring)
    }

    @Test fun genericLiveLabelNeedsCatalogBeforeApplyingStandaloneEffort() {
        val id = "acp:agy"
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"opaque","effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val caps = """{"models":{"current":"opaque","options":[{"id":"opaque","label":"Generic"}]},
            "effort":{"levels":[{"id":"low"}]}}"""
        replies["open"] = { attachment(id).replace("\"capabilities\":{}", "\"capabilities\":$caps") }
        replies["agy-models"] = { error("catalog unavailable") }
        controller.startNew(id)
        assertEquals(AgentNotice.ConfigUnconfirmed(id, AgentSetting.EFFORT), controller.state.value.notice)
        replies["agy-models"] = { """{"models":[{"id":"opaque","label":"Orchestrator (Neon)"}]}""" }
        controller.startNew(id)
        assertNull(controller.state.value.notice)
        assertEquals(2, ops("agy-models"))
        assertEquals(0, ops("effort"))
        assertEquals(0, ops("model"))
    }

    @Test fun effortOnlyPreferenceUsesLivePairLabelAndKeepsOrdinaryEffortChecks() {
        val id = "acp:agy"
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val caps = """{"models":{"current":"opaque","options":[{"id":"opaque","label":"Orchestrator (Neon)"}]},
            "effort":{"levels":[{"id":"low"}]}}"""
        replies["open"] = { attachment(id).replace("\"capabilities\":{}", "\"capabilities\":$caps") }
        controller.startNew(id)
        assertEquals(0, ops("agy-models"))
        assertEquals(0, ops("effort"))
        assertNull(controller.state.value.notice)
        val ordinary = caps.replace("opaque", "orchestrator2").replace("Orchestrator (Neon)", "Neon")
        replies["open"] = { attachment(id).replace("\"capabilities\":{}", "\"capabilities\":$ordinary") }
        replies["capabilities"] = { ordinary }
        controller.startNew(id)
        assertEquals(1, ops("effort"))
        assertEquals(AgentNotice.ConfigUnconfirmed(id, AgentSetting.EFFORT), controller.state.value.notice)
    }

    @Test fun agyUsesOnlyRoleEffortsForOrchestratorEvenWithAnOldStandalonePreference() {
        controller.modeDefaults = AgentModeDefaults("ssh.office", { """{"model":"gemini-pro-orchestrator","effort":"low"}""" },
            { _, _ -> true }, Dispatchers.Unconfined)
        val caps = """{"models":{"current":"gemini-pro-orchestrator"},"effort":{"levels":[{"id":"low"}]}}"""
        replies["open"] = { attachment("acp:agy").replace("\"capabilities\":{}", "\"capabilities\":$caps") }
        controller.startNew("acp:agy")
        assertNull(controller.state.value.notice)
        assertEquals(0, ops("effort"))
    }

    @Test fun changingTheTargetDuringAReadCannotSaveOrOpenOnThePreviousHost() {
        var current = true
        var retireOnRead = false
        var writes = 0
        controller.modeDefaults = AgentModeDefaults("ssh.office", {
            if (retireOnRead) current = false
            null
        }, { _, _ -> writes++; true }, Dispatchers.Unconfined)
        open()
        replies["capabilities"] = { """{"mode":"plan"}""" }
        controller.controlActions().onRefresh()
        retireOnRead = true
        controller.controlActions { current }.onDefaultMode("plan", false)
        assertEquals(0, writes)
        assertNull(chat.modeDefault)
        controller.modeDefaults = AgentModeDefaults("ssh.office", {
            controller.modeDefaults = null
            """{"mode":"bypassPermissions"}"""
        }, { _, _ -> false }, Dispatchers.Unconfined)
        controller.startNew("claude")
        assertEquals(1, ops("open"))
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
    }

    @Test fun brokenChangedAndUncommittedDefaultsDoNotOverwriteStoredDataOrClaimSuccess() {
        var value: String? = "broken"
        var writes = 0
        controller.modeDefaults = AgentModeDefaults("local.local", { value }, { _, _ -> writes++; false }, Dispatchers.Unconfined)
        open()
        replies["capabilities"] = { """{"mode":"plan"}""" }
        controller.controlActions().onRefresh()
        assertTrue(chat.modeDefault!!.unreadable)
        controller.controlActions().onDefaultMode("plan", false)
        value = null
        controller.controlActions().onRefresh()
        value = """{"mode":"auto"}"""
        controller.controlActions().onDefaultMode("plan", false)
        assertEquals(0, writes)
        assertTrue(chat.modeDefault!!.saveFailed)
        controller.controlActions().onRefresh()
        controller.controlActions().onDefaultMode("plan", false)
        assertEquals(1, writes)
        assertEquals(AgentModeDefault("auto", saveFailed = true), chat.modeDefault)
        assertEquals("plan", chat.capabilities.mode)
    }

    @Test fun onlyConfirmedSessionGrantsSwitchTheLiveConversationAndSettledCardsNeedNoAnswer() {
        open()
        val request = askPermission()
        val shown = chat
        val mode = CompletableDeferred<String>()
        replies["mode"] = { mode.await() }
        val allow = controller.actions {}.onAllowForSession!!
        allow(shown, request, false)
        controller.actions(current = { false }) {}.onAllowForSession!!(shown, request, true)
        controller.actions(enabled = { false }) {}.onAllowForSession!!(shown, request, true)
        assertEquals(0, ops("mode"))
        allow(shown, request, true)
        allow(shown, request, true)
        controller.respond("r", AgentPermissionDecision.ALLOW_ALWAYS, "rule")
        val args = sent.single { it.first == "mode" }.second
        assertEquals("claude/s1", args["key"]?.jsonPrimitive?.content)
        assertEquals("bypassPermissions", args["mode"]?.jsonPrimitive?.content)
        pushes.tryEmit(events("""{"type":"permission.settled","requestId":"r","outcome":"allowed-once"}"""))
        mode.complete("""{"mode":"bypassPermissions","synthetic":true}""")
        assertTrue(chat.timeline.permissions.isEmpty())
        assertTrue(chat.capabilities.syntheticBypass)
        assertEquals(0, ops("permission"))
        replies["mode"] = { "{}" }
        controller.actions {}.controls.onMode(chat.safeDefaultMode, false)
        assertEquals("default", chat.capabilities.mode)
        assertFalse(chat.capabilities.syntheticBypass)
    }

    @Test fun anOlderHostGetsOnlyTheOriginalOnceOptionAfterTheModeAcknowledgement() {
        open("codex")
        val request = askPermission()
        val mode = CompletableDeferred<String>()
        replies["mode"] = { mode.await() }
        controller.allowForSession(chat, request, riskAccepted = true)
        assertEquals("full-access", sent.single { it.first == "mode" }.second["mode"]?.jsonPrimitive?.content)
        assertEquals(0, ops("permission"))
        mode.complete("{}")
        val args = sent.single { it.first == "permission" }.second
        assertEquals("codex/s1", args["key"]?.jsonPrimitive?.content)
        assertEquals("r", args["requestId"]?.jsonPrimitive?.content)
        val decision = args.getValue("decision").jsonObject
        assertEquals("allow-once", decision["kind"]?.jsonPrimitive?.content)
        assertEquals("yes", decision["optionId"]?.jsonPrimitive?.content)
        assertEquals("auto", chat.safeDefaultMode)
        assertEquals(setOf("r"), chat.answering)
    }

    @Test fun aChangedCardOrRetiredRouteNeverInheritsTheModeFallback() {
        open()
        val first = askPermission()
        val shown = chat
        val replacement = askPermission()
        controller.allowForSession(shown, first, riskAccepted = true)
        assertEquals(0, ops("mode"))
        val mode = CompletableDeferred<String>()
        replies["mode"] = { mode.await() }
        controller.allowForSession(chat, replacement, riskAccepted = true)
        val latest = askPermission()
        mode.complete("{}")
        assertEquals(0, ops("permission"))
        val second = CompletableDeferred<String>()
        replies["mode"] = { second.await() }
        var active = true
        controller.allowForSession(chat, latest, riskAccepted = true) { active }
        active = false
        second.complete("{}")
        assertEquals(2, ops("mode"))
        assertEquals(0, ops("permission"))
        assertTrue(chat.answering.isEmpty())
    }

    @Test fun aFailedOrOverruledModeChangeNeverFallsBackToApproval() {
        open()
        val request = askPermission()
        replies["mode"] = { throw DshRemoteException("agent-backends/failed", "denied") }
        controller.allowForSession(chat, request, riskAccepted = true)
        assertTrue(controller.state.value.notice is AgentNotice.Failed)
        assertFalse(chat.configuring)
        replies["mode"] = { """{"mode":"plan"}""" }
        controller.allowForSession(chat, request, riskAccepted = true)
        assertTrue(controller.state.value.notice is AgentNotice.ConfigUnconfirmed)
        val pending = CompletableDeferred<String>()
        replies["mode"] = { pending.await() }
        controller.allowForSession(chat, request, riskAccepted = true)
        pushes.tryEmit(events("""{"type":"mode.changed","mode":"default"}"""))
        pending.complete("{}")
        assertEquals("default", chat.capabilities.mode)
        assertEquals(0, ops("permission"))
        assertTrue(chat.answering.isEmpty())
    }

    @Test fun reopeningTheSameKeyDropsAFormerAttachmentsModeConfirmationAndReply() {
        open()
        val first = askPermission()
        val shown = chat
        val grant = controller.actions {}.onAllowForSession!!
        val mode = CompletableDeferred<String>()
        replies["mode"] = { mode.await() }
        grant(shown, first, true)
        open()
        val fresh = askPermission()
        grant(shown, first, true)
        mode.complete("""{"mode":"bypassPermissions","synthetic":true}""")
        assertTrue(chat.timeline.permissions.single() === fresh)
        assertTrue(chat.answering.isEmpty())
        assertFalse(chat.configuring)
        assertFalse(chat.capabilities.syntheticBypass)
        assertNull(chat.capabilities.mode)
        assertEquals(1, ops("mode"))
        assertEquals(0, ops("permission"))
    }

    @Test fun malformedOrAmbiguousScopesCannotBecomeGrantsAndBackendRulesKeepTheirIds() {
        open()
        for (bad in listOf(
            """[{"kind":"allow-once"}]""",
            """[{"id":"rule","kind":"allow-always"}]""",
            """[{"id":"a","kind":"allow-once"},{"id":"b","kind":"allow-once"}]""",
            """[{"id":"a","kind":"allow-once"},{"id":"a","kind":"allow-always"}]""",
            """[{"id":"a","kind":"reject","label":"Allow"}]""",
        )) {
            val request = askPermission(bad)
            controller.allowForSession(chat, request, riskAccepted = true)
            controller.respond("r", AgentPermissionDecision.ALLOW_ONCE)
        }
        assertEquals(0, ops("mode"))
        assertEquals(0, ops("permission"))
        askPermission()
        controller.respond("r", AgentPermissionDecision.ALLOW_ALWAYS, "rule")
        val decision = sent.single { it.first == "permission" }.second.getValue("decision").jsonObject
        assertEquals("allow-always", decision["kind"]?.jsonPrimitive?.content)
        assertEquals("rule", decision["optionId"]?.jsonPrimitive?.content)
    }

    @Test fun anUnknownBackendMustExplicitlyOfferARecognizedModeId() {
        open("acp:custom")
        val request = askPermission()
        controller.allowForSession(chat, request, riskAccepted = true)
        assertEquals(0, ops("mode"))
        val restricted = chat.copy(capabilities = chat.capabilities.copy(modes = listOf(AgentOption("plan", "full-access"))))
        assertNull(restricted.sessionGrant(request))
        val offered = restricted.copy(capabilities = restricted.capabilities.copy(
            modes = restricted.capabilities.modes + AgentOption("danger-full-access", "Full")))
        assertEquals("danger-full-access", offered.sessionGrant(request)?.mode)
        assertEquals("plan", offered.safeDefaultMode)
        controller.allowForSession(offered, request, riskAccepted = true)
        assertEquals(0, ops("mode"))
    }

    private val stalled = """{"type":"notice","key":"codex-model-stalled","level":"warning","text":"Waiting"}"""

    @Test fun stallRequiresTheLiveWarningAndVisitEvenWhenTheRowKeyIsReused() {
        open("codex")
        val start = """{"type":"turn.start","turn":1}"""
        val key = "codex/s1"
        pushes.tryEmit(events(start, stalled, key = key, turn = """{"instanceId":"i","turnToken":1}"""))
        val shown = chat
        assertTrue(controller.activity.ownsStall(shown))
        pushes.tryEmit(events("""{"type":"turn.end","turn":0}""", key = key))
        assertTrue(controller.activity.ownsStall(shown))
        controller.activity.foreground(false)
        assertFalse(controller.activity.ownsStall(shown))
        controller.activity.foreground(true)
        pushes.tryEmit(events(stalled, key = key))
        assertEquals(shown.timeline.stall?.key, chat.timeline.stall?.key)
        assertFalse(controller.activity.ownsStall(shown))
        assertTrue(controller.activity.ownsStall(chat))
        val updated = chat
        // A Host can advance its target before sending a matching turn.start frame.
        pushes.tryEmit(events(key = key, turn = """{"instanceId":"i","turnToken":2}"""))
        assertFalse(controller.activity.ownsStall(updated))
        assertNull(chat.timeline.stall)
        pushes.tryEmit(events(stalled, key = key))
        val attached = chat
        open("codex")
        pushes.tryEmit(events(start, stalled, key = key))
        assertFalse(controller.activity.ownsStall(attached))
        assertTrue(controller.activity.ownsStall(chat))
    }

    @Test fun stallStopDiscardsLateLookupsAndNeverCancelsAnUnidentifiedOrDifferentProcess() {
        open("codex")
        val key = "codex/s1"
        val start = """{"type":"turn.start"}"""
        val live = """{"live":[{"key":"codex/s1","instanceId":"i","activeTurn":{"turnToken":5}}]}"""
        val first = CompletableDeferred<String>()
        replies["list"] = { first.await() }
        pushes.tryEmit(events(start, stalled, key = key))
        val shown = chat
        controller.stop()
        assertTrue(chat.stopping)
        assertFalse(controller.activity.ownsStall(shown))
        controller.stop()
        assertEquals(1, ops("list"))
        pushes.tryEmit(events("""{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"ok"}}""", key = key))
        first.complete(live)
        assertFalse(chat.stopping)
        assertEquals(0, ops("cancel"))
        val next = CompletableDeferred<String>()
        replies["list"] = { next.await() }
        pushes.tryEmit(events(stalled, key = key))
        controller.stop()
        pushes.tryEmit(events(start, stalled, key = key))
        next.complete(live)
        assertEquals(0, ops("cancel"))
        assertFalse(chat.stopping)
        replies["list"] = { live.replace("\"i\"", "\"other\"") }
        controller.stop()
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(0, ops("cancel"))
        controller.dismissNotice()
        replies["list"] = { "{}" }
        controller.stop()
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        assertEquals(0, ops("cancel"))
        assertFalse(chat.stopping)
    }

    @Test fun aLostAttachmentCannotLeaveItsStopSpinnerOnTheFailedReconnection() {
        open()
        pushes.tryEmit(events("""{"type":"turn.start"}""", turn = """{"instanceId":"i","turnToken":9}"""))
        val reply = CompletableDeferred<String>()
        replies["cancel"] = { reply.await() }
        replies["attach"] = { throw DshRemoteException("agent-backends/not-live", "gone") }
        controller.stop()
        assertTrue(chat.stopping)
        pushes.tryEmit(AgentPush.Down)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertFalse(chat.stopping)
        reply.completeExceptionally(IllegalStateException("late"))
        assertFalse(chat.stopping)
        assertNull(controller.state.value.notice)
    }

    @Test fun lateCancelFailureCannotDisarmOrReportOnTheNextTurn() {
        open("codex")
        val key = "codex/s1"
        val start = """{"type":"turn.start"}"""
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        pushes.tryEmit(events(start, stalled, key = key, turn = """{"instanceId":"i","turnToken":11}"""))
        replies["cancel"] = { first.await() }
        controller.stop()
        pushes.tryEmit(events(start, stalled, key = key, turn = """{"instanceId":"i","turnToken":12}"""))
        replies["cancel"] = { second.await() }
        controller.stop()
        assertEquals(listOf("11", "12"), sent.filter { it.first == "cancel" }.map {
            it.second.getValue("target").jsonObject["turnToken"].toString()
        })
        first.completeExceptionally(IllegalStateException("old error"))
        assertTrue(chat.stopping)
        assertNull(controller.state.value.notice)
        second.completeExceptionally(IllegalStateException("current error"))
        assertFalse(chat.stopping)
        assertEquals(AgentNotice.Failed("current error"), controller.state.value.notice)
    }

    @Test fun acknowledgedStopWaitsThroughLateOutputAndBlocksAnotherStopAndQueue() {
        val key = "acp:pi/s1"
        replies["open"] = { attachment("acp:pi").replace("\"capabilities\":{}", "\"capabilities\":{\"queues\":true}") }
        replies["cancel"] = { """{"outcome":"confirmed"}""" }
        controller.startNew("acp:pi")
        pushes.tryEmit(events("""{"type":"turn.start"}""", key = key, turn = """{"instanceId":"i","turnToken":8}"""))
        controller.stop()
        assertTrue(chat.stopping && !chat.sending)
        pushes.tryEmit(events("""{"type":"assistant.delta","attemptId":"a","delta":{"kind":"text","text":"still here"}}""", key = key))
        assertTrue(chat.stopping)
        controller.stop()
        controller.send("wait")
        assertEquals(1, ops("cancel"))
        assertEquals(0, ops("submit"))
        pushes.tryEmit(events("""{"type":"turn.end"}""", key = key))
        assertFalse(chat.stopping || chat.timeline.running)
        assertEquals(0, ops("submit"))
        assertNull(controller.state.value.notice)
    }

    @Test fun ordinaryStopTimeoutOffersAReadWithoutSendingAnotherCancel() {
        val pi = AgentController(AgentOperations(channel), pushes, scope, "zh", reattachDelays = longArrayOf(0), stopWaitMs = 0)
        val key = "acp:pi/s1"
        replies["open"] = { attachment("acp:pi") }
        replies["cancel"] = { """{"outcome":"confirmed"}""" }
        pi.startNew("acp:pi")
        pushes.tryEmit(events("""{"type":"turn.start"}""", key = key, turn = """{"instanceId":"i","turnToken":9}"""))
        pi.stop()
        assertEquals(AgentNotice.StopUnconfirmed, pi.state.value.notice)
        assertFalse(requireNotNull(pi.state.value.chat).stopping)
        replies["attach"] = { attachment("acp:pi") }
        pi.reconnect()
        assertNull(pi.state.value.notice)
        assertEquals(1, ops("attach"))
        assertEquals(1, ops("cancel"))
        assertEquals(0, ops("submit"))
    }

    @Test fun stopNamesTheTurnThatWasSeen() {
        open()
        replies["cancel"] = { """{"outcome":"confirmed"}""" }
        pushes.tryEmit(events("""{"type":"turn.start"}""", turn = """{"instanceId":"i","turnToken":3}"""))
        controller.stop()
        val target = sent.last { it.first == "cancel" }.second["target"] as JsonObject
        assertEquals("3", target["turnToken"].toString())
        // A newer turn without a pushed target is looked up, never stopped with the old one.
        pushes.tryEmit(events("""{"type":"turn.start"}"""))
        replies["list"] = {
            """{"live":[{"key":"claude/s1","instanceId":"i","activeTurn":{"turnToken":4}}]}"""
        }
        controller.stop()
        val next = sent.last { it.first == "cancel" }.second["target"] as JsonObject
        assertEquals("4", next["turnToken"].toString())
    }

    @Test fun anAuthenticationRefusalKeepsTheInputWithoutAOneTapReplay() {
        open("acp:pi")
        val failure = "Authentication is required. Use /login, then submit your message again."
        replies["submit"] = { """{"accepted":false,"reason":"$failure"}""" }
        controller.send("review")
        val row = controller.outbox.shown(chat).single()
        assertEquals(DeliveryPhase.Refused, row.phase)
        assertEquals("review", row.input.text)
        assertFalse(row.ownsRetry(chat))
        controller.retryFailedSend(requireNotNull(row.id))
        assertEquals(1, ops("submit"))
        assertEquals(0, chat.acceptedCount)
    }

    @Test fun rejectedSendExposesRetryAndResendsOnlyOnExplicitCall() {
        open()
        var submits = 0
        replies["submit"] = {
            if (++submits == 1) """{"accepted":false,"reason":"backend busy"}"""
            else """{"accepted":true}"""
        }
        controller.send("hello")
        val failed = checkNotNull(controller.state.value.chat)
        val rejected = controller.outbox.shown(failed).single()
        assertTrue(rejected.ownsRetry(failed))
        assertEquals(1, submits)
        assertEquals(DeliveryPhase.Refused, controller.localDrafts.outbox.shown(failed).single().phase)
        val id = requireNotNull(failed.lastSubmissionId)
        repeat(2) { controller.retryFailedSend(id) }
        assertEquals(2, submits)
        assertFalse(rejected.ownsRetry(chat))
        assertEquals(1, checkNotNull(controller.state.value.chat).acceptedCount)
        assertTrue(controller.outbox.shown(checkNotNull(controller.state.value.chat)).isEmpty())
    }

    @Test fun retryRemembersQuoteAndPlacementAndReusesAFullDraftSlot() {
        open()
        pushes.tryEmit(events("""{"type":"turn.start"}"""))
        replies["submit"] = { """{"accepted":false}""" }
        val original = AgentInput("check", "quoted")
        controller.outbox.capture = chat.draftKey to original
        val message = io.github.kouzakiumi.dsh_pocket.chat.withChatQuote(original.quote, original.text)
        controller.sendWithMode(requireNotNull(chat.sendModeOwner), true, message, emptyList())
        val id = requireNotNull(chat.lastSubmissionId)
        repeat(29) { assertTrue(controller.outbox.add(DeliveryRow(chat.storageKey, AgentInput("saved $it")))) }
        replies["submit"] = { """{"accepted":true}""" }
        controller.retryFailedSend(id)
        val inputs = sent.filter { it.first == "submit" }.map { it.second }
        assertEquals(2, inputs.size)
        assertTrue(inputs.all { it["input"]!!.jsonObject["text"]!!.jsonPrimitive.content == message &&
            it["placement"]!!.jsonPrimitive.content == "steer" })
        assertTrue(original.snapshot() === chat.acceptedDraft)
        assertEquals(29, controller.outbox.shown(chat).count { it.phase == DeliveryPhase.Saved })
    }

    @Test fun deletedEditedStaleAndReplacedRejectionsCannotResend() {
        open()
        replies["submit"] = { """{"accepted":false}""" }
        controller.send("removed")
        val removed = controller.outbox.shown(chat).single()
        controller.outbox.forget(removed)
        controller.retryFailedSend(removed.id!!)
        controller.send("edited")
        val edited = controller.outbox.shown(chat).single()
        edited.linked = false
        controller.retryFailedSend(edited.id!!)
        controller.send("same")
        val first = requireNotNull(chat.lastSubmissionId)
        controller.send("same")
        val next = requireNotNull(chat.lastSubmissionId)
        assertTrue(first != next)
        controller.retryFailedSend(first)
        pushes.tryEmit(events("""{"type":"account.changed"}"""))
        controller.retryFailedSend(next)
        assertEquals(4, ops("submit"))
        controller.send("model")
        val beforeModel = requireNotNull(chat.lastSubmissionId)
        pushes.tryEmit(events("""{"type":"model.changed","model":"next"}"""))
        controller.retryFailedSend(beforeModel)
        pushes.tryEmit(events("""{"type":"turn.start"}"""))
        controller.sendWithMode(requireNotNull(chat.sendModeOwner), true, "once", emptyList())
        val beforeTurn = requireNotNull(chat.lastSubmissionId)
        pushes.tryEmit(events("""{"type":"turn.end"}""", """{"type":"turn.start"}"""))
        controller.retryFailedSend(beforeTurn)
        controller.send("reopened")
        val beforeReopen = requireNotNull(chat.lastSubmissionId)
        open()
        controller.retryFailedSend(beforeReopen)
        assertEquals(7, ops("submit"))
        assertEquals(6, controller.outbox.shown(chat).size)
    }

    @Test fun authoritativeClaimBeatsBothAnEarlierAndALaterRefusal() {
        open()
        val pending = CompletableDeferred<String>()
        replies["submit"] = { pending.await() }
        controller.send("first")
        val first = requireNotNull(chat.lastSubmissionId)
        pushes.tryEmit(events(message(first)))
        pending.complete("""{"accepted":false}""")
        controller.retryFailedSend(first)
        assertEquals(1, chat.acceptedCount)
        controller.send("second")
        val second = requireNotNull(chat.lastSubmissionId)
        pushes.tryEmit(events(message(second)))
        controller.retryFailedSend(second)
        assertEquals(2, ops("submit"))
        assertEquals(2, chat.acceptedCount)
        assertNull(controller.state.value.notice)
        assertTrue(controller.outbox.shown(chat).isEmpty())
    }

    @Test fun tooManySessionsOnCreateFlagsRecoveryShortcut() {
        replies["open"] = { throw DshRemoteException("agent-backends/too-many-sessions", "limit reached") }
        controller.startNew("claude")
        val chat = checkNotNull(controller.state.value.chat)
        assertEquals(AgentConnection.Disconnected, chat.connection)
        assertNull(chat.sessionId)
        assertTrue(chat.createTooManySessions)
    }

    @Test fun closingASelectionCannotEndAnotherProjectOrASuccessorProcess() {
        val one = inWork()
        val two = one.replace("s1", "s2")
        val another = one.replace("s1", "s3").replace("/work", "/elsewhere")
        replies["list"] = { """{"live":[$one,$two,$another]}""" }
        controller.refresh()
        val targets = controller.state.value.live.filter { it.cwd == "/work" }
        assertEquals(2, targets.size)
        replies["list"] = { """{"live":[$one,${two.replace("\"i\"", "\"replacement\"")},$another]}""" }
        controller.closeAllLive(targets)
        assertEquals(0, ops("close"))
        assertEquals(AgentNotice.SessionChanged, controller.state.value.notice)
        replies["list"] = { """{"live":[$one,$two,$another,${one.replace("s1", "s4")}]}""" }
        controller.closeAllLive(targets)
        assertEquals(0, ops("close-all"))
        val ended = sent.filter { it.first == "close" }.map { it.second }
        assertEquals(listOf("claude/s1", "claude/s2"), ended.map { it["key"]?.jsonPrimitive?.content })
        assertTrue(ended.all { it["instanceId"]?.jsonPrimitive?.content == "i" })
    }

    @Test fun savedSessionChangeRefreshesOnlyAfterAcknowledgementAndSkipsDuplicateTaps() {
        val ack = CompletableDeferred<String>()
        replies["session-rename"] = { ack.await() }
        repeat(2) { controller.renameSession("claude", "s1", "Renamed", "/work", null) }
        assertTrue(controller.state.value.changingSessions)
        assertEquals(1, ops("session-rename"))
        assertEquals(0, ops("list"))
        assertEquals(0, controller.state.value.catalogRevision)
        ack.complete("""{"id":"s1","title":"Renamed"}""")
        assertEquals(1, controller.state.value.catalogRevision)
        assertFalse(controller.state.value.changingSessions)
        assertEquals(1, ops("list"))
    }

    @Test fun closeAcknowledgementEndsTheCurrentTurnWithoutAWatchNotification() {
        replies["open"] = { inWork(events = """[{"type":"turn.start"}]""") }
        controller.startNew("claude")
        assertTrue(chat.timeline.running)
        replies["list"] = { """{"live":[${inWork()}]}""" }
        replies["close"] = {
            replies["list"] = { """{"live":[]}""" }
            "{}"
        }
        controller.refresh()
        controller.closeAllLive(controller.state.value.live)
        assertEquals(AgentConnection.Ended, chat.connection)
        assertFalse(chat.timeline.running)
        assertTrue(controller.state.value.live.isEmpty())
        replies["session-rename"] = { """{"id":"s1","title":"Saved"}""" }
        replies["session-delete"] = { """{"action":"deleted"}""" }
        controller.renameSession("claude", "s1", "Saved", "/work", null)
        assertEquals("Saved", chat.title)
        controller.deleteSession("claude", "s1", "/work", null, inactiveOnly = false)
        assertNull(controller.state.value.chat)
    }

    @Test fun lateCloseCannotEndAReopenedChatOrChangeItsSavedTitle() {
        open()
        val ack = CompletableDeferred<String>()
        replies["close"] = { ack.await() }
        controller.closeChat(chat)
        replies["open"] = { inWork("new") }
        controller.startNew("claude")
        ack.complete("{}")
        assertEquals("new", chat.instanceId)
        assertEquals(AgentConnection.Connected, chat.connection)
        val title = chat.title
        replies["session-rename"] = { """{"id":"s1","title":"Other"}""" }
        replies["session-delete"] = { """{"action":"deleted"}""" }
        controller.renameSession("claude", "s1", "Other", "/work", null)
        assertEquals(title, chat.title)
        controller.deleteSession("claude", "s1", "/work", null, inactiveOnly = false)
        assertEquals("new", chat.instanceId)
    }

    @Test fun renameAndDeleteSessionCallExpectedOperationsAndLeaveDeletedChat() {
        open()
        replies["session-rename"] = { """{"id":"s1","title":"New Title"}""" }
        controller.renameSession("claude", "s1", "  New Title  ", "/work", chat.instanceId)
        val renameReq = sent.last { it.first == "session-rename" }.second
        assertEquals("claude", renameReq["backend"]?.jsonPrimitive?.content)
        assertEquals("s1", renameReq["sessionId"]?.jsonPrimitive?.content)
        assertEquals("New Title", renameReq["title"]?.jsonPrimitive?.content)
        assertEquals("/work", renameReq["cwd"]?.jsonPrimitive?.content)
        assertEquals("New Title", controller.state.value.chat?.title)

        replies["session-delete"] = { """{"action":"deleted"}""" }
        assertEquals("i", renameReq["instanceId"]?.jsonPrimitive?.content)
        replies["list"] = { """{"live":[${inWork()}]}""" }
        controller.refresh()
        controller.deleteSession("claude", "s1", "/work", controller.state.value.live.single(), inactiveOnly = false)
        val delReq = sent.last { it.first == "session-delete" }.second
        assertEquals("claude", delReq["backend"]?.jsonPrimitive?.content)
        assertEquals("s1", delReq["sessionId"]?.jsonPrimitive?.content)
        assertEquals("/work", delReq["cwd"]?.jsonPrimitive?.content)
        assertEquals("i", delReq["instanceId"]?.jsonPrimitive?.content)
        assertNull(controller.state.value.chat)
    }
}
