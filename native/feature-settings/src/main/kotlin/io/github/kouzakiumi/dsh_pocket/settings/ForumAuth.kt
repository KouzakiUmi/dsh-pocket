package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.NamespacedSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.math.BigInteger
import java.net.URI
import java.net.URLDecoder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.RSAPrivateKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val FORUM_DEFAULT = "https://forum.chimneys.ai"
internal const val FORUM_ADDRESS = "forum.baseUrl"

internal fun forumBase(input: String): String? {
    val raw = input.trim()
    if (raw.isEmpty() || raw.length > 1024 || raw.any { it.isISOControl() || it == '\\' }) return null
    val url = (if ("://" in raw) raw else "https://$raw").toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    val loopback = url.host in setOf("localhost", "127.0.0.1", "::1")
    if (!loopback && '.' !in url.host) return null
    return url.toString().trimEnd('/')
}

/** Match Android network_security_config. Keep an older LAN address visible for editing,
 * without falling back to a different server or sending its stored key over cleartext. */
internal fun forumTransportAllowed(base: String) = base.toHttpUrl().let {
    it.isHttps || it.host == "127.0.0.1" || it.host == "localhost"
}

internal class ForumLink(val topic: Long? = null, val post: Long? = null, val payload: String? = null)

internal fun forumLink(link: String): ForumLink? {
    if (link.length !in 1..4096) return null
    val uri = runCatching { URI(link) }.getOrNull() ?: return null
    if (uri.scheme != "dshgo" || uri.rawAuthority != "forum" || uri.rawFragment != null) return null
    val path = uri.rawPath.trimEnd('/')
    if (path == "/auth") {
        val raw = uri.rawQuery?.takeIf { it.startsWith("payload=") && '&' !in it } ?: return null
        val payload = runCatching { URLDecoder.decode(raw.drop(8).replace("+", "%2B"), "UTF-8") }.getOrNull()
            ?.filterNot(Char::isWhitespace) ?: return null
        if (payload.length !in 1..1024 || !payload.matches(Regex("[A-Za-z0-9+/]+={0,2}"))) return null
        return ForumLink(payload = payload)
    }
    if (uri.rawQuery != null) return null
    if (path.isEmpty()) return ForumLink()
    val bits = path.removePrefix("/t/").split('/')
    if (!path.startsWith("/t/") || bits.size !in 1..3 || bits.any { it.isBlank() || it in setOf(".", "..") }) return null
    val numbers = if (bits.first().all { it in '0'..'9' }) bits else bits.drop(1)
    if (numbers.size !in 1..2) return null
    val ids = numbers.map { part -> part.toLongOrNull()?.takeIf { it > 0 && it.toString() == part } ?: return null }
    return ForumLink(ids.first(), ids.getOrNull(1))
}

fun isForumLink(link: String): Boolean = forumLink(link) != null

internal class ForumGrant(val key: String, val client: String) {
    init { require(listOf(key, client).all { it.length in 1..512 && it.all { c -> c.code in 33..126 } }) }
    fun record() = buildJsonObject { put("key", key); put("client", client) }.toString()
}

private fun String.document() = Json.parseToJsonElement(this).jsonObject
private fun randomId() = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

/** Use the existing forum.* encrypted records, including a pending nonce across
 * browser process death. All comparisons and session replacements are serialized. */
internal class ForumAuth(store: SecretStore) {
    private val keys = NamespacedSecretStore(store, "forum.")
    private companion object {
        val lock = Mutex()
    }

    suspend fun session(base: String): ForumGrant? = lock.withLock {
        keys.read("session:$base")?.document()?.let { data ->
            ForumGrant(data.getValue("key").jsonPrimitive.content, data.getValue("client").jsonPrimitive.content)
        }
    }

    suspend fun clear(base: String, expected: ForumGrant) = lock.withLock {
        val key = "session:$base"
        val record = keys.read(key)?.document()
        if (record != null && record["key"] == JsonPrimitive(expected.key) && record["client"] == JsonPrimitive(expected.client)) {
            keys.delete(key)
        }
    }

