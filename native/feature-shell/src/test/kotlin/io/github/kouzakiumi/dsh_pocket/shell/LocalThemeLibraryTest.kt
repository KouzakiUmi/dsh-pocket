package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.Base64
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
            val saved = requireNotNull(library.selected("user-paper"))
            val stale = root.resolve(".old-123-user-paper")
            root.resolve("user-paper").copyRecursively(stale)
            assertThrows(IllegalStateException::class.java) { library.remove(saved) { false } }
            assertTrue(stale.isDirectory)
            assertEquals(saved, library.selected("user-paper"))
            library.remove(saved) { true }
            assertTrue(library.installed().isEmpty())
            assertNull(library.selected("user-paper"))
        } finally { files.deleteRecursively() }
    }

    @Test fun gifFrameExtentsAndWebpLayoutsAreCheckedBeforeDecoding() {
        fun inspect(bytes: ByteArray) = inspectThemeArtwork(bytes.inputStream())
        val gif = "GIF89a".encodeToByteArray() + byteArrayOf(
            1, 0, 1, 0, 0, 0, 0, 0x21, -1, 2, 0, 1, 0, 0x2c, 3, 0, 4, 0, 8, 0, 7, 0, 0,
        )
        assertEquals(ThemeArtwork(".gif", 11, 11), inspect(gif))
        assertTrue(inspect(gif).animated)
        assertTrue(runCatching { inspect(gif.copyOf(13)) }.isFailure)
        assertTrue(runCatching { inspect(gif.clone().apply { this[21] = 16 }) }.isFailure)
        fun webp(layout: String, bytes: ByteArray) =
            "RIFF....WEBP".encodeToByteArray() + layout.encodeToByteArray() + bytes
        assertEquals(ThemeArtwork(".webp", 1, 1), inspect(webp("VP8L", ByteArray(14))))
        assertEquals(ThemeArtwork(".webp", 3, 2), inspect(webp("VP8 ", ByteArray(10) + byteArrayOf(3, 0, 2, 0))))
        assertEquals(ThemeArtwork(".webp", 512, 1), inspect(webp("VP8X", ByteArray(8) + byteArrayOf(-1, 1, 0, 0, 0, 0))))
        // The alpha and EXIF bits don't make a still WebP a moving backdrop.
        fun extended(flags: Byte) = inspect(webp("VP8X", ByteArray(14).apply { this[4] = flags }))
        assertFalse(extended(0x18).animated)
        assertTrue(extended(0x1a).animated)
        val big = webp("VP8X", ByteArray(8) + byteArrayOf(0, 8, 0, 0, 8, 0))
        assertTrue(runCatching { inspect(big) }.isFailure)
        assertTrue(runCatching { inspect(webp("VP88", ByteArray(14))) }.isFailure)
    }

    @Test fun pngFramingCrcAndTrailingDataAreCheckedBeyondTheZipChecksum() {
        val png = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
        assertEquals(ThemeArtwork(".png", 1, 1), inspectThemeArtwork(png.inputStream()))
        val corrupt = png.clone().apply { this[42] = (this[42].toInt() xor 1).toByte() }
        for (bad in listOf(corrupt, png.copyOf(40), png + 0.toByte())) {
            assertTrue(runCatching { inspectThemeArtwork(bad.inputStream()) }.isFailure)
        }
    }
}
