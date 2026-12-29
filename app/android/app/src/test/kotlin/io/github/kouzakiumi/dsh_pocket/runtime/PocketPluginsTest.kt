package io.github.kouzakiumi.dsh_pocket.runtime

import io.github.kouzakiumi.dsh_pocket.phone.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PocketPluginsTest {
    @get:Rule val temp = TemporaryFolder()

    private fun profileZip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { out ->
            for ((path, data) in entries) {
                out.putNextEntry(ZipEntry(path))
                out.write(data)
                out.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    private fun profile(vararg entries: Pair<String, String>) =
        profileZip(*entries.map { (p, d) -> p to d.toByteArray() }.toTypedArray())

    // ---- fingerprint helpers (spec-conformant, independent of the implementation) ----

    private fun specFingerprint(files: Map<String, ByteArray>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val sorted = files.keys.sortedWith { a, b ->
            val ab = a.toByteArray(Charsets.UTF_8)
            val bb = b.toByteArray(Charsets.UTF_8)
            val n = minOf(ab.size, bb.size)
            var cmp = 0
            for (i in 0 until n) {
                val x = ab[i].toInt() and 0xff
                val y = bb[i].toInt() and 0xff
                if (x != y) { cmp = x - y; break }
            }
            if (cmp != 0) cmp else ab.size - bb.size
        }
        for (path in sorted) {
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
            val content = MessageDigest.getInstance("SHA-256").digest(files.getValue(path))
            digest.update(content.joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII))
            digest.update('\n'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Builds a plugin package's files for [version]; [extra] overrides/adds entries. */
    private fun packageFiles(version: String, extra: Map<String, String> = emptyMap()): Map<String, ByteArray> {
        val base = linkedMapOf(
            "package.json" to "{\"name\":\"pkg\",\"version\":\"$version\"}",
            "index.js" to "// plugin $version\n",
            "LICENSE" to "MIT\n",
        )
        for ((k, v) in extra) base[k] = v
        return base.mapValues { it.value.toByteArray() }
    }

    private val NAMES = listOf("dsh-prompt-zh", "dsh-subusage", "dsh-unified-router", "playwright-core")

    private fun directPins(version: String) = NAMES.filterNot { it == "playwright-core" }.associateWith { version }

    private fun release(
        version: String, legacy: String = "1.0.0", edits: Map<String, String> = emptyMap(),
    ): Triple<ByteArray, ByteArray, Map<String, Map<String, ByteArray>>> {
        val files = NAMES.associateWith { name ->
            packageFiles(version, edits[name]?.let { mapOf("index.js" to it) }.orEmpty())
        }
        fun pins(v: String, current: Boolean = false) = NAMES.associateWith {
            mapOf("version" to v, "sha256" to specFingerprint(if (current) files.getValue(it) else packageFiles(v)))
        }
        val marker = Json.write(mapOf("schema" to 1L, "packages" to pins(version, true), "legacy" to pins(legacy))).toByteArray()
        val entries = mutableListOf(".pocket-managed.json" to marker)
        for ((name, pkg) in files) for ((rel, data) in pkg) entries += "node_modules/$name/$rel" to data
        return Triple(profileZip(*entries.toTypedArray()).readBytes(), marker, files)
    }

    /** A web profile directory populated from archive-style package files. */
    private fun writeInstalled(
        web: File,
        files: Map<String, Map<String, ByteArray>>,
        deps: Map<String, String>,
        marker: ByteArray? = null,
    ) {
        val modules = File(web, "node_modules")
        for ((name, pkgFiles) in files) {
            for ((rel, data) in pkgFiles) {
                val target = File(modules, "$name/$rel")
                target.parentFile!!.mkdirs()
                target.writeBytes(data)
            }
        }
        val depsJson = deps.entries.joinToString(",") { "\"${it.key}\": \"${it.value}\"" }
        File(web, "package.json").writeText("{\n  \"dependencies\": {$depsJson}\n}\n")
        File(web, "cordis.patch.yml").writeText("custom-user-patch\n")
        if (marker != null) File(web, ".pocket-managed.json").writeBytes(marker)
    }

    private fun upgrade(root: File, zip: ByteArray) =
        PocketPlugins.upgrade(root, safe = false, open = { zip.inputStream() }, pid = { 4242 })

    private fun webDir(root: File) = File(root, "root/.dsh/profiles/web")

    private inner class QuotaFixture {
        val router = "dsh-unified-router"
        val version = "0.10.20"
        // Even a legacy baseline matching every byte is not permission to repair an unmarked package.
        val original = release(version, version)
        val replacement = release(version, version, mapOf(router to "patched"))
        val repair = PocketPlugins.RouterQuotaRepair(
            specFingerprint(original.third.getValue(router)), specFingerprint(replacement.third.getValue(router)),
        )
        fun seed() = temp.newFolder().also {
            writeInstalled(webDir(it), original.third, directPins(version), original.second)
        }
        fun deliver(root: File, bytes: ByteArray = replacement.first) =
            PocketPlugins.upgrade(root, false, { bytes.inputStream() }, pid = { 4242 }, quotaRepair = repair)
    }

    // ---- existing seeding tests ----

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

    // ---- upgrade tests ----

    @Test fun safeModeNeverReadsOrWritesTheProfile() {
        val root = temp.newFolder()
        val (_, _, files) = release("2.0.0")
        val web = webDir(root)
        web.mkdirs()
        writeInstalled(web, files, mapOf("dsh-prompt-zh" to "1.0.0"))
        val result = PocketPlugins.upgrade(root, safe = true, open = { error("opened in safe mode") }, pid = { 4242 })
        assertEquals(PocketPlugins.Outcome.SAFE, result.outcome)
        assertFalse(File(web, ".pocket-managed.json").exists())
    }

    @Test fun legacyBaselineProfileIsAdoptedAndUpdated() {
        val (zip, _, _) = release("2.0.0")
        val root = temp.newFolder()
        val web = webDir(root)
        writeInstalled(web, release("1.0.0").third, directPins("1.0.0"))
        val userPlugin = File(web, "node_modules/user-plugin")
        userPlugin.mkdirs()
        File(userPlugin, "index.js").writeText("untouched")

        val result = upgrade(root, zip)
        assertEquals(result.toString(), PocketPlugins.Outcome.UPDATED, result.outcome)

        // New content in place; pins rewritten; the marker published; user files preserved.
        for (name in NAMES) {
            assertTrue("$name", File(web, "node_modules/$name/index.js").readText().contains("2.0.0"))
        }
        val pkgText = File(web, "package.json").readText()
        assertTrue(pkgText, pkgText.contains("\"dsh-prompt-zh\": \"2.0.0\""))
        assertTrue(pkgText.contains("\"dsh-subusage\": \"2.0.0\""))
        assertEquals("custom-user-patch\n", File(web, "cordis.patch.yml").readText())
        assertEquals("untouched", File(userPlugin, "index.js").readText())
        assertTrue(File(web, ".pocket-managed.json").isFile)
        // playwright-core is not a direct dependency: no pin for it appears.
        assertFalse(pkgText.contains("playwright-core"))

        // A second run on the same archive is the fast no-op.
        val again = upgrade(root, zip)
        assertEquals(PocketPlugins.Outcome.CURRENT, again.outcome)
    }

    @Test fun markerManagedProfileUpgradesUsingItsOwnPins() {
        val root = temp.newFolder()
        val web = webDir(root)
        val (_, marker, files) = release("1.5.0")
        writeInstalled(web, files, directPins("1.5.0"), marker)
        val pkg = File(web, "package.json")
        val text = pkg.readText().replaceFirst("{", """{"dsh":{"profile":{"bundles":["dsh-subusage"]}},""")
        pkg.writeText(text)
        assertEquals(PocketPlugins.Outcome.UPDATED, upgrade(root, release("2.0.0").first).outcome)
        assertEquals(text.replace("1.5.0", "2.0.0"), pkg.readText())
    }

    @Test fun manualChangesAndPackageManagerOwnershipSkipTheWholeSet() {
        val changes = listOf<(File) -> Unit>(
            { File(it, "node_modules/dsh-subusage/index.js").writeText("local edits") },
            { File(it, "node_modules/playwright-core").deleteRecursively() },
            { File(it, "pnpm-lock.yaml").writeText("managed") },
            { File(it, "node_modules/.modules.yaml").writeText("managed") },
            { File(it, ".pocket-managed.json").writeText("broken") },
            { File(it, "package.json").apply { writeText(readText().replaceFirst("1.0.0", "9.9.9")) } },
            { File(it, "package.json").apply { writeText(readText().replace("dsh-subusage", "removed")) } },
        )
        val (zip, _, _) = release("2.0.0")
        val (_, marker, files) = release("1.0.0")
        for (managed in listOf(true, false)) for (change in changes) {
            val root = temp.newFolder()
            val web = webDir(root)
            writeInstalled(web, files, directPins("1.0.0"), if (managed) marker else null)
            change(web)
            val before = File(web, "package.json").readText()
            assertEquals(PocketPlugins.Outcome.SKIPPED, upgrade(root, zip).outcome)
            assertEquals(before, File(web, "package.json").readText())
            assertTrue(File(web, "node_modules/dsh-prompt-zh/index.js").readText().contains("1.0.0"))
        }
    }

    @Test fun routerRepairIsExplicitOneWayAndPreservesConfigurationAndSiblingPackages() {
        with(QuotaFixture()) {
            val root = seed()
            val web = webDir(root)
            val profile = File(web, "package.json").readBytes()
            assertEquals(PocketPlugins.Outcome.SKIPPED, upgrade(root, replacement.first).outcome)
            // The real APK must also reject a matching version with unreviewed package hashes.
            assertEquals(PocketPlugins.Outcome.SKIPPED, PocketPlugins.upgrade(root, false, { replacement.first.inputStream() },
                pid = { 4242 }, quotaRepair = PocketPlugins.bundledQuotaRepair).outcome)
            assertEquals(PocketPlugins.Outcome.UPDATED, deliver(root).outcome)
            assertEquals(PocketPlugins.Outcome.CURRENT, deliver(root).outcome)
            assertEquals(PocketPlugins.Outcome.SKIPPED, deliver(root, original.first).outcome)
            assertArrayEquals(profile, File(web, "package.json").readBytes())
            assertEquals("custom-user-patch\n", File(web, "cordis.patch.yml").readText())
            assertArrayEquals(replacement.second, File(web, ".pocket-managed.json").readBytes())
            for ((name, files) in replacement.third) {
                assertEquals(specFingerprint(files), PocketPlugins.fingerprint(File(web, "node_modules/$name")))
            }
        }
    }

    @Test fun routerRepairRejectsUnmanagedEditedOrUnexpectedPackagesAndRechecksAfterStaging() {
        with(QuotaFixture()) {
            val changes = listOf<(File) -> Unit>(
                { File(it, ".pocket-managed.json").delete() },
                { File(it, "pnpm-lock.yaml").writeText("managed") },
                { File(it, "node_modules/$router/index.js").writeText("edited") },
                { File(it, "node_modules/$router/index.js").writeText("patched") },
                { File(it, "node_modules/dsh-subusage/index.js").writeText("edited") },
                { File(it, "package.json").apply { writeText(readText().replace(version, "^$version")) } },
                { File(it, "package.json").apply { writeText(readText().replace("{\"dsh-", "{\"extra\":\"1\",\"dsh-")) } },
            )
            for (change in changes) {
                val root = seed()
                val web = webDir(root)
                change(web)
                val before = PocketPlugins.fingerprint(web)
                assertEquals(PocketPlugins.Outcome.SKIPPED, deliver(root).outcome)
                assertEquals(before, PocketPlugins.fingerprint(web))
            }
            val root = seed()
            val web = webDir(root)
            for (edits in listOf(mapOf(router to "different"), mapOf(router to "patched", "dsh-subusage" to "extra"))) {
                assertEquals(PocketPlugins.Outcome.SKIPPED, deliver(root, release(version, version, edits).first).outcome)
            }
            val bad = profileZip(".pocket-managed.json" to replacement.second).readBytes()
            assertEquals(PocketPlugins.Outcome.FAILED, deliver(root, bad).outcome)
            var opens = 0
            val raced = PocketPlugins.upgrade(root, false, {
                if (++opens == 2) File(web, "node_modules/dsh-subusage/index.js").writeText("changed while staging")
                replacement.first.inputStream()
            }, pid = { 4242 }, quotaRepair = repair)
            assertEquals(PocketPlugins.Outcome.SKIPPED, raced.outcome)
            assertArrayEquals(original.second, File(web, ".pocket-managed.json").readBytes())
            assertEquals(specFingerprint(original.third.getValue(router)), PocketPlugins.fingerprint(File(web, "node_modules/$router")))
        }
    }

    @Test fun interruptedQuotaRepairRestoresMissingSourceOrCommitsOnlyWithTheOriginalBackup() {
        with(QuotaFixture()) {
            for (step in listOf("missing", "swapped", "edited")) {
                val root = seed()
                val web = webDir(root)
                val backup = File(web, ".pocket-plugin-backup").apply { mkdir() }
                File(backup, ".pocket-managed.json").writeBytes(replacement.second)
                val live = File(web, "node_modules/$router")
                Files.move(live.toPath(), File(backup, router).toPath())
                if (step != "missing") {
                    live.mkdir()
                    replacement.third.getValue(router).forEach { (file, bytes) -> File(live, file).writeBytes(bytes) }
                }
                if (step == "edited") {
                    File(backup, "$router/index.js").writeText("keep")
                    assertEquals(PocketPlugins.Outcome.SKIPPED, deliver(root).outcome)
                    assertEquals("keep", File(backup, "$router/index.js").readText())
                    assertArrayEquals(original.second, File(web, ".pocket-managed.json").readBytes())
                } else {
                    val expected = if (step == "missing") PocketPlugins.Outcome.UPDATED else PocketPlugins.Outcome.ADOPTED
                    assertEquals(expected, deliver(root).outcome)
                    assertEquals(repair.target.sha256, PocketPlugins.fingerprint(live))
                    assertFalse(backup.exists())
                    assertEquals(PocketPlugins.Outcome.CURRENT, deliver(root).outcome)
                }
            }
        }
    }

    @Test fun olderApkNeverDowngradesEvenWhenTheManagedMarkerMatchesInstalledFiles() {
        val root = temp.newFolder()
        val (_, marker, files) = release("1.10.0")
        writeInstalled(webDir(root), files, directPins("1.10.0"), marker)
        assertEquals(PocketPlugins.Outcome.SKIPPED, upgrade(root, release("1.9.99").first).outcome)
        assertArrayEquals(marker, File(webDir(root), ".pocket-managed.json").readBytes())
    }

    @Test fun interruptedSwapRestoresMissingPackageAndCompletesTheUpdate() {
        val root = temp.newFolder()
        val web = webDir(root)
        val (zip, marker, files) = release("2.0.0")
        writeInstalled(web, release("1.0.0").third, directPins("1.0.0"))
        val backup = File(web, ".pocket-plugin-backup")
        assertTrue(backup.mkdir())
        File(backup, ".pocket-managed.json").writeBytes(marker)
        for (name in NAMES.take(2)) {
            Files.move(File(web, "node_modules/$name").toPath(), File(backup, name).toPath())
        }
        // One replacement finished; the next was interrupted between renames.
        writeInstalled(web, files.filterKeys { it == NAMES.first() }, directPins("1.0.0"))
        assertEquals(PocketPlugins.Outcome.UPDATED, upgrade(root, zip).outcome)
        assertArrayEquals(marker, File(web, ".pocket-managed.json").readBytes())
        assertFalse(backup.exists())
    }

    @Test fun incompleteProofWithNoSwapDoesNotBlockLaterUpdates() {
        for (truncated in listOf(false, true)) {
            val root = temp.newFolder()
            val web = webDir(root)
            writeInstalled(web, release("1.0.0").third, directPins("1.0.0"))
            val backup = File(web, ".pocket-plugin-backup").apply { mkdir() }
            if (truncated) File(backup, ".pocket-managed.json").writeText("{")
            val zip = release("2.0.0").first
            assertEquals(PocketPlugins.Outcome.UPDATED, upgrade(root, zip).outcome)
            assertFalse(backup.exists())
            assertEquals(PocketPlugins.Outcome.CURRENT, upgrade(root, zip).outcome)
        }
    }

    @Test fun anotherApkCanRecoverPartialSwapButNeverReplaceUserEdits() {
        for (edited in listOf(false, true)) {
            val root = temp.newFolder()
            val web = webDir(root)
            writeInstalled(web, release("1.0.0").third, directPins("1.0.0"))
            val backup = File(web, ".pocket-plugin-backup").apply { mkdir() }
            val (_, proof, files) = release("2.0.0")
            File(backup, ".pocket-managed.json").writeBytes(proof)
            val name = "dsh-subusage"
            Files.move(File(web, "node_modules/$name").toPath(), File(backup, name).toPath())
            writeInstalled(web, files.filterKeys { it == name }, directPins("1.0.0"))
            val file = File(web, "node_modules/$name/index.js")
            if (edited) file.writeText("user")
            val result = upgrade(root, release("3.0.0").first)
            if (edited) {
                assertEquals(PocketPlugins.Outcome.SKIPPED, result.outcome)
                assertEquals("user", file.readText())
                assertTrue(File(backup, name).exists())
            } else {
                assertEquals(PocketPlugins.Outcome.UPDATED, result.outcome)
                assertTrue(file.readText().contains("3.0.0"))
                assertTrue(File(web, "package.json").readText().contains("3.0.0"))
                assertFalse(backup.exists())
            }
        }
    }

    @Test fun interruptedCleanupPreservesUnknownBackupAndFinishesCommit() {
        val root = temp.newFolder()
        val web = webDir(root)
        val (zip, proof, files) = release("2.0.0")
        writeInstalled(web, files, directPins("2.0.0"))
        val backup = File(web, ".pocket-plugin-backup").apply { mkdir() }
        File(backup, ".pocket-managed.json").writeBytes(proof)
        File(backup, "dsh-subusage").mkdir()
        File(backup, "dsh-subusage/partial").writeText("keep")
        assertEquals(PocketPlugins.Outcome.ADOPTED, upgrade(root, zip).outcome)
        assertFalse(backup.exists())
        assertEquals("keep", web.walkTopDown().single { it.name == "partial" }.readText())
        assertEquals(PocketPlugins.Outcome.UPDATED, upgrade(root, release("3.0.0").first).outcome)
    }

    @Test fun pnpmOffersOnlyUnchangedPinsWithoutModifyingTheLockOrSiblings() {
        val root = temp.newFolder()
        val web = webDir(root)
        writeInstalled(web, release("1.0.0").third, directPins("1.0.0") + ("other" to "4.0.0"))
        val zip = release("2.0.0").first
        fun updates() = PocketPlugins.pnpmUpdates(root) { zip.inputStream() }
        assertTrue(updates().isEmpty())
        val lock = File(web, "pnpm-lock.yaml").apply { writeText("lockfileVersion: '9.0'") }
        File(web, "node_modules/.pnpm").mkdir()
        File(web, "node_modules/dsh-subusage/index.js").writeText("local edit")
        val pkg = File(web, "package.json")
        val before = pkg.readText()
        assertEquals(directPins("2.0.0") - "dsh-subusage", updates())
        assertEquals(before, pkg.readText())
        assertEquals("lockfileVersion: '9.0'", lock.readText())
        File(web, ".plugin-manager").mkdir()
        File(web, ".plugin-manager/run.json").writeText("{}")
        assertTrue(updates().isEmpty())
    }

    @Test fun pnpmRecognizesAnEarlierOfferedPinButNotItsEditedCopy() {
        val root = temp.newFolder()
        val history = File(temp.newFolder(), "pins")
        val web = webDir(root)
        val seed = release("1.0.0")
        writeInstalled(web, seed.third, directPins("1.0.0"), seed.second)
        File(web, "pnpm-lock.yaml").writeText("lockfileVersion: '9.0'")
        fun updates(v: String) = PocketPlugins.pnpmUpdates(root, history) { release(v).first.inputStream() }
        assertEquals(directPins("2.0.0"), updates("2.0.0"))
        writeInstalled(web, release("2.0.0").third, directPins("2.0.0"))
        assertTrue(updates("2.0.0").isEmpty())
        assertEquals(directPins("3.0.0"), updates("3.0.0"))
        File(web, "node_modules/dsh-prompt-zh/index.js").appendText("edit")
        assertEquals(directPins("3.0.0") - "dsh-prompt-zh", updates("3.0.0"))
    }

    @Test fun pnpmOnlyRecordsTheRegistryFingerprintWhenOfferingAnOlderProfileTheRepairedVersion() {
        with(QuotaFixture()) {
            val root = temp.newFolder()
            val history = File(temp.newFolder(), "pins")
            val web = webDir(root)
            val old = release("0.10.19")
            writeInstalled(web, old.third, directPins("0.10.19"), old.second)
            File(web, "pnpm-lock.yaml").writeText("managed")
            val published = PocketPlugins.bundledQuotaRepair
            val marker = replacement.second.decodeToString().replace(repair.target.sha256, published.target.sha256)
            val initial = PocketPlugins.fingerprint(web)
            fun offers() = PocketPlugins.pnpmUpdates(root, history) { profile(".pocket-managed.json" to marker) }
            assertEquals(version, offers()[router])
            assertEquals(initial, PocketPlugins.fingerprint(web))
            assertTrue("$router $version ${published.source.sha256}" in history.readLines())
            assertFalse(history.readText().contains(published.target.sha256))
            writeInstalled(web, original.third, directPins(version), original.second)
            assertTrue(offers().isEmpty())
        }
    }

    @Test fun incompleteArchiveCannotPublishAnyReplacement() {
        val root = temp.newFolder()
        val web = webDir(root)
        val (_, marker, _) = release("2.0.0")
        writeInstalled(web, release("1.0.0").third, directPins("1.0.0"))
        val bad = profileZip(".pocket-managed.json" to marker).readBytes()
        assertEquals(PocketPlugins.Outcome.FAILED, upgrade(root, bad).outcome)
        assertFalse(File(web, ".pocket-managed.json").exists())
        assertTrue(File(web, "node_modules/dsh-subusage/index.js").readText().contains("1.0.0"))
    }

    @Test fun linkedModulesDirectoryIsNeverUsedForUpgrade() {
        val root = temp.newFolder()
        val web = webDir(root)
        writeInstalled(web, release("1.0.0").third, directPins("1.0.0"))
        val modules = File(web, "node_modules").toPath()
        val elsewhere = File(root, "outside").toPath()
        Files.move(modules, elsewhere)
        Files.createSymbolicLink(modules, elsewhere)
        assertEquals(PocketPlugins.Outcome.SKIPPED, upgrade(root, release("2.0.0").first).outcome)
        assertTrue(elsewhere.resolve("dsh-subusage/index.js").toFile().readText().contains("1.0.0"))
    }

    @Test fun noProfileMeansNothingToDo() {
        val root = temp.newFolder()
        val (zip, _, _) = release("2.0.0")
        val result = upgrade(root, zip)
        assertEquals(PocketPlugins.Outcome.NO_PROFILE, result.outcome)
    }

    @Test fun zipWithoutMarkerFailsClosed() {
        val root = temp.newFolder()
        val web = webDir(root)
        web.mkdirs()
        File(web, "package.json").writeText("{}")
        val zip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { out ->
                out.putNextEntry(ZipEntry("package.json"))
                out.write("{}".toByteArray())
                out.closeEntry()
            }
        }.toByteArray()
        val result = upgrade(root, zip)
        assertEquals(PocketPlugins.Outcome.FAILED, result.outcome)
    }

    // ---- unit-level fingerprint and repin checks ----

    @Test fun fingerprintMatchesSpecVector() {
        // sha256("") is the empty content hash e3b0c98...
        val empty = MessageDigest.getInstance("SHA-256").digest(ByteArray(0)).joinToString("") { "%02x".format(it) }
        val input = "a.txt".toByteArray(Charsets.UTF_8) + byteArrayOf(0) +
            empty.toByteArray(Charsets.US_ASCII) + byteArrayOf('\n'.code.toByte())
        val expected = MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it) }
        val dir = temp.newFolder()
        File(dir, "a.txt").writeBytes(ByteArray(0))
        assertEquals(expected, PocketPlugins.fingerprint(dir))
        // A subdirectory's file participates with its relative path.
        File(dir, "sub").mkdir()
        File(dir, "sub/b.txt").writeText("x")
        assertEquals(specFingerprint(mapOf(
            "a.txt" to ByteArray(0),
            "sub/b.txt" to "x".toByteArray(),
        )), PocketPlugins.fingerprint(dir))
    }

    @Test fun fingerprintRejectsLinksAndMissing() {
        assertNull(PocketPlugins.fingerprint(File(temp.root, "absent")))
        val dir = temp.newFolder()
        val outside = temp.newFolder()
        try {
            Files.createSymbolicLink(File(dir, "link").toPath(), outside.toPath())
        } catch (error: java.nio.file.FileSystemException) {
            org.junit.Assume.assumeNoException(error)
        }
        assertNull(PocketPlugins.fingerprint(dir))
    }

    @Test fun repinDependenciesRewritesOnlyThePin() {
        val text = "{\n  \"dependencies\": {\n    \"dsh-prompt-zh\": \"1.0.0\",\n    \"other\": \"^1.0.0\"\n  }\n}\n"
        val next = PocketPlugins.repinDependencies(text, mapOf("dsh-prompt-zh" to "2.0.0"))
        assertEquals("{\n  \"dependencies\": {\n    \"dsh-prompt-zh\": \"2.0.0\",\n    \"other\": \"^1.0.0\"\n  }\n}\n", next)
        assertThrows(IllegalArgumentException::class.java) {
            PocketPlugins.repinDependencies(text, mapOf("missing" to "1"))
        }
    }

    // ---- real-archive interoperability (CI provides the built asset) ----

    @Test fun realManagedRouterCanReceiveTheExactBundledRepairAcrossApkUpdates() {
        val before = System.getenv("POCKET_TEST_PLUGINS_BEFORE") ?: run {
            org.junit.Assume.assumeTrue("Requires the original offline profile archive", false)
            return
        }
        val after = File(checkNotNull(System.getenv("POCKET_TEST_PLUGINS")))
        val root = temp.newFolder()
        assertTrue(PocketPlugins.installIfNew(root, false) { File(before).inputStream() })
        val web = webDir(root)
        val profile = File(web, "package.json").readBytes()
        val result = PocketPlugins.upgrade(root, false, { after.inputStream() },
            pid = { 4242 }, quotaRepair = PocketPlugins.bundledQuotaRepair)
        assertEquals(result.toString(), PocketPlugins.Outcome.UPDATED, result.outcome)
        assertArrayEquals(profile, File(web, "package.json").readBytes())
        assertEquals(PocketPlugins.bundledQuotaRepair.target.sha256,
            PocketPlugins.fingerprint(File(web, "node_modules/dsh-unified-router")))
        assertEquals(PocketPlugins.Outcome.CURRENT, upgrade(root, after.readBytes()).outcome)
    }

    @Test fun realArchiveFingerprintsMatchItsMarker() {
        val path = System.getenv("POCKET_TEST_PLUGINS")
        if (path == null) {
            org.junit.Assume.assumeTrue("Release archive is only supplied by build-pocket.sh", false)
            return
        }
        val zip = File(path)
        assertTrue("POCKET_TEST_PLUGINS missing: $path", zip.isFile)
        val bytes = zip.readBytes()

        // 1. Seed a fresh profile from the real archive.
        val root = temp.newFolder()
        assertTrue(PocketPlugins.installIfNew(root, safe = false) { bytes.inputStream() })
        val web = webDir(root)

        // 2. The marker parses and every installed managed package matches its pin exactly.
        val markerFile = File(web, ".pocket-managed.json")
        assertTrue("real archive carries no marker", markerFile.isFile)
        val manifest = PocketPlugins.parseManifest(markerFile.readText())
        assertNotNull("marker must parse", manifest)
        assertEquals(setOf("dsh-prompt-zh", "dsh-subusage", "dsh-unified-router", "playwright-core"),
            manifest!!.packages.keys)
        val router = manifest.packages.getValue("dsh-unified-router")
        if (router.version == "0.10.20") assertEquals(PocketPlugins.bundledQuotaRepair.target, router)
        for ((name, pin) in manifest.packages) {
            val dir = File(web, "node_modules/$name")
            assertTrue("$name installed", dir.isDirectory)
            assertEquals("fingerprint interop mismatch for $name", pin.sha256, PocketPlugins.fingerprint(dir))
        }

        // 3. Upgrading a freshly seeded profile with the same archive is the fast no-op.
        val result = PocketPlugins.upgrade(root, safe = false, open = { bytes.inputStream() }, pid = { 4242 })
        assertEquals(result.toString(), PocketPlugins.Outcome.CURRENT, result.outcome)

        // 4. Deleting the marker keeps the content valid: bookkeeping is re-adopted.
        assertTrue(markerFile.delete())
        val adopt = PocketPlugins.upgrade(root, safe = false, open = { bytes.inputStream() }, pid = { 4242 })
        assertEquals(adopt.toString(), PocketPlugins.Outcome.ADOPTED, adopt.outcome)
        assertTrue(markerFile.isFile)
    }
}
