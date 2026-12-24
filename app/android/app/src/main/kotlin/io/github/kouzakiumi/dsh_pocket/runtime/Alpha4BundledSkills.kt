package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Mobile Office guidance for recognized factory content and the legacy alpha4 host overlay. */
internal object Alpha4BundledSkills {
    const val OFFICE = "opt/dsh/node_modules/@deepseek-ai/dsh-skill-office/assets/office/SKILL.md"
    const val HOST_PATCH = "/etc/dsh-app/dsh-web.patch.yml"
    const val GENERATED_HOST_PATCH = "/etc/dsh-app/dsh-go-host-alpha4.patch.yml"

    private const val OFFICE_SHA = "dde9750e8f23e72655838c817c18aa120cf2895a14ad285b68c84941960340ed"
    private const val HOST_SHA = "157b0efbfe7bcf7336e4f0923d61f1fce24a5b151a8b136a12c0e7fdd19f21d5"

    // Resolve from the running dsh CLI, which is in the same node_modules tree in
    // both PRoot and direct mode. The launch overlay itself lives under /etc.
    private const val FILESYSTEM = "            name: '@deepseek-ai/dsh-skill-filesystem'\n"
    private const val SKILL_DIR = """            config:
              customSkillDirs:
                - !!js process.getBuiltinModule('node:path').join(process.getBuiltinModule('node:path').dirname(process.getBuiltinModule('node:module').createRequire(process.argv[1]).resolve('@deepseek-ai/dsh-agent-preset/package.json')), 'skills')
"""

    fun prepare(rootfs: File, launch: String, coreVersion: String, officeAsset: () -> ByteArray): String {
        val root = rootfs.canonicalFile
        val office = File(root, OFFICE)
        if (stockFile(office, 1174, OFFICE_SHA) != null) {
            // Change only the packaged default. Users may disable the provider
            // or select a custom assetRoot in their profile; both remain effective.
            publish(office, officeAsset())
        }
        // Newer Core versions package their host overlay in their own engine layer.
        if (coreVersion != "0.2.3-alpha.4") return launch
        val argument = "--patch $HOST_PATCH "
        if (!launch.contains(argument)) return launch
        val stock = stockFile(File(root, HOST_PATCH.removePrefix("/")), 11287, HOST_SHA)
            ?: return launch
        val corrected = stock.toString(Charsets.UTF_8).replace(FILESYSTEM, FILESYSTEM + SKILL_DIR)
        // The original /etc file belongs to the runtime upgrade inventory.
        // Only point this launch at the sibling generated from its recognised input.
        publish(File(root, GENERATED_HOST_PATCH.removePrefix("/")), corrected.toByteArray())
        return launch.replace(argument, "--patch $GENERATED_HOST_PATCH ")
    }

    private fun stockFile(file: File, length: Long, sha256: String): ByteArray? {
        if (file.length() != length || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) ||
            file.canonicalFile != file) return null
        val bytes = file.readBytes()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return bytes.takeIf { digest == sha256 }
    }

    private fun publish(target: File, bytes: ByteArray) {
        if (Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS) && target.length() == bytes.size.toLong()
            && target.readBytes().contentEquals(bytes)) return
        val tmp = File.createTempFile(".dsh-go-skill-", ".tmp", target.parentFile)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.setReadable(true, false)) {
                throw IOException("Could not publish the mobile skill update")
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}
