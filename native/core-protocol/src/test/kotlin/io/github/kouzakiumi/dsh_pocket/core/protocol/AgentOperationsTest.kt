package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentOperationsTest {
    private data class Sent(val op: String, val args: JsonObject, val timeout: Duration)

    private val sent = mutableListOf<Sent>()
    private var reply: (String) -> String? = { "{}" }
    private val operations = AgentOperations(
        object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement? {
                sent += Sent(op, args, timeout)
                return reply(op)?.let(Json::parseToJsonElement)
            }
        },
    )

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun assertSent(vararg expected: Pair<String, String>) =
        assertEquals(expected.map { it.first to json(it.second) }, sent.map { it.op to it.args })

    @Test fun piTransportIsExplicitAndStrict() {
        for (bad in listOf("", "RPC", " rpc", "auto")) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { operations.settings(piTransport = bad) } }
        }
        assertTrue(sent.isEmpty())
        for (value in listOf("acp", "rpc")) {
            reply = { """{"piTransport":"$value"}""" }
            val result = runBlocking { operations.settings(piTransport = value) }
            assertTrue(result.piTransportReported)
            assertEquals(value, result.piTransport)
            assertEquals(value, AgentBackendInfo.fromJson(json("""{"id":"acp:pi","piTransport":"$value"}""")).piTransport)
        }
        assertSent("settings" to """{"piTransport":"acp"}""", "settings" to """{"piTransport":"rpc"}""")
        assertNull(AgentBackendInfo.fromJson(json("""{"id":"acp:pi"}""")).piTransport)
        assertNull(AgentBackendInfo.fromJson(json("""{"id":"acp:pi","piTransport":"RPC"}""")).piTransport)
        assertNull(AgentBackendInfo.fromJson(json("""{"id":"codex","piTransport":"rpc"}""")).piTransport)
        assertEquals("acp", AgentHostSettings.fromJson(json("{}")).piTransport)
        assertFalse(AgentHostSettings.fromJson(json("""{"piTransport":"invalid"}""")).piTransportReported)
    }

    @Test fun piModelKeysKeepTheProvider() {
        val caps = AgentSessionCapabilities.fromJson(json("""{"models":{"current":"lab/m",
            "options":[{"id":"lab/m","label":"lab/Model"}]}}"""))
        assertTrue(caps.modelsDeclared)
        assertEquals("lab/m", caps.model)
        assertEquals(caps.model, caps.models.single().id)
        assertEquals("lab/Model", caps.models.single().label)
    }

    private val attachment = """
        {"key":"codex/s1","backendId":"codex","sessionId":"s1","cwd":"/w","status":"running",
         "instanceId":"i","activeTurn":{"turnToken":7},"syntheticBypass":true,
         "capabilities":{"permissions":true,"models":{"current":"","options":[{"id":"m"}]},
           "modes":{"current":"auto","options":[]},"effort":{"current":"low","levels":[{"id":"low","label":"Low"}]},
           "commands":[{"name":"/compact"}],"auth":{"login":true}},
         "events":[{"type":"assistant.message","text":"hi"}]}
    """.trimIndent()

    @Test fun codexLaunchUsesOneBoundedFieldAndAnExplicitNullToReset(): Unit = runBlocking {
        val docs = CodexLaunchField.ProjectDocs
        val tools = CodexLaunchField.ToolOutput
        assertNull(AgentHostSettings.fromJson(json("{}")).codexLaunch)
        assertNull(CodexLaunchSettings.fromJson(json("""{"project_doc_max_bytes":"128"}""")))
        assertNull(CodexLaunchSettings.fromJson(json("""{"tool_output_token_limit":-1}""")))
        assertThrows(IllegalArgumentException::class.java) { CodexLaunchPatch(docs, 0) }
        assertThrows(IllegalArgumentException::class.java) { CodexLaunchPatch(tools, 65_537) }
        reply = { """{"codexLaunch":{"project_doc_max_bytes":131072,"tool_output_token_limit":8192}}""" }
        val result = operations.settings(codexLaunch = CodexLaunchPatch(docs, 131072))
        assertEquals(131072, result.codexLaunch?.get(docs))
        assertEquals(8192, result.codexLaunch?.get(tools))
        reply = { """{"codexLaunch":{}}""" }
        assertEquals(CodexLaunchSettings(), operations.settings(codexLaunch = CodexLaunchPatch(tools, null)).codexLaunch)
        assertSent(
            "settings" to """{"codexLaunch":{"project_doc_max_bytes":131072}}""",
            "settings" to """{"codexLaunch":{"tool_output_token_limit":null}}""",
        )
    }

    @Test fun codexCopyKeepsOneSourceAcrossOfferAndCommitAndNeverReusesTheToken(): Unit = runBlocking {
        val token = "531b4a0f-aebe-4033-bcc1-e73eff58ff58"
        reply = { op ->
            if (op == "codex-fork-offer") """{"token":"$token","providerLabel":"Office 2"}"""
            else """{"sessionId":"s2","cwd":"/work"}"""
        }
        for (cwd in listOf("/work", "")) {
            sent.clear()
            val offer = operations.codexForkOffer("s1", cwd)
            assertEquals("Office 2", offer.providerLabel)
            assertFalse(offer.toString().contains(token))
            assertEquals(CodexForkResult("s2", "/work"), operations.codexFork(offer))
            assertThrows(IllegalArgumentException::class.java) { runBlocking { operations.codexFork(offer) } }
            val target = if (cwd.isEmpty()) """{"kind":"resume","sessionId":"s1"}"""
                else """{"kind":"resume","sessionId":"s1","cwd":"/work"}"""
            assertSent(
                "codex-fork-offer" to """{"backend":"codex","target":$target}""",
                "codex-fork" to """{"backend":"codex","target":$target,"token":"$token"}""",
            )
        }
    }

    @Test fun codexCopyRejectsMalformedOffersAndAmbiguousReceipts() {
        val valid = """{"token":"531b4a0f-aebe-4033-bcc1-e73eff58ff58","providerLabel":"Office"}"""
        for (unsafe in listOf(valid.replace("531b4a0f", "bad"), valid.replace("Office", "https://private"),
                valid.replace("Office", "sk-test"), valid.replace("Office", "x".repeat(81)), "{}")) {
            reply = { unsafe }
            assertThrows(DshProtocolException::class.java) { runBlocking { operations.codexForkOffer("s1", "/work") } }
        }
        assertTrue(sent.all { it.op == "codex-fork-offer" })
        for (bad in listOf("""{"sessionId":"s1","cwd":"/work"}""", """{"sessionId":"s2","cwd":"/other"}""",
                """{"sessionId":"other/s1","cwd":"/work"}""", """{"sessionId":"s2"}""", "{}")) {
            reply = { op -> if (op == "codex-fork-offer") valid else bad }
            val offer = runBlocking { operations.codexForkOffer("s1", "/work") }
            assertThrows(DshProtocolException::class.java) { runBlocking { operations.codexFork(offer) } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { operations.codexFork(offer) } }
        }
        assertEquals(5, sent.count { it.op == "codex-fork" })
    }

    @Test fun createResumeAndAttach(): Unit = runBlocking {
        reply = { attachment }
        val created = operations.create("codex")
        operations.resume("codex", "s1", cwd = "/w", lang = "en", mode = "plan")
        operations.attach("codex/s1")
        assertSent(
            "open" to """{"backend":"codex","target":{"kind":"create"},"lang":"zh"}""",
            "open" to """{"backend":"codex","target":{"kind":"resume","sessionId":"s1","cwd":"/w"},"lang":"en","mode":"plan"}""",
            "attach" to """{"key":"codex/s1"}""",
        )
        assertEquals(90.seconds, sent.last().timeout)
        assertEquals(AgentTurnTarget("i", 7), created.session.turn)
        assertEquals("i", created.session.instanceId)
        assertEquals("hi", created.events.single().agentString("text"))
        val capabilities = created.capabilities
        assertTrue(capabilities.permissions && capabilities.syntheticBypass && capabilities.login)
        assertNull(capabilities.model)
        assertEquals("m", capabilities.models.single().label)
        assertEquals("auto", capabilities.mode)
        assertEquals("compact", capabilities.commands.single().name)
        assertTrue(capabilities.commandsDeclared)
        assertFalse(capabilities.commandsPending)
        assertFalse(capabilities.questions || capabilities.queues)
    }

    @Test fun onlyAnExplicitPendingInventoryAllowsAColdStartRead() {
        val pending = AgentSessionCapabilities.fromJson(json("""{"commands":[],"commandsDeclared":false}"""))
        assertTrue(pending.commandsPending)
        assertFalse(pending.commandsDeclared)
        for (raw in listOf("{}", """{"commands":null}""", """{"commandsDeclared":"false"}""",
            """{"commands":[{"name":42}]}""")) {
            val unknown = AgentSessionCapabilities.fromJson(json(raw))
            assertFalse(unknown.commandsPending)
            assertFalse(unknown.commandsDeclared)
        }
        for (raw in listOf("""{"commands":[]}""", """{"commands":[],"commandsDeclared":true}""")) {
            val withdrawn = AgentSessionCapabilities.fromJson(json(raw))
            assertFalse(withdrawn.commandsPending)
            assertTrue(withdrawn.commandsDeclared)
        }
    }

    @Test fun commandInventoryDistinguishesPendingAndMalformedRepliesFromExplicitWithdrawal() {
        val key = "acp:example/s"
        for (raw in listOf("{}", """{"commands":null}""", """{"commands":[{"name":42}]}""",
            """{"commands":[],"commandsDeclared":false}""")) {
            assertFalse(AgentSessionCapabilities.fromJson(json(raw)).commandsDeclared)
            reply = { raw }
            assertThrows(DshProtocolException::class.java) { runBlocking { operations.commands(key) } }
        }
        val listed = """{"commands":[{"name":"/pr:review","description":"Review","argumentHint":"<number>"},
            {"name":"pr:review"},{"name":"not a command"},null]}"""
        val expected = listOf(AgentCommand("pr:review", "Review", "<number>"))
        assertEquals(expected, AgentSessionCapabilities.fromJson(json(listed)).commands)
        reply = { listed }
        assertEquals(expected, runBlocking { operations.commands(key) })
        assertEquals("commands", sent.last().op)
        assertEquals(json("""{"key":"acp:example/s"}"""), sent.last().args)
        val cleared = """{"commands":[]}"""
        assertTrue(AgentSessionCapabilities.fromJson(json(cleared)).commandsDeclared)
        reply = { cleared }
        assertTrue(runBlocking { operations.commands(key) }.isEmpty())
    }

    @Test fun anAttachmentWithoutAKeyIsRefused() {
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.attach("codex/s1") } }
    }

    @Test fun listAndSavedSessions(): Unit = runBlocking {
        reply = {
            """{"backends":[{"id":"claude","kind":"native","installed":true,"auth":"missing"},
                 {"id":"acp:gemini","installed":true}],
                "live":[{"key":"claude/a","lastActive":0,"cost":{"amount":1.5,"currency":"USD","source":"host"}}]}"""
        }
        val snapshot = operations.list(refresh = true)
        assertEquals(listOf("claude"), snapshot.backends.map { it.id })
        assertTrue(snapshot.backends.single().signInMissing)
        assertNull(snapshot.live.single().lastActive)
        assertEquals(1.5, snapshot.live.single().cost!!.amount, 0.0)
        reply = { """{"sessions":[{"id":"a","title":"T","cwd":"/w","updatedAt":0}]}""" }
        assertNull(operations.sessions("claude").single().updatedAt)
        assertSent(
            "list" to """{"lang":"zh","refresh":true}""",
            "sessions" to """{"backend":"claude","lang":"zh"}""",
        )
        reply = { null }
        assertNull(operations.preview("claude", "a", limit = 5))
        assertEquals(20.seconds, sent.last().timeout)
        sent.clear()
        operations.preview("codex", "s1", "/work", 60, catalogScope = "grant")
        assertSent("preview" to """{"backend":"codex","sessionId":"s1","cwd":"/work","limit":60,"catalogScope":"grant"}""")
    }

    @Test fun signInFollowsHostAndCliEvidence() {
        fun info(text: String) = AgentBackendInfo.fromJson(json(text))
        assertFalse(info("""{"id":"claude","auth":"missing","apiKey":{"id":"k"}}""").signInMissing)
        assertTrue(info("""{"id":"acp:agy","auth":"unknown","oauth":"missing"}""").signInMissing)
        assertTrue(info("""{"id":"acp:kiro","auth":"unknown","oauth":"missing"}""").signInMissing)
        assertTrue(info("""{"id":"acp:kiro","installed":true,"auth":"unknown","oauth":"missing"}""").offerSignIn)
        assertFalse(info("""{"id":"acp:kiro","installed":true,"auth":"unknown","oauth":"missing","cliConfigured":true}""").signInMissing)
        assertFalse(info("""{"id":"acp:kiro","installed":true,"auth":"unknown","oauth":"missing","cliConfigured":true}""").offerSignIn)
        assertTrue(info("""{"id":"acp:kiro","installed":true,"auth":"unknown","oauth":"missing","cliConfigured":true}""").localCliReady)
        assertFalse(info("""{"id":"acp:kiro","installed":true,"auth":"unknown","oauth":"unknown"}""").signInMissing)
        assertFalse(info("""{"id":"acp:kiro","installed":true,"auth":"unknown","oauth":"unknown"}""").offerSignIn)
        assertFalse(info("""{"id":"acp:qwen","auth":"missing","cliConfigured":true}""").signInMissing)
        assertFalse(info("""{"id":"acp:kiro","auth":"missing","oauth":"ok"}""").signInMissing)
        assertThrows(DshProtocolException::class.java) { info("""{"label":"x"}""") }
    }

    @Test fun listOnlyFilterAndAgySettingsWirePayloads(): Unit = runBlocking {
        assertThrows(DshProtocolException::class.java) { AgySettings.fromJson(null) }
        assertThrows(DshProtocolException::class.java) { AgySettings.fromJson(JsonObject(emptyMap())) }
        reply = { """{"backends":[],"live":[]}""" }
        operations.list(lang = "en", only = emptyList())
        operations.list(lang = "zh", only = listOf("acp:agy"))
        reply = { """{"models":[{"id":"gemini-4-neon","label":"Gemini Neon","efforts":["low","high"]}]}""" }
        val catalog = operations.agyModels()
        assertEquals(listOf("low", "high"), catalog.models.single().efforts)
        reply = { """{"orchestrator":{"planner":"gemini-4-neon-high","executor":"gemini-helium-low"},"useG1Credits":true}""" }
        val settings = operations.agySettings(planner = "gemini-4-neon-high", useG1Credits = true)
        assertEquals(AgySettings("gemini-4-neon-high", "gemini-helium-low", true), settings)
        assertSent(
            "list" to """{"lang":"en","refresh":false,"only":[]}""",
            "list" to """{"lang":"zh","refresh":false,"only":["acp:agy"]}""",
            "agy-models" to "{}",
            "agy-settings" to """{"planner":"gemini-4-neon-high","useG1Credits":true}""",
        )
    }

    @Test fun savedOnlyHostsNeverReceiveADeleteForCodexOrImplicitFallback() = runBlocking {
        fun info(raw: String) = AgentBackendInfo.fromJson(Json.parseToJsonElement(raw))
        val codex = info("""{"id":"codex","canArchiveSessions":true,"canDeleteSessions":true}""")
        val claude = info("""{"id":"claude","canDeleteSessions":true,"canArchiveSessions":true}""")
        assertTrue(codex.canArchive && !codex.canDelete && codex.inactiveRemovalOnly)
        assertTrue(claude.canDelete && !claude.canArchive && claude.inactiveRemovalOnly)
        assertFalse(info("""{"id":"acp:any","canDeleteSessions":true}""").canDelete)
        reply = { "{}" }
        assertEquals("archived", operations.deleteSession("codex", "c", inactiveOnly = true))
        assertEquals("deleted", operations.deleteSession("claude", "a", "/work", inactiveOnly = true))
        operations.close("codex/c", "process")
        assertSent(
            "session-archive" to """{"backend":"codex","sessionId":"c","expectInactive":true}""",
            "session-delete" to """{"backend":"claude","sessionId":"a","cwd":"/work","expectInactive":true}""",
            "close" to """{"key":"codex/c","instanceId":"process"}""",
        )
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.deleteSession("codex", "c") } }
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.renameSession("claude", "a", "new") } }
        reply = { """{"action":"deleted"}""" }
        val count = sent.size
        assertThrows(DshProtocolException::class.java) {
            runBlocking { operations.deleteSession("codex", "c", inactiveOnly = true) }
        }
        assertEquals(count + 1, sent.size)
        assertEquals("session-archive", sent.last().op)
    }

    @Test fun managingAnExistingAccountDoesNotPromptForAnotherLogin() {
        val missing = AgentBackendInfo("claude", "Claude", false, true, auth = "missing")
        assertTrue(missing.offerSignIn)
        for (configured in listOf(
            missing.copy(auth = "ok"),
            missing.copy(id = "acp:kiro", acp = true, oauth = "ok"),
            missing.copy(apiKey = json("""{"id":"a"}""")),
            missing.copy(activeChannel = json("""{"name":"Work"}""").jsonObject),
            missing.copy(id = "acp:pi", acp = true, cliConfigured = true),
        )) {
            assertTrue(configured.supportsAccountManagement)
            assertFalse(configured.offerSignIn)
        }
        val agy = missing.copy(id = "acp:agy", acp = true)
        assertTrue(agy.copy(auth = "ok", oauth = "missing").offerSignIn)
        assertFalse(agy.copy(auth = "unknown").offerSignIn)
        assertFalse(missing.copy(id = "acp:custom-x", acp = true).supportsAccountManagement)
        assertFalse(missing.copy(unchecked = true).offerSignIn)
    }

    @Test fun submitSendsTextAndImagesAndKeepsUnknownUnknown(): Unit = runBlocking {
        reply = { """{"accepted":false,"reason":"busy","dropped":true}""" }
        val receipt = operations.submit(
            "k",
            "look",
            "c1",
            AgentPlacement.FOLLOW_UP,
            listOf(PromptImage("image/png", "AQID", "a.png")),
        )
        assertEquals(AgentSubmitReceipt(false, "busy", true), receipt)
        assertSent(
            "submit" to """{"key":"k","input":{"text":"look","clientMessageId":"c1",
                "images":[{"mediaType":"image/png","base64":"AQID","name":"a.png"}]},"placement":"followup"}""",
        )
        reply = { "{}" }
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.submit("k", "x", "c2") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { operations.submit("k", " ", "c3") } }
        assertEquals(2, sent.size)
    }

    @Test fun cancelNamesTheTurnAndReportsUnconfirmedStops(): Unit = runBlocking {
        for (outcome in listOf("confirmed", "skipped")) {
            reply = { """{"outcome":"$outcome"}""" }
            operations.cancel("k", AgentTurnTarget("i", 7))
        }
        assertEquals(json("""{"key":"k","target":{"instanceId":"i","turnToken":7}}"""), sent.first().args)
        reply = { """{"outcome":"unknown","error":{"message":"no receipt"}}""" }
        val unknown = assertThrows(DshRemoteException::class.java) { runBlocking { operations.cancel("k") } }
        assertEquals("agent-backends/cancel-result-unknown" to "no receipt", unknown.code to unknown.message)
        reply = { """{"outcome":"failed"}""" }
        val failed = assertThrows(DshRemoteException::class.java) { runBlocking { operations.cancel("k") } }
        assertEquals("agent-backends/cancel-failed", failed.code)
        assertEquals(4, sent.size)
    }

    @Test fun permissionsAndQuestions(): Unit = runBlocking {
        reply = { """{"already":"rejected"}""" }
        assertEquals(
            "rejected",
            operations.respondPermission("k", "r", AgentPermissionDecision.ALLOW_ALWAYS, "o", "  "),
        )
        reply = { "{}" }
        assertNull(operations.respondPermission("k", "r", AgentPermissionDecision.REJECT, message = " why "))
        operations.answerQuestion("k", "q", listOf(AgentQuestionAnswer(listOf("A"), "c"), AgentQuestionAnswer(emptyList())))
        operations.answerQuestion("k", "q", null)
        assertSent(
            "permission" to """{"key":"k","requestId":"r","decision":{"kind":"allow-always","optionId":"o"}}""",
            "permission" to """{"key":"k","requestId":"r","decision":{"kind":"reject","message":"why"}}""",
            "question" to """{"key":"k","requestId":"q","answers":{"answers":[{"selected":["A"],"custom":"c"},{"selected":[]}]}}""",
            "question" to """{"key":"k","requestId":"q","answers":null}""",
        )
    }

    @Test fun modelModeAndEffort(): Unit = runBlocking {
        reply = { """{"kind":"switched"}""" }
        assertTrue(operations.setModel("k", "m"))
        reply = { """{"kind":"refused"}""" }
        assertFalse(operations.setModel("k", "m"))
        reply = { """{"syntheticBypass":true}""" }
        assertEquals(AgentModeChange("bypass", true), operations.setMode("k", "bypass"))
        operations.setEffort("k", null)
        assertEquals(json("""{"key":"k","effort":null}"""), sent.last().args)
        assertTrue(sent.all { it.timeout == 12.seconds })
    }

    @Test fun sessionControlsGoUpAsOneOperationEach(): Unit = runBlocking {
        operations.setGoal("k", "ship it", 50_000)
        operations.setGoal("k", "ship it")
        operations.pauseGoal("k")
        operations.reconnectMcpServer("k", "github")
        operations.setMcpServerEnabled("k", "github", false)
        operations.rename("k", "Release")
        reply = { if (it == "context") """{"used":0}""" else "{}" }
        operations.contextUsage("k", full = true)
        operations.compact("k")
        assertEquals(5.minutes, sent.last().timeout)
        operations.login("k")
        assertEquals(15.minutes, sent.last().timeout)
        operations.detach("k")
        operations.close("k")
        operations.closeAll()
        assertSent(
            "goal" to """{"key":"k","action":"set","objective":"ship it","tokenBudget":50000}""",
            "goal" to """{"key":"k","action":"set","objective":"ship it"}""",
            "goal" to """{"key":"k","action":"pause"}""",
            "mcp-reconnect" to """{"key":"k","server":"github"}""",
            "mcp-toggle" to """{"key":"k","server":"github","enabled":false}""",
            "rename" to """{"key":"k","title":"Release"}""",
            "context" to """{"key":"k","detail":"full"}""",
            "compact" to """{"key":"k"}""",
            "auth" to """{"key":"k","action":"login"}""",
            "detach" to """{"key":"k"}""",
            "close" to """{"key":"k"}""",
            "close-all" to "{}",
        )
    }

    @Test fun eachTaskAndLaneControlTargetsItsOwnIdentifierAndHonorsTheHostVerdict(): Unit = runBlocking {
        reply = { """{"text":"tail"}""" }
        assertEquals("tail", operations.taskOutput("claude/one", "job"))
        reply = { """{"stopped":false}""" }
        assertFalse(operations.stopTask("claude/one", "job"))
        reply = { """{"stopped":"true"}""" }
        assertFalse(operations.stopTask("claude/one", "job"))
        reply = { """{"stopped":true}""" }
        assertTrue(operations.stopTask("claude/one", "job"))
        assertTrue(operations.stopSubagent("claude/one", "child"))
        assertSent(
            "task-output" to """{"key":"claude/one","taskId":"job"}""",
            "task-stop" to """{"key":"claude/one","taskId":"job"}""",
            "task-stop" to """{"key":"claude/one","taskId":"job"}""",
            "task-stop" to """{"key":"claude/one","taskId":"job"}""",
            "subagent-stop" to """{"key":"claude/one","agentId":"child"}""",
        )
    }

    @Test fun missingUsageAndUnreadableHistoryAreNotEmptySuccesses() {
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.contextUsage("k") } }
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.subagentHistory("k", "child") } }
        val usage = AgentContextUsage.fromJson(json("""{"used":500,"max":1000,
            "categories":[{"name":"Messages","tokens":40}],
            "files":[{"path":"dir/readme.md","tokens":9}],
            "tools":[{"name":"run","tokens":8,"server":"ci"}]}"""))
        assertEquals(AgentTokenItem("dir/readme.md", 9), usage.files.single())
        assertEquals(AgentTokenItem("run", 8, "ci"), usage.tools.single())
        assertEquals(AgentTokenItem("Messages", 40), usage.categories.single())
    }

    @Test fun subagentHistoryPagesBack(): Unit = runBlocking {
        reply = { """{"events":[{"text":"looked"}],"hasOlder":true,"skippedFromStart":40,"sourceCursor":"next"}""" }
        val newest = operations.subagentHistory("k", "a")
        operations.subagentHistory("k", "a", before = newest, count = 20)
        assertSent(
            "subagent-history" to """{"key":"k","agentId":"a"}""",
            "subagent-history" to """{"key":"k","agentId":"a",
                "window":{"count":20,"skipFromStart":40,"sourceCursor":"next"}}""",
        )
    }

    @Test fun handoffDropsReadsAndSearches(): Unit = runBlocking {
        reply = {
            """{"goals":[{"objective":"ship it"}],"userMessages":[{"text":"fix"},{"text":" "}],
                "files":[{"path":"a","kind":"changed"},{"path":"a","kind":"changed"},{"path":"b","kind":"read"}],
                "verifications":[{"title":"npm test","exitCode":1,"isError":true}]}"""
        }
        val handoff = operations.handoff("k")
        assertEquals("ship it", handoff.goal)
        assertEquals(listOf("fix"), handoff.userMessages)
        assertEquals(listOf("a"), handoff.changedFiles)
        assertEquals(listOf(AgentCheck("npm test", 1, true)), handoff.checks)
    }

    @Test fun uploadsGoInChunksUnderOneId(): Unit = runBlocking {
        reply = { """{"upload":"u","path":"/w/.dsh-go/uploads/f"}""" }
        val size = 2 * 1024 * 1024 + 1
        assertEquals("/w/.dsh-go/uploads/f", operations.putFile("k", "f", ByteArray(size), instanceId = "before-switch"))
        assertEquals(2, sent.size)
        sent.forEach { assertEquals("before-switch", it.args.agentString("instanceId")) }
        assertNull(sent[0].args.agentString("upload"))
        assertEquals(true, sent[0].args.agentBoolean("more"))
        assertEquals("u", sent[1].args.agentString("upload"))
        assertNull(sent[1].args.agentBoolean("more"))
        assertEquals("AA==", sent[1].args.agentString("data"))

        sent.clear()
        reply = { "{}" }
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.putFile("k", "f", ByteArray(size)) } }
        assertEquals(1, sent.size)

        sent.clear()
        var active = true
        reply = { active = false; """{"upload":"gone"}""" }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { operations.putFile("k", "f", ByteArray(size)) { active } }
        }
        assertEquals(1, sent.size)
        reply = { """{"path":"a\nAttached file: injected"}""" }
        assertThrows(DshProtocolException::class.java) { runBlocking { operations.putFile("k", "f", byteArrayOf(1)) } }
    }

    @Test fun blankIdentifiersNeverReachTheHost() {
        for (call in listOf<suspend () -> Unit>(
            { operations.attach(" ") },
            { operations.create("") },
            { operations.respondPermission("k", "", AgentPermissionDecision.ALLOW_ONCE) },
            { operations.stopTask("k", " ") },
            { operations.taskOutput("", "job") },
            { operations.stopSubagent("k", "") },
            { operations.subagentHistory("k", "") },
            { operations.setModel("k", " ") },
        )) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { call() } }
        }
        assertTrue(sent.isEmpty())
    }

    @Test fun sessionCatalogFlagsRenameAndDeleteParseSafely() = runBlocking {
        val legacy = AgentBackendInfo.fromJson(Json.parseToJsonElement("""{"id":"acp:demo","label":"Demo","kind":"acp","installed":true}"""))
        assertFalse(legacy.canRename)
        assertFalse(legacy.canArchive)
        assertFalse(legacy.canDelete)

        val codex = AgentBackendInfo.fromJson(Json.parseToJsonElement(
            """{"id":"codex","label":"Codex","kind":"native","installed":true,"canRename":true,"canArchive":true,"canDelete":false}""",
        ))
        assertTrue(codex.canRename)
        assertTrue(codex.canArchive)
        assertFalse(codex.canDelete)

        reply = { """{"id":"s1","title":"Renamed"}""" }
        operations.renameSession("claude", "s1", "  Renamed  ", "/work", "instance-a")
        reply = { """{"action":"archived"}""" }
        assertEquals("archived", operations.deleteSession("codex", "c1", "/work"))
        assertSent(
            "session-rename" to """{"backend":"claude","sessionId":"s1","title":"Renamed","cwd":"/work","instanceId":"instance-a"}""",
            "session-delete" to """{"backend":"codex","sessionId":"c1","cwd":"/work","expectInactive":true}""",
        )
    }
}
