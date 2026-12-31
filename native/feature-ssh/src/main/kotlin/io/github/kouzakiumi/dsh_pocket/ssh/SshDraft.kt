package io.github.kouzakiumi.dsh_pocket.ssh

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Activity-local form. Never use rememberSaveable or put a credential into a restored text field. */
internal class SshDraft(val original: SshHost? = null, private val saved: SshSecrets = SshSecrets()) {
    private val id = original?.id ?: SshHost.newId()
    private var pinned by mutableStateOf<SshHost?>(null)
    private var resetOriginal by mutableStateOf(false)
    var name by mutableStateOf(original?.name.orEmpty())
    var host by mutableStateOf(original?.host.orEmpty())
    var user by mutableStateOf(original?.user.orEmpty())
    var port by mutableStateOf((original?.port ?: 22).toString())
    var useKey by mutableStateOf(original?.privateKey == true)
    var password by mutableStateOf("")
    var key by mutableStateOf("")
    var passphrase by mutableStateOf("")
    var attachOnly by mutableStateOf(original?.attachOnly == true)
    var remotePort by mutableStateOf((original?.remotePort ?: 3080).toString())
    var token by mutableStateOf("")
    var compression by mutableStateOf(original?.compression != false)
    var command by mutableStateOf(original?.launchCommand ?: DEFAULT_COMMAND)
    var directory by mutableStateOf(original?.workingDirectory.orEmpty())

    // Compare the original form, including incomplete edits, without snapshotting or copying credentials.
    val dirty: Boolean get() = name != original?.name.orEmpty() || host != original?.host.orEmpty() ||
        user != original?.user.orEmpty() || port != (original?.port ?: 22).toString() ||
        useKey != (original?.privateKey == true) || attachOnly != (original?.attachOnly == true) ||
        remotePort != (original?.remotePort ?: 3080).toString() || compression != (original?.compression != false) ||
        command != (original?.launchCommand ?: DEFAULT_COMMAND) || directory != original?.workingDirectory.orEmpty() ||
        password.isNotEmpty() || key.isNotEmpty() || passphrase.isNotEmpty() || token.isNotEmpty() ||
        pin != original?.pin

    private fun matches(value: SshHost) = value.host == host.trim() && value.port == port.trim().toIntOrNull()
    val pin get() = pinned?.takeIf(::matches)?.pin ?: original?.takeIf { !resetOriginal && matches(it) }?.pin
    private val sameLogin get() = original != null && original.host == host.trim() &&
        original.port == port.trim().toIntOrNull() && original.user == user.trim()
    val keepPassword get() = sameLogin && original?.privateKey == false && saved.password.isNotEmpty()
    val keepKey get() = sameLogin && original?.privateKey == true && saved.privateKey.isNotBlank()
    val keepPassphrase get() = keepKey && key.isBlank() && saved.passphrase.isNotEmpty()
    val keepToken get() = sameLogin && original?.attachOnly == true &&
        original.remotePort == remotePort.toIntOrNull() && saved.attachToken.isNotBlank()

    fun accept(host: SshHost, pin: HostPin) {
        pinned = host.copy(pin = pin)
    }

    fun reset() {
        if (original != null && matches(original)) resetOriginal = true
        pinned = null
    }

    fun snapshot(): Pair<SshHost, SshSecrets> {
        val host = SshHost(
            id = id,
            name = name.trim().ifEmpty { host.trim() },
            host = host.trim(),
            user = user.trim(),
            port = port.trim().toIntOrNull() ?: 0,
            privateKey = useKey,
            attachOnly = attachOnly,
            remotePort = remotePort.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: if (attachOnly) 0 else 3080,
            compression = compression,
            launchCommand = command.trim().ifEmpty { DEFAULT_COMMAND },
            workingDirectory = directory.trim().ifBlank { null },
            pin = pin,
        )
        val secrets = SshSecrets(
            password = if (keepPassword && password.isEmpty()) saved.password else password,
            privateKey = if (keepKey && key.isBlank()) saved.privateKey else key,
            passphrase = if (keepPassphrase && passphrase.isEmpty()) saved.passphrase else passphrase,
            attachToken = if (keepToken && token.isBlank()) saved.attachToken else token,
        ).forHost(host)
        if (!host.attachOnly) ManagedDsh.arguments(host.launchCommand)
        return host to secrets
    }
}

internal fun readKey(input: InputStream): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val count = input.read(buffer)
        if (count == -1) break
        if (count <= 0 || bytes.size() + count > MAX_KEY_BYTES) failSsh(Problem.KEY_FORMAT)
        bytes.write(buffer, 0, count)
    }
    return bytes.toString("UTF-8").trim().also {
        if (!it.startsWith("-----BEGIN ") || "PRIVATE KEY-----" !in it) failSsh(Problem.KEY_FORMAT)
    }
}
