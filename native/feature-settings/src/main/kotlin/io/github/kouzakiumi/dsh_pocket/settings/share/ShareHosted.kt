package io.github.kouzakiumi.dsh_pocket.settings.share

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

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
    val deleting = raw["deleting"] == JsonPrimitive(true)
    val url: String
    val token = requireNotNull(raw.str("dt")).also { require(it.isNotEmpty() && it.all { ch -> ch in '!'..'~' }) }
    init {
        Instant.parse(requireNotNull(raw.str("created")))
        require(raw.str("origin") in listOf(null, ORIGIN, LEGACY))
        val key = requireNotNull(raw.str("k")).also { require(hostedKey.matches(it)) }
        url = "$ORIGIN/c/$id#k=$key"
    }

    fun expiry(s: L10n, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
        val until = expires ?: return s.remoteHostedNeverExpires
        if (until <= now) return s.remoteHostedExpired
        val today = now.atZone(zone).toLocalDate()
        val day = until.atZone(zone).toLocalDate()
        return when (day) {
            today -> s.remoteHostedExpiresToday
            today.plusDays(1) -> s.remoteHostedExpiresTomorrow
            else -> {
                val month = day.monthValue.toString()
                val date = if (today.year == day.year) s.remoteHostedMonthDate(month, day.dayOfMonth.toLong())
                else s.remoteHostedYearDate(day.year.toLong(), month, day.dayOfMonth.toLong())
                s.remoteHostedExpiresOn(date)
            }
        }
    }
}

internal class ShareHttpError(val status: Int) : Exception()

internal enum class DeletionOutcome { Deleted, Undone, UndoUnsaved, Failed, Offline, Forbidden, Stale }
internal class HostedDeletion(val entry: HostedEntry) {
    private val claimed = AtomicBoolean()
    private val decision = CompletableDeferred<Unit>()
    val outcome = CompletableDeferred<DeletionOutcome>()
    val canUndo get() = !claimed.get()
    fun undo(): Boolean {
        if (!claimed.compareAndSet(false, true)) return false
        decision.complete(Unit)
        return true
    }
    suspend fun commit(wait: Long): Boolean {
        if (wait > 0) withTimeoutOrNull(wait) { decision.await() }
        val revoke = claimed.compareAndSet(false, true)
        decision.complete(Unit)
        return revoke
    }
    suspend fun awaitDecision() = decision.await()
}

