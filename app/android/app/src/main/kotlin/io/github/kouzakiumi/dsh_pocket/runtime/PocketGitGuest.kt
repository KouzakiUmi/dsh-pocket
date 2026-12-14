package io.github.kouzakiumi.dsh_pocket.runtime

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** No login material enters the guest image. Keep local Git config and custom executables intact. */
internal object PocketGitGuest {
    fun install(context: Context, root: File) {
        install(root) { context.assets.open("pocket-github/$it").use { stream -> stream.readBytes() } }
    }

    internal fun install(root: File, asset: (String) -> ByteArray) {
        val launcher = root.toPath().resolve("usr/local/bin/gh")
        val config = root.toPath().resolve("etc/gitconfig")
        for (target in listOf(launcher, config)) {
            val dir = target.parent
            check(dir.toFile().canonicalFile == dir.toFile().absoluteFile) { "Unexpected Pocket Git directory" }
            val executable = target == launcher
            val content = asset(if (executable) "gh" else "gitconfig")
            if (Files.exists(target, NOFOLLOW_LINKS)) {
                if (Files.isSymbolicLink(target)) {
                    if (!executable || Files.readSymbolicLink(target).toString() != "../../../opt/node/bin/gh") continue
                } else {
                    if (!Files.isRegularFile(target, NOFOLLOW_LINKS) || Files.size(target) > 65536) continue
                    val old = Files.readAllBytes(target)
                    if (old.contentEquals(content)) continue
                    // Never overwrite a user-edited Git configuration or a separately installed gh.
                    if (!executable || !old.decodeToString().startsWith("#!/opt/python/bin/python3 -IS\n# DSH Pocket GitHub CLI adapter.")) continue
                }
            }
            val staged = Files.createTempFile(dir, ".pocket-github-", ".tmp")
            try {
                Files.write(staged, content)
                if (executable) check(staged.toFile().setExecutable(true, true)) { "Cannot enable gh launcher" }
                Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(staged)
            }
        }
    }
}
