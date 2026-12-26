package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.NamespacedSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.noise.X25519KeyPair
import io.github.kouzakiumi.dsh_pocket.noise.fromBase64Url
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal class ComputerFailure(val code: String) : IOException(code)

internal fun gatewayId(key: String): String {
    require(key.length == 43)
    val bytes = fromBase64Url(key)
    require(bytes.size == 32 && bytes.any { it != 0.toByte() })
    return MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
}

internal fun computerLabel(value: String): String =
    value.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(96)

internal class GatewayAddress(val host: String, val port: Int) {
    companion object {
        private val format = Regex("""(?:\[([a-fA-F0-9:.]+)]|([A-Za-z0-9.-]+)):(\d{1,5})""")

        fun parse(value: String): GatewayAddress? {
            if (value.length !in 3..260) return null
            val match = format.matchEntire(value) ?: return null
            val (ipv6, name, number) = match.destructured
            val port = number.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            if (ipv6.isNotEmpty()) {
                if (':' !in ipv6 || runCatching { URI("http://[$ipv6]:$port").host }.getOrNull() == null) return null
            } else {
                if (runCatching { URI("http://$name:$port").host }.getOrNull() == null) return null
            }
            return GatewayAddress(ipv6.ifEmpty { name }, port)
        }
    }
}

private fun addresses(values: List<String>) =
    values.map(String::trim).filter { GatewayAddress.parse(it) != null }.distinct().take(16)

internal data class PairedComputer(val key: String, val name: String, val addresses: List<String>) {
    val id: String = gatewayId(key)

    fun lastUsed(address: String) = copy(addresses = listOf(address) + addresses.filterNot { it == address })

    fun json(): JSONObject = JSONObject().put("key", key).put("name", name).put("addresses", JSONArray(addresses))

    companion object {
        fun read(item: JSONObject?): PairedComputer? {
            if (item == null) return null
            val key = item.opt("key") as? String ?: return null
            val name = item.opt("name") as? String ?: return null
            val raw = item.optJSONArray("addresses") ?: JSONArray()
            return runCatching {
                val list = addresses((0 until raw.length()).mapNotNull { raw.opt(it) as? String })
                PairedComputer(key, computerLabel(name).ifEmpty { gatewayId(key) }, list)
            }.getOrNull()
        }
    }
}

/** Kept in memory until confirmation only. The one-time value must never become a preference or log. */
internal class ComputerOffer(val computer: PairedComputer, val secret: String) {
    companion object {
        fun parse(text: String): ComputerOffer? = runCatching {
            require(text.length <= 8192)
            val uri = URI(text.trim())
            require(uri.scheme.equals("dshgo", true) && uri.rawAuthority.equals("pair", true))
            require(uri.rawPath.orEmpty() in listOf("", "/") && uri.rawFragment == null)
            val parts = mutableMapOf<String, String>()
            for (field in requireNotNull(uri.rawQuery).split('&')) {
                val key = URLDecoder.decode(field.substringBefore('='), "UTF-8")
                val value = URLDecoder.decode(field.substringAfter('=', ""), "UTF-8")
                require(parts.put(key, value) == null)
            }
            require(parts["v"] == "1")
            val secret = parts.getValue("s")
            require(secret.length in 1..256)
            fromBase64Url(secret).fill(0)
            val key = parts.getValue("k")
            val targets = addresses(parts.getValue("a").split(','))
            // A pairing secret is only sent to the addresses displayed in the confirmation.
            require(targets.isNotEmpty())
            val name = computerLabel(parts["n"].orEmpty()).ifEmpty { targets.first() }
            ComputerOffer(PairedComputer(key, name, targets), secret)
        }.getOrNull()
    }
}

/** Wire-compatible with computers_state.dart and the 'remote.' prefix in secret_store.dart. */
internal class ComputerStore(private val prefs: PrefsStore, secure: SecretStore) {
    private val secrets = NamespacedSecretStore(secure, "remote.gateway.")

    suspend fun identity(pairing: Boolean): X25519KeyPair = identityLock.withLock {
        val secret = secrets.read("private")
        val public = secrets.read("public")
        val pair = when {
            secret != null -> {
                val bytes = fromBase64Url(secret)
                try {
                    X25519KeyPair.fromPrivateKey(bytes)
                } finally {
                    bytes.fill(0)
                }
            }
            public != null || !pairing -> throw ComputerFailure("identity")
            else -> X25519KeyPair.generate()
        }
        try {
            if (public != null && public != pair.publicKeyBase64Url) throw ComputerFailure("identity")
            if (secret == null) secrets.write("private", pair.privateKeyBase64Url)
            // If a previous process ended between writes the public key is recoverable.
            if (public == null) secrets.write("public", pair.publicKeyBase64Url)
            pair
        } catch (failure: Throwable) {
            pair.close()
            throw failure
        }
    }

    private fun records(): JSONArray = prefs.string(COMPUTERS)?.let { JSONArray(it) } ?: JSONArray()

    fun changes() = prefs.changes(setOf(COMPUTERS))

    fun all(): List<PairedComputer> = synchronized(recordsLock) {
        val raw = records()
        (0 until raw.length()).mapNotNull { PairedComputer.read(raw.optJSONObject(it)) }.distinctBy { it.id }
    }

    fun remember(computer: PairedComputer, pairing: Boolean) = update(computer.key, computer, pairing)

    fun forget(computer: PairedComputer) = synchronized(recordsLock) {
        val active = prefs.string("active_host")?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (active?.optString("kind") == "computer" && active.optString("id") == computer.id) {
            if (!prefs.remove("active_host")) throw ComputerFailure("storage")
        }
        update(computer.key, null, false)
    }

    private fun update(key: String, next: PairedComputer?, allowNew: Boolean) = synchronized(recordsLock) {
        val current = records()
        val changed = JSONArray()
        var found = false
        for (i in 0 until current.length()) {
            val old = PairedComputer.read(current.optJSONObject(i))
            if (old?.key == key) {
                if (!found && next != null) changed.put(next.json())
                found = true
            } else {
                if (next != null && old?.id == next.id) throw ComputerFailure("identity")
                // Preserve future-version or unreadable records from other installations.
                changed.put(current.get(i))
            }
        }
        if (!found && !allowNew) throw ComputerFailure("unknown")
        if (!found && next != null) changed.put(next.json())
        if (!prefs.putString(COMPUTERS, changed.toString())) throw ComputerFailure("storage")
        Unit
    }

    companion object {
        private const val COMPUTERS = "paired_computers"
        private val recordsLock = Any()
        private val identityLock = Mutex()
    }
}

/** Safe preflight for the shell's intent router. Parsing never contacts a peer or persists the link. */
fun isComputerPairOffer(text: String): Boolean = ComputerOffer.parse(text) != null
