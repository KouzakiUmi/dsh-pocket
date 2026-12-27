package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class LocalThemeLibraryTest {
    private val custom = ThemePack("sunrise", "Sunrise")
    private fun archive(pack: ThemePack, extra: String? = null) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            zip.putNextEntry(ZipEntry("theme.json"))
            zip.write(ThemePackParser.encodeToString(pack).encodeToByteArray())
            zip.closeEntry()
            if (extra != null) zip.putNextEntry(ZipEntry(extra))
        }
    }.toByteArray().inputStream()

    @Test fun aConfirmedReplacementMustMatchTheOpenedVersionAndCannotDestroyItOnFailure() {
        val files = Files.createTempDirectory("theme-rollback").toFile()
        try {
            val library = LocalThemeLibrary(files)
            val id = library.install(archive(custom))
            val old = requireNotNull(library.selected(id))
            val next = custom.copy(name = "Summer")
            library.prepare(archive(next)).use { staged ->
                assertThrows(IllegalStateException::class.java) { library.publish(staged, null) { true } }
                assertThrows(IllegalStateException::class.java) { library.publish(staged, old) { false } }
                assertEquals(old, library.selected(id))
                assertEquals(id, library.publish(staged, old) { it == id })
            }
            val saved = requireNotNull(library.selected(id))
            assertEquals(next.name, saved.name)
            library.prepare(archive(custom)).use { stale ->
                assertThrows(IllegalStateException::class.java) { library.publish(stale, old) { true } }
            }
            assertThrows(IllegalStateException::class.java) { library.remove(saved) { false } }
            assertEquals(saved, library.selected(id))
            library.remove(saved) { true }
            assertTrue(library.installed().isEmpty())
            assertThrows(IllegalArgumentException::class.java) { library.remove(ThemePack.PAPER) { true } }
            assertTrue(runCatching { library.install(archive(custom, "../escape")) }.isFailure)
            assertTrue(files.resolve("themes").listFiles().orEmpty().isEmpty())
        } finally { files.deleteRecursively() }
    }

    @Test fun sameNameFontPicksAreIndependentAndOnlyReferencedFilesReachTheZip() {
        val files = Files.createTempDirectory("theme-artwork").toFile()
        try {
            val library = LocalThemeLibrary(files)
            val id = library.edit(ThemePack.PAPER).use { stage ->
                fun pick(n: Byte) = library.pick(stage, (byteArrayOf(0, 1, 0, 0) + ByteArray(8) { n }).inputStream(),
                    "Same.ttf", true)
                val first = pick(1)
                val second = pick(2)
                pick(3)
                assertNotEquals(first, second)
                val pack = custom.copy(typography = ThemeTypographySpec(readingFont = first, codeFont = second))
                library.save(stage, pack, null) { true }
            }
            val saved = requireNotNull(library.selected(id))
            assertEquals(2, saved.referencedFonts.size)
            val output = ByteArrayOutputStream()
            library.export(saved, output)
            val names = mutableListOf<String>()
            ZipInputStream(output.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val name = zip.nextEntry?.name ?: break
                    names += name
                    if (name == "theme.json") assertEquals("sunrise", ThemePackParser.parse(zip.readBytes().decodeToString()).id)
                }
            }
            assertEquals(listOf("theme.json", "Same.ttf", "Same-2.ttf"), names)
            library.remove(saved) { true }
            assertEquals(id, library.install(output.toByteArray().inputStream()))
            assertEquals(saved.typography, library.selected(id)?.typography)
        } finally { files.deleteRecursively() }
    }

    @Test fun builtinExportKeepsItsPublicIdAndInterruptedFlutterReplacementsRecover() {
        val files = Files.createTempDirectory("theme-restore").toFile()
        try {
            val library = LocalThemeLibrary(files)
            val output = ByteArrayOutputStream()
            library.export(ThemePack.PAPER, output)
            assertEquals("user-paper", library.install(output.toByteArray().inputStream()))
            val root = files.resolve("themes")
            Files.move(root.resolve("user-paper").toPath(), root.resolve(".old-999-user-paper").toPath())
            assertEquals("user-paper", library.installed().single().id)
            assertEquals(ThemePack.PAPER.palette, library.selected("user-paper")?.palette)
            assertEquals(ThemePack.PAPER, library.selected("paper"))
        } finally { files.deleteRecursively() }
    }
}
