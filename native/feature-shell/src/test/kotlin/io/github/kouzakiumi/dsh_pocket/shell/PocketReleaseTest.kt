package io.github.kouzakiumi.dsh_pocket.shell

import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PocketReleaseTest {
    @get:Rule val folder = TemporaryFolder()

    private val offer = PocketRelease("v2.3.26+52", "2.3.26", 52, "## 中文\r\n说明\r\n### English\r\nNotes",
        UpdateAsset("dsh-pocket-2.3.26-arm64.apk", "af".repeat(32), 88))

    private val installed = InstalledPocket("2.3.25", 51)
    private fun stable() = JSONObject("""{"draft":false,"prerelease":false,"tag_name":"v2.3.26+52","assets":[
        {"name":"dsh-pocket-2.3.26-arm64.apk","size":88,"digest":"sha256:${offer.apk.digest}",
         "browser_download_url":"$RELEASES/download/v2.3.26%2B52/dsh-pocket-2.3.26-arm64.apk"}]}""")

    @Test fun upgradedHomeWithoutWelcomeFlagChecksOnlyIfEnabledAndDue() {
        val state = PocketUpdateStatus(loaded = true, auto = true, current = installed)
        val keys = mutableListOf<String>()
        assertTrue(state.automaticDue(100) { keys += it; null })
        assertEquals(listOf("update_public_apk_${POCKET_REPO}_last_checked",
            "update_public_apk_${POCKET_REPO}_last_attempt"), keys)
        assertFalse(state.automaticDue(100) { 90L })
        for (paused in listOf(state.copy(loaded = false), state.copy(auto = false), state.copy(checking = true),
            state.copy(saving = true), state.copy(task = UpdateTask.Downloading))) {
            assertFalse(paused.automaticDue(100) { error("Should not read timestamps") })
        }
    }

    @Test fun networkTimeoutAndQuotaUseTheExactPublicSnapshotWithinOneDeadline(): Unit = runBlocking {
        val failures = listOf<() -> Unit>(
            { throw SocketTimeoutException() }, { throw IOException() },
            { requireUpdateResponse(503, null, false) }, { requireUpdateResponse(429, null, false) },
            { requireUpdateResponse(403, "0", false) }, { requireUpdateResponse(403, null, true) },
        )
        for (fail in failures) {
            var now = 0L
            val calls = mutableListOf<String>()
            val found = latestPocketRelease(installed, metadata = { url, timeout ->
                calls += url
                if (calls.size == 1) fail()
                assertEquals(5_000L, timeout)
                stable()
            }, stableLocation = { timeout ->
                assertEquals(8_000L, timeout)
                now += 3_000
                "$RELEASES/tag/v2.3.26%2B52"
            }, elapsedMillis = { now })
            assertEquals(offer.copy(notes = ""), found?.first)
            assertEquals(listOf("https://api.github.com/repos/$POCKET_REPO/releases/latest",
                "$RELEASES/download/metadata-v2.3.26+52/pocket-release.json"), calls)
        }
    }

    @Test fun rejectedMalformedAndCancelledChecksCannotConsultASecondSource(): Unit = runBlocking {
        var redirects = 0
        val rejected = listOf<() -> JSONObject>(
            { requireUpdateResponse(403, "1", false); stable() },
            { requireUpdateResponse(404, null, false); stable() },
            { throw CancellationException() }, { JSONObject() },
            { stable().put("draft", true) },
            { stable().apply { getJSONArray("assets").getJSONObject(0).put("digest", "invalid") } },
        )
        for (read in rejected) {
            assertTrue(runCatching {
                latestPocketRelease(installed, { _, _ -> read() }, { redirects++; "$RELEASES/tag/v2.3.26+52" })
            }.isFailure)
        }
        assertEquals(0, redirects)
    }

    @Test fun redirectOnlyConfirmsInstalledBuildAndCannotAuthorizeMismatchedOrLateAssets(): Unit = runBlocking {
        suspend fun fallback(location: String, delay: Long = 0): Pair<PocketRelease, String?>? {
            var time = 100L
            return latestPocketRelease(installed, { url, _ ->
                if (url.startsWith("https://api.github.com/")) throw SocketTimeoutException()
                stable()
            }, { time += delay; location }, { time })
        }
        assertNull(fallback("$RELEASES/tag/v2.3.25+51"))
        assertTrue(runCatching { fallback("https://example.test/tag/v2.3.26+52") }.isFailure)
        assertTrue(runCatching { fallback("$RELEASES/tag/v2.3.26+53") }.isFailure)
        assertTrue(runCatching { fallback("$RELEASES/tag/v2.3.26+52", 8_001) }.isFailure)
    }

    @Test fun cacheReadsFlutterManifestsWithTheSameAssetAndVersionRestrictions() {
        val date = "2026-01-01T13:00:00Z"
        val raw = offer.cacheRecord(date)
        assertEquals(offer to date, cachedUpdate(raw))
        assertEquals("说明", updateNotes(offer.notes, "zh-Hans"))
        assertEquals("Notes", updateNotes(offer.notes, "ja"))
        assertEquals("说明", updateNotes("### 中文\n说明", "fr"))
        assertEquals("full notes", updateNotes("full notes", "zh"))
        assertTrue(InstalledPocket("2.3.25", 51).accepts(offer))
        assertFalse(InstalledPocket("2.3.25", 52).accepts(offer))
        assertFalse(InstalledPocket("2.3.27", 51).accepts(offer))
        val invalid = JSONObject(raw)
        invalid.getJSONObject("assets").getJSONObject("arm64").put("url", "https://example.test/app.apk")
        assertTrue(runCatching { cachedUpdate(invalid.toString()) }.isFailure)
        assertTrue(runCatching { cachedUpdate(raw.replace(offer.apk.digest, "bad")) }.isFailure)
    }

    @Test fun automaticPromptsAreThrottledAndSkipOnlyTheExactBuild() {
        val hour = 3600000L
        assertFalse(updateDue(25 * hour, 2 * hour, null))
        assertFalse(updateDue(25 * hour, null, 22 * hour))
        assertTrue(updateDue(25 * hour, hour, 21 * hour))
        val state = PocketUpdateStatus(offer = offer)
        assertTrue(state.mayPrompt)
        assertFalse(state.copy(skipped = "2.3.26+52").mayPrompt)
        assertTrue(state.copy(skipped = "2.3.26+51").mayPrompt)
        assertFalse(state.copy(auto = false).mayPrompt)
        assertFalse(state.copy(checkFailed = true).mayPrompt)
        assertFalse(state.copy(task = UpdateTask.Installing).mayPrompt)
        assertFalse(state.copy(receipt = UpdateReceipt("unknown")).mayPrompt)
        assertEquals(33L, state.copy(received = 1, total = 3).percent)
        assertNull(state.copy(received = 1, total = 0).percent)
        val stopped = state.copy(task = UpdateTask.Downloading, received = 19, total = 80).cancelled()
        assertEquals(UpdateTask.Idle, stopped.task)
        assertNull(stopped.percent)
        assertSame(offer, stopped.offer)
        assertEquals(offer.apk.size, updateSpace(offer.apk.size, false) - updateSpace(offer.apk.size, true))
    }

    @Test fun refreshDoesNotLoseAReadyFileOrReuseItWithDifferentBytes() {
        val file = folder.newFile()
        val ready = PocketUpdateStatus(offer = offer, task = UpdateTask.Ready, ready = file)
        assertSame(file, ready.checked(offer.copy(notes = "edited"), null).ready)
        assertSame(file, ready.copy(checkFailed = true).ready)
        val changed = ready.checked(offer.copy(apk = offer.apk.copy(digest = "01".repeat(32))), null)
        assertEquals(UpdateTask.Idle, changed.task)
        assertNull(changed.ready)
        assertNull(ready.checked(null, null).ready)
        assertSame(file, ready.installResult("aborted").ready)
        assertEquals(UpdateIssue.Cancelled, ready.installResult("aborted").issue)
        assertEquals(UpdateTask.Ready, ready.installResult("handedOff").task)
        val permission = ready.installResult("needsPermission")
        assertEquals(UpdateTask.Permission, permission.task)
        assertTrue(permission.canContinuePermission(offer))
        assertFalse(permission.canContinuePermission(null))
        assertFalse(permission.canContinuePermission(offer.copy()))
        assertFalse(permission.copy(route = UpdateRoute.Adb).canContinuePermission(offer))
        assertFalse(permission.copy(ready = null).canContinuePermission(offer))
        assertFalse(permission.copy(receipt = UpdateReceipt("unknown")).canContinuePermission(offer))
        assertEquals(UpdateIssue.Space, ready.installResult("storage").issue)
        assertEquals(UpdateIssue.Blocked, ready.installResult("blocked").issue)
        assertTrue(ready.installResult("signature").issue!!.browserOnly)
        assertTrue(ready.installResult("failure", "notNewer").issue!!.browserOnly)
        assertNull(ready.installResult("invalid").ready)
        assertNull(ready.installResult("failure", "hashMismatch").ready)
        assertNull(ready.installResult("failure", "packageMismatch").ready)
    }

    @Test fun anUnknownReceiptOrWrongInstalledCodeNeverConfirmsSuccess() {
        val app = InstalledPocket("2.3.26", 52)
        fun read(state: String, target: Long) = UpdateReceipt.read(mapOf("state" to state,
            "versionCode" to target, "canAcknowledge" to true), app)
        assertTrue(read("installed", 52).verified)
        assertTrue(read("installed", 51).unresolved)
        assertTrue(read("superseded", 51).verified)
        assertTrue(read("superseded", 52).unresolved)
        assertTrue(read("unknown", 52).canEnd)
        assertFalse(read("pending", 52).canEnd)
        assertTrue(read("success", 52).unresolved)
        val waiting = read("unknown", 52)
        assertSame(waiting, waiting.refreshed(UpdateReceipt(), acknowledged = false))
        assertTrue(read("pending", 52).refreshed(UpdateReceipt(), acknowledged = true).unresolved)
        assertFalse(waiting.refreshed(UpdateReceipt(), acknowledged = true).unresolved)
    }

    @Test fun portAndIdentityAreBoundToTheirOwnRoute() {
        val routes = UpdateRoutes(shizuku = true, granted = true, uid = 2000, paired = true)
        assertTrue(routes.accepts(UpdateRoute.System, ""))
        assertFalse(routes.accepts(UpdateRoute.System, "5555"))
        assertTrue(routes.accepts(UpdateRoute.Shizuku, ""))
        assertFalse(routes.copy(uid = 0).accepts(UpdateRoute.Shizuku, ""))
        assertTrue(routes.accepts(UpdateRoute.Adb, ""))
        assertTrue(routes.accepts(UpdateRoute.Adb, "65535"))
        for (port in listOf("0", "65536", "-1", " 22", "a")) assertFalse(routes.accepts(UpdateRoute.Adb, port))
        assertFalse(routes.copy(paired = false).accepts(UpdateRoute.Adb, "5555"))
    }

    @Test fun stableAssetBindsThePatchToAnExactBuildAndContent(): Unit = runBlocking {
        val old = folder.newFile().apply { writeText("before") }
        val apk = folder.newFile().apply { writeText("better") }
        val digest = apk.updateDigest()
        val url = "$RELEASES/download/v1.9.2%2B12/dsh-pocket-1.9.2-arm64.apk"
        val data = JSONObject("""{"draft":false,"prerelease":false,"tag_name":"v1.9.2+12","assets":[
            {"name":"dsh-pocket-1.9.2-arm64.apk","size":6,"digest":"sha256:$digest","browser_download_url":"$url"}]}""")
        val offer = PocketRelease.parse(data)
        assertTrue(offer.newer("1.9.2", 11))
        assertFalse(offer.newer("2.0.0", 10))
        data.getJSONArray("assets").getJSONObject(0).put("browser_download_url", url.replace("%2B12", "+13"))
        assertThrows(IllegalArgumentException::class.java) { PocketRelease.parse(data) }

        fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        val patch = folder.newFile()
        DataOutputStream(patch.outputStream()).use {
            it.writeBytes("DSHDLT01"); it.write(hash(old)); it.write(hash(apk)); it.writeLong(6)
            it.writeByte(1); it.writeLong(0); it.writeLong(2)
            it.writeByte(2); it.writeLong(4); it.writeBytes("tter"); it.writeByte(0)
        }
        val out = folder.newFile()
        rebuildApk(old, old.updateDigest(), patch, out, offer.apk)
        assertEquals("better", out.readText())
        old.writeText("wrong")
        assertTrue(runCatching { rebuildApk(old, old.updateDigest(), patch, out, offer.apk) }.isFailure)
        assertFalse(out.exists())
    }
}
