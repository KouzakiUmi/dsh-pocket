package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshTransportException
import io.github.kouzakiumi.dsh_pocket.settings.share.decodeShare
import io.github.kouzakiumi.dsh_pocket.settings.share.marketShareCode
import io.github.kouzakiumi.dsh_pocket.settings.share.parseLink
import java.time.Instant
import java.util.Base64
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.*
import org.junit.Test

class MarketEngagementTest {
    @Test fun relayCommandsOnlyUseAllowedPinnedPackagesOrRemovableBundles() {
        val target = MarketTarget("1.2.0", "@scope/name@1.2.0")
        val entry = MarketEntry("@scope/name", "Plugin", "", "", target, false, null, emptyList(),
            null, null, emptyList(), true)
        fun command(candidate: MarketEntry) = PluginChange(null, candidate).computerCommand()
        assertEquals("dsh plugin --profile web add @scope/name@1.2.0", command(entry))
        assertNull(command(entry.copy(target = target.copy(spec = "other@1.2.0"))))
        assertNull(command(entry.copy(target = target.copy(spec = "@scope/name@1.2.0\nsecond"))))
        assertNull(command(entry.copy(withdrawn = listOf("1.2.0"))))
        assertNull(command(entry.copy(needsApp = "9.9.9")))
        val spec = "git+https://example.test/demo.git#" + "a".repeat(40) + "&path:/packages/demo"
        assertEquals("dsh plugin --profile web add '$spec'", command(entry.copy(target = target.copy(spec = spec))))
        val bundle = PluginBundle(name = "plugin", installed = true, removable = true)
        assertEquals("dsh plugin --profile web remove plugin", PluginChange(bundle, null).computerCommand())
        assertNull(PluginChange(bundle.copy(name = "bad name"), null).computerCommand())
        assertNull(PluginChange(bundle.copy(removable = false), null).computerCommand())
    }

    private val epoch = Instant.ofEpochSecond(1_700_000_000)

    @Test fun countsAndFiltersMatchBothDirectoriesAndKeepOfficialPins() {
        assertEquals("999", formatMarketCount(999, "zh"))
        assertEquals("1.2k", formatMarketCount(1200, "en"))
        assertEquals("1.5w", formatMarketCount(15000, "zh-Hans"))
        assertEquals("15k", formatMarketCount(15000, "en"))
        assertEquals("12w", formatMarketCount(120000, "zh"))
        assertEquals("1.2M", formatMarketCount(1200000, "en"))
        val index = Json.parseToJsonElement("""{"format":1,"metadata":{
            "categories":{"tools":{"title":{"zh":"工具","en":"Tools"}}},
            "labels":{"npm":{"title":"npm"},"editor":{"title":{"zh":"编辑","en":"Editor"}}}
        },"plugins":[{"name":"package","metadata":{"category":"tools","labels":["npm","editor"]},
            "versions":[{"version":"1.0.0","publishTimestamp":30,"source":{"type":"npm"}}]}]}""").jsonObject
        val sidecar = Json.parseToJsonElement("""{"schema":1,"plugins":{
            "package":{"tier":"community","version":"1.0.0","dshGo":{"adapted":true},
            "risk":{"level":"low","flags":[]}}}}""").jsonObject
        val pin = parseMarket(index, sidecar, "en", "2.3.25").single()
        val code = marketShareCode(pin)
        val communityEntry = pin.copy(listed = false)
        val webLink = checkNotNull(marketShareLink(communityEntry, code))
        val link = checkNotNull(parseLink(webLink))
        assertNull(marketShareLink(communityEntry, "x".repeat(1801)))
        val matrix = shareQrMatrix(webLink)
        assertTrue(matrix.width == matrix.height && matrix.width >= 21)
        val strings = L10n.forTag("en")
        assertEquals(strings.pluginsPluginShareTitle, decodeShare(checkNotNull(link.code), strings, link).title)
        assertTrue(runCatching { marketShareCode(pin.copy(target = MarketTarget("1.0.0", "file:/data/db"))) }.isFailure)
        val web = pin.copy(name = "web", webOnly = true)
        val older = pin.copy(name = "older", target = pin.target.copy(published = 10))
        val incoming = listOf(older, pin.copy(target = MarketTarget("2.0.0", "package@2.0.0")), web)
        val rows = mergeMarket(incoming, listOf(pin))
        assertEquals(listOf(older, pin, web), rows)
        assertTrue(mergeMarket(incoming, null).none { it.allowsInstall(null) })
        val filter = MarketFilter(tags = setOf("editor"))
        val stats = mapOf("package" to MarketCounts(20, 3, 5), "older" to MarketCounts(30, 1, 5))
        val community = filter.apply(rows, false, "编辑 tools", stats)
        assertEquals(listOf("Editor"), community.tags.map { it.text })
        assertEquals(listOf(older, pin), community.entries)
        assertEquals(1, community.hidden)
        assertEquals(rows, filter.copy(category = "tools").apply(rows, false, "", stats).entries)
        assertEquals(rows, filter.copy(section = MarketSection.Adapted).apply(rows, true, "", stats).entries)
        assertEquals(listOf(pin, older), filter.copy(order = MarketOrder.Trending).apply(rows, false, "", stats).entries)
        assertEquals(listOf(pin, web, older), filter.copy(order = MarketOrder.Newest).apply(rows, true, "", stats).entries)
    }