/** Called on IO after a user gesture. No engine cookies, redirects, platform auth or retrying writes. */
internal class HostedShares(
    private val store: SecretStore,
    private val revokeRemote: ((HostedEntry) -> Unit)? = null,
) {
    private companion object {
        val writes = Mutex()
        // Confirmed revocations outlive the panel. A new page may observe the same undo window.
        val deleting = mutableMapOf<String, HostedDeletion>()
        // A failed write after Undo must not cause a second DELETE on a same-process refresh.
        val restored = mutableMapOf<String, JsonObject>()
        val cleanup = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .followSslRedirects(false).readTimeout(90, TimeUnit.SECONDS).writeTimeout(90, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS).build()
    }

    private fun request(builder: Request.Builder, limit: Int, vararg success: Int): ByteArray =
        client.newCall(builder.build()).execute().use {
            if (it.code !in success) throw ShareHttpError(it.code)
            if (limit == 0) byteArrayOf() else checkNotNull(it.body).byteStream().bounded(limit)
        }

    private suspend fun fetchBytes(url: String, limit: Int): ByteArray = coroutineScope {
        val call = client.newCall(Request.Builder().url(url).build())
        val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            ensureActive()
            call.execute().use {
                if (it.code != 200) throw ShareHttpError(it.code)
                checkNotNull(it.body).byteStream().bounded(limit)
            }
        } finally {
            monitor.cancel()
        }
    }

    suspend fun fetch(link: ShareLink): String {
        link.code?.let { return it }
        val id = requireNotNull(link.id)
        if (link.kind == "conversation") {
            require(shareId.matches(id))
            val blob = fetchBytes("$ORIGIN/api/v1/c/$id", MAX_BLOB)
            return openShare(blob, requireNotNull(link.key))
        }
        require(link.kind == "profile" && id.matches(Regex("[0-9a-f]{20,40}")))
        val json = fetchBytes("https://api.github.com/gists/$id", FILE_LIMIT)
        val files = Json.parseToJsonElement(json.decodeToString(throwOnInvalidSequence = true))
            .jsonObject.getValue("files").jsonObject
        val file = files.values.filterIsInstance<JsonObject>().first { it.str("filename")?.endsWith(".dshgo") == true }
        if (file["truncated"] != JsonPrimitive(true)) file.str("content")?.let { return it }
        val raw = requireNotNull(file.str("raw_url"))
        require(raw.startsWith("https://gist.githubusercontent.com/"))
        return fetchBytes(raw, FILE_LIMIT).decodeToString(throwOnInvalidSequence = true)
    }

    private suspend fun records() = store.read(STORE_KEY)?.takeIf { it.isNotEmpty() }?.let {
        Json.parseToJsonElement(it).jsonArray
    } ?: JsonArray(emptyList())

    suspend fun list(now: Instant = Instant.now()) = snapshot(now).first

    suspend fun snapshot(now: Instant = Instant.now()): Pair<List<HostedEntry>, HostedDeletion?> = writes.withLock {
        val cutoff = now.minusSeconds(30L * 86_400)
        val links = records().mapNotNull { runCatching { HostedEntry(it.jsonObject) }.getOrNull() }
            .filter { it.expires == null || it.expires > cutoff }
            .distinctBy { it.id }
            .mapNotNull { entry ->
                if (restored[entry.id] == entry.raw) return@mapNotNull HostedEntry(JsonObject(entry.raw - "deleting"), saved = false)
                restored.remove(entry.id)
                if (entry.deleting && entry.id !in deleting) {
                    // An interrupted, already confirmed deletion from either implementation.
                    val original = HostedEntry(JsonObject(entry.raw - "deleting"))
                    schedule(original, entry.raw, 0)
                }
                entry.takeUnless { it.deleting || it.id in deleting }
            }
        links to deleting.values.firstOrNull()
    }

    suspend fun upload(file: ByteArray, title: String, ttl: String, current: () -> Boolean): HostedEntry {
        require(ttl in listOf("7d", "30d", "forever"))
        records() // Refuse to overwrite an unreadable secure store.
        val key = randomBytes(32)
        val blob = sealShare(file, key)
        if (blob.size > MAX_BLOB) throw ShareHttpError(413)
        val req = Request.Builder().url("$ORIGIN/api/v1/c?ttl=$ttl")
            .post(object : RequestBody() {
                override fun contentType() = "application/octet-stream".toMediaType()
                override fun contentLength() = blob.size.toLong()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) { sink.write(blob) }
            })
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
        check(!entry.deleting && entry.id !in deleting)
        val marked = restored[entry.id]
        if (entry.raw !in rows) {
            val keep = rows.filterNot { it == marked }
            check(keep.none { (it as? JsonObject)?.str("id") == entry.id })
            store.write(STORE_KEY, JsonArray(listOf(entry.raw) + keep).toString())
        }
        restored.remove(entry.id)
        HostedEntry(entry.raw)
    }

    suspend fun remove(entry: HostedEntry, current: () -> Boolean): HostedDeletion = writes.withLock {
        require(!entry.deleting && entry.id !in deleting)
        val rows = records()
        if (entry.saved) check(entry.raw in rows) else check(entry.id !in restored)
        currentCoroutineContext().ensureActive()
        check(current())
        val marked = JsonObject(entry.raw + ("deleting" to JsonPrimitive(true)))
        withContext(NonCancellable) {
            if (entry.saved) store.write(STORE_KEY, JsonArray(rows.map { if (it == entry.raw) marked else it }).toString())
            schedule(entry, marked, 4000)
        }
    }

    private fun schedule(entry: HostedEntry, marked: JsonObject, wait: Long): HostedDeletion {
        val pending = HostedDeletion(entry)
        deleting[entry.id] = pending
        cleanup.launch {
            val commit = pending.commit(wait)
            var result = if (commit) DeletionOutcome.Deleted else DeletionOutcome.Undone
            if (commit) {
                try {
                    if (entry.saved && writes.withLock { marked !in records() }) result = DeletionOutcome.Stale
                    else if (revokeRemote != null) revokeRemote.invoke(entry) else {
                        request(Request.Builder().url("$ORIGIN/api/v1/c/${entry.id}").delete()
                            .header("Authorization", "Bearer ${entry.token}"), 0, 204, 404)
                    }
                } catch (error: Exception) {
                    result = when {
                        (error as? ShareHttpError)?.status == 403 -> DeletionOutcome.Forbidden
                        error is java.io.IOException -> DeletionOutcome.Offline
                        else -> DeletionOutcome.Failed
                    }
                }
            }
            writes.withLock {
                try {
                    if (entry.saved) {
                        val rows = records()
                        val next = if (result == DeletionOutcome.Deleted) rows.filterNot { it == marked }
                            else rows.map { if (it == marked) entry.raw else it }
                        if (marked in rows) store.write(STORE_KEY, JsonArray(next).toString())
                    }
                } catch (_: Exception) {
                    if (result != DeletionOutcome.Deleted) {
                        restored[entry.id] = marked
                        result = DeletionOutcome.UndoUnsaved
                    }
                } finally {
                    deleting.remove(entry.id)
                    pending.outcome.complete(result)
                }
            }
        }
        return pending
    }
}
