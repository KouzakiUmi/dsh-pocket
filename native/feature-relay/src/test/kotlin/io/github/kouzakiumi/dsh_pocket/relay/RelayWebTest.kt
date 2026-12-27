// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote/test/dsh_web_test.dart. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RelayWebTest {
    private val root = "https://custom.tunnels.example/"
    private val token = "g".repeat(43)
    private val now = 1_790_000_000_000L
    private val capabilities = setOf(REMOTE_V3, "dsh.web.v1")
    private val closed = RpcReply(buildJsonObject { put("closed", true) })
    private fun grant(
        url: String = root, browser: String = token, expiry: JsonElement = JsonPrimitive(now + 30_000L),
    ) = buildJsonObject {
        put("url", url)
        put("browserGrant", browser)
        put("expiresAt", expiry)
    }
    private fun parse(data: JsonObject) = RelayWebGrant.parse(data, { now }) { true }

    @Test fun singleUseSameOriginFormAndNoGrantInText() {
        for (url in listOf(root, "https://team.eu.example:8443/", "https://[2001:db8::1]:9443/")) {
            val lease = parse(grant(url))
            assertEquals(url, lease.root)
            assertEquals(url + "__remote/session-bootstrap", lease.bootstrap)
            assertFalse(lease.toString().contains(token))
            assertTrue(lease.allows(url + "__remote/session"))
            assertTrue(lease.allows(url + "path?p=1#fragment"))
            assertFalse(lease.allows(url.replace("https://", "https://user@")))
            assertFalse(lease.allows(url.replace("https://", "http://")))
            assertFalse(lease.allows("https://evil.test/"))
            val page = lease.takeExchangePage()
            assertTrue(page.contains("""<form method="post" action="/__remote/session">"""))
            assertTrue(page.contains("""name="browserGrant" value="$token""""))
            assertTrue(page.contains("form-action 'self'"))
            assertTrue(page.contains("document.forms[0].submit()"))
            assertEquals("GRANT_CONSUMED", assertThrows(RelayWebError::class.java) { lease.takeExchangePage() }.code)
        }
        val defaultPort = parse(grant("https://custom.tunnels.example:443"))
        assertEquals(root, defaultPort.root)
        assertTrue(defaultPort.allows("https://CUSTOM.tunnels.example:443/"))
        assertFalse(defaultPort.allows("https://custom.tunnels.example:9443/"))
        assertFalse(defaultPort.allows("https://custom.tunnels.example.evil.test/"))
        assertFalse(defaultPort.allows("javascript:void(0)"))
    }

    @Test fun wireRootAndGrantAreCheckedBeforeNormalizationOrDisplay() {
        for (url in listOf("http://host/", "https:///", "https://host:0/", "https://host:65536/",
            "https://host:/", "https://host/../", "https://host..example/", "https://@host/",
            "https://user@host/", "https://host/?", "https://host/#", "https://host/x",
            "https://-host/", "https://host_.test/", "file:///etc/passwd")) {
            assertEquals("UNTRUSTED_WEB_URL", assertThrows(RelayWebError::class.java) { parse(grant(url)) }.code)
        }
        for (value in listOf("", token.take(42), token + "a", token.take(42) + "\"")) {
            assertEquals("INVALID_WEB_RESPONSE", assertThrows(RelayWebError::class.java) {
                parse(grant(browser = value))
            }.code)
        }
        for (expiry in listOf(JsonNull, JsonPrimitive(now.toString()), JsonPrimitive(now.toDouble()))) {
            assertEquals("INVALID_WEB_RESPONSE", assertThrows(RelayWebError::class.java) {
                parse(grant(expiry = expiry))
            }.code)
        }
        assertEquals("GRANT_EXPIRED", assertThrows(RelayWebError::class.java) {
            parse(grant(expiry = JsonPrimitive(now - 60_000L)))
        }.code)
        var clock = now + 80_000L
        val lease = RelayWebGrant.parse(grant(), { clock }) { true }
        clock += 10_000
        assertEquals("GRANT_EXPIRED", assertThrows(RelayWebError::class.java) { lease.takeExchangePage() }.code)
        assertEquals("GRANT_CONSUMED", assertThrows(RelayWebError::class.java) { lease.takeExchangePage() }.code)
    }

    @Test fun noCapabilitiesStaleOwnersAndLostLoginNeverRedialOrRedeem() = runBlocking {
        val rpc = FakeRpc { _, _ -> RpcReply(grant()) }
        var connected = true
        val web = RelayWebService(rpc, capabilities, { connected }, { now })
        val unsupported = RelayWebService(rpc, emptySet(), { true }, { now })
        assertFalse(unsupported.supported)
        assertTrue(runCatching { unsupported.withLease({ true }) {} }.isFailure)
        assertTrue(runCatching { web.withLease({ false }) {} }.isFailure)
        assertTrue(rpc.calls.isEmpty())
        web.withLease({ true }) { grant ->
            connected = false
            assertEquals("CONNECTION_NOT_FOUND", assertThrows(RelayWebError::class.java) {
                grant.takeExchangePage()
            }.code)
        }
        assertFalse(web.connected)
        assertTrue(runCatching { web.withLease({ true }) {} }.isFailure)
        assertEquals(listOf("dsh.web.open" to EMPTY), rpc.calls)
    }

    @Test fun reopenWaitsForPreviousCloseEvenWhenPageWasPoppedDuringOpening() = runBlocking {
        val closing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var first = true
        val rpc = FakeRpc { method, _ ->
            if (method == "dsh.web.close") {
                closing.complete(Unit)
                release.await()
                closed
            } else {
                if (first) {
                    first = false
                    awaitCancellation()
                }
                RpcReply(grant(expiry = JsonPrimitive(System.currentTimeMillis() + 30_000L)))
            }
        }
        val carrier = RelayCarrier(rpc, capabilities, null)
        try {
            val page = launch(start = CoroutineStart.UNDISPATCHED) {
                requireNotNull(RelayWebService.from(carrier)).withLease({ true }) { fail() }
            }
            page.cancel()
            withTimeout(5000) { closing.await() }
            val next = launch(start = CoroutineStart.UNDISPATCHED) {
                requireNotNull(RelayWebService.from(carrier)).withLease({ true }) { it.takeExchangePage() }
            }
            assertEquals(listOf("dsh.web.open", "dsh.web.close"), rpc.calls.map { it.first })
            release.complete(Unit)
            joinAll(page, next)
            assertEquals(listOf("dsh.web.open", "dsh.web.close", "dsh.web.open", "dsh.web.close"),
                rpc.calls.map { it.first })
            assertTrue(rpc.calls.all { it.second.isEmpty() })
        } finally { release.complete(Unit); carrier.close() }
    }

    @Test fun failedOpenNeverReplaysAndDiscardsTheGrantOnExit() = runBlocking {
        val rpc = FakeRpc { method, _ ->
            if (method == "dsh.web.open") throw DshRemoteException("RATE_LIMITED", "hidden")
            closed
        }
        val web = RelayWebService(rpc, capabilities, { true }, { now })
        val error = runCatching { web.withLease({ true }) { fail() } }.exceptionOrNull()
        assertEquals("RATE_LIMITED", (error as RelayWebError).code)
        assertEquals(listOf("dsh.web.open", "dsh.web.close"), rpc.calls.map { it.first })
        val success = FakeRpc { method, _ -> if (method == "dsh.web.open") RpcReply(grant()) else closed }
        lateinit var retired: RelayWebGrant
        RelayWebService(success, capabilities, { true }, { now }).withLease({ true }) { retired = it }
        assertEquals("GRANT_CONSUMED", assertThrows(RelayWebError::class.java) { retired.takeExchangePage() }.code)
    }
}
