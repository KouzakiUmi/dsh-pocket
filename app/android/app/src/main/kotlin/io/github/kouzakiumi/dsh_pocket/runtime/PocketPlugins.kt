package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.util.zip.ZipInputStream

/** Seed only a new regular web profile. Once published the whole project belongs to
 * Core's plugin manager, including upgrades, removals and changes to the enabled list. */
internal object PocketPlugins {
    const val ASSET = "dsh-pocket-plugins.zip"

    fun installIfNew(rootfs: File, safe: Boolean, open: () -> InputStream): Boolean {
        if (safe) return false
        var parent = rootfs.toPath()
        for (part in listOf("root", ".dsh", "profiles")) {
            parent = parent.resolve(part)
            if (!Files.exists(parent, NOFOLLOW_LINKS)) Files.createDirectory(parent)
            // Never place files through a user-managed link, even if it is dangling.
            if (!Files.isDirectory(parent, NOFOLLOW_LINKS)) return false
        }
        val profile = parent.resolve("web")
        if (Files.exists(profile, NOFOLLOW_LINKS)) return false

        // Stage beside the profiles directory so Core cannot discover a partial profile.
        val stage = Files.createTempDirectory(parent.parent, ".pocket-web-")
        try {
            ZipInputStream(open().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name
                    require(!entry.isDirectory && '\\' !in path && path.split('/').none { it == ".." || it == "." || it.isEmpty() })
                    val target = stage.resolve(path)
                    Files.createDirectories(target.parent)
                    Files.newOutputStream(target, CREATE_NEW).use { zip.copyTo(it) }
                }
            }
            check(Files.isRegularFile(stage.resolve("package.json"))) { "Missing bundled web profile" }
            // No REPLACE_EXISTING. A concurrent import must never lose its profile.
            Files.move(stage, profile)
            return true
        } finally {
            stage.toFile().deleteRecursively()
        }
    }
}
