package io.github.kouzakiumi.dsh_pocket.media

import io.github.kouzakiumi.dsh_pocket.share.ShareNames
import java.io.File
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption

internal object MediaFiles {
    /** Own the chosen name before writing; another save must choose its own target. */
    internal fun writeUnique(dir: File, name: String, bytes: ByteArray): File =
        writeUnique(dir, name) { it.write(bytes) }

    /** Stream only after CREATE_NEW grants ownership of the destination. */
    internal fun writeUnique(dir: File, name: String, write: (OutputStream) -> Unit): File {
        require(name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name)
        while (true) {
            val target = ShareNames.unique(dir, name)
            val output = try {
                Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            } catch (_: FileAlreadyExistsException) {
                continue
            }
            try {
                output.use(write)
                return target
            } catch (error: Throwable) {
                try {
                    Files.deleteIfExists(target.toPath())
                } catch (cleanup: Throwable) {
                    error.addSuppressed(cleanup)
                }
                throw error
            }
        }
    }
}
