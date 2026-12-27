package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal fun LocalDate.visitKey(): String = format(DateTimeFormatter.BASIC_ISO_DATE)
private fun visitDay(text: String): LocalDate? =
    runCatching { LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()

internal data class VisitDays(
    val today: LocalDate,
    val days: Set<LocalDate>,
    val lit: Boolean,
    val counts: Map<LocalDate, Int>,
) {
    val displayed get() = if (lit) days else days - today
    val streak: Int get() {
        var cursor = if (lit) today else today.minusDays(1)
        var n = 0
        while (cursor in days) { n++; cursor = cursor.minusDays(1) }
        return n
    }
}

internal fun JsonObject.talkDays() = (get("days") as? JsonObject).orEmpty().mapNotNull { (day, value) ->
    val date = visitDay(day) ?: return@mapNotNull null
    (value as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let { date to it }
}.toMap()

internal fun JsonObject.countTurn(day: LocalDate) = buildJsonObject {
    // Flutter stores the backfill sources alongside the counters. Retain them across upgrades.
    for ((name, value) in this@countTurn) put(name, value)
    val days = talkDays()
    put("days", buildJsonObject {
        for ((date, value) in days) if (date >= day.minusDays(400)) put(date.visitKey(), value)
        put(day.visitKey(), ((days[day] ?: 0) + 1L).coerceAtMost(Int.MAX_VALUE.toLong()))
    })
    if ("filled" !in this@countTurn) put("filled", JsonArray(emptyList()))
}

private fun PrefsStore.talkRecord() = string("talk.days")?.let { Json.parseToJsonElement(it).jsonObject }
    ?: JsonObject(emptyMap())

private val visitMutex = Mutex()

// An unrecognised record must never be overwritten with an empty history.
internal suspend fun PrefsStore.recordTurn(date: LocalDate = LocalDate.now()) {
    withContext(Dispatchers.IO) {
        visitMutex.withLock {
            try {
                val record = talkRecord()
                if (record["days"] == null || record["days"] is JsonObject)
                    putString("talk.days", record.countTurn(date).toString())
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Optional local counts cannot change the outcome of a send. */ }
        }
    }
}

internal class VisitJournal(private val store: PrefsStore) {
    var value by mutableStateOf<VisitDays?>(null)
        private set

    suspend fun refresh(light: Boolean = false, day: LocalDate = LocalDate.now()) {
        visitMutex.withLock {
            val updated = withContext(Dispatchers.IO) {
                try {
                    val entries = store.stringList("visits.days").orEmpty().toSet()
                    val key = day.visitKey()
                    if (key !in entries) store.putStringList("visits.days", (entries + key).toList())
                    if (!store.contains("talk.since")) store.putLong("talk.since", System.currentTimeMillis())
                    val counts = runCatching { store.talkRecord().talkDays() }.getOrDefault(emptyMap())
                    val lit = store.long("visits.lit") == key.toLong() || light && store.putLong("visits.lit", key.toLong())
                    if (light) store.putString("talk.seen", key + ":" + (counts[day] ?: 0))
                    VisitDays(day, entries.mapNotNull(::visitDay).toSet() + day, lit, counts)
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null }
            }
            if (updated != null) value = updated
        }
    }
}
