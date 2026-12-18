package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Native Android launch planning for the bundled non-Root PRoot guest.
 * Preserve the tracer, mounts, env -i and launch overlay order byte for byte.
 * Custom shims and unsupported manifests stay on the original command. */
object NativeProotLaunch {
    const val NODE = "/opt/node/bin/node"
    const val CLI = "/opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js"
    const val PID = "/opt/dsh-go/direct/proot-pid.mjs"
    const val WEB = "/opt/dsh-go/local-web.mjs"
    private const val SHIM_SHA256 = "079214d9c90605cb0ca79ef181d601d78768ebac2c6b59991b60cadbf60a4b19"

    fun bundled(rootfs: File): Boolean = try {
        val shim = File(rootfs, "usr/local/bin/dsh")
        fun regular(file: File) = Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        regular(shim) && shim.length() == 491L && shim.canExecute() &&
            listOf(NODE, CLI, PID, WEB).all { regular(File(rootfs, it.removePrefix("/"))) } &&
            MessageDigest.getInstance("SHA-256").digest(shim.readBytes()).joinToString("") { "%02x".format(it) } == SHIM_SHA256
    } catch (_: java.io.IOException) { false }
      catch (_: SecurityException) { false }

    /** Select the fast path only for an ordinary, first-choice PRoot launch.
     * In particular, an explicit rescue or compatibility fallback must stay unchanged. */
    fun plan(argv: List<String>, safe: Boolean, fallback: Boolean, supported: () -> Boolean): List<String>? {
        if (safe || fallback || argv.firstOrNull()?.substringAfterLast('/') != "libproot.so") return null
        val env = argv.indexOf("/usr/bin/env")
        val shell = argv.size - 3
        if (env < 1 || shell < env + 2 || argv[env + 1] != "-i") return null
        if (argv[shell] != "/bin/sh" || argv[shell + 1] != "-c") return null
        for (i in env + 2 until shell) if (argv[i].indexOf('=') <= 0) return null
        val args = try { webArguments(argv.last()) } catch (_: IllegalArgumentException) { return null }
        if (!supported()) return null
        return argv.take(shell) + listOf(NODE, "--import=$PID", "--import=$WEB", CLI) + args
    }

    /** Reject an unknown future shell template rather than interpreting shell syntax ourselves. */
    fun webArguments(command: String): List<String> {
        val prefix = "echo \$\$ > /tmp/dsh-web.pid; exec /usr/local/bin/dsh "
        require(command.startsWith(prefix)) { "direct engine: unsupported launch template" }
        val text = command.removePrefix(prefix)
        require(Regex("[A-Za-z0-9_./ :\\-]+").matches(text)) { "direct engine: unsupported launch syntax" }
        val args = text.trim().split(Regex(" +"))
        require(args.firstOrNull() == "web") { "direct engine: only the web profile can run directly" }
        var i = 1
        var port = false
        var host = false
        while (i < args.size) {
            when (args[i]) {
                "--no-open" -> i++
                "--patch" -> {
                    require(i + 1 < args.size && args[i + 1].startsWith('/')) { "direct engine: invalid patch argument" }
                    i += 2
                }
                "--host" -> {
                    require(!host && args.getOrNull(i + 1) == "127.0.0.1") { "direct engine: loopback host required" }
                    host = true; i += 2
                }
                "--port" -> {
                    require(!port && args.getOrNull(i + 1)?.toIntOrNull() in 1..65535) { "direct engine: invalid port" }
                    port = true; i += 2
                }
                else -> throw IllegalArgumentException("direct engine: unsupported web flag ${args[i]}")
            }
        }
        require(port && host) { "direct engine: host and port required" }
        return args
    }
}
