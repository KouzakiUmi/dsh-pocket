package io.github.kouzakiumi.dsh_pocket.links

import java.io.File
import java.nio.file.Files

/** Protects only copies still in progress; completed arrivals retain the existing cache policy. */
internal object LinkCopySlots {
    private val lock = Any()
    private val active = HashSet<File>()

    fun <T> withSlot(root: File, copy: (File) -> T): T {
        val slot = synchronized(lock) {
            val old = root.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            for (candidate in old.drop(KEEP_FILES)) {
                if (candidate !in active) candidate.deleteRecursively()
            }
            // Creation and registration share the prune lock: no unprotected visible new slot.
            Files.createTempDirectory(root.toPath(), "arrival-").toFile().also { active += it }
        }
        try {
            return copy(slot) // Provider I/O must not block other arrivals' admission or copies.
        } finally {
            synchronized(lock) { active -= slot }
        }
    }

    private const val KEEP_FILES = 6

    /** At most 120 UTF-16 units / 255 UTF-8 bytes, keeping a fitting suffix and whole code points. */
    fun safeName(name: String): String {
        val cleaned = wellFormedName(name.substringAfterLast('/')).replace(Regex("[\\u0000-\\u001f\\\\:*?\"<>|]"), "_").trim()
        val safe = cleaned.ifEmpty { "shared" }
        if (safe == "." || safe == "..") return "shared"
        if (safe.length <= 120 && safe.toByteArray(Charsets.UTF_8).size <= 255) return safe
        val dot = safe.lastIndexOf('.')
        val suffix = if (dot > 0 && dot < safe.lastIndex) safe.substring(dot) else ""
        val suffixBytes = suffix.toByteArray(Charsets.UTF_8).size
        if (suffix.length in 1 until 120 && suffixBytes in 1 until 255) {
            val stem = namePrefix(safe.substring(0, dot), 120 - suffix.length, 255 - suffixBytes)
            if (stem.isNotEmpty()) return stem + suffix
        }
        return namePrefix(safe, 120, 255)
    }

    /** Filesystem encoders need not replace malformed UTF-16 like CharsetEncoder does. */
    private fun wellFormedName(text: String): String = buildString(text.length) {
        var index = 0
        while (index < text.length) {
            val current = text[index++]
            if (Character.isHighSurrogate(current)) {
                if (index < text.length && Character.isLowSurrogate(text[index])) {
                    append(current)
                    append(text[index++])
                } else append('\uFFFD')
            } else append(if (Character.isLowSurrogate(current)) '\uFFFD' else current)
        }
    }

    private fun namePrefix(text: String, maxUnits: Int, maxBytes: Int): String {
        var end = 0
        var bytes = 0
        while (end < text.length) {
            val point = text.codePointAt(end)
            val units = Character.charCount(point)
            val size = when {
                point <= 0x7f -> 1
                point <= 0x7ff -> 2
                point <= 0xffff -> 3
                else -> 4
            }
            if (end + units > maxUnits || bytes + size > maxBytes) break
            end += units
            bytes += size
        }
        return text.substring(0, end)
    }
}
