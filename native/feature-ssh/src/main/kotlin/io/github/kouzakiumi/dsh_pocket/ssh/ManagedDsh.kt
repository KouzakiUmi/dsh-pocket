package io.github.kouzakiumi.dsh_pocket.ssh

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred

internal class DshEndpoint(val port: Int, val token: String, val home: String? = null)

internal enum class ManagedAction { OPEN, RESTART, RESUME }

/** Shared remote state and process ownership rules from remote_bootstrap.dart. */
internal class ManagedDsh(host: SshHost, action: ManagedAction, windows: Boolean) {
    val marker = "DSHAPP_" + UUID.randomUUID().toString().replace("-", "")
    val command: String
    val input: ByteArray

    init {
        if (host.attachOnly) failSsh(Problem.ATTACH)
        host.validate()
        val script = buildString {
            appendLine("unset DSHAPP_SCRIPT")
            appendLine("TAG=$marker")
            appendLine("ACTION=${action.name.lowercase()}")
            appendLine("WINDOWS=" + if (windows) "yes" else "no")
            appendLine("START=${quote(host.launchCommand)}")
            appendLine("CWD=${path(host.workingDirectory.orEmpty())}")
            appendLine("set -- ${arguments(host.launchCommand)}")
            appendLine(asset("managed.sh"))
        }.toByteArray()
        if (windows) {
            val launcher = asset("windows.ps1").toByteArray(Charsets.UTF_16LE)
            command = "powershell -NoProfile -NonInteractive -EncodedCommand " + Base64.getEncoder().encodeToString(launcher)
            input = (Base64.getEncoder().encodeToString(script) + "\n").toByteArray(Charsets.US_ASCII)
        } else {
            // No profile, directory or launch command text passes through the user's login shell.
            command = "sh -lc 'exec sh -s'"
            input = script
        }
    }

    companion object {
        private fun asset(name: String): String =
            ManagedDsh::class.java.getResourceAsStream("/dsh/ssh/$name")?.bufferedReader()?.use { it.readText() }
                ?: failSsh(Problem.START)

        private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

        internal fun path(value: String) = when {
            value == "~" -> "\"\$HOME\""
            value.startsWith("~/") -> "\"\$HOME\"/" + quote(value.drop(2))
            else -> quote(value)
        }

        // Accept an executable path and optional profile arguments. Do not evaluate shell syntax,
        // redirects, command substitutions, or extra listen/port flags from a saved profile.
        internal fun arguments(value: String): String {
            val words = Regex("""'[^']*'|"[^"]*"|[^\s'"]+""").findAll(value).map { it.value }.toList()
            if (words.size < 2 || words.joinToString(" ") != value.trim()) failSsh(Problem.START)
            val argv = words.map { it.removeSurrounding("\"").removeSurrounding("'") }
            if (argv.last() != "web" || argv.first().substringAfterLast('/') != "dsh" ||
                argv.drop(1).any { it.substringBefore('=') in setOf("--host", "--port", "--token", "--open", "--") }
            ) failSsh(Problem.START)
            return argv.mapIndexed { index, word -> if (index == 0) path(word) else quote(word) }.joinToString(" ")
        }

        internal fun resolve(path: String?, home: String?): String? {
            val p = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (home.isNullOrBlank()) return p
            if (p == "~") return home
            if (p.startsWith("~/")) return home.trimEnd('/') + p.drop(1)
            if (Regex("^[A-Za-z]:/").containsMatchIn(home)) {
                Regex("/([A-Za-z])(/.*)?").matchEntire(p)?.let {
                    return it.groupValues[1].uppercase() + ":" + it.groupValues[2].ifEmpty { "/" }
                }
            }
            return p
        }
    }
}

/**
 * The SSH session may outlive the bootstrap process. Finish on a complete, per-run marked line,
 * drain unrelated banners silently and bound memory even if a remote shell never writes a newline.
 */
internal class LaunchReply(private val marker: String) : OutputStream() {
    val result = CompletableDeferred<DshEndpoint>()
    private val line = ByteArrayOutputStream()
    private var home: String? = null
    private var total = 0

    override fun write(b: Int) {
        if (result.isCompleted) return
        if (++total > 128 * 1024 || line.size() >= 32 * 1024) {
            fail(Problem.START)
        } else if (b == 10) {
            val text = String(line.toByteArray(), Charsets.UTF_8).trimEnd('\r')
            line.reset()
            if (text.startsWith("$marker ")) parse(text.drop(marker.length + 1))
        } else {
            line.write(b)
        }
    }

    override fun close() {
        if (!result.isCompleted) fail(if (home == null) Problem.NO_SHELL else Problem.START)
    }

    private fun fail(reason: Problem) {
        result.completeExceptionally(SshFailure(reason))
    }

    private fun parse(record: String) {
        val value = record.substringAfter(' ', "")
        when (record.substringBefore(' ')) {
            "home" -> home = value
            "nodsh" -> fail(Problem.MISSING_DSH)
            "timeout" -> fail(Problem.START_TIMEOUT)
            "exited" -> fail(Problem.DSH_EXITED)
            "shared" -> fail(Problem.SHARED)
            "start", "stopped" -> fail(Problem.START)
            "reuse", "started" -> {
                val endpoint = runCatching {
                    val url = URI(Regex("""https?://\S+""").find(value)!!.value)
                    require(url.scheme == "http" && url.host == "127.0.0.1" && url.port in 1..65535)
                    require(url.rawUserInfo == null && url.rawPath in listOf("", "/"))
                    val encoded = url.rawQuery.split('&').single { it.startsWith("token=") }.drop(6)
                    val token = URLDecoder.decode(encoded, "UTF-8")
                    require(token.isNotBlank() && token.none { it.isISOControl() })
                    DshEndpoint(url.port, token, home)
                }.getOrNull()
                if (endpoint != null) result.complete(endpoint)
                else fail(if (record.startsWith("reuse ")) Problem.SHARED else Problem.START)
            }
        }
    }
}
