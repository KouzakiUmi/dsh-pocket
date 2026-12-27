package io.github.kouzakiumi.dsh_pocket.settings

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.GzipSource
import okio.buffer
import okio.source

/** pnpm retains a file dependency on this snapshot. Only discard it when installation is abandoned. */
internal class LocalPluginArchive private constructor(
    private val directory: Path,
    val name: String,
    val version: String,
) {
    class TooLarge : Exception()

    fun specFor(direct: Boolean): String =
        if (direct) directory.resolve(FILE).toString() else "$ROOT/${directory.fileName}/$FILE"

    fun discard() = removeSnapshot(directory)

    companion object {
        private const val ROOT = "/root/.dsh/profiles/web/.dsh-go-imports"
        private const val FILE = "package.tgz"
        private const val ARCHIVE_LIMIT = 32 * 1024 * 1024

        /** The caller owns the picked stream, which may be non-seekable or have no declared length. */
        fun stage(source: InputStream, appFiles: File): LocalPluginArchive {
            var parent = Files.createDirectories(appFiles.canonicalFile.toPath())
            for (part in "runtime/rootfs$ROOT".split('/')) {
                parent = parent.resolve(part)
                try {
                    Files.createDirectory(parent)
                } catch (exists: FileAlreadyExistsException) {
                    if (!Files.isDirectory(parent, NOFOLLOW_LINKS)) throw exists
                }
            }
            val directory = Files.createTempDirectory(parent, "import-")
            try {
                val file = directory.resolve(FILE)
                Files.newOutputStream(file, CREATE_NEW).use { output ->
                    val bytes = ByteArray(64 * 1024)
                    var left = ARCHIVE_LIMIT
                    while (true) {
                        val n = source.read(bytes, 0, minOf(bytes.size, left + 1))
                        if (n < 0) break
                        if (n == 0) throw IOException("Empty read from plugin source")
                        if (n > left) throw TooLarge()
                        output.write(bytes, 0, n)
                        left -= n
                    }
                }
                val (name, version) = readSnapshot(file)
                return LocalPluginArchive(directory, name, version)
            } catch (failure: Throwable) {
                try {
                    removeSnapshot(directory)
                } catch (cleanup: IOException) {
                    failure.addSuppressed(cleanup)
                }
                throw failure
            }
        }

        private fun removeSnapshot(directory: Path) {
            // A runtime reset can remove the directory. Never recurse into a replaced profile.
            if (directory.toFile().canonicalFile.toPath() != directory) throw IOException("Plugin directory changed")
            Files.deleteIfExists(directory.resolve(FILE))
            Files.deleteIfExists(directory)
        }

        private fun readSnapshot(file: Path): Pair<String, String> {
            // Keep filesystem failures distinct from bad gzip headers, truncation and CRC failures.
            var diskError: IOException? = null
            val input = object : ForwardingSource(Files.newInputStream(file, NOFOLLOW_LINKS).source()) {
                override fun read(sink: Buffer, byteCount: Long): Long = try {
                    super.read(sink, byteCount)
                } catch (error: IOException) {
                    diskError = error
                    throw error
                }
            }
            val compressed = input.buffer()
            return GzipSource(compressed).buffer().use { gzip ->
                try {
                    // The gzip framing reader checks the signature and trailer. Also require DEFLATE
                    // and no reserved flags before trusting a stream that an installer must accept.
                    compressed.require(4)
                    require(compressed.buffer[2].toInt() == 8 && (compressed.buffer[3].toInt() and 0xe0) == 0)
                    PluginTar(gzip).read()
                } catch (error: IOException) {
                    throw diskError ?: IllegalArgumentException("Invalid plugin archive", error)
                }
            }
        }
    }
}

/** Scan records without extracting files. Even after the manifest, check every path and gzip trailer. */
private class PluginTar(private val input: BufferedSource) {
    private var remaining = 128L * 1024 * 1024
    private val header = ByteArray(BLOCK)
    private var manifest: Pair<String, String>? = null
    private var extended = false
    private var nextPath: String? = null
    private var nextSize: Long? = null

