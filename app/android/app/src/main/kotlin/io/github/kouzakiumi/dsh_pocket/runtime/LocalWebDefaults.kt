package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Personal edition: remove the Web's incoming QR/pairing service, not the phone's outgoing connections.
 * A launch overlay does not edit anyone's installed profile or require replacing the engine image.
 * This is an application-owned command-line overlay, not an edit to an installed profile. */
internal object LocalWebDefaults {
    const val PATH = "/etc/dsh-app/local-web-defaults.patch.yml"
    const val YAML = """- id: remote-connection
  name: '@deepseek-ai/dsh-client-remote-connection'
  disabled: true
"""
    fun write(rootfs: File) {
        val target = File(rootfs, PATH.removePrefix("/"))
        val dir = target.parentFile
        require(dir != null && dir.canonicalFile == dir.absoluteFile && dir.isDirectory) { "Invalid local web policy directory" }
        if (Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS) && target.length() == YAML.length.toLong() && target.readText() == YAML) return
        val tmp = File.createTempFile(".local-web-", ".tmp", dir)
        try {
            tmp.writeText(YAML)
            check(tmp.setReadable(true, false) && tmp.renameTo(target)) { "Cannot publish local web defaults" }
        } finally { tmp.delete() }
    }

    fun launchArg(arg: String): String? {
        val web = "/usr/local/bin/dsh web "
        val at = arg.indexOf(web)
        if (at < 0 || arg.indexOf(web, at + 1) >= 0 || arg.contains("--profile")) return null
        val insert = at + web.length
        return arg.substring(0, insert) + "--patch $PATH " + arg.substring(insert)
    }
}