    private class Secrets : SecretStore {
        var stored: String? = null
        override suspend fun read(key: String): String? {
            assertEquals("market.voter.identity.v1", key)
            return stored
        }
        override suspend fun write(key: String, value: String) {
            assertEquals("market.voter.identity.v1", key)
            assertNull(stored)
            stored = value
        }
        override suspend fun contains(key: String) = read(key) != null
        override suspend fun delete(key: String): Unit = error("unrelated")
        override suspend fun deleteAll(): Unit = error("unrelated")
        override suspend fun readAll(): Map<String, String> = error("unrelated")
    }

    @Test fun publicCountsOverlayUntilANewerSnapshot() {
        val stats = parseMarketStats("""{"schema":1,"plugins":{"x":{"d":3,"l":-1,"t":21,"r":{"fun":2,"unknown":4}},"cold":{}}}""")
        assertEquals(MarketCounts(3, 0, 21, mapOf("fun" to 2L)), stats["x"])
        assertFalse(stats.getValue("cold").hasCounts)
        val totals = MarketTotals()
        totals.confirm("x", epoch, MarketCounts(5, 2), like = true)
        assertEquals(MarketCounts(5, 2, 21, mapOf("fun" to 2L)), totals.resolve(MarketSnapshot(epoch, stats))["x"])
        totals.confirm("x", epoch, MarketCounts(reactions = mapOf("useful" to 1L)), like = false)
        assertEquals(MarketCounts(5, 2, 21, mapOf("useful" to 1L)), totals.resolve(MarketSnapshot(null, stats))["x"])
        assertEquals(stats, totals.resolve(MarketSnapshot(epoch.plusSeconds(1), stats)))
        assertTrue(runCatching { parseMarketStats("""{"schema":2}""") }.isFailure)
    }

    @Test fun flutterCacheAndThirdReactionGuardArePreserved() {
        val choices = parseMarketChoices("""{"v":1,"likes":["plugin:x","other"],"reactions":{
            "plugin:x":["useful","bad","stable","useful","cute"],"plugin:y":["fun"]}}""")
        assertEquals(MarketChoice(true, listOf("useful", "stable")), choices["plugin:x"])
        assertEquals(choices, parseMarketChoices(encodeMarketChoices(choices)))
        val initial = MarketVote(choices.getValue("plugin:x"), MarketCounts())
        assertNull(initial.toggle("cute"))
        val removed = checkNotNull(initial.toggle("useful"))
        assertEquals(listOf("stable"), removed.choice.tags)
        assertEquals(0L, removed.toggle(null)?.counts?.likes)
        assertEquals(1L, removed.toggle("cute")?.counts?.reactions?.get("cute"))
    }

