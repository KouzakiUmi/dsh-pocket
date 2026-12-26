package io.github.kouzakiumi.dsh_pocket.shell

import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PocketReleaseTest {
    @get:Rule val folder = TemporaryFolder()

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
