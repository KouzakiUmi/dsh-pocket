package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PocketPluginsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun profile(vararg entries: Pair<String, String>) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { out ->
            for ((path, data) in entries) {
                out.putNextEntry(ZipEntry(path))
                out.write(data.toByteArray())
                out.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    @Test fun safeStartDoesNotInitializeTheRegularProfile() {
        val root = temp.newFolder()
        assertFalse(PocketPlugins.installIfNew(root, safe = true) { error("opened in recovery") })
        assertFalse(File(root, "root/.dsh").exists())
    }

    @Test fun regularStartSeedsOnceAndRespectsChangesAndRemoval() {
        val root = temp.newFolder()
        val web = File(root, "root/.dsh/profiles/web")
        assertTrue(PocketPlugins.installIfNew(root, safe = false) {
            profile("package.json" to "original", "node_modules/test/index.js" to "code")
        })
        val plugin = File(web, "node_modules/test/index.js")
        assertEquals("code", plugin.readText())
        val manifest = File(web, "package.json")
        assertEquals("original", manifest.readText())
        manifest.writeText("disabled")
        assertTrue(plugin.delete())
        assertFalse(PocketPlugins.installIfNew(root, safe = false) { error("reseeded") })
        assertEquals("disabled", manifest.readText())
        assertFalse(plugin.exists())
    }

    @Test fun importedPatchWithoutAManifestIsAlsoPreserved() {
        val root = temp.newFolder()
        val web = File(root, "root/.dsh/profiles/web")
        assertTrue(web.mkdirs())
        val patch = File(web, "cordis.patch.yml")
        patch.writeText("custom")
        assertFalse(PocketPlugins.installIfNew(root, safe = false) { error("opened over a profile") })
        assertEquals("custom", patch.readText())
        assertFalse(File(web, "package.json").exists())
    }

    @Test fun invalidZipDoesNotPublishAPartialProfile() {
        val root = temp.newFolder()
        assertThrows(IllegalArgumentException::class.java) {
            PocketPlugins.installIfNew(root, safe = false) {
                profile("package.json" to "original", "../escape" to "bad")
            }
        }
        val home = File(root, "root/.dsh")
        assertEquals(listOf("profiles"), home.list()!!.toList())
        assertFalse(File(home, "profiles/web").exists())
        assertTrue(PocketPlugins.installIfNew(root, safe = false) { profile("package.json" to "retry") })
    }

    @Test fun existingUserLinksAreNotFollowed() {
        val root = temp.newFolder()
        val home = File(root, "root/.dsh")
        assertTrue(home.mkdirs())
        val elsewhere = temp.newFolder()
        try {
            Files.createSymbolicLink(File(home, "profiles").toPath(), elsewhere.toPath())
        } catch (error: java.nio.file.FileSystemException) {
            org.junit.Assume.assumeNoException(error)
        }
        assertFalse(PocketPlugins.installIfNew(root, safe = false) { error("followed a symlink") })
        assertFalse(File(elsewhere, "web").exists())
    }
}