    @Test fun signedPutsReuseTheVoterAndRespectServerConfirmationAndRateLimits(): Unit = runBlocking {
        val sent = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            sent.add(request)
            val body = when (sent.size) {
                1 -> """{"target":"plugin:x","liked":true,"likes":4,"downloads":8}"""
                2 -> """{"target":"plugin:x","tags":["useful"],"reactions":{"useful":7}}"""
                3 -> """{"target":"plugin:y","liked":false}"""
                else -> "{}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
                .code(if (sent.size == 4) 429 else 200).body(body.toResponseBody()).build()
        }.build()
        val secrets = Secrets()
        val votes = MarketVotes(secrets, client) { epoch }
        val initial = MarketVote(MarketChoice(), MarketCounts())
        val liked = votes.send("x", checkNotNull(initial.toggle(null)), like = true)
        assertEquals(MarketCounts(8, 4), liked.counts)
        val reacted = votes.send("x", checkNotNull(liked.toggle("stable")), like = false)
        assertEquals(listOf("useful"), reacted.choice.tags)
        assertEquals(7L, reacted.counts.reactions["useful"])
        assertTrue(runCatching { votes.send("x", initial, true) }.isFailure)
        assertTrue(runCatching { votes.send("x", initial, true) }.exceptionOrNull() is MarketRateLimited)
        assertEquals(1, sent.map { it.header("X-Market-Key") }.distinct().size)
        for (request in sent) {
            assertEquals("PUT", request.method)
            assertEquals("go.chimneys.ai", request.url.host)
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertEquals("1700000000", request.header("X-Market-Time"))
            val path = request.url.encodedPath
            assertTrue(path == "/api/market/v1/like" || path == "/api/market/v1/reactions")
            val buffer = Buffer()
            checkNotNull(request.body).writeTo(buffer)
            val digest = buffer.snapshot().sha256().hex()
            val signed = "dsh.market.req.v1\nPUT\n$path\n1700000000\n$digest".toByteArray()
            val publicKey = Base64.getUrlDecoder().decode(checkNotNull(request.header("X-Market-Key")))
            val signature = Base64.getUrlDecoder().decode(checkNotNull(request.header("X-Market-Sig")))
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            verifier.update(signed, 0, signed.size)
            assertTrue(verifier.verifySignature(signature))
        }
        secrets.stored = """{"ed25519":"invalid"}"""
        assertTrue(runCatching { votes.send("x", initial, true) }.isFailure)
        assertEquals(4, sent.size)
        assertEquals("""{"ed25519":"invalid"}""", secrets.stored)
    }

    @Test fun pluginChangeReportsSequentialStagesAcrossVerifyCheckRemoveInstallAndWait(): Unit = runBlocking {
        val before = PluginBundle(
            name = "@scope/demo", installed = true, version = "1.0.0",
            removable = true, availability = "profile",
        )
        val entry = MarketEntry(
            name = "@scope/demo", title = "Demo", summary = "", search = "",
            target = MarketTarget("2.0.0", "@scope/demo@2.0.0"),
            webOnly = false, risk = "low", flags = emptyList(),
            integrity = "sha512-expected", needsApp = null,
            withdrawn = emptyList(), sourceReady = true,
        )
        val inventoryJson = """[{"name":"@scope/demo","installed":true,"version":"1.0.0","removable":true,"availability":"profile"}]"""
        val carrier = object : DshCarrier {
            override val kind = "local"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult = when (endpoint) {
                "pluginManager/listBundles" -> DshRpcResult.Ok(Json.parseToJsonElement(inventoryJson))
                CarrierPluginSettingsGateway.EP_REMOVE -> DshRpcResult.Ok(Json.parseToJsonElement("""{"application":"applied"}"""))
                CarrierPluginSettingsGateway.EP_INSTALL -> throw DshTransportException("lost reply")
                "pluginManager/waitForInstall" -> DshRpcResult.Ok(Json.parseToJsonElement("""{"application":"applied"}"""))
                else -> error("unexpected endpoint: $endpoint")
            }
        }
        val gateway = CarrierPluginSettingsGateway(carrier)
        val stages = mutableListOf<PluginChangeStage>()
        val result = PluginChange(before, entry).apply(
            gateway = gateway,
            approved = emptyList(),
            requestId = "req-1",
            integrity = { _, _ -> "sha512-expected" },
            onStage = { stages += it },
        )
        assertTrue(result.succeeded)
        assertEquals(
            listOf(
                PluginChangeStage.Verifying,
                PluginChangeStage.Checking,
                PluginChangeStage.RemovingOld,
                PluginChangeStage.Installing,
                PluginChangeStage.Waiting,
            ),
            stages,
        )

        val removeStages = mutableListOf<PluginChangeStage>()
        val removed = PluginChange(before, null).apply(
            gateway = gateway,
            approved = emptyList(),
            requestId = "req-2",
            onStage = { removeStages += it },
        )
        assertTrue(removed.succeeded)
        assertEquals(listOf(PluginChangeStage.Checking, PluginChangeStage.RemovingOld), removeStages)

        val strings = L10n.forTag("en")
        assertEquals(strings.statePluginCancelling, strings.pluginChangeStageMessage(PluginChangeStage.Installing, false, true))
        assertEquals(strings.stateLoading, strings.pluginChangeStageMessage(PluginChangeStage.Checking, true, false))
        assertEquals(strings.statePluginRemoving, strings.pluginChangeStageMessage(PluginChangeStage.RemovingOld, true, false))
        assertEquals(strings.marketVerifying, strings.pluginChangeStageMessage(PluginChangeStage.Verifying, false, false))
        assertEquals(strings.stateLoading, strings.pluginChangeStageMessage(PluginChangeStage.Checking, false, false))
        assertEquals(strings.statePluginRemoving, strings.pluginChangeStageMessage(PluginChangeStage.RemovingOld, false, false))
        assertEquals(strings.statePluginInstalling, strings.pluginChangeStageMessage(PluginChangeStage.Installing, false, false))
        assertEquals(strings.statePluginResultPending, strings.pluginChangeStageMessage(PluginChangeStage.Waiting, false, false))
        assertEquals(strings.pluginsInstalling, strings.pluginChangeStageMessage(null, false, false))
    }

