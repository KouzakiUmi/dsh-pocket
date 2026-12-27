package io.github.kouzakiumi.dsh_pocket.shell

import java.util.Calendar
import java.util.Locale
import kotlinx.serialization.json.*

internal const val KEEPSAKE_KEY = "dsh_easter_egg_v1"
internal const val KNOCK_GAP = 2200L
internal const val REQUIRED_KNOCKS = 10

internal enum class KeepsakeBadge(val wire: String) {
    Stargazer("stargazer"), Knocker("chimney_knocker"), Night("night_watch"), Voyager("horizon_voyager"),
}

/** The boarding pass code is a stable engraving derived from the first unlock, never from the device ID. */
internal fun ticketCallsign(timestamp: Long): String {
    var hash = 0x811c9dc5L
    for (unit in timestamp.toString(16)) hash = ((hash xor unit.code.toLong()) * 0x01000193) and 0xffffffffL
    val folded = (hash ushr 16) xor (hash and 0xffffL)
    return (if (folded == 0L) 0x42aL else folded).toString(16).uppercase(Locale.ROOT).padStart(4, '0')
}

internal fun hasSavedSshHost(raw: String?) = !runCatching {
    raw?.let { Json.parseToJsonElement(it) as? JsonArray }
}.getOrNull().isNullOrEmpty()

private fun JsonObject.integer(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifEmpty { null }

internal data class AboutKeepsakes(
    val unlocked: Long? = null,
    val callsign: String? = null,
    val visited: Boolean = false,
    val badges: Map<KeepsakeBadge, Long> = emptyMap(),
    val starLogin: String? = null,
) {
    val count get() = badges.size.toString() + " / " + KeepsakeBadge.entries.size

    fun visit(now: Long): AboutKeepsakes {
        val next = if (unlocked != null && KeepsakeBadge.Voyager !in badges) {
            badges + (KeepsakeBadge.Voyager to now)
        } else badges
        return copy(visited = true, badges = next)
    }

    fun sync(now: Long, remote: Boolean, unlock: Boolean = false,
             hour: Int = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)): AboutKeepsakes {
        if (!unlock && unlocked == null) return this
        val first = unlocked ?: now
        val next = badges.toMutableMap()
        if (unlock) next.getOrPut(KeepsakeBadge.Knocker) { now }
        if (hour in 0..4) next.getOrPut(KeepsakeBadge.Night) { now }
        if (visited || remote) next.getOrPut(KeepsakeBadge.Voyager) { now }
        return copy(unlocked = first, callsign = callsign ?: ticketCallsign(first), badges = next)
    }

    /** Preserve unrelated legacy fields in place. Only a pre-existing, complete verification record
     * can light the star. Opening a public link must never create or edit the engraving. */
    fun saveOver(raw: String?): String {
        val prior = json(raw)
        val disk = read(prior)
        val first = listOfNotNull(unlocked, disk.unlocked).minOrNull()
        return buildJsonObject {
            prior.forEach { (key, value) -> put(key, value) }
            if (first != null) {
                put("unlockedAtMs", first)
                put("callsign", disk.callsign ?: callsign ?: ticketCallsign(first))
            }
            put("visitedHorizon", visited || disk.visited)
            putJsonObject("badges") {
                (prior["badges"] as? JsonObject)?.forEach { (key, value) -> put(key, value) }
                for ((id, time) in badges) if (id != KeepsakeBadge.Stargazer) {
                    put(id.wire, minOf(time, disk.badges[id] ?: time))
                }
            }
        }.toString()
    }

    companion object {
        private fun json(raw: String?) = runCatching {
            raw?.let { Json.parseToJsonElement(it) as? JsonObject }
        }.getOrNull() ?: JsonObject(emptyMap())

        fun restore(raw: String?) = read(json(raw))

        private fun read(data: JsonObject): AboutKeepsakes {
            val first = data.integer("unlockedAtMs")
            val registered = (data["stargazer"] as? JsonObject)?.takeIf {
                (it.integer("githubId") ?: 0L) > 0 && it.text("login") != null &&
                    it.integer("starredAtMs") != null && it.integer("verifiedAtMs") != null
            }
            val records = data["badges"] as? JsonObject
            val badges = buildMap {
                for (id in KeepsakeBadge.entries) {
                    if (id == KeepsakeBadge.Stargazer && registered == null) continue
                    records?.integer(id.wire)?.let { put(id, it) }
                }
                registered?.integer("starredAtMs")?.let { getOrPut(KeepsakeBadge.Stargazer) { it } }
            }
            return AboutKeepsakes(first, data.text("callsign") ?: first?.let(::ticketCallsign),
                data["visitedHorizon"] == JsonPrimitive(true), badges, registered?.text("login"))
        }
    }
}

internal data class AuthorKnocks(val count: Int = 0, val last: Long = 0L) {
    fun tap(now: Long) = AuthorKnocks(if (now - last in 0L until KNOCK_GAP) count + 1 else 1, now)
}
