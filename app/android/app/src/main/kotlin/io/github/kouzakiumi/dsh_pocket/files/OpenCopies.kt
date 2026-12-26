package io.github.kouzakiumi.dsh_pocket.files

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

internal object OpenCopies {
    /** A file name without path separators or control characters. */
    fun safeName(name: String): String {
        val cleaned = name.substringAfterLast('/').replace(Regex("[\\u0000-\\u001f\\\\:*?\"<>|]"), "_").trim()
        return cleaned.ifEmpty { "file" }
    }

    /** Stable per-source copies: another source cannot replace an already shared URI. */
    internal fun copyForOpen(
        file: File,
        root: File,
        name: String,
        copy: (File, File) -> Unit = { from, to -> from.copyTo(to, overwrite = true) },
    ): File {
        val source = file.canonicalFile
        val key = MessageDigest.getInstance("SHA-256")
            .digest(source.path.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        val target = File(File(root, key), safeName(name))
        val directory = target.parentFile!!
        directory.mkdirs()
        val temporary = File.createTempFile(".open-", ".part", directory)
        try {
            copy(source, temporary)
            // An older URI stays readable until its complete replacement is ready.
            Files.move(temporary.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            return target
        } finally {
            temporary.delete()
        }
    }
}
