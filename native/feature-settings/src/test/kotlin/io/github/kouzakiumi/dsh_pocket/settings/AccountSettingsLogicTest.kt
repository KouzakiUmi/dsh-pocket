package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

private class LocalAccountCarrier(source: PresetTestCarrier) : DshCarrier by source {
    override val kind = "http"
}

class AccountSettingsLogicTest {
    @Test fun profileRetainsAnHttpsAvatarButNeverDisplaysAnUnmaskedContact() = runBlocking {
        var url = "https://images.example.org/picture.png"
        val fake = PresetTestCarrier { endpoint, _ ->
            assertEquals("account/getProfile", endpoint)
            Json.parseToJsonElement("""{"status":"ready","value":{"id":"user","name":"  River ",
                "avatarUrl":"$url","contact":"private@example.org"}}""")
        }
        val api = AccountService(PresetHost(LocalAccountCarrier(fake)) { true }, "http://127.0.0.1:4000", "1", "en")
        val profile = checkNotNull(api.profile())
        assertEquals(url, profile.avatarUrl)
        assertEquals("River", profile.name)
        assertNull(profile.contact)
        assertFalse(profile.toString().contains(url))
        url = "https://user:pass@images.example.org/photo"
        assertNull(checkNotNull(api.profile()).avatarUrl)
    }

    @Test fun privateAndLocalAvatarDestinationsAreRejectedWithoutNetworkRequests() {
        listOf("http://images.example.org/a", "https://localhost/a", "https://127.0.0.1/a",
            "https://[::1]/a", "https://images.example.org:8080/a", "file:///tmp/a",
            "https://cdn.example.org/a#fragment", "https://cdn.example.org/" + "a".repeat(4096))
            .forEach { assertNull(avatarUrl(it)) }
        listOf("127.0.0.1", "10.0.0.1", "192.168.0.2", "100.64.0.1", "169.254.169.254", "::1", "fd00::7")
            .forEach { assertFalse(publicAvatarAddress(java.net.InetAddress.getByName(it))) }
        assertTrue(publicAvatarAddress(java.net.InetAddress.getByName("8.8.8.8")))
    }

    @Test fun balancePrefersCnyAndCombinesOnlyMatchingWalletsBeforeRounding() {
        val balance = balanceReply(200, """{"is_available":false,"balance_infos":[
            {"currency":"USD","total_balance":"8"},
            {"currency":"CNY","total_balance":"0.105","topped_up_balance":"0.1","granted_balance":0.005}
        ]}""").balance!!
        assertEquals("¥0.11", balance.money())
        assertEquals("¥0.10", balance.money(balance.paid!!))
        assertFalse(balance.available)
        assertTrue(BalanceState(balance = balance).showBanner)
        assertFalse(BalanceState(balance = balance, threshold = 0.0).showBanner)
        val wallet = accountWallets(
            Json.parseToJsonElement("""[{"currency":"USD","balance":"57"},{"currency":"CNY","balance":"1.004"}]"""),
            Json.parseToJsonElement("""[{"currency":"CNY","balance":"0.003"}]"""),
        ).balance!!
        assertEquals("¥1.01", wallet.money())
        assertTrue(BalanceState(balance = wallet).showBanner)
        assertFalse(BalanceState(balance = wallet, threshold = 1.0).showBanner)
        assertEquals(BalanceStatus.Invalid, balanceReply(403, "").status)
        assertEquals(BalanceStatus.Unavailable, balanceReply(200, """{"balance_infos":[{"total_balance":"NaN"}]}""").status)
        assertEquals(BALANCE_TOP_UP, accountLink(BALANCE_TOP_UP, "top_up"))
    }

    @Test fun balanceKeepsLastGoodKeyResultOfflineAndForgetsItOnInvalidCredentials() {
        val amounts = mutableListOf<Double>()
        var now = 0L
        var checks = 0
        var key: String? = "first"
        val balance = BalanceController(CoroutineScope(Dispatchers.Unconfined), { true }, { key },
            { BalanceReply(BalanceStatus.NoKey) }, { 10.0 }, { amounts += it }, { now }) {
            when (++checks) {
                1 -> balanceReply(200, """{"balance_infos":[{"currency":"USD","total_balance":5}]}""")
                2 -> BalanceReply(BalanceStatus.Unavailable)
                else -> BalanceReply(BalanceStatus.Invalid)
            }
        }
        balance.refresh()
        assertTrue(balance.state.showBanner)
        assertEquals("\$10", balance.state.thresholdText(balance.state.threshold))
        balance.dismiss()
        now += 59_999L
        balance.refresh()
        assertEquals(1, checks)
        assertFalse(balance.state.showBanner)
        balance.setThreshold(5.0)
        assertFalse(balance.state.showBanner)
        balance.setThreshold(20.0)
        now++
        balance.refresh()
        assertEquals(2, checks)
        assertTrue(balance.state.showBanner)
        balance.setThreshold(0.0)
        assertFalse(balance.state.showBanner)
        assertEquals(listOf(5.0, 20.0, 0.0), amounts)
        key = "second"
        balance.refresh()
        assertNull(balance.state.balance)
        assertEquals(BalanceStatus.Invalid, balance.state.status)
        key = null
        balance.refresh()
        assertEquals(BalanceStatus.NoKey, balance.state.status)
        assertEquals(3, checks)
    }