    @Test fun marketReadmeUrlAndSanitizationEnforceHttpsAndStripImagesAndEmptySentinel(): Unit = runBlocking {
        val npm = MarketEntry(
            name = "demo-plugin", title = "Demo", summary = "", search = "",
            target = MarketTarget("1.0.0", "demo-plugin@1.0.0"),
            webOnly = false, risk = "low", flags = emptyList(),
            integrity = null, needsApp = null, withdrawn = emptyList(), sourceReady = true,
        )
        assertEquals("https://registry.npmjs.org/demo-plugin", marketReadmeUrl(npm))
        assertEquals(
            "https://registry.npmjs.org/%40scope%2Fdemo",
            marketReadmeUrl(npm.copy(name = "@scope/demo", target = MarketTarget("1.0.0", "@scope/demo@1.0.0"))),
        )
        assertEquals(
            "https://npm.example.org/demo-plugin",
            marketReadmeUrl(npm.copy(target = npm.target.copy(registry = "https://npm.example.org/"))),
        )
        assertNull(marketReadmeUrl(npm.copy(target = MarketTarget("1.0.0", "git+https://example.org/repo.git#" + "a".repeat(40)))))
        assertNull(marketReadmeUrl(npm.copy(name = "Invalid Name")))
        assertNull(marketReadmeUrl(npm.copy(target = npm.target.copy(registry = "http://registry.npmjs.org"))))

        assertNull(extractMarketReadme(Json.parseToJsonElement("""{"readme":"ERROR: No README data found!"}""").jsonObject))
        assertNull(extractMarketReadme(Json.parseToJsonElement("""{"readme":"   "}""").jsonObject))
        assertEquals(
            "# Title\n\n[alt](https://example.org/a.png)",
            extractMarketReadme(Json.parseToJsonElement("""{"readme":"  # Title\n\n![alt](https://example.org/a.png)  "}""").jsonObject),
        )
        val highSurrogate = "\uD83D"
        val lowSurrogate = "\uDE00"
        val longWithEmoji = "a".repeat(MAX_MARKET_README_CHARS - 1) + highSurrogate + lowSurrogate + "tail"
        val truncated = sanitizeMarketMarkdown(longWithEmoji)
        assertEquals("a".repeat(MAX_MARKET_README_CHARS - 1) + "\n\n…", truncated)

        var fetchedUrl: String? = null
        val loaded = loadMarketReadme(npm) { url ->
            fetchedUrl = url
            Json.parseToJsonElement("""{"readme":"Hello ![pic](https://example.org/p.png)"}""").jsonObject
        }
        assertEquals("https://registry.npmjs.org/demo-plugin", fetchedUrl)
        assertEquals("Hello [pic](https://example.org/p.png)", loaded)
    }
}
