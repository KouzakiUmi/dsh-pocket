package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.NamespacedSecretStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

private const val MY_KEY = "market.engagement.me.v1"
private const val VOTER = "voter.identity.v1"
private val voterLock = Mutex()
private val encoder = Base64.getUrlEncoder().withoutPadding()

private fun JsonElement?.strings(): List<String> = (this as? JsonArray)?.mapNotNull {
    (it as? JsonPrimitive)?.takeIf { field -> field.isString }?.content?.takeIf(String::isNotEmpty)
}.orEmpty()

private fun JsonElement?.tags() = strings().filter { it in reactionOrder }.distinct().take(2)
internal data class MarketChoice(val liked: Boolean = false, val tags: List<String> = emptyList())

internal fun parseMarketChoices(text: String?): Map<String, MarketChoice> {
    if (text == null) return emptyMap()
    val json = Json.parseToJsonElement(text).jsonObject
    return buildMap<String, MarketChoice> {
        for (target in json["likes"].strings()) put(target, MarketChoice(liked = true))
        for ((target, value) in (json["reactions"] as? JsonObject).orEmpty()) {
            val tags = value.tags()
            if (tags.isNotEmpty()) put(target, MarketChoice(get(target)?.liked == true, tags))
        }
    }
}

internal fun encodeMarketChoices(choices: Map<String, MarketChoice>) = buildJsonObject {
    put("v", 1)
    putJsonArray("likes") { choices.filterValues { it.liked }.keys.sorted().forEach { add(it) } }
    putJsonObject("reactions") {
        for ((target, choice) in choices) if (choice.tags.isNotEmpty()) {
            putJsonArray(target) { choice.tags.forEach { add(it) } }
        }
    }
}.toString()

internal data class MarketVote(val choice: MarketChoice, val counts: MarketCounts) {
    /** Null tag toggles the like. A third distinct reaction leaves the previous choice intact. */
    fun toggle(tag: String?): MarketVote? {
        fun adjust(n: Long, remove: Boolean) = when {
            remove -> (n - 1).coerceAtLeast(0L)
            n == Long.MAX_VALUE -> n
            else -> n + 1
        }
        if (tag == null) return MarketVote(
            choice.copy(liked = !choice.liked), counts.copy(likes = adjust(counts.likes, choice.liked)),
        )
        val remove = tag in choice.tags
        if (tag !in reactionOrder || !remove && choice.tags.size >= 2) return null
        val next = if (remove) choice.tags - tag else choice.tags + tag
        val n = adjust(counts.reactions[tag] ?: 0L, remove)
        val updated = if (n == 0L) counts.reactions - tag else counts.reactions + (tag to n)
        return MarketVote(choice.copy(tags = next), counts.copy(reactions = updated))
    }
}

internal class MarketRateLimited : Exception()

/** Same secure-storage slot as Flutter. A damaged record is never silently rotated. */
private suspend fun voterIdentity(secrets: SecretStore): Ed25519PrivateKeyParameters {
    val store = NamespacedSecretStore(secrets, "market.")
    val record = store.read(VOTER)
    if (record == null) {
        val key = Ed25519PrivateKeyParameters(SecureRandom())
        store.write(VOTER, buildJsonObject { put("ed25519", encoder.encodeToString(key.encoded)) }.toString())
        return key
    }
    val seed = Json.parseToJsonElement(record).jsonObject.getValue("ed25519").jsonPrimitive
    require(seed.isString && seed.content.length == 43)
    val bytes = Base64.getUrlDecoder().decode(seed.content)
    require(bytes.size == 32 && encoder.encodeToString(bytes) == seed.content)
    return Ed25519PrivateKeyParameters(bytes, 0)
}

/** Only user-initiated likes/reactions are supported. Root builds do not send installation telemetry. */
internal class MarketVotes(
    private val secrets: SecretStore,
    private val client: OkHttpClient = marketStatsHttp,
    private val now: () -> Instant = { Instant.now() },
) {
    suspend fun send(name: String, next: MarketVote, like: Boolean, prefs: PrefsStore? = null): MarketVote =
        withContext(Dispatchers.IO) {
            require(validPluginName(name))
            val target = "plugin:$name"
            val path = if (like) "/api/market/v1/like" else "/api/market/v1/reactions"
            val body = buildJsonObject {
                put("target", target)
                if (like) put("liked", next.choice.liked) else putJsonArray("tags") {
                    val tags = next.choice.tags
                    require(tags.size <= 2 && tags.distinct() == tags && tags.all { it in reactionOrder })
                    tags.forEach { add(it) }
                }
            }.toString().toByteArray()
            val key = voterLock.withLock { voterIdentity(secrets) }
            val seconds = now().epochSecond
            val hash = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
            val payload = "dsh.market.req.v1\nPUT\n$path\n$seconds\n$hash".toByteArray()
            val signature = Ed25519Signer().apply { init(true, key); update(payload, 0, payload.size) }.generateSignature()
            val request = Request.Builder().url("https://go.chimneys.ai$path")
                .put(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Accept", "application/json")
                .header("X-Market-Key", encoder.encodeToString(key.generatePublicKey().encoded))
                .header("X-Market-Time", seconds.toString())
                .header("X-Market-Sig", encoder.encodeToString(signature))
                .build()
            ensureActive()
            val result = client.newCall(request).execute().use { response ->
                if (response.code == 429) throw MarketRateLimited()
                val source = checkNotNull(response.body).source()
                check(!source.request(64L * 1024 + 1))
                val row = Json.parseToJsonElement(source.readUtf8()).jsonObject
                if (!response.isSuccessful && row["error"] == JsonPrimitive("rate_limited")) throw MarketRateLimited()
                check(response.isSuccessful && (row["target"] == null || row["target"] == JsonPrimitive(target)))
                if (like) MarketVote(
                    next.choice.copy(liked = (row["liked"] as? JsonPrimitive)?.booleanOrNull ?: next.choice.liked),
                    next.counts.copy(downloads = row.countAt("downloads"), likes = row.countAt("likes")),
                ) else MarketVote(
                    next.choice.copy(tags = (row["tags"] as? JsonArray)?.tags() ?: next.choice.tags),
                    next.counts.copy(reactions = reactionCounts(row["reactions"])),
                )
            }
            marketTotals.confirm(name, now(), result.counts, like)
            // Persist confirmed choices only. A concurrent vote on a different detail sheet must survive.
            if (prefs != null) voterLock.withLock {
                runCatching {
                    val saved = parseMarketChoices(prefs.string(MY_KEY))
                    val previous = saved[target] ?: MarketChoice()
                    val updated = if (like) previous.copy(liked = result.choice.liked) else previous.copy(tags = result.choice.tags)
                    prefs.putString(MY_KEY, encodeMarketChoices(saved + (target to updated)))
                }
            }
            result
        }
}

internal suspend fun marketChoices(prefs: PrefsStore): Map<String, MarketChoice> = withContext(Dispatchers.IO) {
    runCatching { parseMarketChoices(prefs.string(MY_KEY)) }.getOrDefault(emptyMap())
}
