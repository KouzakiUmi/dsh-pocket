package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.chat.AgentModelRoute
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelOfficial
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportDirect
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.channelTransportGateway
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ModelRoutesTest {
    private val calls = mutableListOf<Pair<String, JsonObject>>()
    private var directory = """{"channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},"models":["one"],"hasKey":true,"fits":["agent"]}],"targets":[{"backend":"agent"}]}"""
    private val routes = ModelRoutes(object : AgentChannel {
        override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
            calls.add(op to args)
            return Json.parseToJsonElement(when (op) {
                "channels" -> directory
                "channel-models" -> """{"models":["one","two","one",""]}"""
                "channel-test" -> """{"ok":true,"method":"models","latencyMs":39.8,"models":["a","b"],
                    "error":"private-body","hint":"private-url"}"""
                "channel-save" -> """{"channel":{"id":"a"}}"""
                "channel-remove", "channel-use" -> "{}"
                else -> error(op)
            })
        }
    })

    @Test fun deletedPiChannelRefreshesOnlyItsConfirmedProviderAndKeepsModelsSharedByOtherChannels(): Unit = runBlocking {
        val first = """{"id":"one","uses":["acp:pi"],"piModelProvider":"dsh-go-shared","models":["a"]}"""
        val second = """{"id":"two","uses":["acp:pi"],"piModelProvider":"dsh-go-shared",
            "models":["x","y"],"piReasoningModels":["x"]}"""
        var state = """{"channels":[$first,$second]}"""
        val changes = mutableListOf<Triple<String, Set<String>, Set<String>>>()
        val source = object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                if (op == "channel-remove") {
                    assertEquals("one", args.getValue("channelId").jsonPrimitive.content)
                    state = """{"channels":[$second]}"""
                    return JsonObject(emptyMap())
                }
                assertEquals("channels", op)
                return Json.parseToJsonElement(state)
            }
        }
        val scoped = ModelRoutes(source, piModelsChanged = { provider, keep, off ->
            changes.add(Triple(provider, keep, off))
        })
        scoped.remove(scoped.load().rows.first())
        leaveChannelManager(source)
        assertEquals(listOf("two"), (peekAgentChannels(source) as AgentChannels.Ready).data.rows.map { it.id })
        assertEquals(Triple("dsh-go-shared", setOf("dsh-go-shared/x", "dsh-go-shared/y"), setOf("dsh-go-shared/y")),
            changes.single())
    }

    @Test fun aStartingHostCanAdvertiseChannelsBeforeSelectingTheFirstOne(): Unit = runBlocking {
        var attempts = 0
        val host = object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                assertEquals("channels", op)
                if (++attempts == 1) throw DshRemoteException("gateway/not-ready", "starting")
                return Json.parseToJsonElement("""{"channels":[],"targets":[{"backend":"codex"}]}""")
            }
        }
        val data = (readAgentChannels(host) as AgentChannels.Ready).data
        val strings = L10n.forTag("zh")
        assertEquals(strings.channelOfficial, data.agentRouteLabel("codex", strings))
        assertNull(data.agentRouteLabel("acp:custom", strings))
        assertSame(AgentChannels.Failed, readAgentChannels(host) { false })
        assertEquals(2, attempts)
    }

    @Test fun summariesUseOnlyActiveSingleRoutesAndAllPiMemberships(): Unit = runBlocking {
        directory = """{"channels":[
            {"id":"a","name":"A","transport":"gateway","uses":["acp:pi","claude"]},
            {"id":"b","name":"B","transport":"direct","uses":["acp:pi"]}],
            "targets":[{"backend":"claude","active":"b"},{"backend":"codex","active":"a"},
            {"backend":"acp:pi","mode":"many","active":"a"},{"backend":"acp:agy","active":null},
            {"backend":"acp:custom-old","active":"gone"},{"backend":"acp:dsh"}]}"""
        val data = routes.load()
        val strings = L10n.forTag("en")
        assertEquals("B · " + strings.channelTransportDirect, data.agentRouteLabel("claude", strings))
        assertEquals("A · " + strings.channelTransportGateway, data.agentRouteLabel("codex", strings))
        assertEquals("A, B", data.agentRouteLabel("acp:pi", strings))
        assertEquals("A、B", data.agentRouteLabel("acp:pi", L10n.forTag("zh")))
        assertEquals(strings.channelOfficial, data.agentRouteLabel("acp:agy", strings))
        assertNull(data.agentRouteLabel("acp:custom-old", strings))
        assertEquals(AgentModelRoute.channel("b"), data.modelRoute("claude"))
        assertEquals(AgentModelRoute.Official, data.modelRoute("acp:agy"))
        assertEquals(AgentModelRoute.Official, data.modelRoute("acp:pi"))
        assertEquals(AgentModelRoute.Unknown, data.modelRoute("acp:custom-old"))
        assertNull(data.agentRouteLabel("acp:dsh", strings))
        assertEquals(listOf("channels"), calls.map { it.first })
    }

    @Test fun directoryLoadDistinguishesErrorsAndNeverReplaysCancelledReads(): Unit = runBlocking {
        var reads = 0
        suspend fun result(failure: Exception?) = readAgentChannels(object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                assertEquals("channels", op)
                assertTrue(args.isEmpty())
                reads++
                if (failure != null) throw failure
                return buildJsonObject {}
            }
        })
        suspend fun checkRead(failure: Exception?, expected: AgentChannels, attempts: Int = 1) {
            val before = reads
            assertSame(expected, result(failure))
            assertEquals(attempts, reads - before)
        }
        for (code in listOf("unknown-op", "unsupported")) {
            checkRead(DshRemoteException("agent-backends/" + code, "private"), AgentChannels.Unsupported)
        }
        checkRead(DshRemoteException("agent-backends/channel-error", "private"), AgentChannels.Failed)
        checkRead(DshRemoteException("forbidden", "private"), AgentChannels.Failed)
        checkRead(DshTransportException("disconnected"), AgentChannels.Failed, attempts = 3)
        checkRead(null, AgentChannels.Failed)
        val cancelled = CancellationException("changed host")
        val beforeCancellation = reads
        val thrown = runCatching { result(cancelled) }.exceptionOrNull()
        // Coroutine stack-trace recovery at the read-budget boundary may copy the cancellation.
        assertTrue(thrown is CancellationException)
        assertTrue(thrown === cancelled || thrown?.cause === cancelled)
        assertEquals(1, reads - beforeCancellation)
    }

    @Test fun quickSwitchRequiresTheSameBackendRoutesAndAnActiveOwnerBeforeDispatch(): Unit = runBlocking {
        val before = routes.load()
        val selected = before.forBackend("agent").single()
        assertTrue(before.forBackend("other").isEmpty())
        assertTrue(runCatching { routes.assign(selected, "agent", true, before) { false } }.isFailure)
        directory = directory.replace("example.org", "changed.example.org")
        assertTrue(runCatching { routes.assign(selected, "agent", true, before) }.exceptionOrNull() is DshProtocolException)
        directory = directory.replace("changed.example.org", "example.org").replace("agent", "acp:dsh")
        assertTrue(routes.load().forBackend("acp:dsh").isEmpty())
        assertTrue(calls.none { it.first == "channel-use" })
    }

    @Test fun activeOnlyRouteIsSelectedAndReturningToOfficialRequiresFreshConfirmation(): Unit = runBlocking {
        directory = directory.replace("""{"backend":"agent"}""", """{"backend":"agent","active":"a"}""")
        val before = routes.load()
        val row = before.forBackend("agent").single()
        val target = before.targets.getValue("agent")
        assertTrue(row.uses.isEmpty())
        assertTrue(target.uses("agent", row))
        assertFalse(target.copy(many = true).uses("agent", row))
        assertTrue(target.copy(active = null).uses("agent", row.copy(uses = setOf("agent"))))
        assertTrue(runCatching { routes.assign(row, "agent", true, before) }.isFailure)
        assertTrue(calls.none { it.first == "channel-use" })

        // The Host still reports the original active route. Missing row.uses cannot confirm a switch.
        assertTrue(runCatching { routes.assign(row, "agent", false, before) }.exceptionOrNull() is DshProtocolException)
        val use = calls.single { it.first == "channel-use" }.second
        assertEquals(JsonPrimitive("a"), use["channelId"])
        assertEquals(JsonPrimitive(false), use["on"])
        assertEquals(JsonPrimitive(false), use["restartLive"])
    }

    @Test fun unchangedAddressOmitsSecretAndChecksReadback(): Unit = runBlocking {
        val old = routes.load().rows.single()
        routes.save(old, old.name, old.endpoints, old.models, "")
        assertEquals(listOf("channels", "channels", "channel-save", "channels"), calls.map { it.first })
        assertFalse("key" in calls[2].second)
        assertEquals("a", calls[2].second["channelId"]?.jsonPrimitive?.content)
    }

    @Test fun newOriginCannotInheritCredentialAndAssignmentNeverRetries(): Unit = runBlocking {
        val old = routes.load().rows.single()
        assertTrue(runCatching {
            routes.save(old, old.name, mapOf("openai" to "https://example.net"), old.models, "")
        }.isFailure)
        assertTrue(runCatching { routes.assign(old, "agent", true) }.exceptionOrNull() is DshProtocolException)
        assertEquals(listOf("channels", "channel-use", "channels"), calls.map { it.first })
        assertEquals(JsonPrimitive(false), calls[1].second["restartLive"])
    }

    @Test fun savedModelsUseOnlyTheSavedRouteAndNewDestinationsDoNotInheritHeaders(): Unit = runBlocking {
        val old = routes.load().rows.single()
        val draft = mapOf("openai" to "https://new.example/v1")
        assertTrue(runCatching { routes.models(old, draft, "", "auto") }.isFailure)
        assertTrue(runCatching { routes.models(old, draft, "key", "invalid") }.isFailure)
        for (url in listOf("http://example.net", "https://user@example.net", "https://example.net/?key=1")) {
            val invalid = mapOf("openai" to url)
            assertTrue(runCatching { routes.models(old, invalid, "key", "auto") }.isFailure)
            assertTrue(runCatching { routes.save(old, "Test", invalid, old.models, "key") }.isFailure)
        }
        assertEquals(listOf("channels"), calls.map { it.first })
        assertEquals(listOf("one", "two"), routes.models(old, emptyMap(), "", "auto"))
        assertEquals(setOf("channelId", "authHeader"), calls.last().second.keys)
        assertEquals(JsonPrimitive("a"), calls.last().second["channelId"])
        routes.models(old, draft, "new-key", "x-api-key")
        val request = calls.last().second
        assertFalse("channelId" in request)
        assertEquals(JsonPrimitive("new-key"), request["key"])
        assertEquals(JsonPrimitive("x-api-key"), request["authHeader"])
        assertEquals(JsonPrimitive(draft.getValue("openai")), request.getValue("endpoints").jsonObject["openai"])
    }

    @Test fun deleteRequiresReadbackAndNeverRetries(): Unit = runBlocking {
        val old = routes.load().rows.single()
        assertTrue(runCatching { routes.remove(old) }.exceptionOrNull() is DshProtocolException)
        assertEquals(listOf("channels", "channels", "channel-remove", "channels"), calls.map { it.first })
        assertEquals(buildJsonObject { put("channelId", "a") }, calls[2].second)
    }

    @Test fun officialGeminiIsExplicitAndOnlyGeminiCanHaveAnEmptyAddress(): Unit = runBlocking {
        assertTrue(runCatching { routes.models(null, mapOf("openai" to ""), "key", "auto") }.isFailure)
        routes.models(null, mapOf("gemini" to ""), "key", "x-goog-api-key")
        val request = calls.single().second
        assertEquals(JsonPrimitive(""), request.getValue("endpoints").jsonObject["gemini"])
        assertFalse("channelId" in request)
    }

    @Test fun staleEditorAndLinkedProviderCannotLoseConfiguration(): Unit = runBlocking {
        val old = routes.load().rows.single()
        directory = """{"channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},
            "models":["one"],"hasKey":true,"dsh":"provider","fits":["agent"]}]}"""
        val linked = routes.load().rows.single()
        assertTrue(linked.linkedToDsh)
        assertTrue(runCatching { routes.remove(linked) }.isFailure)
        assertTrue(runCatching { routes.remove(old) }.exceptionOrNull() is DshProtocolException)
        assertTrue(runCatching {
            routes.save(old, old.name, old.endpoints, old.models, "")
        }.exceptionOrNull() is DshProtocolException)
        assertTrue(calls.all { it.first == "channels" })
    }

    @Test fun advancedSettingsStayOnTheSameRouteAndOutOfScreenState(): Unit = runBlocking {
        directory = """{
            "channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},
                "models":["one"],"keyTail":"tail","note":"office","transport":"gateway","authHeader":"bearer",
                "fits":["agent","acp:gemini"],"headers":{"X-Custom":"private-value"},"fallbackIds":["backup"]}],
            "targets":[{"backend":"agent","label":"Agent","active":"a","oauth":"ok"},
                {"backend":"acp:gemini"},{"backend":"dsh"}],
            "gateway":{"running":true,"host":"127.0.0.1","port":1234}
        }"""
        val snapshot = routes.load()
        val old = snapshot.rows.single()
        assertEquals(ChannelGateway(true, "127.0.0.1", 1234), snapshot.gateway)
        assertEquals(setOf("agent"), snapshot.targets.keys)
        assertEquals(ChannelTarget("Agent", "ok", "a", false), snapshot.targets["agent"])
        assertEquals(setOf("agent"), old.fits)
        assertFalse(snapshot.toString().contains("private-value"))
        assertFalse(snapshot.toString().contains("tail"))
        routes.save(old, old.name, old.endpoints, old.models, "")
        val save = calls.single { it.first == "channel-save" }.second
        assertEquals(JsonPrimitive("office"), save["note"])
        assertEquals(JsonPrimitive("gateway"), save["transport"])
        assertEquals(JsonPrimitive("bearer"), save["authHeader"])
        assertEquals(JsonPrimitive("private-value"), save.getValue("headers").jsonObject["X-Custom"])
        assertEquals(JsonPrimitive("backup"), save.getValue("fallbackIds").jsonArray.single())
        assertFalse("key" in save || "keyTail" in save)
        assertTrue(runCatching {
            routes.save(old, old.name, mapOf("openai" to "https://new.example"), old.models, "new-key")
        }.isFailure)
        assertEquals(1, calls.count { it.first == "channel-save" })
    }

    @Test fun slotAndReasoningChangesRequireReadbackAndPreserveUnknownSlots(): Unit = runBlocking {
        directory = """{"channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},
            "models":["one","two"],"modelSlots":{"fast":"two","future":"extra"},"piReasoningModels":["two"],
            "hasKey":true,"piProvider":"host-preset","fallbackIds":["b"]}],"targets":[]}"""
        val old = routes.load().rows.single()
        assertEquals(listOf("two"), old.mapping.reasoning)
        val desired = ChannelMapping(
            slots = mapOf("fast" to "  ", "opus" to " other ", "future" to "forged"),
            reasoning = listOf("unknown", "one"), fallbacks = listOf("c", "b"),
        )
        // This fake ignores the write. Do not tell the user it succeeded.
        assertTrue(runCatching {
            routes.save(old, old.name, old.endpoints, old.models, "", mapping = desired)
        }.exceptionOrNull() is DshProtocolException)
        val saved = calls.single { it.first == "channel-save" }.second
        assertEquals(JsonPrimitive("host-preset"), saved["piProvider"])
        assertEquals(Json.parseToJsonElement("""{"future":"extra","opus":"other"}"""), saved["modelSlots"])
        assertEquals(Json.parseToJsonElement("""["one"]"""), saved["piReasoningModels"])
        assertEquals(Json.parseToJsonElement("""["c","b"]"""), saved["fallbackIds"])
        directory = directory.replace("\"fast\":\"two\"", "\"fast\":\"one\"")
        assertTrue(runCatching {
            routes.save(old, old.name, old.endpoints, old.models, "", mapping = desired)
        }.exceptionOrNull() is DshProtocolException)
        assertEquals(1, calls.count { it.first == "channel-save" })
    }

    @Test fun channelPresetUsesAllAddressesAndCustomModelsAreRequired(): Unit = runBlocking {
        assertEquals(8, channelPresets.size)
        channelPresets.forEach { preset -> assertEquals(preset, channelPreset(preset.endpoints)) }
        val preset = channelPresets.first()
        val custom = preset.endpoints - "anthropic"
        assertNull(channelPreset(custom))
        assertTrue(runCatching { routes.save(null, "Test", custom, emptyList(), "fixture") }.isFailure)
        assertTrue(calls.isEmpty())
        assertTrue(runCatching {
            routes.save(null, "Test", preset.endpoints, emptyList(), "fixture")
        }.exceptionOrNull() is DshProtocolException)
        assertEquals(JsonPrimitive("deepseek"), calls.single { it.first == "channel-save" }.second["piProvider"])
    }

    @Test fun invalidFallbacksAreNotSent(): Unit = runBlocking {
        val old = routes.load().rows.single()
        for (ids in listOf(listOf("a"), listOf("b", "b"), listOf("b", "c", "d"))) {
            assertTrue(runCatching {
                routes.save(old, old.name, old.endpoints, old.models, "", mapping = ChannelMapping(fallbacks = ids))
            }.isFailure)
        }
        assertEquals(listOf("channels"), calls.map { it.first })
    }

    @Test fun probeBindsStoredKeyToStoredAddressAndRejectsLeakingHeaders(): Unit = runBlocking {
        directory = """{"channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},
            "models":["one"],"hasKey":true,"headers":{"X-Account":"stored-private"}}],"targets":[]}"""
        val old = routes.load().rows.single()
        val options = ChannelOptions(old)
        assertFalse(options.toString().contains("stored-private"))
        assertEquals(setOf("X-Account"), old.headerNames)
        val result = routes.probe(old, old.endpoints, "", "auto", "one", options.headers)
        assertEquals(ChannelProbe(true, "models", 40L, 2L), result)
        val first = calls.last().second
        assertEquals(setOf("protocol", "channelId", "authHeader", "probe", "model"), first.keys)
        assertEquals(JsonPrimitive("a"), first["channelId"])
        val elsewhere = mapOf("openai" to "https://another.example")
        assertTrue(runCatching { routes.probe(old, elsewhere, "", "auto", null) }.isFailure)
        assertTrue(runCatching { routes.probe(old, elsewhere, "draft", "auto", null, options.headers) }.isFailure)
        val headers = listOf(ChannelOption("X-Test", "new-value"))
        assertFalse(headers.toString().contains("new-value"))
        routes.probe(old, elsewhere, "draft", "auto", null, headers)
        val second = calls.last().second
        assertEquals(JsonPrimitive("https://another.example"), second["baseUrl"])
        assertEquals(JsonPrimitive("draft"), second["key"])
        assertFalse("channelId" in second || "stored-private" in second.toString())
        assertEquals(JsonPrimitive("new-value"), second.getValue("headers").jsonObject["X-Test"])
        assertEquals(2, calls.count { it.first == "channel-test" })
    }

    @Test fun maskedOptionEditsVerifyReadbackAndRejectInvalidValuesBeforeSending(): Unit = runBlocking {
        directory = """{"channels":[{"id":"a","name":"Test","endpoints":{"openai":"https://example.org"},
            "models":["one"],"hasKey":true,"headers":{"X-A":"stored-private"},"extraEnv":{"ENV_NAME":"env-private"}}]}"""
        val old = routes.load().rows.single()
        assertFalse(old.toString().contains("private"))
        val options = ChannelOptions(old)
        val bad = listOf(
            options.copy(headers = listOf(ChannelOption("X-A", "line\nbreak"))),
            options.copy(headers = options.headers + ChannelOption("x-a", "duplicate")),
            options.copy(environment = listOf(ChannelOption("BAD KEY", "bad"))),
        )
        for (change in bad) assertTrue(runCatching {
            routes.save(old, old.name, old.endpoints, old.models, "", options = change)
        }.isFailure)
        assertTrue(calls.none { it.first == "channel-save" })
        val changed = options.copy(headers = options.headers + ChannelOption("X-B", "edited"), environment = emptyList())
        assertTrue(runCatching {
            routes.save(old, old.name, old.endpoints, old.models, "", options = changed)
        }.exceptionOrNull() is DshProtocolException)
        val request = calls.single { it.first == "channel-save" }.second
        assertEquals(Json.parseToJsonElement("""{"X-A":"stored-private","X-B":"edited"}"""), request["headers"])
        assertEquals(JsonObject(emptyMap()), request["extraEnv"])
    }

    @Test fun localImportOnlyApprovesSecureNewChannelsForInstalledReviewedAgents(): Unit = runBlocking {
        val target = ChannelTarget("Test", null, null, false, installed = true)
        val reviewed = ChannelUsers(mapOf("test" to target), "EXAMPLE_KEY")
        val endpoints = mapOf("openai" to "https://example.test")
        var owns = true
        var approved = 0
        val issued = "c".repeat(32)
        val issuer = object : ChannelCredentialIssuer {
            override suspend fun names() = listOf("", "EXAMPLE_KEY", "EXAMPLE_KEY")
            override suspend fun approve(ref: String, name: String, endpoints: Map<String, String>): String {
                approved++
                assertEquals("EXAMPLE_KEY", ref)
                // A replacement login between local approval and the Agent RPC retires that approval.
                owns = false
                return issued
            }
        }
        val agent = object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args
                check(op == "channels")
                return Json.parseToJsonElement("""{"channels":[],"targets":[{"backend":"test","installed":true,"label":"Test"}]}""")
            }
        }
        val linked = ModelRoutes(agent, issuer, current = { owns })
        assertEquals(listOf("EXAMPLE_KEY"), linked.credentialNames())
        assertTrue(runCatching { ModelRoutes(agent).credentialNames() }.isFailure)
        assertTrue(runCatching {
            linked.save(null, "Test", endpoints, listOf("m"), "", users = ChannelUsers(credential = "EXAMPLE_KEY"))
        }.isFailure)
        for (bad in listOf("http://127.0.0.1:9000", "https://test@host", "https://host?auth=secret")) {
            assertTrue(runCatching {
                linked.save(null, "Test", mapOf("openai" to bad), listOf("m"), "", users = reviewed)
            }.isFailure)
        }
        assertTrue(runCatching { linked.save(null, "Test", endpoints, listOf("m"), "key", users = reviewed) }.isFailure)
        val stale = ChannelUsers(mapOf("test" to target.copy(installed = false)), "EXAMPLE_KEY")
        assertTrue(runCatching { linked.save(null, "Test", endpoints, listOf("m"), "", users = stale) }.isFailure)
        assertEquals(0, approved)
        assertTrue(runCatching { linked.save(null, "Test", endpoints, listOf("m"), "", users = reviewed) }.isFailure)
        assertEquals(1, approved)
        assertTrue(calls.none { it.first == "channel-save" })
    }

    @Test fun channelToDshRequiresCustomEndpointsAndStripsOnlyTrailingContextTags(): Unit = runBlocking {
        val old = routes.load().rows.single()
        val custom = old.copy(endpoints = mapOf("anthropic" to "https://example.test/anthropic",
            "openai" to "https://example.test/v1/chat/completions"), models = listOf("large[1m]", "small", "large"))
        val draft = custom.providerDraft("test-only")
        assertEquals(ProviderProtocol.Completions, draft.protocol)
        assertEquals("https://example.test/v1", draft.baseUrl)
        assertEquals(listOf("large", "small"), draft.models.map { it.id })
        assertFalse(draft.toString().contains("test-only"))
        assertTrue(runCatching { custom.providerDraft("") }.isFailure)
        assertFalse(channelFitsDsh(channelPresets.first().endpoints, listOf("one")))
        assertFalse(channelFitsDsh(mapOf("gemini" to ""), listOf("one")))
        val many = ChannelTarget("Pi", null, null, many = true)
        assertFalse(many.accepts(custom.endpoints, "gateway", emptyList(), ChannelMapping()))
        assertTrue(many.accepts(custom.endpoints, "gateway", emptyList(), ChannelMapping(mapOf("default" to "a"))))
        assertFalse(many.copy(many = false, nativeProtocol = "responses").accepts(
            custom.endpoints, "direct", custom.models, ChannelMapping()))
    }

    @Test fun failedDshWriteNeverResendsChannelSaveOrClaimsItIsLinked(): Unit = runBlocking {
        val source = object : AgentChannel {
            override suspend fun request(op: String, args: JsonObject, timeout: Duration): JsonElement {
                calls += op to args
                return when (op) {
                    "channels" -> Json.parseToJsonElement(directory)
                    "channel-save" -> Json.parseToJsonElement("""{"channel":{"id":"a"}}""")
                    else -> error(op)
                }
            }
        }
        var attempts = 0
        val linked = ModelRoutes(source, providers = ChannelProviderLink { _, _, _, verify ->
            verify()
            attempts++
            error("refused")
        })
        val row = linked.load().rows.single()
        val returned = linked.save(row, row.name, row.endpoints, row.models, "fixture", users = ChannelUsers(giveToDsh = true))
        assertEquals(1, attempts)
        assertEquals(listOf("DSH"), returned.failedTargets)
        assertFalse(returned.rows.single().linkedToDsh)
        assertEquals(1, calls.count { it.first == "channel-save" })
        assertTrue(calls.none { it.first == "channel-dsh" })
    }

    @Test fun ignoredSettingsAreNotReportedAsSaved(): Unit = runBlocking {
        val old = routes.load().rows.single()
        for ((note, transport, auth) in listOf(Triple("note", "direct", "auto"),
            Triple("", "gateway", "auto"), Triple("", "direct", "bearer"))) {
            assertTrue(runCatching {
                routes.save(old, old.name, old.endpoints, old.models, "", note, transport, auth)
            }.exceptionOrNull() is DshProtocolException)
        }
        assertEquals(3, calls.count { it.first == "channel-save" })
    }
}
