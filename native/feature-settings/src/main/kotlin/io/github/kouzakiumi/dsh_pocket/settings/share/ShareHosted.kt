package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private const val MAX_BLOB = 20 * 1024 * 1024
private const val STORE_KEY = "hosted_links"
private val magic = "DSG1".toByteArray()
private val random = SecureRandom()
private fun randomBytes(size: Int) = ByteArray(size).also(random::nextBytes)

// Same framing as the shipped WebCrypto viewer. The key is never part of an HTTP request.
internal fun sealShare(file: ByteArray, key: ByteArray): ByteArray {
    require(key.size == 32)
    val iv = randomBytes(12)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
    val zipped = ByteArrayOutputStream()
    GZIPOutputStream(zipped).use { it.write(file) }
    return magic + iv + cipher.doFinal(zipped.toByteArray())
}

internal fun openShare(blob: ByteArray, key: String): String {
    require(blob.size in 32..MAX_BLOB && blob.copyOfRange(0, 4).contentEquals(magic) && hostedKey.matches(key))
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    val bytes = Base64.getUrlDecoder().decode(key)
    require(bytes.size == 32)
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(bytes, "AES"), GCMParameterSpec(128, blob, 4, 12))
    val packed = cipher.doFinal(blob, 16, blob.size - 16)
    return GZIPInputStream(packed.inputStream()).use {
        it.bounded(64 * 1024 * 1024).decodeToString(throwOnInvalidSequence = true)
    }
}

internal class HostedEntry(val raw: JsonObject, val saved: Boolean = true) {
    val id = requireNotNull(raw.str("id")).also { require(shareId.matches(it)) }
    val title = raw.str("title").orEmpty().limit(120)
    val expires = raw.str("expires")?.let(Instant::parse)
    val expired get() = expires?.isAfter(Instant.now()) == false
    val url: String
    val token = requireNotNull(raw.str("dt")).also { require(it.isNotEmpty() && it.all { ch -> ch in '!'..'~' }) }
    init {
        require(raw.str("origin") in listOf(null, ORIGIN, LEGACY))
        val key = requireNotNull(raw.str("k")).also { require(hostedKey.matches(it)) }
        url = "$ORIGIN/c/$id#k=$key"
    }
}

internal class ShareHttpError(val status: Int) : Exception()

/** Called on IO after a user gesture. No engine cookies, redirects, platform auth or retrying writes. */
internal class HostedShares(private val store: SecretStore) {
    private companion object {
        val writes = Mutex()
        val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(90, TimeUnit.SECONDS).build()
    }

    private fun request(builder: Request.Builder, limit: Int, vararg success: Int): ByteArray =
        client.newCall(builder.build()).execute().use {
            if (it.code !in success) throw ShareHttpError(it.code)
            if (limit == 0) byteArrayOf() else checkNotNull(it.body).byteStream().bounded(limit)
        }

    fun fetch(link: ShareLink): String {
        link.code?.let { return it }
        val id = requireNotNull(link.id)
        if (link.kind == "conversation") {
            require(shareId.matches(id))
            val blob = request(Request.Builder().url("$ORIGIN/api/v1/c/$id"), MAX_BLOB, 200)
            return openShare(blob, requireNotNull(link.key))
        }
        require(link.kind == "profile" && id.matches(Regex("[0-9a-f]{20,40}")))
        val json = request(Request.Builder().url("https://api.github.com/gists/$id"), FILE_LIMIT, 200)
        val files = Json.parseToJsonElement(json.decodeToString(throwOnInvalidSequence = true))
            .jsonObject.getValue("files").jsonObject
        val file = files.values.filterIsInstance<JsonObject>().first { it.str("filename")?.endsWith(".dshgo") == true }
        if (file["truncated"] != JsonPrimitive(true)) file.str("content")?.let { return it }
        val raw = requireNotNull(file.str("raw_url"))
        require(raw.startsWith("https://gist.githubusercontent.com/"))
        return request(Request.Builder().url(raw), FILE_LIMIT, 200).decodeToString(throwOnInvalidSequence = true)
    }

    private suspend fun records() = store.read(STORE_KEY)?.takeIf { it.isNotEmpty() }?.let {
        Json.parseToJsonElement(it).jsonArray
    } ?: JsonArray(emptyList())

    suspend fun list(): List<HostedEntry> = records().mapNotNull { runCatching { HostedEntry(it.jsonObject) }.getOrNull() }

    suspend fun upload(file: ByteArray, title: String, ttl: String, current: () -> Boolean): HostedEntry {
        require(ttl in listOf("7d", "30d", "forever"))
        records() // Refuse to overwrite an unreadable secure store.
        val key = randomBytes(32)
        val blob = sealShare(file, key)
        if (blob.size > MAX_BLOB) throw ShareHttpError(413)
        val req = Request.Builder().url("$ORIGIN/api/v1/c?ttl=$ttl")
            .post(blob.toRequestBody("application/octet-stream".toMediaType()))
        currentCoroutineContext().ensureActive()
        check(current())
        val response = Json.parseToJsonElement(request(req, 16 * 1024, 201).decodeToString()).jsonObject
        val data = buildJsonObject {
            put("id", requireNotNull(response.str("id")))
            put("k", b64(key))
            put("dt", requireNotNull(response.str("deleteToken")))
            put("title", title)
            put("created", Instant.now().toString())
            put("ttl", ttl)
            put("expires", response.str("expiresAt"))
            put("origin", ORIGIN)
        }
        val created = HostedEntry(data)
        // Retain the revocation token even if the user left while a confirmed request was in flight.
        return withContext(NonCancellable) {
            try {
                save(created)
            } catch (_: Exception) {
                HostedEntry(data, saved = false)
            }
        }
    }

    suspend fun save(entry: HostedEntry): HostedEntry = writes.withLock {
        val rows = records()
        if (entry.raw !in rows) store.write(STORE_KEY, JsonArray(listOf(entry.raw) + rows).toString())
        HostedEntry(entry.raw)
    }

    suspend fun revoke(entry: HostedEntry, current: () -> Boolean) {
        if (entry.saved) check(entry.raw in records())
        currentCoroutineContext().ensureActive()
        check(current())
        request(Request.Builder().url("$ORIGIN/api/v1/c/${entry.id}").delete()
            .header("Authorization", "Bearer ${entry.token}"), 0, 204, 404)
        if (entry.saved) withContext(NonCancellable) {
            writes.withLock {
                store.write(STORE_KEY, JsonArray(records().filterNot { it == entry.raw }).toString())
            }
        }
    }
}