    fun read(): Pair<String, String> {
        var zeros = 0
        while (!input.exhausted()) {
            charge(BLOCK.toLong())
            input.readFully(header)
            if (header.all { it == 0.toByte() }) {
                zeros++
                continue
            }
            require(zeros == 0)
            val checksum = header.indices.sumOf { if (it in 148..155) 32 else header[it].toInt() and 255 }
            require(number(148, 8) == checksum.toLong())
            val size = number(124, 12)
            charge(size)
            val padding = (BLOCK - size % BLOCK) % BLOCK
            charge(padding)
            when (val type = header[156].toInt().toChar()) {
                'x', 'g', 'L' -> {
                    require(!extended && size > 0)
                    if (size > MANIFEST_LIMIT) throw LocalPluginArchive.TooLarge()
                    val contents = input.readByteArray(size)
                    extended = type != 'g'
                    if (type == 'L') nextPath = contents.text().trimEnd('\u0000')
                    else pax(contents, global = type == 'g')
                }
                '0', '\u0000', '5' -> {
                    require(nextSize == null || nextSize == size)
                    val stored = entryPath()
                    val path = nextPath ?: stored
                    validate(stored, directory = type == '5')
                    if (path != stored) {
                        require(stored != MANIFEST && path != MANIFEST)
                        validate(path, directory = type == '5')
                    }
                    if (type == '5') require(size == 0L)
                    if (path == MANIFEST) {
                        require(type != '5' && manifest == null && size > 0)
                        if (size > MANIFEST_LIMIT) throw LocalPluginArchive.TooLarge()
                        manifest = identity(input.readByteArray(size).text())
                    } else input.skip(size)
                    extended = false
                    nextPath = null
                    nextSize = null
                }
                // Links, device files and sparse extensions must never reach the installer.
                else -> throw IllegalArgumentException("Unsupported plugin entry")
            }
            input.skip(padding)
        }
        require(zeros >= 2 && !extended)
        return requireNotNull(manifest)
    }

    private fun charge(bytes: Long) {
        if (bytes > remaining) throw LocalPluginArchive.TooLarge()
        remaining -= bytes
    }

    private fun number(start: Int, length: Int): Long {
        val value = header.decodeToString(start, start + length).trim(' ', '\u0000')
        require(value.isNotEmpty() && value.all { it in '0'..'7' })
        return value.toLong(8)
    }

    private fun entryPath(): String {
        fun field(start: Int, size: Int): String {
            var end = start
            while (end < start + size && header[end] != 0.toByte()) end++
            return header.decodeToString(start, end, throwOnInvalidSequence = true)
        }
        val name = field(0, 100)
        val prefix = if (field(257, 6) == "ustar") field(345, 155) else ""
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    private fun validate(name: String, directory: Boolean) {
        require('\\' !in name && name.none(Char::isISOControl))
        val path = if (directory) name.removeSuffix("/") else name
        require(path.startsWith("package/") || directory && path == "package")
        require(path.split('/').none { it.isEmpty() || it == "." || it == ".." })
    }

    // npm emits per-file POSIX extended records for long or non-ASCII names. Lengths count bytes.
    private fun pax(bytes: ByteArray, global: Boolean) {
        var start = 0
        while (start < bytes.size) {
            var space = start
            while (space < bytes.size && bytes[space].toInt() in 48..57) space++
            require(space > start && space < bytes.size && bytes[space] == 32.toByte())
            val count = bytes.decodeToString(start, space).toInt()
            require(count <= bytes.size - start && start + count > space + 3)
            val end = start + count
            require(bytes[end - 1] == 10.toByte())
            val record = bytes.decodeToString(space + 1, end - 1, throwOnInvalidSequence = true)
            val key = record.substringBefore('=')
            require(key.isNotEmpty() && '=' in record && record.none(Char::isISOControl))
            val value = record.substringAfter('=')
            when (key) {
                "path" -> {
                    require(!global && nextPath == null)
                    nextPath = value
                }
                "size" -> {
                    require(!global && nextSize == null && value.all { it in '0'..'9' })
                    nextSize = value.toLong()
                }
                "linkpath" -> require(value.isEmpty())
                else -> require(key != "SCHILY.filetype" && !key.startsWith("GNU.sparse"))
            }
            start = end
        }
    }

    private fun ByteArray.text() = decodeToString(throwOnInvalidSequence = true)

    private fun identity(text: String): Pair<String, String> {
        val value = try {
            requireNotNull(Json.parseToJsonElement(text.removePrefix("\uFEFF")) as? JsonObject)
        } catch (_: StackOverflowError) {
            throw IllegalArgumentException("Nested plugin manifest")
        }
        val name = requireNotNull(value["name"].textValue())
        val version = requireNotNull(value["version"].textValue())
        require(validPluginName(name) && '~' !in name)
        require(version.length <= 256 && VERSION.matches(version))
        require((value["dsh"] as? JsonObject)?.get("bundle") is JsonObject)
        return name to version
    }

    companion object {
        private const val BLOCK = 512
        private const val MANIFEST = "package/package.json"
        private const val MANIFEST_LIMIT = 128 * 1024L
        private val VERSION = Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")
    }
}
