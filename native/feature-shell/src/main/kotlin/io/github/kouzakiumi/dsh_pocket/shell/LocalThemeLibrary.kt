package io.github.kouzakiumi.dsh_pocket.shell

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.kouzakiumi.dsh_pocket.chat.readBoundedPicture
import io.github.kouzakiumi.dsh_pocket.core.design.*
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.Closeable
import java.io.OutputStream
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlinx.serialization.json.*

// Only called on private staging, backup and trash folders. Path deletion never follows links.
@OptIn(ExperimentalPathApi::class)
private fun File.discardThemeFolder() {
    runCatching { toPath().deleteRecursively() }
}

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

    @Synchronized fun selected(id: String?): ThemePack? {
        if (id == null || !isUserThemeId(id)) return ThemePack.builtInById(id)
        if (!isValidThemeId(publicThemeIdFor(id))) return null
        return runCatching {
            val dir = File(root, id)
            require(dir.canonicalFile == dir)
            if (!dir.exists()) recover(id, dir)
            val manifest = File(dir, MANIFEST)
            val json = Json.parseToJsonElement(manifest.manifestText()).jsonObject
            // The folder, not a possibly stale manifest ID, owns this installed selection.
            val normalized = JsonObject(json + ("id" to JsonPrimitive(publicThemeIdFor(id))))
            ThemePackParser.parse(normalized, dir.path, manifest.lastModified().hashCode())
                .copy(id = id).also { validateAssets(dir, it) }
        }.getOrNull()
    }

    // Flutter left .old-<timestamp>-user-<id> between renaming an old pack and publishing
    // its replacement. Recover only a missing destination and never follow a symbolic link.
    private fun backups(id: String) = root.listFiles().orEmpty().filter {
        it.isDirectory && it.canonicalFile == it && it.name.matches(Regex("""\.old-\d+-$id"""))
    }

    private fun recover(id: String, target: File) {
        val backup = backups(id).maxByOrNull { it.name.substringAfter(".old-").substringBefore('-').toLongOrNull() ?: 0L }
        if (backup != null) Files.move(backup.toPath(), target.toPath())
    }

    @Synchronized fun installed(): List<ThemePack> = runCatching {
        val dir = root
        require(dir.canonicalFile == dir)
        for (folder in dir.listFiles().orEmpty()) {
            val id = Regex("""\.old-\d+-(user-[a-z0-9-]+)""").matchEntire(folder.name)?.groupValues?.get(1) ?: continue
            val target = File(dir, id)
            if (isValidThemeId(publicThemeIdFor(id)) && !target.exists()) recover(id, target)
        }
        dir.listFiles().orEmpty().mapNotNull { folder ->
            if (!isUserThemeId(folder.name)) return@mapNotNull null
            selected(folder.name)?.let { File(folder, MANIFEST).lastModified() to it }
        }.sortedBy { it.first }.map { it.second }
    }.getOrDefault(emptyList())

    private fun File.manifestText(): String {
        require(canonicalFile == this && isFile && length() in 1..JSON_LIMIT)
        return readBytes().decodeToString(throwOnInvalidSequence = true)
    }

    private fun validateAssets(dir: File, pack: ThemePack, complete: Boolean = false) {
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
                val image = inspectThemeArtwork(file.inputStream(), complete)
                require(name.endsWith(image.suffix, ignoreCase = true))
                if (complete && image.suffix == ".png") {
                    val decoded = checkNotNull(BitmapFactory.decodeFile(file.path))
                    try { require(decoded.width == image.width && decoded.height == image.height) }
                    finally { decoded.recycle() }
                }
            }
        }
    }

    class Stage internal constructor(internal val dir: File, val pack: ThemePack) : Closeable {
        override fun close() = synchronized(this) {
            if (dir.exists() && dir.canonicalFile == dir && dir.name.startsWith(".staging-")) dir.discardThemeFolder()
            Unit
        }
    }

    private fun stage(): File {
        val dir = root
        require(dir.canonicalFile == dir && (dir.isDirectory || dir.mkdir()))
        return Files.createTempDirectory(dir.toPath(), ".staging-").toFile()
    }

    fun install(input: InputStream): String = prepare(input).use { publish(it, null) { true } }

    /** Only parser-validated, flat asset names are copied. No archive path becomes a destination. */
    fun prepare(input: InputStream): Stage {
        val stage = stage()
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
            validateAssets(stage, pack, complete = true)
            return Stage(stage, pack)
        } catch (failure: Throwable) {
            stage.discardThemeFolder()
            throw failure
        }
    }

    private fun copyAssets(pack: ThemePack, source: File?, target: File) {
        if (pack.referencedFonts.isEmpty() && pack.referencedImages.isEmpty()) return
        require(source != null && source.canonicalFile == source && source.parentFile == root)
        validateAssets(source, pack)
        for (name in pack.referencedFonts + pack.referencedImages) {
            Files.copy(File(source, name).toPath(), File(target, name).toPath())
        }
    }

    /** One private folder per editor. A picked asset is immutable, so Undo can still render
     * a previous picture or font. Only referenced assets reach the installed folder. */
    @Synchronized fun edit(initial: ThemePack): Stage {
        val dir = stage()
        try {
            if (initial.folderPath != null) check(selected(initial.id) == initial)
            copyAssets(initial, initial.folderPath?.let(::File), dir)
            return Stage(dir, initial)
        } catch (failure: Throwable) {
            dir.discardThemeFolder()
            throw failure
        }
    }

    // Keep exported theme packs compatible with the existing PNG/WebP/GIF schema.
    // The picker may supply a camera JPEG with EXIF rotation and an unrelated file name.
    @Suppress("DEPRECATION") // WEBP is supported on API 26 as well as newer Android versions.
    private fun normalizeJpeg(file: File) {
        val jpeg = file.inputStream().buffered().use {
            it.read() == 0xff && it.read() == 0xd8 && it.read() == 0xff
        }
        if (!jpeg) return
        val bitmap = checkNotNull(file.inputStream().use { readBoundedPicture(it, IMAGE_LIMIT.toInt(), 2048) })
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.WEBP, 95, it)) }
        } finally { bitmap.recycle() }
    }

    fun pick(work: Stage, input: InputStream, requestedName: String, font: Boolean): String = synchronized(work) {
        val dir = work.dir
        require(dir.canonicalFile == dir && dir.isDirectory && dir.parentFile == root)
        val tmp = File.createTempFile(".pick-", ".part", dir)
        try {
            input.copyBounded(tmp, if (font) FONT_LIMIT else IMAGE_LIMIT)
            val suffix = if (font) {
                when (DataInputStream(tmp.inputStream()).use { it.readInt() }) {
                    0x00010000, 0x74727565 -> ".ttf"
                    0x4f54544f -> ".otf"
                    else -> error("font")
                }
            } else {
                normalizeJpeg(tmp)
                inspectThemeArtwork(tmp.inputStream(), complete = false).suffix
            }
            val base = requestedName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]+"), "-")
                .trim('-', '_').take(60).ifEmpty { if (font) "font" else "art" }
            val used = dir.listFiles().orEmpty().map { it.name.lowercase() }.toSet()
            var name = base + suffix
            var n = 2
            while (name.lowercase() in used) name = "$base-${n++}$suffix"
            val asset = File(dir, name)
            Files.move(tmp.toPath(), asset.toPath())
            try {
                val probe = if (font) ThemePack("test", "Test", typography = ThemeTypographySpec(uiFont = name))
                    else ThemePack("test", "Test", surfaces = ThemeSurfaceSpec(backdropImage = name))
                validateAssets(dir, probe, complete = true)
                name
            } catch (failure: Throwable) {
                asset.delete()
                throw failure
            }
        } finally { tmp.delete() }
    }

    fun save(work: Stage, draft: ThemePack, replacing: ThemePack?, activate: (String) -> Boolean): String =
        synchronized(work) {
            val text = ThemePackParser.encodeToString(draft)
            require(text.toByteArray().size <= JSON_LIMIT)
            val checked = ThemePackParser.parse(text)
            require(ThemePack.builtInById(checked.id) == null)
            Stage(stage(), checked).use { output ->
                File(output.dir, MANIFEST).writeText(text)
                copyAssets(checked, work.dir, output.dir)
                publish(output, replacing, activate)
            }
        }

    /** A duplicate can be replaced only when the caller reviewed that exact installed version.
     * Restore the previous directory if moving the replacement or saving the preference fails. */
    @Synchronized fun publish(work: Stage, replacing: ThemePack?, activate: (String) -> Boolean): String =
        synchronized(work) {
            require(work.dir.parentFile == root && work.dir.canonicalFile == work.dir)
            val pack = ThemePackParser.parse(File(work.dir, MANIFEST).manifestText())
            check(pack == work.pack)
            validateAssets(work.dir, pack, complete = true)
            val id = userThemeIdFor(pack.id)
            val target = File(root, id)
            val existing = selected(id)
            check(existing == replacing && (replacing != null || !target.exists()))
            val backup = File(root, ".old-${System.currentTimeMillis()}-$id")
            if (existing != null) {
                val file = File(work.dir, MANIFEST)
                if (file.lastModified().hashCode() == existing.assetRevision)
                    check(file.setLastModified(file.lastModified() + 1000))
                Files.move(target.toPath(), backup.toPath())
            }
            var installed = false
            try {
                Files.move(work.dir.toPath(), target.toPath())
                installed = true
                check(activate(id))
            } catch (failure: Throwable) {
                if (installed) Files.move(target.toPath(), work.dir.toPath())
                if (existing != null) Files.move(backup.toPath(), target.toPath())
                throw failure
            }
            if (existing != null) backup.discardThemeFolder()
            id
        }

    @Synchronized fun remove(pack: ThemePack, clear: () -> Boolean) {
        require(isUserThemeId(pack.id) && selected(pack.id) == pack)
        val target = File(root, pack.id)
        // Move backups first. Otherwise an interrupted Flutter update can reappear after deletion.
        val moved = mutableListOf<Pair<File, File>>()
        try {
            for (original in backups(pack.id) + target) {
                val trash = File(root, ".trash-${java.util.UUID.randomUUID()}")
                Files.move(original.toPath(), trash.toPath())
                moved += original to trash
            }
            check(clear())
        } catch (failure: Throwable) {
            for ((original, trash) in moved.asReversed()) Files.move(trash.toPath(), original.toPath())
            throw failure
        }
        for ((_, trash) in moved) trash.discardThemeFolder()
    }

    @Synchronized fun export(pack: ThemePack, output: OutputStream) {
        check(pack == selected(pack.id))
        if (pack.folderPath != null) validateAssets(File(root, pack.id), pack, complete = true)
        val text = ThemePackParser.encodeToString(pack.copy(id = pack.publicId))
        val checked = ThemePackParser.parse(text)
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(text.encodeToByteArray())
            zip.closeEntry()
            for (name in checked.referencedFonts + checked.referencedImages) {
                val file = File(requireNotNull(pack.folderPath), name)
                require(file.canonicalFile == file && file.parentFile == File(root, pack.id))
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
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
