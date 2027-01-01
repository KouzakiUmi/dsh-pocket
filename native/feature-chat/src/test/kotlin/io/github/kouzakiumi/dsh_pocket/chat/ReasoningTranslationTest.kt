package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.time.Duration
import org.junit.Assert.*
import org.junit.Test

class ReasoningTranslationTest {
    private val endpoint = "cotTranslation/limits"
    private val matching = buildJsonObject { put("endpoint", endpoint) }
    private val relay = buildJsonObject { put("endpoint", endpoint); put("remote", true) }

    private fun probe(
        kind: String = "test", blocked: () -> String? = { null }, current: () -> Boolean = { true },
        result: () -> DshRpcResult,
    ): ReasoningTranslator {
        val carrier = object : DshCarrier {
            override val kind = kind
            override fun allowsEndpoint(endpoint: String) = endpoint != blocked()
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                assertEquals(this@ReasoningTranslationTest.endpoint, endpoint)
                assertTrue(args.isEmpty())
                return result()
            }
        }
        return ReasoningTranslator(carrier, "s", "zh", current, {})
    }

    @Test fun bothEndpointsAndAcceptedProviderMustBeUsable(): Unit = runBlocking {
        for (blocked in listOf(endpoint, "cotTranslation/translate")) {
            assertNull(probe(blocked = { blocked }) { error("blocked carrier was called") }.limits())
        }
        assertNull(probe { DshRpcResult.Ok(Json.parseToJsonElement("""{"availableProviders":["other"]}""")) }.limits())
        assertEquals("bing", probe {
            DshRpcResult.Ok(Json.parseToJsonElement("""{"availableProviders":[]}"""))
        }.limits()?.provider)
    }

    @Test fun revokedCapabilityStopsRetryAndPreventsTextDispatch(): Unit = runBlocking {
        var blocked: String? = null
        var calls = 0
        val translator = probe(blocked = { blocked }) {
            calls++
            blocked = "cotTranslation/translate"
            throw DshHttpException(503, "starting")
        }
        assertNull(translator.limits())
        assertEquals(1, calls)
        try {
            translator.translate(TranslationLimits("bing", "zh", 100), "test")
            fail("sent text after capability was revoked")
        } catch (_: TranslationEndpointAbsent) { }
        assertEquals(1, calls)
    }

    @Test fun expiredSessionCancelsEvenWhenCarrierReportsStartupFailure(): Unit = runBlocking {
        var live = true
        var calls = 0
        val translator = probe(current = { live }) {
            calls++
            live = false
            throw DshTransportException("starting")
        }
        try {
            translator.limits()
            fail("stale session was treated as a disabled bundle")
        } catch (_: CancellationException) { }
        assertEquals(1, calls)
    }

    @Test fun permissionErrorsAreNotMissingEndpoints(): Unit = runBlocking {
        for (failure in listOf(DshHttpException(403, "denied"), DshCarrierRefusedException("auth", "denied"))) {
            try {
                probe { throw failure }.limits()
                fail("permission error was hidden")
            } catch (error: DshException) {
                assertSame(failure, error)
            }
        }
    }

    @Test fun optionalEndpointAbsenceDoesNotRetry(): Unit = runBlocking {
        for (failure in listOf(
            DshRemoteException("gateway/invocation-unavailable", "", matching),
            DshRemoteException("gateway/lookup-not-found", ""),
            DshRemoteException("gateway/lookup-not-found", "", buildJsonObject {}),
            DshRemoteException("gateway/lookup-not-found", "", matching),
            DshRemoteException("METHOD_NOT_ALLOWED", "", relay),
        )) {
            var calls = 0
            assertNull(probe("remote-relay") { calls++; DshRpcResult.Error(failure) }.limits())
            assertEquals(1, calls)
        }
        assertNull(probe { throw DshCarrierRefusedException("unsupported", endpoint) }.limits())
    }

    @Test fun unrelatedGatewayAndServiceErrorsStillPropagate(): Unit = runBlocking {
        val other = buildJsonObject { put("endpoint", "other"); put("remote", true) }
        val stringFlag = buildJsonObject { put("endpoint", endpoint); put("remote", "true") }
        for ((kind, failure) in listOf(
            "test" to DshRemoteException("METHOD_NOT_ALLOWED", "", relay),
            "remote-relay" to DshRemoteException("METHOD_NOT_ALLOWED", "", matching),
            "remote-relay" to DshRemoteException("METHOD_NOT_ALLOWED", "", stringFlag),
            "remote-relay" to DshRemoteException("METHOD_NOT_ALLOWED", "", other),
            "test" to DshRemoteException("gateway/invocation-unavailable", ""),
            "test" to DshRemoteException("gateway/lookup-not-found", "", other),
            "test" to DshRemoteException("gateway/lookup-not-found", "", buildJsonObject { put("name", "x") }),
            "test" to DshRemoteException("method-not-found", ""),
        )) {
            try {
                probe(kind) { DshRpcResult.Error(failure) }.limits()
                fail("Unexpected absence: ${failure.code}")
            } catch (error: DshRemoteException) {
                assertSame(failure, error)
            }
        }
    }

    @Test fun startupProbeRecoversOrStopsQuietly(): Unit = runBlocking(HostReadDelay {}) {
        var calls = 0
        val recovered = probe {
            when (++calls) {
                1 -> throw DshTransportException("starting")
                2 -> throw DshHttpException(502, "starting")
                else -> DshRpcResult.Ok(buildJsonObject {})
            }
        }.limits()
        assertEquals("bing", recovered?.provider)
        assertEquals(3, calls)
        calls = 0
        assertNull(probe { calls++; throw DshHttpException(504, "starting") }.limits())
        assertEquals(5, calls)
        assertNull(probe { throw DshProtocolException("invalid envelope") }.limits())
    }

    @Test fun startupProbeAcceptsSuccessOnLastGatewayRetry(): Unit = runBlocking(HostReadDelay {}) {
        var calls = 0
        val recovered = probe {
            if (++calls <= 4) throw DshHttpException(504, "starting")
            DshRpcResult.Ok(buildJsonObject {})
        }.limits()
        assertEquals("bing", recovered?.provider)
        assertEquals(5, calls)
    }

    @Test fun startupProbeStopsAfterTwoTransportRetries(): Unit = runBlocking(HostReadDelay {}) {
        var calls = 0
        assertNull(probe { calls++; throw DshTransportException("starting") }.limits())
        assertEquals(3, calls)
    }

    @Test fun expiredProbeIsCancelledBeforeDispatch(): Unit = runBlocking {
        try {
            probe(current = { false }) { error("stale probe") }.limits()
            fail()
        } catch (_: CancellationException) { }
    }

    @Test fun intactParagraphsAndUnfinishedTailRespectUtf16Boundaries() {
        val text = "alpha beta\r\n \r\n🙂xy\n\nlast"
        val rows = reasoningFragments(text, true, 6)
        assertEquals(listOf("alpha", "beta", "🙂xy", "last"), rows.map { it.text })
        assertEquals(text, rows.joinToString("") { it.text + it.suffix })
        assertFalse(rows.last().complete)
        assertTrue(rows.dropLast(1).all { it.complete })
        assertTrue(reasoningFragments(text, false, 6).last().complete)
        assertEquals(listOf("🙂", "x"), reasoningFragments("🙂x", false, 1).map { it.text })
        assertEquals("a", reasoningFragments("a🙂b", false, 2).first().text)
    }

    @Test fun handlesMixedProseAndLeavesIdentifiersEquationsAndLocalScriptsAlone() {
        val chinese = "先看一下已有文档，再决定下一步怎么修改。"
        assertTrue(reasoningNeedsTranslation(chinese + "\nI will check again.", "zh-CN"))
        assertFalse(reasoningNeedsTranslation(chinese + "\n`flutter run apk`\nθ + α", "zh"))
        assertFalse(reasoningNeedsTranslation(chinese + "\n```\nI will check\n```", "zh"))
        assertFalse(reasoningNeedsTranslation(chinese + "\n\\[I will check\\]", "zh"))
        assertFalse(reasoningNeedsTranslation("The button says 登录 here.", "en"))
        assertTrue(reasoningNeedsTranslation("Θα ελέγξω πρώτα.", "zh"))
        assertFalse(reasoningNeedsTranslation("設定を確認します。", "ja"))
        assertTrue(reasoningNeedsTranslation("設定を確認します。", "ko"))
    }

    @Test fun limitsContainNoContentAndAnExpiredSessionCannotTranslate(): Unit = runBlocking {
        var live = true
        var calls = 0
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls++
                if (endpoint == "cotTranslation/limits") {
                    assertTrue(args.isEmpty())
                    return DshRpcResult.Ok(Json.parseToJsonElement(
                        """{"preferences":{"provider":"a","targetLanguage":"auto"},"availableProviders":["a"],"maxTextChars":9}"""))
                }
                assertEquals("cotTranslation/translate", endpoint)
                assertEquals(Json.parseToJsonElement(
                    """{"request":{"text":"alpha","targetLanguage":"zh","provider":"a","sessionId":"s"}}"""), args)
                return DshRpcResult.Ok(JsonPrimitive("甲"))
            }
        }
        val translator = ReasoningTranslator(host, "s", "zh-Hans", { live }, {})
        val limits = checkNotNull(translator.limits())
        assertEquals(9, limits.max)
        assertEquals("甲", translator.translate(limits, "alpha"))
        live = false
        try { translator.translate(limits, "beta"); fail() } catch (_: CancellationException) { }
        assertEquals(2, calls)
    }

    @Test fun missingTranslationEndpointIsAbsentRatherThanAFailure(): Unit = runBlocking {
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                throw DshHttpException(404, "missing")
        }
        assertNull(ReasoningTranslator(host, "s", "zh-Hans", { true }, {}).limits())
    }

    @Test fun translationServerFailureStillPropagates(): Unit = runBlocking {
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no link")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult =
                throw DshHttpException(500, "failed")
        }
        try {
            ReasoningTranslator(host, "s", "zh-Hans", { true }, {}).limits()
            fail()
        } catch (error: DshHttpException) {
            assertEquals(500, error.statusCode)
        }
    }
}