    @Test fun disabledRemindersSkipBothWalletsWithoutThrottlingManualReads() {
        for (key in listOf(null, "sample")) {
            var reads = 0
            var accounts = 0
            var keys = 0
            var now = 0L
            val reply = balanceReply(200, """{"balance_infos":[{"currency":"CNY","total_balance":1}]}""")
            val balance = BalanceController(CoroutineScope(Dispatchers.Unconfined), { true }, { reads++; key },
                { accounts++; reply }, { 0.0 }, {}, { now }) { keys++; reply }
            balance.refresh(BalanceRead.Reminder)
            assertEquals(0, reads)
            assertEquals(0, accounts + keys)
            balance.refresh()
            assertEquals(if (key == null) 1 else 0, accounts)
            assertEquals(if (key == null) 0 else 1, keys)
            assertFalse(balance.state.showBanner)
            now += 60_000L
            balance.refresh(BalanceRead.Reminder)
            assertEquals(1, accounts + keys)
            balance.setThreshold(5.0)
            balance.refresh(BalanceRead.Reminder)
            assertEquals(2, accounts + keys)
            assertTrue(balance.state.showBanner)
        }
    }

    @Test fun manualBalanceCanJoinAColdReminderAndTurningOffDuringKeyReadPreventsDispatch() {
        val threshold = CompletableDeferred<Double>()
        val key = CompletableDeferred<String>()
        var calls = 0
        var now = 0L
        val balance = BalanceController(CoroutineScope(Dispatchers.Unconfined), { true },
            { if (now == 0L) "first" else key.await() }, { error("unexpected account") },
            { threshold.await() }, {}, { now }) { calls++; BalanceReply(BalanceStatus.Invalid) }
        balance.refresh(BalanceRead.Reminder)
        balance.refresh()
        threshold.complete(0.0)
        assertEquals(1, calls)
        balance.setThreshold(5.0)
        now += 60_000L
        balance.refresh(BalanceRead.Reminder)
        balance.setThreshold(0.0)
        key.complete("second")
        assertEquals(1, calls)
        balance.refresh(BalanceRead.AccountKey)
        assertEquals(2, calls)
    }

    @Test fun concurrentReadersShareOneRequestAndIgnoreRepliesForReplacedKeysAndHosts() {
        val replies = listOf(CompletableDeferred<BalanceReply>(), CompletableDeferred<BalanceReply>())
        var active = true
        var key = "old"
        var calls = 0
        val balance = BalanceController(CoroutineScope(Dispatchers.Unconfined), { active }, { key },
            { error("unexpected account call") }, { null }, {}, { 0L }) { replies[calls++].await() }
        balance.refresh()
        balance.refresh()
        assertEquals(1, calls)
        key = "new"
        val result = balanceReply(200, """{"balance_infos":[{"currency":"CNY","total_balance":1}]}""")
        replies.first().complete(result)
        assertEquals(2, calls)
        assertNull(balance.state.balance)
        active = false
        replies.last().complete(result)
        assertNull(balance.state.balance)
        balance.retire()
    }

    @Test fun rootOfficialAndApiKeyRoutesNeverQuerySubscriptionUsage() = runBlocking {
        var ref = "CUSTOM_KEY"
        val remote = PresetTestCarrier { endpoint, args ->
            when (endpoint) {
                "settings/describe" -> Json.parseToJsonElement("""{"namespaces":[{"ns":"llm-pi-ai",
                    "value":{"providers":{"anthropic":{"apiKeyEnv":"$ref"}}}}]}""")
                "appAuth/usage" -> {
                    assertEquals(JsonPrimitive("anthropic"), args["provider"])
                    Json.parseToJsonElement("""{"provider":"anthropic","status":"ok","windows":[
                        {"id":"primary","usedPercent":45,"windowSeconds":18000,"resetAt":"2025-02-01T05:00:00Z"},
                        {"id":"secondary","usedPercent":0.1,"windowSeconds":604800},
                        {"id":"seven_day_sonnet","usedPercent":1}]}""")
                }
                else -> error(endpoint)
            }
        }
        var active = true
        val host = PresetHost(remote) { active }
        assertEquals(QuotaStatus.Balance, readChatQuota(host, "anthropic", true).status)
        assertEquals(QuotaStatus.Hidden, readChatQuota(host, "openai-siwc", false).status)
        assertTrue(remote.calls.isEmpty())
        assertEquals(QuotaStatus.Balance, readChatQuota(host, "anthropic", false).status)
        assertEquals(listOf("settings/describe"), remote.calls)
        ref = ""
        val s = L10n.forTag("en")
        val ready = readChatQuota(host, "anthropic", false)
        assertEquals(listOf(s.activityQuotaFiveHour, s.activityQuotaSevenDay, s.activityQuotaSevenDaySonnet),
            ready.windows.map { it.label(s) })
        assertNotNull(ready.windows.first().reset)
        remote.blocked += "appAuth/usage"
        assertEquals(QuotaStatus.Unsupported, readChatQuota(host, "anthropic", false).status)
        active = false
        assertEquals(QuotaStatus.Unavailable, readChatQuota(host, "anthropic", false).status)
        assertEquals(1, remote.calls.count { it == "appAuth/usage" })
    }

    @Test fun quotaRejectsWrongProvidersInvalidWindowsAndStaleResults() {
        fun reply(fields: String) = quotaReply("openai-codex",
            Json.parseToJsonElement("""{"provider":"openai-codex",$fields}"""))
        assertEquals(QuotaStatus.Auth, reply(""""status":"unavailable","reason":"auth_required"""").status)
        assertEquals(QuotaStatus.SignedOut, reply(""""status":"not_signed_in"""").status)
        assertEquals(QuotaStatus.Unavailable, quotaReply("anthropic",
            Json.parseToJsonElement("""{"provider":"other","status":"unsupported"}""")).status)
        for (bad in listOf("101", "-1", "null", "\"23\"")) {
            val result = reply(""""status":"ok","windows":[{"id":"a","usedPercent":4},{"id":"b","usedPercent":$bad}]""")
            assertEquals(QuotaStatus.Unavailable, result.status)
            assertTrue(result.windows.isEmpty())
        }
    }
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
