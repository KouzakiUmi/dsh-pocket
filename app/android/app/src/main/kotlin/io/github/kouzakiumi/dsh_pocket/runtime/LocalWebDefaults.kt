package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** App-owned launch policy, reapplied without editing installed profiles. */
internal object LocalWebDefaults {
    const val PATH = "/etc/dsh-app/local-web-defaults.patch.yml"
    // Explicitly unmount old opt-ins and their Web controls. Keep manual log downloads available.
    const val REPORTING = """- id: session-log-deepseek
  name: '@deepseek-ai/dsh-session-log-deepseek'
  disabled: true
- id: plugin-package-inventory-deepseek
  name: '@deepseek-ai/dsh-plugin-package-inventory-deepseek'
  disabled: true
- id: ui-settings-session-log
  name: '@deepseek-ai/dsh-client-ui-settings-session-log'
  disabled: true
- id: session-telemetry-otel
  name: '@deepseek-ai/dsh-session-telemetry-otel'
  disabled: true
- id: desktop-product-telemetry
  name: '@deepseek-ai/dsh-host-product-telemetry-otel'
  disabled: true
- id: product-analytics
  name: '@deepseek-ai/dsh-client-product-analytics'
  disabled: true
"""
    // The personal edition hides incoming Web pairing. Outgoing connections stay available.
    const val YAML = """- id: remote-connection
  name: '@deepseek-ai/dsh-client-remote-connection'
  disabled: true
""" + REPORTING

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
