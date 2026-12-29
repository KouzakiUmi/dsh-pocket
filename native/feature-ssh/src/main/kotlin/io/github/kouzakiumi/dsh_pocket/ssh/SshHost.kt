package io.github.kouzakiumi.dsh_pocket.ssh

import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

internal enum class Problem {
    HOSTS, READ_KEY, SAVE, STALE, ADDRESS, USER, PORT, PASSWORD, PRIVATE_KEY, ATTACH,
    TRUST_CANCELLED, KEY_CHANGED, KEY_FORMAT, PASSPHRASE, NEEDS_PASSPHRASE, AUTH_PASSWORD, AUTH_KEY,
    CONNECTION, HANDSHAKE, NO_SHELL, START, START_TIMEOUT, MISSING_DSH, DSH_EXITED, SHARED,
    TUNNEL, TOKEN, LOGIN,
}

/** Exceptions reaching the UI must never carry SSH, process, credential, or HTTP response text. */
internal class SshFailure(val reason: Problem, val received: HostPin? = null) : Exception(reason.name)
internal fun failSsh(reason: Problem): Nothing = throw SshFailure(reason)

internal data class HostPin(val type: String, val fingerprint: String)

internal const val DEFAULT_COMMAND = "dsh web"
internal const val MAX_KEY_BYTES = 256 * 1024

/** Matches app/lib/remote/ssh/ssh_host_config.dart, including the stable secret namespace. */
internal data class SshHost(
    val id: String,
    val name: String,
    val host: String,
    val user: String,
    val port: Int = 22,
    val privateKey: Boolean = false,
    val attachOnly: Boolean = false,
    val remotePort: Int = 3080,
    val compression: Boolean = true,
    val launchCommand: String = DEFAULT_COMMAND,
    val workingDirectory: String? = null,
    val pin: HostPin? = null,
    val viewOrigin: String? = null,
) {
    val address: String get() = "$user@" + (if (':' in host) "[$host]" else host) + if (port == 22) "" else ":$port"

    fun validate() {
        if (host.isBlank() || host.length > 255 || host.any {
                it.isWhitespace() || it.isISOControl() || it in "/\\?#@[]"
            } || (host.count { it == ':' } == 1)
        ) failSsh(Problem.ADDRESS)
        if (user.isBlank() || user.any { it.isISOControl() }) failSsh(Problem.USER)
        if (port !in 1..65535) failSsh(Problem.PORT)
        if (attachOnly && remotePort !in 1..65535) failSsh(Problem.ATTACH)
        if (!attachOnly) {
            if (launchCommand.isBlank() || launchCommand.any { it.isISOControl() }) failSsh(Problem.START)
            if (workingDirectory?.any { it.isISOControl() } == true) failSsh(Problem.START)
        }
    }

    /** Display-only changes do not invalidate an authenticated connection. */
    fun sameConnection(other: SshHost) = copy(name = other.name) == other

    // The original target keeps the legacy bookmark keys. Match the upstream
    // view target, excluding trust pins so first trust cannot move a draft.
    val viewTarget: String get() {
        val target = buildJsonArray {
            add(host)
            add(port)
            add(user)
            add(if (attachOnly) "attachOnly" else "managed")
            if (attachOnly) add(remotePort) else add(launchCommand.trim())
            add(JsonNull)
            add(JsonNull)
        }
        return MessageDigest.getInstance("SHA-256").digest(target.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    val viewId: String get() {
        if (viewOrigin == null) return id
        val target = viewTarget
        return if (target == viewOrigin) id else "$id@$target"
    }

    fun encode(existing: JsonObject? = null): JsonObject = buildJsonObject {
        existing?.forEach { (key, value) ->
            if (key !in OPTIONAL_FIELDS && key !in SECRET_FIELDS) put(key, value)
        }
        put("id", id)
        put("name", name)
        put("host", host)
        put("port", port)
        put("user", user)
        put("auth", if (privateKey) "privateKey" else "password")
        put("dshMode", if (attachOnly) "attachOnly" else "managed")
        put("remotePort", remotePort)
        put("compression", compression)
        put("launchCommand", launchCommand)
        viewOrigin?.let { put("viewOrigin", it) }
        workingDirectory?.let { put("workingDirectory", it) }
        pin?.let {
            if (it.type.isNotEmpty()) put("hostKeyType", it.type)
            put("hostKeyFingerprint", it.fingerprint)
        }
    }

    companion object {
        private val OPTIONAL_FIELDS = setOf("workingDirectory", "hostKeyType", "hostKeyFingerprint", "viewOrigin")
        fun newId() = "ssh-" + UUID.randomUUID().toString().replace("-", "").take(16)

        fun decode(raw: JsonObject): SshHost {
            fun field(name: String): String? = (raw[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            fun required(name: String) = field(name)?.takeIf { it.isNotBlank() } ?: failSsh(Problem.HOSTS)
            val id = required("id")
            val host = required("host")
            val type = field("hostKeyType").orEmpty()
            val fingerprint = field("hostKeyFingerprint")
            // Corrupt trust or mode metadata must not silently enable first use or remote execution.
            if (("hostKeyFingerprint" in raw || type.isNotEmpty()) && fingerprint.isNullOrBlank()) {
                failSsh(Problem.HOSTS)
            }
            val attach = when {
                "dshMode" !in raw || field("dshMode") == "managed" -> false
                field("dshMode") == "attachOnly" -> true
                else -> failSsh(Problem.HOSTS)
            }
            val remote = (raw["remotePort"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..65535 }
            if (attach && remote == null) failSsh(Problem.HOSTS)
            val port = if ("port" in raw) {
                (raw["port"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..65535 } ?: failSsh(Problem.HOSTS)
            } else 22
            return SshHost(
                id = id,
                name = field("name")?.takeIf { it.isNotBlank() } ?: host,
                host = host,
                user = required("user"),
                port = port,
                privateKey = field("auth") == "privateKey",
                attachOnly = attach,
                remotePort = remote ?: 3080,
                compression = (raw["compression"] as? JsonPrimitive)?.booleanOrNull ?: true,
                launchCommand = field("launchCommand")?.trim()?.ifEmpty { null } ?: DEFAULT_COMMAND,
                workingDirectory = field("workingDirectory")?.trim()?.ifEmpty { null },
                pin = fingerprint?.let { HostPin(type, it) },
                viewOrigin = if ("viewOrigin" in raw) required("viewOrigin") else null,
            )
        }
    }
}

internal val SECRET_FIELDS = listOf("password", "privateKey", "passphrase", "attachToken")

/** Never make this a data class. Keep secrets out of saved state, routes, preferences and diagnostics. */
internal class SshSecrets(
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val attachToken: String = "",
) {
    fun forHost(host: SshHost): SshSecrets {
        host.validate()
        if (host.privateKey) {
            if (privateKey.isBlank()) failSsh(Problem.PRIVATE_KEY)
            if (!privateKey.trimStart().startsWith("-----BEGIN ") || privateKey.length > MAX_KEY_BYTES) {
                failSsh(Problem.KEY_FORMAT)
            }
        } else if (password.isEmpty()) failSsh(Problem.PASSWORD)
        if (host.attachOnly && attachToken.isBlank()) failSsh(Problem.ATTACH)
        return SshSecrets(
            password = if (host.privateKey) "" else password,
            privateKey = if (host.privateKey) privateKey.trim() else "",
            passphrase = if (host.privateKey) passphrase else "",
            attachToken = if (host.attachOnly) attachToken.trim() else "",
        )
    }

    fun values() = listOf(password, privateKey, passphrase, attachToken)
}