    suspend fun cancel(base: String) = lock.withLock {
        if (keys.read("pending")?.document()?.get("base") == JsonPrimitive(base)) keys.delete("pending")
    }

    private suspend fun pair(): JsonObject {
        keys.read("rsa")?.let { return it.document() }
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            .generateKeyPair().private as RSAPrivateCrtKey
        return buildJsonObject {
            put("n", key.modulus.toString(16))
            put("e", key.publicExponent.toString(16))
            put("d", key.privateExponent.toString(16))
            put("p", key.primeP.toString(16))
            put("q", key.primeQ.toString(16))
        }.also { keys.write("rsa", it.toString()) }
    }

    private fun JsonObject.integer(name: String): BigInteger {
        val field = getValue(name).jsonPrimitive.content
        require(field.length in 1..1024)
        return field.toBigInteger(16).also {
            if (name == "n") require(it.bitLength() in 2048..4096)
        }
    }

    suspend fun begin(base: String): String = withContext(Dispatchers.IO) {
        lock.withLock {
            require(forumBase(base) == base && forumTransportAllowed(base))
            val pair = pair()
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(pair.integer("n"), pair.integer("e")))
            val text = Base64.getEncoder().encodeToString(publicKey.encoded).chunked(64).joinToString("\n")
            val client = keys.read("client") ?: randomId().also { keys.write("client", it) }
            val nonce = randomId()
            keys.write("pending", buildJsonObject {
                put("nonce", nonce); put("base", base); put("client", client); put("created", System.currentTimeMillis())
            }.toString())
            base.toHttpUrl().newBuilder().addPathSegments("user-api-key/new")
                .addQueryParameter("application_name", "dsh-go")
                .addQueryParameter("client_id", client)
                .addQueryParameter("scopes", "read,write,notifications,session_info")
                .addQueryParameter("public_key", "-----BEGIN PUBLIC KEY-----\n$text\n-----END PUBLIC KEY-----\n")
                .addQueryParameter("nonce", nonce)
                .addQueryParameter("auth_redirect", "dshgo://forum/auth")
                .addQueryParameter("padding", "oaep").build().toString()
        }
    }

    suspend fun accept(base: String, payload: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            val pending = checkNotNull(keys.read("pending")).document()
            val client = checkNotNull(keys.read("client"))
            require(pending["base"] == JsonPrimitive(base) && !keys.contains("session:$base"))
            if ("client" in pending) require(pending["client"] == JsonPrimitive(client))
            pending["created"].presetNumber()?.let { require(System.currentTimeMillis() - it in 0..900_000L) }
            val pair = checkNotNull(keys.read("rsa")).document()
            val privateKey = KeyFactory.getInstance("RSA").generatePrivate(
                RSAPrivateKeySpec(pair.integer("n"), pair.integer("d")))
            val cipher = Base64.getDecoder().decode(payload)
            // Existing Discourse sites that predate the padding parameter send PKCS#1 v1.5.
            val plain = listOf("RSA/ECB/OAEPWithSHA-1AndMGF1Padding", "RSA/ECB/PKCS1Padding")
                .firstNotNullOfOrNull { algorithm ->
                    runCatching { Cipher.getInstance(algorithm).apply { init(Cipher.DECRYPT_MODE, privateKey) }.doFinal(cipher) }
                        .getOrNull()
                } ?: error("Invalid forum reply")
            val record = try { plain.decodeToString(throwOnInvalidSequence = true).document() } finally { plain.fill(0) }
            val nonce = checkNotNull(pending["nonce"].presetString())
            require(nonce.isNotEmpty() && MessageDigest.isEqual(nonce.encodeToByteArray(),
                checkNotNull(record["nonce"].presetString()).encodeToByteArray()))
            val grant = ForumGrant(checkNotNull(record["key"].presetString()), client)
            keys.delete("pending")
            keys.write("session:$base", grant.record())
        }
    }
}
