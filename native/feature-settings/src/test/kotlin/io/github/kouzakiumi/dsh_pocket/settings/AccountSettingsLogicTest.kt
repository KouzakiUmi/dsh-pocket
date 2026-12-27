package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private class LocalAccountCarrier(source: PresetTestCarrier) : DshCarrier by source {
    override val kind = "http"
}

class AccountSettingsLogicTest {
    @Test fun onlyTheCurrentBrowserAttemptCompletesSetupAndAnExpiredGrantClearsIt() {
        fun state(status: String, phase: String? = null) = AccountView.parse(buildJsonObject {
            put("status", status)
            if (phase != null) putJsonObject("attempt") { put("id", "mine"); put("phase", phase) }
        })
        val done = state("credential-stored", "succeeded")
        assertEquals(true, done.setupResult("mine"))
        assertNull(done.setupResult(null))
        assertNull(done.setupResult("earlier"))
        assertNull(state("credential-stored", "failed").setupResult("mine"))
        assertNull(state("credential-stored").setupResult(null))
        assertEquals(true, state("credential-stored").setupResult("mine"))
        assertEquals(true, state("credential-stored").setupResult(null, directStart = true))
        assertNull(state("signed-out", "waiting-browser").setupResult("mine"))
        for (phase in listOf(null, "failed", "expired", "cancelled")) {
            assertEquals(false, state("signed-out", phase).setupResult("mine"))
        }
    }

    @Test fun snapshotsAndLinksStayOnTheManagedEngineAndOfficialPlatform() {
        val raw = """{"status":"signed-out","attempt":{"phase":"waiting-browser","id":"a",
            "authorizeUrl":"https://platform.deepseek.com/dsh/authorize?authorize_id=a-1"},
            "links":{"usageUrl":"https://platform.deepseek.com/usage","topUpUrl":"https://platform.deepseek.com/top_up"}}"""
        val legacy = AccountView.parse(Json.parseToJsonElement(raw))
        assertEquals("a", legacy.attempt)
        assertNotNull(legacy.authorize)
        assertTrue(AccountView.parse(Json.parseToJsonElement("""{"type":"credentials-changed","state":$raw}""")).changed)
        assertNull(accountOrigin("http://127.0.0.1:3000/?token=secret"))
        assertNull(accountOrigin("http://192.168.1.4:3000"))
        assertNull(accountLink("https://platform.deepseek.com@bad.invalid/usage", "usage"))
        assertNull(accountLink("https://platform.deepseek.com/usage?redirect=elsewhere", "usage"))
        assertNull(accountLink("https://platform.deepseek.com/dsh/authorize?token=x", "authorize"))
    }

    @Test fun separateCurrenciesAreSummedBeforeRounding() {
        val list = Json.parseToJsonElement("""[
            {"currency":"CNY","balance":"1234.005"},{"currency":"CNY","balance":"0.005"},
            {"currency":"USD","balance":"-0.004"},{"currency":"EUR","balance":"1E-16"}]""")
        assertEquals(listOf("¥1,234.01", "\$-0.01", "EUR <0.01"), walletLines(list))
    }

    @Test fun cancellationNamesOneAttemptAndSignOutChecksIdentityAgain() = runBlocking {
        val fake = PresetTestCarrier { endpoint, args ->
            when (endpoint) {
                "account/startSignIn" -> {
                    assertEquals(JsonPrimitive("web"), args["loginSource"])
                    assertEquals(JsonPrimitive("http://127.0.0.1:4000"), args["callbackOrigin"])
                    Json.parseToJsonElement("""{"status":"signed-out","attempt":{"id":"a","phase":"initializing"}}""")
                }
                "account/cancelSignIn" -> {
                    assertEquals(Json.parseToJsonElement("""{"attemptId":"a"}"""), args)
                    // An already-committing attempt may succeed before cancellation settles.
                    Json.parseToJsonElement("""{"status":"credential-stored"}""")
                }
                "account/getState" -> Json.parseToJsonElement("""{"status":"credential-stored"}""")
                "account/getProfile" -> Json.parseToJsonElement("""{"status":"ready","value":{"id":"new"}}""")
                else -> error(endpoint)
            }
        }
        val local = LocalAccountCarrier(fake)
        val origin = "http://127.0.0.1:4000"
        val remote = AccountService(PresetHost(fake) { true }, origin, "1", "en")
        assertTrue(runCatching { remote.start() }.isFailure)
        assertTrue(fake.calls.isEmpty())
        var current = true
        val api = AccountService(PresetHost(local) { current }, origin, "1", "en")
        assertTrue(api.cancel(api.start()).signedIn)
        assertEquals(PresetIssue.Conflict, runCatching { api.signOut("old", false) { true } }.exceptionOrNull()?.presetIssue())
        current = false
        assertEquals(PresetIssue.Changed, runCatching { api.start() }.exceptionOrNull()?.presetIssue())
        assertFalse("account/signOut" in fake.calls)
        assertEquals(1, fake.calls.count { it == "account/startSignIn" })
    }
}
