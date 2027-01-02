// SPDX-FileCopyrightText: 2026 DSH Remote contributors
// SPDX-License-Identifier: MIT
// Adapted from packages/dsh_remote. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.relay

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

internal class MemorySecrets : SecretStore {
    val records = ConcurrentHashMap<String, String>()
    override suspend fun contains(key: String) = key in records.keys
    override suspend fun read(key: String): String? = records[key]
    override suspend fun readAll(): Map<String, String> = records.toMap()
    override suspend fun write(key: String, value: String) { records[key] = value }
    override suspend fun delete(key: String) { records.remove(key) }
    override suspend fun deleteAll() = error("Must not clear other namespaces")
}

internal fun fixedPhone(): RelayIdentity {
    val proof = fixture("pairing/proof_v1.json").obj()
    return RelayIdentity(
        Device(proof.str("sessionId"), "Phone", "client", "dsh-app-android", proof.str("devicePublicKey")),
        proof.str("devicePrivateKey"),
    )
}

internal fun tokenPair(access: String = "fixture-access-token", nearExpiry: Boolean = false) = buildJsonObject {
    put("accessToken", access)
    put("refreshToken", "fixture-refresh-token")
    put("accessTokenExpiresAt", System.currentTimeMillis() + if (nearExpiry) 30_000 else 300_000)
    put("refreshTokenExpiresAt", System.currentTimeMillis() + 600_000)
}

internal fun MockWebServer.reply(json: JsonObject) = enqueue(MockResponse().setBody(json.toString()))

internal fun seed(origin: String, secrets: MemorySecrets, phone: RelayIdentity, nearExpiry: Boolean = false): String {
    val prefix = "remote.dsh_remote.v1." + sha256(origin.encodeToByteArray()).take(24)
    secrets.records["$prefix.identity"] = phone.record().toString()
    secrets.records["$prefix.credentials"] = buildJsonObject {
        put("v", 1)
        put("deviceId", phone.device.id)
        put("account", "fixture-user")
        put("provider", "password")
        tokenPair(nearExpiry = nearExpiry).forEach { (key, value) -> put(key, value) }
    }.toString()
    return prefix
}

class RelayAccountTest {
    @Test fun serverAndScannerRejectRedirectsCredentialsAndAmbiguousOrigins() {
        assertEquals("https://example.org", serverOrigin("EXAMPLE.org:443/"))
        assertEquals("http://[::1]:8080", serverOrigin("http://[::1]:8080"))
        for (url in listOf("http://example.org", "https://user@example.org", "https://example.org/x/..",
            "https://example.org?next=1", "https://example.org#ticket", "http://127.0.0.1.evil.net")) {
            assertTrue(url, runCatching { serverOrigin(url) }.isFailure)
        }
        val ticket = fixedPhone().device.key
        val qr = "https://example.org/pair#v1.$ticket"
        assertEquals("https://example.org", PairingScan.parse(qr).server)
        for (invalid in listOf("$qr=", qr.replace("pair#", "pair?redirect=1#"),
            qr.replace("https:", "http:"), qr.replace("example.org", "me@example.org"), "a".repeat(4097))) {
            assertTrue(runCatching { PairingScan.parse(invalid) }.isFailure)
        }
        assertTrue(runCatching { authPath("/api/v1/auth/%2e%2e/devices") }.isFailure)
        assertTrue(runCatching { sameOriginPage("https://s.test", "https://s.test.evil.test/auth") }.isFailure)
        assertTrue(runCatching { verifyDataUrl("ws://public.test/relay", "https://s.test") }.isFailure)
    }

