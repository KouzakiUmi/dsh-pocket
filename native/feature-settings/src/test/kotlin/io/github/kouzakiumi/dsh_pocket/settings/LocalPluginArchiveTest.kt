package io.github.kouzakiumi.dsh_pocket.settings

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val PACKAGE_JSON = "package/package.json"
private const val PLUGIN_JSON =
    """{"name":"@dsh-test/fixture-plugin","version":"1.2.3","dsh":{"bundle":{"patch":"./cordis.patch.yml"}}}"""

private class Member(
    val path: String = PACKAGE_JSON,
    val data: String = PLUGIN_JSON,
    val kind: Char = '0',
    val prefix: String = "",
    val declared: Int? = null,
    val badChecksum: Boolean = false,
)

private fun packed(vararg members: Member): ByteArray {
    val bytes = ByteArrayOutputStream()
    GZIPOutputStream(bytes).use { out ->
        for (item in members) {
            val header = ByteArray(512)
            fun field(offset: Int, value: String) { value.toByteArray().copyInto(header, offset) }
            val body = item.data.toByteArray()
            field(0, item.path)
            field(100, "0000644")
            field(124, (item.declared ?: body.size).toString(8).padStart(11, '0'))
            field(148, "        ")
            header[156] = item.kind.code.toByte()
            field(257, "ustar")
            field(263, "00")
            field(345, item.prefix)
            val checksum = header.sumOf { it.toInt() and 255 }
            field(148, checksum.toString(8).padStart(6, '0') + "\u0000 ")
            if (item.badChecksum) header[100] = 0
            out.write(header)
            out.write(body)
            out.write(ByteArray((512 - body.size % 512) % 512))
        }
        out.write(ByteArray(1024))
    }
    return bytes.toByteArray()
}

internal fun testPluginArchive(appFiles: File): LocalPluginArchive {
    val source = packed(Member(), Member("package/cordis.patch.yml", "{}\n"))
    return LocalPluginArchive.stage(source.inputStream(), appFiles)
}

class LocalPluginArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val root get() = temp.root
    private val imports get() = root.resolve("runtime/rootfs/root/.dsh/profiles/web/.dsh-go-imports")

    @Test fun snapshotsKeepTheExactPickedBytesAndIndependentGuestAndDirectPaths() {
        val bytes = packed(Member(), Member("package/cordis.patch.yml", "# custom\n"))
        var closed = false
        val input = object : ByteArrayInputStream(bytes) {
            override fun close() { closed = true }
            override fun available() = 0
        }
        val first = LocalPluginArchive.stage(input, root)
        assertFalse(closed)
        assertEquals("@dsh-test/fixture-plugin", first.name)
        assertEquals("1.2.3", first.version)
        val physical = File(first.specFor(true))
        val directory = checkNotNull(physical.parentFile)
        assertEquals(imports.canonicalFile, directory.parentFile)
        assertTrue(directory.name.startsWith("import-"))
        assertEquals("/root/.dsh/profiles/web/.dsh-go-imports/${directory.name}/package.tgz", first.specFor(false))
        assertArrayEquals(bytes, physical.readBytes())
        val second = testPluginArchive(root)
        assertNotEquals(first.specFor(false), second.specFor(false))
        first.discard()
        first.discard()
        assertFalse(directory.exists())
        assertTrue(File(second.specFor(true)).isFile)
        second.discard()
        assertTrue(imports.listFiles()!!.isEmpty())
    }

    @Test fun normalUstarPrefixesPaxAndGnuLongNamesCanAccompanyTheBundle() {
        val path = "package/assets/${"文件".repeat(36)}.js"
        val source = packed(
            Member("package/", "", '5'),
            Member("package.json", PLUGIN_JSON.replace("1.2.3", "1.2.3-beta.7+build.1"), prefix = "package"),
            Member("PaxHeader/asset", pax(path), 'x'), Member("package/assets/asset", "text"),
            Member("././@LongLink", "$path.license\u0000", 'L'), Member("package/license", "text"),
        )
        val staged = LocalPluginArchive.stage(source.inputStream(), root)
        assertEquals("1.2.3-beta.7+build.1", staged.version)
        val directory = checkNotNull(File(staged.specFor(true)).parentFile)
        assertEquals(listOf("package.tgz"), directory.list()!!.toList())
        staged.discard()
    }

    @Test fun rejectsMalformedManifestAndInvalidIdentityWithoutLeavingASnapshot() {
        for (content in listOf("", "[]", "{", PLUGIN_JSON.replace("bundle", "missing"),
            PLUGIN_JSON.replace("fixture-plugin", ".."), PLUGIN_JSON.replace("fixture-plugin", "a~b"),
            PLUGIN_JSON.replace("fixture-plugin", "x".repeat(215)), PLUGIN_JSON.replace("1.2.3", "latest"),
            PLUGIN_JSON.replace("1.2.3", "1.2.3+" + "r".repeat(256)))) {
            rejects(packed(Member(data = content)))
        }
        rejects(packed(Member("package/other.json")))
        rejects(packed(Member(), Member()))
    }

    @Test fun validatesTheWholeArchiveIncludingOverridesAndMembersAfterTheManifest() {
        for (name in listOf("package/../outside", "/package/file", "package/./file", "package//package.json",
            "package\\escape", "outside/file")) {
            rejects(packed(Member(), Member(name)))
            rejects(packed(Member(), Member("PaxHeader/file", pax(name), 'x'), Member("package/file")))
        }
        for (kind in listOf('1', '2', '3', '4', '6', 'K', 'S')) {
            rejects(packed(Member(), Member("package/file", "", kind)))
        }
        rejects(packed(Member(), Member("file", prefix = "package/..")))
        rejects(packed(Member(), Member("PaxHeader/x", "999 path=package/file\n", 'x')))
        rejects(packed(Member(), Member("PaxHeader/x", pax("package/file"), 'x')))
        rejects(packed(Member(), Member("package/file", badChecksum = true)))
        rejects(byteArrayOf(0x1f, 0x8b.toByte(), 0x08))
        val valid = packed(Member())
        rejects(valid.clone().also { it[2] = 7 })
        rejects(valid.clone().also { it[3] = 32 })
        rejects(valid.copyOf(valid.size - 2))
        rejects(valid + valid)
        valid[valid.size - 8] = (valid[valid.size - 8].toInt() xor 1).toByte()
        rejects(valid)
    }

    @Test fun sizeLimitsApplyToTheActualStreamManifestAndInflatedHeaders() {
        for (source in listOf(
            packed(Member(declared = 128 * 1024 + 1)),
            packed(Member(), Member("package/blob", "", declared = 128 * 1024 * 1024)),
        )) {
            assertThrows(LocalPluginArchive.TooLarge::class.java) { LocalPluginArchive.stage(source.inputStream(), root) }
        }
        var consumed = 0
        val unlimited = object : InputStream() {
            override fun read(): Int = error("expected a bounded block read")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                consumed += len
                return len
            }
        }
        assertThrows(LocalPluginArchive.TooLarge::class.java) { LocalPluginArchive.stage(unlimited, root) }
        assertEquals(32 * 1024 * 1024 + 1, consumed)
        assertTrue(imports.listFiles()!!.isEmpty())
    }

    @Test fun aFailedPickerReadRemainsAnIoErrorAndDoesNotRemoveAPreviousInstall() {
        val installed = testPluginArchive(root)
        val error = IOException("provider no longer available")
        val source = object : InputStream() { override fun read(): Int = throw error }
        assertSame(error, assertThrows(IOException::class.java) { LocalPluginArchive.stage(source, root) })
        assertEquals(1, imports.listFiles()!!.size)
        assertTrue(File(installed.specFor(true)).isFile)
        installed.discard()
    }

    private fun rejects(data: ByteArray) {
        assertThrows(IllegalArgumentException::class.java) { LocalPluginArchive.stage(data.inputStream(), root) }
        assertTrue(imports.listFiles()!!.isEmpty())
    }

    private fun pax(path: String): String {
        val suffix = " path=$path\n"
        var count = suffix.toByteArray().size
        while (true) {
            val record = "$count$suffix"
            val actual = record.toByteArray().size
            if (count == actual) return record
            count = actual
        }
    }
}
