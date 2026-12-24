package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Alpha4BundledSkillsTest {
    @get:Rule val temp = TemporaryFolder()

    private val launch = "dsh web --patch /etc/dsh-app/dsh-web.patch.yml --host 127.0.0.1"
    private fun file(root: File, path: String) = File(root, path.trimStart('/')).also { it.parentFile.mkdirs() }

    @Test fun customContentOfTheFactorySizeAndStaleDerivedOverlayArePreserved() {
        val root = temp.newFolder()
        val office = file(root, Alpha4BundledSkills.OFFICE).apply { writeText("x".repeat(1174)) }
        val host = file(root, Alpha4BundledSkills.HOST_PATCH).apply { writeText("x".repeat(11287)) }
        file(root, Alpha4BundledSkills.GENERATED_HOST_PATCH).writeText("old generated copy")
        assertEquals(launch, Alpha4BundledSkills.prepare(root, launch, "0.2.3-alpha.4") { error("custom Office asset replaced") })
        assertEquals("x".repeat(1174), office.readText())
        assertEquals("x".repeat(11287), host.readText())
    }

    @Test fun missingFactoryFilesLeaveLaunchArgumentsUntouched() {
        val root = temp.newFolder()
        assertEquals(launch, Alpha4BundledSkills.prepare(root, launch, "0.2.3-alpha.4") { error("asset unexpectedly requested") })
        assertFalse(File(root, Alpha4BundledSkills.GENERATED_HOST_PATCH.removePrefix("/")).exists())
    }

    @Test fun newerCoreUpdatesFactoryOfficeButKeepsItsOwnLaunchOverlayAndUserWorkspace() {
        val root = temp.newFolder()
        val office = file(root, Alpha4BundledSkills.OFFICE)
        val stock = checkNotNull(javaClass.getResource("/office-factory-skill.md"))
            .readText().replace("\r\n", "\n")
        office.writeText(stock)
        val userProfile = file(root, "root/.dsh/profiles/web/cordis.yml").apply { writeText("user profile") }
        val session = file(root, "root/workspace/existing/session.json").apply { writeText("existing session") }
        val host = file(root, Alpha4BundledSkills.HOST_PATCH).apply { writeText("new engine host preset") }
        val replacement = "mobile guidance".toByteArray()
        assertEquals(launch, Alpha4BundledSkills.prepare(root, launch, "0.3.0-alpha.1") { replacement })
        assertArrayEquals(replacement, office.readBytes())
        assertEquals(launch, Alpha4BundledSkills.prepare(root, launch, "0.3.0-alpha.1") { error("asset reapplied") })
        assertEquals("new engine host preset", host.readText())
        assertFalse(File(root, Alpha4BundledSkills.GENERATED_HOST_PATCH.trimStart('/')).exists())
        assertEquals("user profile", userProfile.readText())
        assertEquals("existing session", session.readText())
    }

    // Extract these two paths from the source APK's runtime/rootfs tar to run the factory regression.
    @Test fun installedFactoryFilesApplyOnceAndKeepTheOriginalHostOverlay() {
        val source = System.getenv("DSH_ALPHA4_STOCK_ROOT")
        assumeTrue("Set DSH_ALPHA4_STOCK_ROOT to the extracted alpha4 guest", source != null)
        val root = temp.newFolder()
        val office = file(root, Alpha4BundledSkills.OFFICE)
        val host = file(root, Alpha4BundledSkills.HOST_PATCH)
        File(source, Alpha4BundledSkills.OFFICE).copyTo(office)
        File(source, Alpha4BundledSkills.HOST_PATCH.removePrefix("/")).copyTo(host)
        val original = host.readBytes()
        // An inherited /etc can still contain the alpha4 factory overlay after an engine upgrade.
        val newerRoot = temp.newFolder()
        val inherited = file(newerRoot, Alpha4BundledSkills.HOST_PATCH).apply { writeBytes(original) }
        assertEquals(launch, Alpha4BundledSkills.prepare(newerRoot, launch, "0.3.0-alpha.1") { error("missing office") })
        assertArrayEquals(original, inherited.readBytes())
        assertFalse(File(newerRoot, Alpha4BundledSkills.GENERATED_HOST_PATCH.trimStart('/')).exists())
        val updated = File("src/main/assets/alpha4/office/SKILL.md").readBytes()
        val replaced = launch.replace(Alpha4BundledSkills.HOST_PATCH, Alpha4BundledSkills.GENERATED_HOST_PATCH)
        assertEquals(replaced, Alpha4BundledSkills.prepare(root, launch, "0.2.3-alpha.4") { updated })
        assertArrayEquals(updated, office.readBytes())
        assertArrayEquals(original, host.readBytes())
        val derived = File(root, Alpha4BundledSkills.GENERATED_HOST_PATCH.removePrefix("/")).readText()
        assertEquals(1, Regex("customSkillDirs:").findAll(derived).count())
        val insertion = Regex("            config:\n              customSkillDirs:\n                - !!js [^\n]+\n")
        assertEquals(original.toString(Charsets.UTF_8), derived.replace(insertion, ""))
        assertEquals(replaced, Alpha4BundledSkills.prepare(root, launch, "0.2.3-alpha.4") { error("updated file overwritten") })
        assertArrayEquals(original, host.readBytes())
        // Optional output for the independent Cordis/provider integration test.
        System.getenv("DSH_ALPHA4_TEST_GUEST")?.let { destination ->
            val guest = File(destination)
            require(guest.mkdirs()) { "DSH_ALPHA4_TEST_GUEST must name a new fixture directory" }
            for (path in listOf(Alpha4BundledSkills.OFFICE, Alpha4BundledSkills.HOST_PATCH, Alpha4BundledSkills.GENERATED_HOST_PATCH)) {
                File(root, path.trimStart('/')).copyTo(file(guest, path))
            }
        }
    }
}