    @Test fun rotationIsSharedAndLogoutRetainsPinnedKeys() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val secrets = MemorySecrets()
            val prefix = seed(api.origin, secrets, fixedPhone(), nearExpiry = true)
            secrets.records["$prefix.pins"] = """{"v":1,"hosts":{}}"""
            val first = RelayAccount(api, secrets, "2.3.23")
            val second = RelayAccount(api, secrets, "2.3.23")
            assertEquals("fixture-user", first.restore()?.account)
            assertNull(RelayAccount(RelayServer("https://other.test"), secrets, "2.3.23").restore())
            server.reply(tokenPair("new-access-credential"))
            val calls = listOf(first, second).map { async { it.accessToken() } }
            assertEquals(listOf("new-access-credential", "new-access-credential"), calls.awaitAll())
            assertEquals(1, server.requestCount)
            val rotation = server.takeRequest()
            assertEquals("/api/v1/auth/refresh", rotation.path)
            assertFalse(rotation.path.orEmpty().contains("fixture-refresh-token"))
            server.enqueue(MockResponse().setResponseCode(204))
            var forgotten = 0
            first.logout {
                assertEquals(setOf("$prefix.pins"), secrets.records.keys)
                forgotten++
            }
            val logout = server.takeRequest()
            assertEquals("DELETE", logout.method)
            assertEquals("Bearer new-access-credential", logout.getHeader("Authorization"))
            assertEquals(setOf("$prefix.pins"), secrets.records.keys)
            assertFalse(second.current)
            assertTrue(runCatching { second.logout { forgotten++ } }.isFailure)
            assertEquals(1, forgotten)
            assertTrue(runCatching { second.accessToken() }.isFailure)
        }
    }

    @Test fun staleDescriptorIsNeverTrustedOrSentToAControlSocket() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val secrets = MemorySecrets()
            val prefix = seed(api.origin, secrets, fixedPhone())
            val account = RelayAccount(api, secrets, "2.3.23")
            val initial = fixture("pairing/proof_v1.json").obj().str("serverPublicKey")
            fun descriptor(key: String) = buildJsonObject {
                Device("host", "Computer", "host", "linux", key).descriptor().forEach { (k, v) -> put(k, v) }
                put("membershipId", "mine")
                put("online", true)
            }
            server.reply(descriptor(initial))
            server.reply(descriptor(fixedPhone().device.key))
            val displayed = account.inspect("host")
            assertTrue(runCatching { account.approve(displayed) }.isFailure)
            assertFalse(secrets.contains("$prefix.pins"))
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun pairingSendsVerifiedProfileIdAndCommitsOnlyOnCompletion() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val secrets = MemorySecrets()
            val phone = fixedPhone()
            val proofFixture = fixture("pairing/proof_v1.json").obj()
            val proofKey = proofFixture.str("serverPublicKey")
            val noise = fixture("noise-ik.json").obj().getValue("vectors").jsonArray.first().obj()
            val key = noise["staticKeys"].obj()["responder"].obj().str("publicKey")
            val host = Device("computer-id", "Computer", "host", "linux", key)
            val prefix = seed(api.origin, secrets, phone)
            val account = RelayAccount(api, secrets, "2.3.23")
            val expires = System.currentTimeMillis() + 180_000
            server.reply(buildJsonObject {
                putJsonArray("items") { }
                putJsonObject("capabilities") {
                    put("devicePairing", "dsh-pairing-v1")
                    put("devicePairingQr", "fragment-ticket-v1")
                }
            })
            val session = buildJsonObject {
                put("v", 1)
                put("sessionId", proofFixture.str("sessionId"))
                put("host", host.descriptor())
                put("serverPublicKey", proofKey)
                put("scanSecret", phone.device.key)
                put("expiresAt", expires)
            }
            server.reply(session)
            val scan = PairingScan.parse("${api.origin}/pair#v1.${phone.device.key}")
            val offer = scan.resolve(api)
            server.reply(buildJsonObject {
                put("state", "claimed")
                put("verificationCode", "00123456")
                put("expiresAt", expires)
            })
            server.reply(buildJsonObject {
                put("v", 1)
                put("sessionId", offer.id)
                put("state", "completed")
                put("host", host.descriptor())
                put("mobile", phone.device.descriptor())
                putJsonObject("credentials") {
                    put("account", "fixture-user")
                    put("accountKind", "standard")
                    put("device", phone.device.descriptor())
                    put("inboundOnly", false)
                    put("pairingRestricted", false)
                    put("tokens", tokenPair("paired-access-token"))
                }
            })
            account.pair(offer, { "profile-id" }, {
                assertEquals("00123456", it.code)
                assertFalse(secrets.contains("$prefix.pins"))
            }, pollMs = 1)
            assertEquals("fixture-user", account.restore()?.account)
            assertEquals("paired-access-token", account.accessToken())
            val pins = wireObject(secrets.read("$prefix.pins")!!)
            assertEquals(key, pins["hosts"].obj()[host.id].obj().str("identityKey"))
            assertEquals(4, server.requestCount)
            server.takeRequest()
            val resolve = server.takeRequest()
            assertEquals("/api/v1/device-pairing/resolve", resolve.path)
            val claim = server.takeRequest()
            val raw = claim.body.readUtf8()
            val body = wireObject(raw)
            assertEquals(setOf("scanSecret", "device", "deepseekUserId"), body.keys)
            assertEquals("profile-id", body.str("deepseekUserId"))
            assertFalse(raw.contains(phone.privateKey))
            assertNull(claim.getHeader("Authorization"))
            val derived = pairingProofKey(io.github.kouzakiumi.dsh_pocket.noise.fromBase64Url(phone.privateKey),
                proofKey, offer.id, "mobile")
            assertEquals(proof(derived, offer.path("claim"), raw), claim.getHeader("X-DSH-Pairing-Proof"))
        }
    }

    @Test fun localProfileRequiresAnAuthenticatedLoopbackAndExposesOnlyId() = runBlocking {
        var count = 0
        val local = object : DshCarrier {
            override val kind = "http"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                count++
                return DshRpcResult.Ok(when (endpoint) {
                    "account/getState" -> wireObject("""{"status":"credential-stored"}""")
                    "account/getProfile" -> wireObject("""{"status":"ready","value":{"id":"profile","name":"hidden"}}""")
                    else -> error(endpoint)
                })
            }
        }
        val invalid = PairingAccount(local, "https://remote.test", "1", "en")
        assertTrue(runCatching { invalid.profile() }.isFailure)
        assertEquals(0, count)
        assertEquals("profile", PairingAccount(local, "http://127.0.0.1:8111", "1", "en").profile())
        assertEquals(2, count)
    }
    @Test fun passwordRegistrationPersistsOnlyRotatingDeviceCredentials() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val secrets = MemorySecrets()
            val phone = fixedPhone()
            val prefix = seed(api.origin, secrets, phone)
            secrets.delete("$prefix.credentials")
            val account = RelayAccount(api, secrets, "2.3.23")
            server.reply(buildJsonObject {
                put("account", "test@example.invalid")
                put("token", "one-time-account-token")
            })
            server.reply(tokenPair())
            account.login(" test@example.invalid ", "never-persist-password")
            assertEquals("test@example.invalid", account.restore()?.account)
            assertTrue(secrets.records.values.none {
                it.contains("one-time-account-token") || it.contains("never-persist-password")
            })
            val login = server.takeRequest()
            assertEquals("/api/v1/auth/login", login.path)
            assertNull(login.getHeader("Authorization"))
            val register = server.takeRequest()
            assertEquals("/api/v1/devices/register", register.path)
            assertEquals("Bearer one-time-account-token", register.getHeader("Authorization"))
            val device = wireObject(register.body.readUtf8())["device"].obj()
            assertEquals(phone.device.key, device.str("identityKey"))
            assertFalse(device.containsKey("privateKey"))
            assertEquals("password", account.restore()?.provider)
        }
    }

    @Test fun oauthRejectsCrossOriginAndCancelPreventsPublication() = runBlocking {
        MockWebServer().use { server ->
            val api = RelayServer(server.url("/").toString())
            val secrets = MemorySecrets()
            val account = RelayAccount(api, secrets, "2.3.23")
            val provider = OAuthProvider("test", "Test", "/api/v1/auth/oauth/qr/start?provider=test")
            fun start(base: String) = buildJsonObject {
                put("qrId", "fixture-qr-for-login-attempt")
                put("scanUrl", "$base/authorize")
                put("expiresIn", 60)
            }
            server.reply(start("https://other.test"))
            var opened = false
            assertTrue(runCatching { account.signIn(provider) { opened = true } }.isFailure)
            assertFalse(opened)
            server.reply(start(api.origin))
            val waiting = CompletableDeferred<String>()
            val task = launch {
                account.signIn(provider) { url ->
                    waiting.complete(url)
                    awaitCancellation()
                }
            }
            assertEquals(api.origin + "/authorize", withTimeout(3000L) { waiting.await() })
            task.cancelAndJoin()
            assertTrue(secrets.records.isEmpty())
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun pairingAccountProfileRetriesStartupRpcErrorsWithoutRetryingAuthRefusals() = runBlocking {
        var stateCalls = 0
        val startupCarrier = object : DshCarrier {
            override val kind = "http"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult = when (endpoint) {
                "account/getState" -> if (++stateCalls == 1) {
                    DshRpcResult.Error(DshRemoteException("gateway/not-ready", "starting"))
                } else {
                    DshRpcResult.Ok(wireObject("""{"status":"credential-stored"}"""))
                }
                "account/getProfile" -> DshRpcResult.Ok(wireObject("""{"status":"ready","value":{"id":"profile"}}"""))
                else -> error(endpoint)
            }
        }
        val id = withContext(HostReadDelay { }) {
            PairingAccount(startupCarrier, "http://127.0.0.1:8111", "1", "en").profile()
        }
        assertEquals("profile", id)
        assertEquals(2, stateCalls)

        var deniedCalls = 0
        val deniedCarrier = object : DshCarrier {
            override val kind = "http"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                deniedCalls++
                return DshRpcResult.Error(DshRemoteException("account/denied", "denied"))
            }
        }
        val error = withContext(HostReadDelay { }) {
            runCatching {
                PairingAccount(deniedCarrier, "http://127.0.0.1:8111", "1", "en").profile()
            }.exceptionOrNull()
        }
        assertEquals("LOCAL_REQUIRED", (error as? RelayFailure)?.code)
        assertEquals(1, deniedCalls)
    }
}
