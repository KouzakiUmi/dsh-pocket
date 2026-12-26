package io.github.kouzakiumi.dsh_pocket.shell

import android.graphics.BitmapFactory
import io.github.kouzakiumi.dsh_pocket.core.design.*
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.serialization.json.*

/** Flutter's application-support directory is filesDir. Call only on the IO dispatcher. */
internal class LocalThemeLibrary(private val filesDir: File) {
    private val root get() = File(filesDir.canonicalFile, "themes")
    private companion object {
        const val MANIFEST = "theme.json"
        const val JSON_LIMIT = 128L * 1024
        const val IMAGE_LIMIT = 8L * 1024 * 1024
        const val FONT_LIMIT = 16L * 1024 * 1024
        const val ASSETS_LIMIT = 32L * 1024 * 1024
        const val ZIP_LIMIT = 64L * 1024 * 1024
    }

    fun selected(id: String?): ThemePack? {
        if (id == null || !isUserThemeId(id)) return ThemePack.builtInById(id)
        if (!isValidThemeId(publicThemeIdFor(id))) return null
        return runCatching {
            val dir = File(root, id)
            val manifest = File(dir, MANIFEST)
            val json = Json.parseToJsonElement(manifest.manifestText()).jsonObject
            // The folder, not a possibly stale manifest ID, owns this installed selection.
            val normalized = JsonObject(json + ("id" to JsonPrimitive(publicThemeIdFor(id))))
            ThemePackParser.parse(normalized, dir.path, manifest.lastModified().hashCode())
                .copy(id = id).also { validateAssets(dir, it) }
        }.getOrNull()
    }

    fun installed(): List<ThemePack> = runCatching {
        val dir = root
        require(dir.canonicalFile == dir)
        dir.listFiles().orEmpty().mapNotNull { folder ->
            if (!isUserThemeId(folder.name)) return@mapNotNull null
            selected(folder.name)?.let { File(folder, MANIFEST).lastModified() to it }
        }.sortedBy { it.first }.map { it.second }
    }.getOrDefault(emptyList())

    private fun File.manifestText(): String {
        require(canonicalFile == this && isFile && length() in 1..JSON_LIMIT)
        return readBytes().decodeToString(throwOnInvalidSequence = true)
    }

    private fun validateAssets(dir: File, pack: ThemePack) {
        var total = 0L
        val names = mutableSetOf<String>()
        for (name in pack.referencedFonts + pack.referencedImages) {
            val file = File(dir, name)
            require(names.add(name.lowercase()) && file.canonicalFile == file && file.isFile)
            total += file.length()
            require(total <= ASSETS_LIMIT)
            if (name in pack.referencedFonts) {
                require(file.length() in 12..FONT_LIMIT)
                val tag = DataInputStream(file.inputStream()).use { it.readInt() }
                require(tag == 0x00010000 || tag == 0x4f54544f || tag == 0x74727565)
            } else {
                require(file.length() in 1..IMAGE_LIMIT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                require(bounds.outMimeType == "image/" + name.substringAfterLast('.').lowercase())
                require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096 &&
                    bounds.outWidth * bounds.outHeight <= 4 * 1024 * 1024)
            }
        }
    }

    /** Only parser-validated, flat asset names are copied. No archive path becomes a destination. */
    fun install(input: InputStream): String {
        val dir = root
        require(dir.canonicalFile == dir && (dir.isDirectory || dir.mkdir()))
        val stage = Files.createTempDirectory(dir.toPath(), ".staging-").toFile()
        try {
            val file = File(stage, "pack.zip")
            input.copyBounded(file, ZIP_LIMIT)
            val pack = ZipFile(file).use { zip ->
                require(zip.size() in 1..256)
                var remaining = ZIP_LIMIT
                val names = mutableSetOf<String>()
                val entries = zip.entries().asSequence().toList()
                for (entry in entries) {
                    val name = entry.name.removeSuffix("/")
                    require(names.add(name.lowercase()) && name.split('/').all {
                        it.isNotEmpty() && it != "." && it != ".." && '\\' !in it && ':' !in it
                    })
                    require(entry.size in 0..remaining)
                    remaining -= entry.size
                }
                val manifest = entries.single {
                    !it.isDirectory && it.name.substringAfterLast('/') == MANIFEST && it.name.count { c -> c == '/' } <= 1
                }
                val prefix = manifest.name.removeSuffix(MANIFEST)
                val local = File(stage, MANIFEST)
                zip.getInputStream(manifest).use { it.copyBounded(local, JSON_LIMIT, manifest) }
                val parsed = ThemePackParser.parse(local.manifestText())
                var budget = ASSETS_LIMIT
                for (name in parsed.referencedFonts + parsed.referencedImages) {
                    val asset = entries.single { it.name == prefix + name }
                    val cap = if (name in parsed.referencedFonts) FONT_LIMIT else IMAGE_LIMIT
                    zip.getInputStream(asset).use { it.copyBounded(File(stage, name), minOf(cap, budget), asset) }
                    budget -= asset.size
                }
                parsed
            }
            check(file.delete())
            validateAssets(stage, pack)
            val id = userThemeIdFor(pack.id)
            Files.move(stage.toPath(), File(dir, id).toPath()) // No overwrite, even for an existing empty folder.
            return id
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    private fun InputStream.copyBounded(target: File, limit: Long, entry: ZipEntry? = null) {
        if (entry != null) require(entry.size in 1..limit)
        val crc = CRC32()
        var total = 0L
        val buffer = ByteArray(32 * 1024)
        target.outputStream().use { output ->
            while (true) {
                val count = read(buffer)
                if (count < 0) break
                total += count
                require(count > 0 && total <= limit)
                if (entry != null) crc.update(buffer, 0, count)
                output.write(buffer, 0, count)
            }
        }
        if (entry != null) require(entry.size == total && entry.crc == crc.value)
    }
}
