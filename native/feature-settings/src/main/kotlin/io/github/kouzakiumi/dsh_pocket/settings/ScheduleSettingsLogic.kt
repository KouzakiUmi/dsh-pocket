package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresChooseDay
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronEveryDay
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronEveryHours
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronEveryMinutes
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronFieldCount
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronHour
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronHourRange
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronHourlyMinutes
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronHoursEveryMinute
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronHoursEveryMinutes
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronHoursMinutes
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronInvalidField
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronMinute
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronMonth
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronMonthDays
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronMonthDaysAndWeekdays
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronMonthDaysOrWeekdays
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronMonthSuffix
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronRequired
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronWeekday
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronWeekdayRange
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresCronWhitespace
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresEveryHour
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresEveryMinute
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresIntervalMinimum
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresIntervalSeconds
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresListSeparator
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMinimumMinute
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthApr
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthAug
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthDec
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthFeb
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthJan
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthJul
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthJun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthMar
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthMay
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthNov
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthOct
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresMonthSep
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatAdvanced
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatCustom
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatDaily
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatInterval
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatMonthly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatOnce
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatWeekdays
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRepeatWeekly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleDaily
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleIntervalHours
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleIntervalMinutes
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleIntervalSeconds
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleMonthly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleWeekdays
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleWeekends
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresRuleWeekly
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleConflict
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleEndedError
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleInvalidPrompt
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleInvalidTime
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleNotFound
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresScheduleSubagentError
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayFri
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayMon
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayName
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdaySat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdaySun
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayThu
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayTue
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresWeekdayWed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.featuresZoneUnavailable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateScheduleCreatePrompt
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshException
import io.github.kouzakiumi.dsh_pocket.core.protocol.optionalEndpointAbsent
import io.github.kouzakiumi.dsh_pocket.core.protocol.sessionReleaseAtLeast
import java.time.Instant
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.TimeZone

// -----------------------------------------------------------------------------
// Constants & wire models mirroring Dart `features_api.dart`,
// `schedule_list_api.dart`, and `editors_api.dart`.
// Pure Kotlin (no android.* / androidx.*) for direct JVM unit testing.
// -----------------------------------------------------------------------------

const val MAX_SCHEDULE_TITLE: Int = 120

private val SCHEDULE_TARGET_KINDS = setOf("session", "new_once", "new")
private val SCHEDULE_RECURRING_KINDS = setOf("every", "daily", "weekly", "cron", "rrule")
private val SCHEDULE_KNOWN_TIMEZONES: Set<String> by lazy { TimeZone.getAvailableIDs().toSet() }
private val SCHEDULE_PRETTY_JSON = Json { prettyPrint = true }

/** One `schedule/catalog` entry supporting both legacy and 0.2.2 target-based Hosts. */
data class ScheduleTask(
    val id: String,
    val sessionId: String?,
    val kind: String,
    val title: String,
    val prompt: String,
    val active: Boolean,
    val record: JsonObject,
    val scheduledAt: String? = null,
    val afterSeconds: Int? = null,
    val everySeconds: Int? = null,
    val time: String? = null,
    val timeZone: String? = null,
    val weekdays: List<Int> = emptyList(),
    val expression: String? = null,
    val lastDeliveredAt: String? = null,
    val lastDeliveryTargetSessionId: String? = null,
    val target: JsonObject? = null,
    val involvedSessionIds: List<String> = emptyList(),
    val status: String? = null,
    val updatedAt: String? = null,
    val executionActive: Boolean = false,
    val deliveryFloorEndsAt: Instant? = null,
) {
    fun canRunNow(now: Instant = Instant.now()) = !executionActive && deliveryFloorEndsAt?.isAfter(now) != true

    /** Wire evidence from the Host's catalog, independent of version strings. */
    val usesTargetProtocol: Boolean get() = target != null

    val recurring: Boolean get() = kind in SCHEDULE_RECURRING_KINDS

    val isCustomRule: Boolean get() = kind == "rrule"

    val isPaused: Boolean get() = status == "paused"

    val isEnded: Boolean get() = status == "ended" || (!active && !isPaused)

    companion object {
        fun fromJson(element: JsonElement?): ScheduleTask? {
            val map = element as? JsonObject ?: return null
            val id = map.scheduleStr("id")
            val target = map.scheduleObj("target")
            val targetKind = target?.scheduleStr("kind")
            if (target != null && targetKind !in SCHEDULE_TARGET_KINDS) return null
            val sessionId = when {
                target == null -> map.scheduleStr("sessionId")
                targetKind == "session" -> target.scheduleStr("sessionId")
                else -> null
            }
            if (id.isNullOrEmpty() || (target == null && sessionId == null)) return null
            val prompt = map.scheduleStr("prompt").orEmpty()
            val rawTitle = map.scheduleStr("title")?.trim()
            val title = if (rawTitle.isNullOrEmpty()) {
                prompt.substringBefore('\n').trim()
            } else {
                rawTitle
            }
            val status = map.scheduleStr("status")
            val last = map.scheduleObj("lastDelivery")
            // `schedule/update` compares against the stored record without catalog-only fields.
            val record = JsonObject(
                map.filterKeys { key -> key != "sessionId" && key != "status" && key != "lastDelivery" },
            )
            return ScheduleTask(
                id = id,
                sessionId = sessionId,
                kind = map.scheduleStr("kind") ?: "at",
                title = title,
                prompt = prompt,
                active = if (target == null) status != "inactive" else status == "active",
                record = record,
                scheduledAt = map.scheduleStr("scheduledAt"),
                afterSeconds = map.scheduleInt("afterSeconds"),
                everySeconds = map.scheduleInt("everySeconds"),
                time = map.scheduleStr("time"),
                timeZone = map.scheduleStr("timeZone"),
                weekdays = map.scheduleArr("weekdays")?.mapNotNull { it.scheduleIntOrNull() } ?: emptyList(),
                expression = map.scheduleStr("expression"),
                lastDeliveredAt = last?.scheduleStr("deliveredAt"),
                lastDeliveryTargetSessionId = last?.scheduleStr("targetSessionId"),
                target = target,
                involvedSessionIds = map.scheduleArr("involvedSessionIds")
                    ?.mapNotNull { it.scheduleStrOrNull() }
                    ?: emptyList(),
                status = status,
                updatedAt = map.scheduleStr("updatedAt"),
                executionActive = map.scheduleBool("executionActive") == true,
                deliveryFloorEndsAt = map.scheduleStr("deliveryFloorEndsAt")?.let {
                    runCatching { Instant.parse(it) }.getOrNull()
                },
            )
        }
    }
}

/** Mirrors `SessionSchedulesApi.sessionSchedules` in `schedule_list_api.dart`. */
fun filterSessionSchedules(tasks: List<ScheduleTask>, sessionId: String): List<ScheduleTask> =
    tasks.filter { task ->
        task.active && if (task.usesTargetProtocol) {
            sessionId in task.involvedSessionIds
        } else {
            task.sessionId == sessionId
        }
    }

/** One delivered run (`schedule/history` record). */
data class ScheduleRun(
    val scheduledAt: String?,
    val deliveredAt: String?,
    val prompt: String? = null,
    val targetSessionId: String? = null,
)

/** One page of `schedule/history`, newest first. */
data class ScheduleHistory(
    val runs: List<ScheduleRun> = emptyList(),
    val nextBefore: String? = null,
    val pruned: Boolean = false,
    val retentionDays: Int? = null,
    val retentionRecords: Int? = null,
    val missing: String? = null,
)

/** Result of `schedule/update` or `schedule/edit`. */
data class ScheduleUpdate(
    val updated: Boolean,
    val task: ScheduleTask? = null,
    val code: String? = null,
    val message: String? = null,
)

// -----------------------------------------------------------------------------
// Timing selectors mirroring Dart `editors_api.dart`
// -----------------------------------------------------------------------------

sealed class ScheduleTiming {
    abstract val kind: String
    abstract val selector: JsonElement

    val selectorKey: String
        get() = if (kind == "every") "every_seconds" else kind

    fun toChange(): JsonObject = buildJsonObject {
        put("kind", kind)
        put(selectorKey, selector)
    }

    fun toCreateSelector(): JsonObject = buildJsonObject {
        put(selectorKey, selector)
    }
}

data class ScheduleAtTiming(
    val date: String,
    val time: String,
    val timeZone: String,
) : ScheduleTiming() {
    override val kind: String = "at"
    override val selector: JsonElement
        get() = buildJsonObject {
            put("date", date)
            put("time", time)
            put("time_zone", timeZone)
        }
}

data class ScheduleEveryTiming(
    val seconds: Int,
) : ScheduleTiming() {
    override val kind: String = "every"
    override val selector: JsonElement
        get() = JsonPrimitive(seconds)

    companion object {
        const val MIN_SECONDS: Int = 60
    }
}

data class ScheduleDailyTiming(
    val time: String,
    val timeZone: String,
) : ScheduleTiming() {
    override val kind: String = "daily"
    override val selector: JsonElement
        get() = buildJsonObject {
            put("time", time)
            put("time_zone", timeZone)
        }
}

data class ScheduleWeeklyTiming(
    val time: String,
    val timeZone: String,
    val weekdays: List<Int>,
) : ScheduleTiming() {
    override val kind: String = "weekly"
    override val selector: JsonElement
        get() = buildJsonObject {
            put("time", time)
            put("time_zone", timeZone)
            putJsonArray("weekdays") {
                weekdays.forEach { add(it) }
            }
        }
}

data class ScheduleCronTiming(
    val expression: String,
    val timeZone: String,
) : ScheduleTiming() {
    override val kind: String = "cron"
    override val selector: JsonElement
        get() = buildJsonObject {
            put("expression", expression)
            put("time_zone", timeZone)
        }
}

/** Exact arguments for the conversation model's `schedule_create` tool. */
fun scheduleCreateArguments(
    title: String,
    prompt: String,
    timing: ScheduleTiming,
): JsonObject = buildJsonObject {
    put("title", title)
    put("prompt", prompt)
    timing.toCreateSelector().forEach { (key, value) -> put(key, value) }
}

/** Renders the prompt text that asks a conversation's model to create a schedule task. */
fun formatScheduleCreatePrompt(
    title: String,
    prompt: String,
    timing: ScheduleTiming,
    rule: String,
    strings: L10n,
): String {
    val args = SCHEDULE_PRETTY_JSON.encodeToString(
        JsonObject.serializer(),
        scheduleCreateArguments(title = title, prompt = prompt, timing = timing),
    )
    return strings.stateScheduleCreatePrompt(title = title, rule = rule, args = args)
}

// -----------------------------------------------------------------------------
// Five-field Vixie Cron parser, shapes & formatter mirroring Dart `cron.dart`
// -----------------------------------------------------------------------------

data class ScheduleCronField(
    val values: List<Int>,
    val starred: Boolean,
    val full: Boolean,
) {
    val unrestricted: Boolean get() = starred && full
}

data class ScheduleParsedCron(
    val minutes: ScheduleCronField,
    val hours: ScheduleCronField,
    val daysOfMonth: ScheduleCronField,
    val months: ScheduleCronField,
    val daysOfWeek: ScheduleCronField,
) {
    /** Vixie DOM/DOW semantics; [isoWeekday] is Monday 1..Sunday 7. */
    fun matchesDate(month: Int, day: Int, isoWeekday: Int): Boolean {
        if (month !in months.values) return false
        val dom = day in daysOfMonth.values
        val dow = (isoWeekday % 7) in daysOfWeek.values
        return if (!daysOfMonth.starred && !daysOfWeek.starred) dom || dow else dom && dow
    }
}

sealed class ScheduleCronResult {
    data class Ok(val cron: ScheduleParsedCron) : ScheduleCronResult()
    data class Error(val message: String) : ScheduleCronResult()
}

private data class CronFieldSpec(
    val name: String,
    val min: Int,
    val max: Int,
    val count: Int,
    val fold: Int? = null,
)

private val CRON_STEP_REGEX = Regex("""^\*/(\d+)$""")
private val CRON_ELEMENT_REGEX = Regex("""^(\d+)(?:-(\d+))?(?:/(\d+))?$""")
private val WHITESPACE_REGEX = Regex("""\s+""")

private fun cronFieldSpecs(strings: L10n?): List<CronFieldSpec> = listOf(
    CronFieldSpec(strings?.featuresCronMinute ?: "minute", 0, 59, 60),
    CronFieldSpec(strings?.featuresCronHour ?: "hour", 0, 23, 24),
    CronFieldSpec("day", 1, 31, 31),
    CronFieldSpec(strings?.featuresCronMonth ?: "month", 1, 12, 12),
    CronFieldSpec(strings?.featuresCronWeekday ?: "weekday", 0, 7, 7, fold = 7),
)

private fun parseCronElement(element: String, spec: CronFieldSpec): List<Int>? {
    if (element.isEmpty()) return null
    if (element == "*") return (spec.min..spec.max).toList()
    if (element.startsWith("*")) {
        val step = CRON_STEP_REGEX.matchEntire(element)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (step < 1) return null
        return (spec.min..spec.max step step).toList()
    }
    val match = CRON_ELEMENT_REGEX.matchEntire(element) ?: return null
    val start = match.groupValues[1].toIntOrNull() ?: return null
    if (start < spec.min || start > spec.max) return null
    val endText = match.groupValues[2]
    val stepText = match.groupValues[3]
    if (endText.isEmpty()) return if (stepText.isEmpty()) listOf(start) else null
    val end = endText.toIntOrNull() ?: return null
    if (end < spec.min || end > spec.max || start > end) return null
    val step = if (stepText.isEmpty()) 1 else stepText.toIntOrNull() ?: return null
    if (step < 1) return null
    return (start..end step step).toList()
}

fun parseScheduleCron(expression: String, strings: L10n? = null): ScheduleCronResult {
    if (expression.trim().isEmpty()) {
        return ScheduleCronResult.Error(strings?.featuresCronRequired ?: "Enter a 5-field Cron expression")
    }
    if (expression.trim() != expression) {
        return ScheduleCronResult.Error(strings?.featuresCronWhitespace ?: "No leading or trailing spaces")
    }
    val parts = expression.split(WHITESPACE_REGEX)
    if (parts.size != 5) {
        val msg = strings?.featuresCronFieldCount(parts.size.toLong()) ?: "Expected 5 fields, got ${parts.size}"
        return ScheduleCronResult.Error(msg)
    }
    val specs = cronFieldSpecs(strings)
    val parsed = ArrayList<ScheduleCronField>(5)
    for (i in parts.indices) {
        val raw = parts[i]
        val spec = specs[i]
        val matched = sortedSetOf<Int>()
        for (element in raw.split(',')) {
            val values = parseCronElement(element, spec)
                ?: return ScheduleCronResult.Error(
                    strings?.featuresCronInvalidField((i + 1).toLong(), spec.name)
                        ?: "Field ${i + 1} (${spec.name}) is invalid",
                )
            for (v in values) {
                matched.add(if (v == spec.fold) spec.min else v)
            }
        }
        parsed.add(
            ScheduleCronField(
                values = matched.toList(),
                starred = raw.startsWith('*'),
                full = matched.size == spec.count,
            ),
        )
    }
    return ScheduleCronResult.Ok(
        ScheduleParsedCron(parsed[0], parsed[1], parsed[2], parsed[3], parsed[4]),
    )
}

fun tryParseScheduleCron(expression: String): ScheduleParsedCron? =
    (parseScheduleCron(expression) as? ScheduleCronResult.Ok)?.cron

sealed class ScheduleCronShape {
    data class Minutely(val step: Int) : ScheduleCronShape()
    data class Hourly(val step: Int, val minute: Int) : ScheduleCronShape()
    data class Daily(val hour: Int, val minute: Int) : ScheduleCronShape()
    data class Weekly(val weekdays: List<Int>, val hour: Int, val minute: Int) : ScheduleCronShape()
    data class Monthly(val days: List<Int>, val hour: Int, val minute: Int) : ScheduleCronShape()
}

private fun cronRuns(values: List<Int>): List<List<Int>> {
    val runs = mutableListOf<MutableList<Int>>()
    for (v in values) {
        if (runs.isNotEmpty() && runs.last().last() + 1 == v) {
            runs.last().add(v)
        } else {
            runs.add(mutableListOf(v))
        }
    }
    return runs
}

private fun fullRangeStep(values: List<Int>, min: Int, max: Int): Int? {
    if (values.size < 2 || values.first() != min) return null
    val step = values[1] - values[0]
    for (i in 1 until values.size) {
        if (values[i] - values[i - 1] != step) return null
    }
    return if (values.last() + step > max) step else null
}

fun recognizeScheduleCronShape(p: ScheduleParsedCron): ScheduleCronShape? {
    if (!p.months.full) return null
    val minuteStep = if (p.minutes.unrestricted) 1 else fullRangeStep(p.minutes.values, 0, 59)
    val hourStep = if (p.hours.unrestricted) 1 else fullRangeStep(p.hours.values, 0, 23)
    val minute = p.minutes.values.singleOrNull()
    val hour = p.hours.values.singleOrNull()
    if (p.daysOfWeek.unrestricted) {
        if (p.daysOfMonth.unrestricted) {
            if (minuteStep != null && p.hours.full) return ScheduleCronShape.Minutely(minuteStep)
            if (minute != null && hourStep != null) return ScheduleCronShape.Hourly(hourStep, minute)
            if (minute != null && hour != null) return ScheduleCronShape.Daily(hour, minute)
            return null
        }
        if (minute == null || hour == null) return null
        return ScheduleCronShape.Monthly(p.daysOfMonth.values, hour, minute)
    }
    if (!p.daysOfMonth.unrestricted || minute == null || hour == null) return null
    val isoDays = p.daysOfWeek.values.map { if (it == 0) 7 else it }.sorted()
    return ScheduleCronShape.Weekly(isoDays, hour, minute)
}

private fun formatCronRunField(values: List<Int>): String =
    cronRuns(values).joinToString(",") { run ->
        if (run.size >= 3) "${run.first()}-${run.last()}" else run.joinToString(",")
    }

fun scheduleCronShapeExpression(shape: ScheduleCronShape): String = when (shape) {
    is ScheduleCronShape.Minutely -> if (shape.step == 1) "* * * * *" else "*/${shape.step} * * * *"
    is ScheduleCronShape.Hourly -> if (shape.step == 1) "${shape.minute} * * * *" else "${shape.minute} */${shape.step} * * *"
    is ScheduleCronShape.Daily -> "${shape.minute} ${shape.hour} * * *"
    is ScheduleCronShape.Weekly -> {
        val sorted = shape.weekdays.map { it % 7 }.distinct().sorted()
        "${shape.minute} ${shape.hour} * * ${formatCronRunField(sorted)}"
    }
    is ScheduleCronShape.Monthly -> {
        val sorted = shape.days.distinct().sorted()
        "${shape.minute} ${shape.hour} ${formatCronRunField(sorted)} * *"
    }
}

private fun twoDigits(value: Int): String = value.toString().padStart(2, '0')

private fun weekdayNames(strings: L10n): List<String> = listOf(
    strings.featuresWeekdayMon,
    strings.featuresWeekdayTue,
    strings.featuresWeekdayWed,
    strings.featuresWeekdayThu,
    strings.featuresWeekdayFri,
    strings.featuresWeekdaySat,
    strings.featuresWeekdaySun,
)

private fun monthNames(strings: L10n): List<String> = listOf(
    strings.featuresMonthJan,
    strings.featuresMonthFeb,
    strings.featuresMonthMar,
    strings.featuresMonthApr,
    strings.featuresMonthMay,
    strings.featuresMonthJun,
    strings.featuresMonthJul,
    strings.featuresMonthAug,
    strings.featuresMonthSep,
    strings.featuresMonthOct,
    strings.featuresMonthNov,
    strings.featuresMonthDec,
)

fun describeScheduleCron(p: ScheduleParsedCron, strings: L10n): String {
    val sep = strings.featuresListSeparator
    val wdNames = weekdayNames(strings)
    val moNames = monthNames(strings)
    val isoWeekdays = p.daysOfWeek.values.map { if (it == 0) 7 else it }.sorted()
    val weekdayText = cronRuns(isoWeekdays).joinToString(sep) { run ->
        fun name(iso: Int) = strings.featuresWeekdayName(wdNames[iso - 1])
        if (run.size >= 3) strings.featuresCronWeekdayRange(name(run.first()), name(run.last()))
        else run.joinToString(sep) { name(it) }
    }
    val monthSuffix = if (p.months.values.size == 12) "" else {
        strings.featuresCronMonthSuffix(p.months.values.joinToString(sep) { moNames[it - 1] })
    }
    val days = p.daysOfMonth.values.joinToString(sep)
    val dom = p.daysOfMonth
    val dow = p.daysOfWeek
    val (everyDay, dayText) = when {
        dom.starred || dow.starred -> when {
            dom.full && dow.full -> (monthSuffix.isEmpty()) to strings.featuresCronEveryDay(monthSuffix)
            dom.full -> false to "$weekdayText$monthSuffix"
            dow.full -> false to strings.featuresCronMonthDays(days, monthSuffix)
            else -> false to strings.featuresCronMonthDaysAndWeekdays(days, weekdayText, monthSuffix)
        }
        dom.full || dow.full -> (monthSuffix.isEmpty()) to strings.featuresCronEveryDay(monthSuffix)
        else -> false to strings.featuresCronMonthDaysOrWeekdays(days, weekdayText, monthSuffix)
    }

    val minuteStep = if (p.minutes.unrestricted) null else fullRangeStep(p.minutes.values, 0, 59)
    val minutes = p.minutes.values
    val hourLabels = p.hours.values.map(::twoDigits)
    val hoursText = if (hourLabels.size >= 2 && p.hours.values.last() - p.hours.values.first() == hourLabels.size - 1) {
        strings.featuresCronHourRange(hourLabels.first(), hourLabels.last())
    } else {
        hourLabels.joinToString(sep)
    }

    val (interval, timeText) = when {
        p.hours.unrestricted -> when {
            p.minutes.unrestricted -> true to strings.featuresEveryMinute
            minuteStep != null && minuteStep >= 2 -> true to strings.featuresCronEveryMinutes(minuteStep.toLong())
            minutes.size == 1 && minutes.first() == 0 -> true to strings.featuresEveryHour
            else -> false to strings.featuresCronHourlyMinutes(minutes.joinToString(sep))
        }
        p.minutes.unrestricted -> false to strings.featuresCronHoursEveryMinute(hoursText)
        minuteStep != null && minuteStep >= 2 -> false to strings.featuresCronHoursEveryMinutes(hoursText, minuteStep.toLong())
        else -> {
            val hourStep = fullRangeStep(p.hours.values, 0, 23)
            if (minutes.size == 1 && minutes.first() == 0 && hourStep != null && hourStep >= 2) {
                true to strings.featuresCronEveryHours(hourStep.toLong())
            } else {
                val times = buildList {
                    for (h in p.hours.values) {
                        for (m in minutes) add("${twoDigits(h)}:${twoDigits(m)}")
                    }
                }
                val text = if (times.size <= 6) {
                    times.joinToString(sep)
                } else {
                    strings.featuresCronHoursMinutes(hoursText, minutes.joinToString(sep))
                }
                false to text
            }
        }
    }
    return if (everyDay && interval) timeText else "$dayText $timeText"
}

// -----------------------------------------------------------------------------
// Draft builder & validation mirroring Dart `schedule_draft.dart`
// -----------------------------------------------------------------------------

enum class ScheduleRepeatKind {
    Daily,
    Weekdays,
    Weekly,
    Monthly,
    Interval,
    Once,
    Cron,
}

enum class ScheduleIntervalUnit(val seconds: Int) {
    Second(1),
    Minute(60),
    Hour(3600),
}

fun ScheduleRepeatKind.label(strings: L10n): String = when (this) {
    ScheduleRepeatKind.Daily -> strings.featuresRepeatDaily
    ScheduleRepeatKind.Weekdays -> strings.featuresRepeatWeekdays
    ScheduleRepeatKind.Weekly -> strings.featuresRepeatWeekly
    ScheduleRepeatKind.Monthly -> strings.featuresRepeatMonthly
    ScheduleRepeatKind.Interval -> strings.featuresRepeatInterval
    ScheduleRepeatKind.Once -> strings.featuresRepeatOnce
    ScheduleRepeatKind.Cron -> strings.featuresRepeatAdvanced
}

fun ScheduleIntervalUnit.label(strings: L10n): String = when (this) {
    ScheduleIntervalUnit.Second -> strings.featuresIntervalSeconds
    ScheduleIntervalUnit.Minute -> strings.featuresCronMinute
    ScheduleIntervalUnit.Hour -> strings.featuresCronHour
}

data class ScheduleDraft(
    val kind: ScheduleRepeatKind = ScheduleRepeatKind.Daily,
    val hour: Int = 9,
    val minute: Int = 0,
    val second: Int = 0,
    val weekdays: Set<Int> = setOf(1, 2, 3, 4, 5),
    val monthDays: Set<Int> = setOf(1),
    val interval: Int = 1,
    val unit: ScheduleIntervalUnit = ScheduleIntervalUnit.Hour,
    val date: String = "2027-01-01",
    val expression: String = "0 9 * * 1-5",
    val timeZone: String = "UTC",
) {
    val clock: String get() = "${twoDigits(hour)}:${twoDigits(minute)}:${twoDigits(second)}"

    val clockLabel: String get() = if (second == 0) "${twoDigits(hour)}:${twoDigits(minute)}" else clock

    val intervalSeconds: Int get() = interval * unit.seconds

    fun withKind(next: ScheduleRepeatKind): ScheduleDraft {
        if (next == kind) return this
        if (next == ScheduleRepeatKind.Cron) {
            val shape = when {
                kind == ScheduleRepeatKind.Daily -> ScheduleCronShape.Daily(hour, minute)
                kind == ScheduleRepeatKind.Weekdays -> ScheduleCronShape.Weekly(listOf(1, 2, 3, 4, 5), hour, minute)
                kind == ScheduleRepeatKind.Weekly && weekdays.isNotEmpty() ->
                    ScheduleCronShape.Weekly(weekdays.sorted(), hour, minute)
                kind == ScheduleRepeatKind.Monthly && monthDays.isNotEmpty() ->
                    ScheduleCronShape.Monthly(monthDays.sorted(), hour, minute)
                kind == ScheduleRepeatKind.Interval && unit == ScheduleIntervalUnit.Minute && interval in 1..59 && 60 % interval == 0 ->
                    ScheduleCronShape.Minutely(interval)
                kind == ScheduleRepeatKind.Interval && unit == ScheduleIntervalUnit.Hour && interval in 1..23 && 24 % interval == 0 ->
                    ScheduleCronShape.Hourly(interval, 0)
                else -> ScheduleCronShape.Daily(hour, minute)
            }
            return copy(kind = next, expression = scheduleCronShapeExpression(shape))
        }
        if (kind == ScheduleRepeatKind.Cron) {
            val shape = tryParseScheduleCron(expression.trim())?.let(::recognizeScheduleCronShape)
            return when (shape) {
                is ScheduleCronShape.Daily -> copy(kind = next, hour = shape.hour, minute = shape.minute, second = 0)
                is ScheduleCronShape.Monthly -> copy(
                    kind = next,
                    hour = shape.hour,
                    minute = shape.minute,
                    second = 0,
                    monthDays = shape.days.toSet(),
                )
                is ScheduleCronShape.Weekly -> copy(
                    kind = next,
                    hour = shape.hour,
                    minute = shape.minute,
                    second = 0,
                    weekdays = shape.weekdays.toSet(),
                )
                else -> copy(kind = next)
            }
        }
        return copy(kind = next)
    }

    fun validate(strings: L10n? = null, knownZones: Set<String> = SCHEDULE_KNOWN_TIMEZONES): String? {
        if (kind != ScheduleRepeatKind.Interval && timeZone !in knownZones) {
            return strings?.featuresZoneUnavailable ?: "Time zone unavailable"
        }
        if (kind != ScheduleRepeatKind.Interval && kind != ScheduleRepeatKind.Cron) {
            if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
                return strings?.featuresScheduleInvalidTime ?: "Invalid run time"
            }
        }
        return when (kind) {
            ScheduleRepeatKind.Weekly -> if (weekdays.isEmpty() || weekdays.any { it !in 1..7 }) {
                strings?.featuresChooseDay ?: "Choose at least one day"
            } else {
                null
            }
            ScheduleRepeatKind.Monthly -> if (monthDays.isEmpty() || monthDays.any { it !in 1..31 }) {
                strings?.featuresChooseDay ?: "Choose at least one day"
            } else {
                null
            }
            ScheduleRepeatKind.Interval -> when {
                interval < 1 -> strings?.featuresIntervalMinimum ?: "Interval must be at least 1"
                intervalSeconds < ScheduleEveryTiming.MIN_SECONDS ->
                    strings?.featuresMinimumMinute ?: "At least 1 minute"
                else -> null
            }
            ScheduleRepeatKind.Once -> if (!isValidIsoDate(date)) {
                strings?.featuresScheduleInvalidTime ?: "Invalid run time"
            } else {
                null
            }
            ScheduleRepeatKind.Cron -> (parseScheduleCron(expression.trim(), strings) as? ScheduleCronResult.Error)?.message
            ScheduleRepeatKind.Daily, ScheduleRepeatKind.Weekdays -> null
        }
    }

    fun toTiming(): ScheduleTiming? {
        if (validate() != null) return null
        return when (kind) {
            ScheduleRepeatKind.Daily -> ScheduleDailyTiming(time = clock, timeZone = timeZone)
            ScheduleRepeatKind.Weekdays -> ScheduleWeeklyTiming(
                time = clock,
                timeZone = timeZone,
                weekdays = listOf(1, 2, 3, 4, 5),
            )
            ScheduleRepeatKind.Weekly -> ScheduleWeeklyTiming(
                time = clock,
                timeZone = timeZone,
                weekdays = weekdays.sorted(),
            )
            ScheduleRepeatKind.Monthly -> ScheduleCronTiming(
                expression = scheduleCronShapeExpression(
                    ScheduleCronShape.Monthly(monthDays.sorted(), hour, minute),
                ),
                timeZone = timeZone,
            )
            ScheduleRepeatKind.Interval -> ScheduleEveryTiming(intervalSeconds)
            ScheduleRepeatKind.Once -> ScheduleAtTiming(date = date.trim(), time = clock, timeZone = timeZone)
            ScheduleRepeatKind.Cron -> ScheduleCronTiming(
                expression = expression.trim().split(WHITESPACE_REGEX).joinToString(" "),
                timeZone = timeZone,
            )
        }
    }

    fun describe(strings: L10n): String {
        val t = clockLabel
        return when (kind) {
            ScheduleRepeatKind.Daily -> strings.featuresRuleDaily(t)
            ScheduleRepeatKind.Weekdays -> strings.featuresRuleWeekdays(t)
            ScheduleRepeatKind.Weekly -> {
                val sorted = weekdays.filter { it in 1..7 }.sorted()
                val set = sorted.toSet()
                when {
                    sorted.isEmpty() -> strings.featuresRepeatWeekly
                    sorted.size == 7 -> strings.featuresRuleDaily(t)
                    set == setOf(1, 2, 3, 4, 5) -> strings.featuresRuleWeekdays(t)
                    set == setOf(6, 7) -> strings.featuresRuleWeekends(t)
                    else -> {
                        val names = weekdayNames(strings)
                        strings.featuresRuleWeekly(
                            sorted.joinToString(strings.featuresListSeparator) { names[it - 1] },
                            t,
                        )
                    }
                }
            }
            ScheduleRepeatKind.Monthly -> {
                val sorted = monthDays.filter { it in 1..31 }.sorted()
                if (sorted.isEmpty()) strings.featuresRepeatMonthly
                else strings.featuresRuleMonthly(sorted.joinToString(strings.featuresListSeparator), t)
            }
            ScheduleRepeatKind.Interval -> when {
                unit == ScheduleIntervalUnit.Hour && interval == 1 -> strings.featuresEveryHour
                unit == ScheduleIntervalUnit.Minute && interval == 1 -> strings.featuresEveryMinute
                unit == ScheduleIntervalUnit.Second -> strings.featuresRuleIntervalSeconds(interval.toLong())
                unit == ScheduleIntervalUnit.Minute -> strings.featuresRuleIntervalMinutes(interval.toLong())
                else -> strings.featuresRuleIntervalHours(interval.toLong())
            }
            ScheduleRepeatKind.Once -> "${strings.featuresRepeatOnce} · $date $t"
            ScheduleRepeatKind.Cron -> {
                val parsed = tryParseScheduleCron(expression.trim())
                if (parsed == null) strings.featuresRepeatAdvanced else describeScheduleCron(parsed, strings)
            }
        }
    }

    companion object {
        fun fromTask(task: ScheduleTask, defaultZone: String = "UTC"): ScheduleDraft {
            val zone = task.timeZone ?: defaultZone
            val (h, m, s) = parseClock(task.time)
            val base = ScheduleDraft(timeZone = zone, hour = h, minute = m, second = s)
            return when (task.kind) {
                "daily" -> base.copy(kind = ScheduleRepeatKind.Daily)
                "weekly" -> {
                    val days = task.weekdays.filter { it in 1..7 }.toSet()
                    val kind = when {
                        days == setOf(1, 2, 3, 4, 5) -> ScheduleRepeatKind.Weekdays
                        days.size == 7 -> ScheduleRepeatKind.Daily
                        else -> ScheduleRepeatKind.Weekly
                    }
                    base.copy(kind = kind, weekdays = if (kind == ScheduleRepeatKind.Weekly) days else base.weekdays)
                }
                "cron" -> {
                    val expr = task.expression.orEmpty()
                    val shape = tryParseScheduleCron(expr)?.let(::recognizeScheduleCronShape)
                    val cron = base.copy(kind = ScheduleRepeatKind.Cron, expression = expr)
                    when (shape) {
                        is ScheduleCronShape.Daily -> cron.copy(kind = ScheduleRepeatKind.Daily, hour = shape.hour, minute = shape.minute, second = 0)
                        is ScheduleCronShape.Weekly -> {
                            val days = shape.weekdays.toSet()
                            val kind = when {
                                days == setOf(1, 2, 3, 4, 5) -> ScheduleRepeatKind.Weekdays
                                days.size == 7 -> ScheduleRepeatKind.Daily
                                else -> ScheduleRepeatKind.Weekly
                            }
                            cron.copy(kind = kind, weekdays = days, hour = shape.hour, minute = shape.minute, second = 0)
                        }
                        is ScheduleCronShape.Monthly -> cron.copy(
                            kind = ScheduleRepeatKind.Monthly,
                            monthDays = shape.days.toSet(),
                            hour = shape.hour,
                            minute = shape.minute,
                            second = 0,
                        )
                        else -> cron
                    }
                }
                "every" -> {
                    val seconds = task.everySeconds ?: 3600
                    val unit = when {
                        seconds % 3600 == 0 -> ScheduleIntervalUnit.Hour
                        seconds % 60 == 0 -> ScheduleIntervalUnit.Minute
                        else -> ScheduleIntervalUnit.Second
                    }
                    base.copy(kind = ScheduleRepeatKind.Interval, interval = (seconds / unit.seconds).coerceAtLeast(1), unit = unit)
                }
                else -> {
                    val rawAt = task.scheduledAt.orEmpty()
                    val datePart = rawAt.take(10).takeIf(::isValidIsoDate) ?: base.date
                    val timePart = if (rawAt.length >= 16 && rawAt[10] == 'T') rawAt.substring(11, 19.coerceAtMost(rawAt.length)) else null
                    val (ah, am, asec) = if (timePart != null) parseClock(timePart) else Triple(h, m, s)
                    base.copy(kind = ScheduleRepeatKind.Once, date = datePart, hour = ah, minute = am, second = asec)
                }
            }
        }
    }
}

private val STRICT_CLOCK_REGEX = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")

internal fun parseClock(raw: String?): Triple<Int, Int, Int> {
    val parts = (raw ?: "09:00").substringBefore('.').substringBefore('Z').split(':')
    fun at(i: Int) = parts.getOrNull(i)?.toIntOrNull() ?: 0
    return Triple(at(0).coerceIn(0, 23), at(1).coerceIn(0, 59), at(2).coerceIn(0, 59))
}

internal fun isValidIsoDate(raw: String): Boolean {
    val parts = raw.trim().split('-')
    if (parts.size != 3 || parts[0].length != 4 || parts[1].length != 2 || parts[2].length != 2) return false
    val year = parts[0].toIntOrNull() ?: return false
    val month = parts[1].toIntOrNull() ?: return false
    val day = parts[2].toIntOrNull() ?: return false
    if (year !in 1970..9999 || month !in 1..12) return false
    val maxDay = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
        else -> return false
    }
    return day in 1..maxDay
}

fun formatScheduleRule(task: ScheduleTask, strings: L10n): String =
    if (task.isCustomRule) strings.featuresRepeatCustom
    else ScheduleDraft.fromTask(task, defaultZone = task.timeZone ?: "UTC").describe(strings)

fun scheduleMatchesQuery(task: ScheduleTask, query: String, strings: L10n? = null): Boolean {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return true
    val ruleText = if (strings != null) formatScheduleRule(task, strings) else (task.expression ?: task.kind)
    return task.title.lowercase().contains(q) ||
        task.prompt.lowercase().contains(q) ||
        ruleText.lowercase().contains(q)
}

/** Human-readable error text for known Host schedule error codes. */
fun describeScheduleCode(code: String?, strings: L10n, fallback: String): String = when (code) {
    "schedule_not_found" -> strings.featuresScheduleNotFound
    "schedule_ended" -> strings.featuresScheduleEndedError
    "schedule_conflict" -> strings.featuresScheduleConflict
    "invalid_prompt" -> strings.featuresScheduleInvalidPrompt
    "invalid_rule", "invalid_time" -> strings.featuresScheduleInvalidTime
    "frequency_too_high" -> strings.featuresMinimumMinute
    "subagent_forbidden" -> strings.featuresScheduleSubagentError
    null, "" -> fallback
    else -> code
}

// -----------------------------------------------------------------------------
// Gateway boundary & Carrier implementation
// -----------------------------------------------------------------------------

internal interface ScheduleSettingsGateway {
    suspend fun listCatalog(): List<ScheduleTask>
    suspend fun readHistory(task: ScheduleTask, limit: Int = 20, before: String? = null): ScheduleHistory
    suspend fun updateTask(
        task: ScheduleTask,
        title: String? = null,
        prompt: String? = null,
        timing: ScheduleTiming? = null,
    ): ScheduleUpdate
    suspend fun setTaskEnabled(task: ScheduleTask, enabled: Boolean): ScheduleUpdate
    suspend fun deleteTask(task: ScheduleTask): Boolean
    suspend fun runTaskNow(task: ScheduleTask, timeZone: String? = null): ScheduleTask?
    val supportsNewChats: Boolean get() = false
    /** Null only when the Host explicitly lacks direct creation. Never replay an uncertain write. */
    suspend fun createTask(action: ScheduleConfirmAction.Create): ScheduleTask? = null
    suspend fun sendCreateRequest(sessionId: String, requestText: String, timeZone: String? = null)
    fun canToggle(task: ScheduleTask): Boolean
}

internal class CarrierScheduleSettingsGateway(
    private val carrier: DshCarrier,
    private val queue: (suspend (String, String, String?) -> Unit)? = null,
) : ScheduleSettingsGateway {

    override fun canToggle(task: ScheduleTask): Boolean =
        task.usesTargetProtocol && !task.isEnded && carrier.allowsEndpoint("schedule/edit")

    override suspend fun listCatalog(): List<ScheduleTask> {
        val value = unwrapResult(readWhenReady({ true }) { carrier.call("schedule/catalog") })
        val list = value as? JsonArray ?: return emptyList()
        return list.mapNotNull(ScheduleTask::fromJson)
    }

    override suspend fun readHistory(task: ScheduleTask, limit: Int, before: String?): ScheduleHistory {
        val args = buildJsonObject {
            putJsonObject("request") {
                if (!task.usesTargetProtocol) {
                    put("sessionId", task.sessionId ?: throw DshProtocolException("Missing sessionId"))
                }
                put("id", task.id)
                put("limit", limit.coerceIn(1, 100))
                if (before != null) put("before", before)
            }
        }
        val value = unwrapResult(readWhenReady({ true }) { carrier.call("schedule/history", args) }) as? JsonObject ?: JsonObject(emptyMap())
        val code = value.scheduleStr("code")
        if (code != null) return ScheduleHistory(missing = code)
        val retention = value.scheduleObj("retention")
        val runs = value.scheduleArr("records")?.mapNotNull { entry ->
            val map = entry as? JsonObject ?: return@mapNotNull null
            ScheduleRun(
                scheduledAt = map.scheduleStr("scheduledAt"),
                deliveredAt = map.scheduleStr("deliveredAt"),
                prompt = map.scheduleStr("prompt"),
                targetSessionId = map.scheduleStr("targetSessionId"),
            )
        } ?: emptyList()
        return ScheduleHistory(
            runs = runs,
            nextBefore = value.scheduleStr("nextBefore"),
            pruned = value.scheduleBool("earlierRecordsPruned") == true,
            retentionDays = retention?.scheduleInt("days"),
            retentionRecords = retention?.scheduleInt("records"),
        )
    }

    override suspend fun updateTask(
        task: ScheduleTask,
        title: String?,
        prompt: String?,
        timing: ScheduleTiming?,
    ): ScheduleUpdate {
        if (task.usesTargetProtocol) {
            val patch = buildJsonObject {
                if (title != null) put("title", title)
                if (prompt != null) put("prompt", prompt)
                if (timing != null) put("timing", timing.toChange())
            }
            return sendTargetEdit(task, patch)
        }
        val args = buildJsonObject {
            putJsonObject("request") {
                put("sessionId", task.sessionId ?: throw DshProtocolException("Missing sessionId"))
                put("id", task.id)
                put("expected", task.record)
                if (title != null) put("title", title)
                if (prompt != null) put("prompt", prompt)
                if (timing != null) put("change", timing.toChange())
            }
        }
        val value = unwrapResult(carrier.call("schedule/update", args)) as? JsonObject ?: JsonObject(emptyMap())
        val record = value.scheduleObj("record")
        val code = value.scheduleStr("code")
        if (record != null && code == null) {
            val merged = buildJsonObject {
                record.forEach { (k, v) -> put(k, v) }
                put("sessionId", task.sessionId)
                put("status", if (task.active) "active" else "inactive")
                if (task.lastDeliveredAt != null) {
                    putJsonObject("lastDelivery") {
                        put("deliveredAt", task.lastDeliveredAt)
                    }
                }
            }
            return ScheduleUpdate(
                updated = value.scheduleBool("updated") == true,
                task = ScheduleTask.fromJson(merged),
            )
        }
        return ScheduleUpdate(
            updated = false,
            code = code,
            message = value.scheduleStr("message"),
        )
    }

    override suspend fun setTaskEnabled(task: ScheduleTask, enabled: Boolean): ScheduleUpdate {
        if (!canToggle(task)) {
            return ScheduleUpdate(updated = false, code = "unsupported")
        }
        val patch = buildJsonObject {
            put("status", if (enabled) "active" else "paused")
        }
        return sendTargetEdit(task, patch)
    }

    private suspend fun sendTargetEdit(task: ScheduleTask, patch: JsonObject): ScheduleUpdate {
        val args = buildJsonObject {
            putJsonObject("request") {
                put("id", task.id)
                put("action", "update")
                put("patch", patch)
                // Always send explicit null when revision is missing so the Host enforces CAS.
                if (task.updatedAt != null) put("expectedUpdatedAt", task.updatedAt)
                else put("expectedUpdatedAt", JsonNull)
            }
        }
        val value = unwrapResult(carrier.call("schedule/edit", args)) as? JsonObject ?: JsonObject(emptyMap())
        val code = value.scheduleStr("code")
        return ScheduleUpdate(
            updated = code == null && value.scheduleStr("id") == task.id,
            task = if (code == null) ScheduleTask.fromJson(value) else null,
            code = code,
            message = value.scheduleStr("message"),
        )
    }

    override suspend fun deleteTask(task: ScheduleTask): Boolean {
        if (task.usesTargetProtocol) {
            val args = buildJsonObject {
                putJsonObject("request") {
                    put("id", task.id)
                    put("action", "delete")
                    if (task.updatedAt != null) put("expectedUpdatedAt", task.updatedAt)
                    else put("expectedUpdatedAt", JsonNull)
                }
            }
            val value = unwrapResult(carrier.call("schedule/edit", args)) as? JsonObject ?: JsonObject(emptyMap())
            val code = value.scheduleStr("code")
            if (code != null && code != "schedule_not_found") {
                throw DshRemoteException(code, code)
            }
            return value.scheduleBool("deleted") == true
        }
        val args = buildJsonObject {
            putJsonObject("request") {
                put("sessionId", task.sessionId ?: throw DshProtocolException("Missing sessionId"))
                put("id", task.id)
            }
        }
        val value = unwrapResult(carrier.call("schedule/delete", args)) as? JsonObject ?: JsonObject(emptyMap())
        return value.scheduleBool("deleted") == true
    }

    override suspend fun runTaskNow(task: ScheduleTask, timeZone: String?): ScheduleTask? {
        if (!task.usesTargetProtocol) {
            val sessionId = task.sessionId ?: throw DshProtocolException("Missing sessionId")
            sendQueuedPrompt(sessionId, task.prompt, timeZone)
            return null
        }
        val args = buildJsonObject {
            putJsonObject("request") {
                put("id", task.id)
            }
        }
        val value = unwrapResult(carrier.call("schedule/run", args)) as? JsonObject ?: JsonObject(emptyMap())
        val code = value.scheduleStr("code")
        if (code != null) throw DshRemoteException(code, code)
        return ScheduleTask.fromJson(value)
    }

    override val supportsNewChats: Boolean get() = carrier.allowsEndpoint("schedule/create") &&
        (carrier.hostVersion == null || sessionReleaseAtLeast(carrier.hostVersion))

    override suspend fun createTask(action: ScheduleConfirmAction.Create): ScheduleTask? {
        val endpoint = "schedule/create"
        if (!carrier.allowsEndpoint(endpoint)) return null
        val args = buildJsonObject {
            putJsonObject("request") {
                put("title", action.title)
                put("prompt", action.prompt)
                put("timing", action.timing.toChange())
                putJsonObject("target") {
                    put("kind", action.target.wire)
                    if (action.target == ScheduleTarget.Session) put("sessionId", action.sessionId)
                }
            }
        }
        val result = try {
            unwrapResult(carrier.call(endpoint, args))
        } catch (error: DshException) {
            if (action.target == ScheduleTarget.Session && carrier.optionalEndpointAbsent(endpoint, error)) return null
            throw error
        }
        return ScheduleTask.fromJson(result)?.takeIf {
            it.target?.scheduleStr("kind") == action.target.wire &&
                (action.target != ScheduleTarget.Session || it.sessionId == action.sessionId)
        } ?: throw DshProtocolException("schedule/create: invalid task")
    }

    override suspend fun sendCreateRequest(sessionId: String, requestText: String, timeZone: String?) {
        sendQueuedPrompt(sessionId, requestText, timeZone)
    }

    private suspend fun sendQueuedPrompt(sessionId: String, text: String, timeZone: String?) {
        val send = queue ?: throw DshProtocolException("No active session owner")
        send(sessionId, text, timeZone)
    }

    private fun unwrapResult(result: DshRpcResult): JsonElement? = when (result) {
        is DshRpcResult.Ok -> result.value
        is DshRpcResult.Error -> throw result.error
    }
}

// -----------------------------------------------------------------------------
// Controller & immutable UI state
// -----------------------------------------------------------------------------

enum class ScheduleTarget(val wire: String) {
    Session("session"), NewOnce("new_once"), NewEachRun("new"),
}

enum class ScheduleFilter {
    All,
    Active,
    Paused,
    Ended,
}

enum class SchedulePageMode {
    List,
    Detail,
    Create,
    Edit,
}

sealed class ScheduleConfirmAction {
    data class Delete(val task: ScheduleTask) : ScheduleConfirmAction()
    data class RunNow(val task: ScheduleTask) : ScheduleConfirmAction()
    data class Toggle(val task: ScheduleTask, val enable: Boolean) : ScheduleConfirmAction()
    data class Create(
        val sessionId: String,
        val title: String,
        val prompt: String,
        val timing: ScheduleTiming,
        val requestText: String,
        val target: ScheduleTarget = ScheduleTarget.Session,
        val rule: String = "",
    ) : ScheduleConfirmAction()
}

data class ScheduleEditorState(
    val isEdit: Boolean,
    val originalTask: ScheduleTask? = null,
    val title: String = "",
    val prompt: String = "",
    val sessionId: String = "",
    val customRule: Boolean = false,
    val draft: ScheduleDraft = ScheduleDraft(),
    val timeText: String = draft.clockLabel,
    val intervalText: String = draft.interval.toString(),
    val titleError: String? = null,
    val promptError: String? = null,
    val sessionError: String? = null,
    val timingError: String? = null,
    val saveError: String? = null,
    val supportsNewChats: Boolean = false,
    val target: ScheduleTarget = ScheduleTarget.Session,
)

data class ScheduleSettingsState(
    val tasks: List<ScheduleTask> = emptyList(),
    val query: String = "",
    val filter: ScheduleFilter = ScheduleFilter.All,
    val loading: Boolean = false,
    val loadError: String? = null,
    val actionError: String? = null,
    val notice: String? = null,
    val busy: Boolean = false,
    val mode: SchedulePageMode = SchedulePageMode.List,
    val selectedTask: ScheduleTask? = null,
    val history: ScheduleHistory? = null,
    val historyLoading: Boolean = false,
    val historyLoadingMore: Boolean = false,
    val historyError: String? = null,
    val editor: ScheduleEditorState? = null,
    val pendingConfirm: ScheduleConfirmAction? = null,
    val confirmDiscard: Boolean = false,
) {
    val activeCount: Int get() = tasks.count { it.active }
    val endedCount: Int get() = tasks.count { it.isEnded }

    fun filteredTasks(strings: L10n? = null): List<ScheduleTask> = tasks.filter { task ->
        val matchesFilter = when (filter) {
            ScheduleFilter.All -> true
            ScheduleFilter.Active -> task.active
            ScheduleFilter.Paused -> task.isPaused
            ScheduleFilter.Ended -> task.isEnded
        }
        matchesFilter && scheduleMatchesQuery(task, query, strings)
    }
}

internal class ScheduleSettingsController(
    private val gateway: ScheduleSettingsGateway,
    private val scope: CoroutineScope,
    private val strings: L10n? = null,
    private val initialSession: String? = null,
    private val defaultTimeZone: String = TimeZone.getDefault().id.ifBlank { "UTC" },
    private var initialTask: String? = null,
) {
    private val _state = MutableStateFlow(ScheduleSettingsState())
    val state: StateFlow<ScheduleSettingsState> = _state.asStateFlow()

    private var active = true
    private var generation = 0
    private var catalogJob: Job? = null
    private var historyJob: Job? = null
    private var actionJob: Job? = null
    private var initialEditor: ScheduleEditorState? = null

    fun canToggle(task: ScheduleTask): Boolean = gateway.canToggle(task)

    fun start() {
        if (!active || _state.value.loading || _state.value.tasks.isNotEmpty()) return
        refresh()
    }

    fun refresh() {
        if (!active) return
        catalogJob?.cancel()
        val gen = ++generation
        _state.update { it.copy(loading = true, loadError = null, actionError = null) }
        catalogJob = scope.launch {
            try {
                val list = gateway.listCatalog()
                if (!active || gen != generation) return@launch
                _state.update { current ->
                    val updatedSelected = current.selectedTask?.let { sel ->
                        list.firstOrNull { it.id == sel.id } ?: sel
                    }
                    current.copy(
                        tasks = list,
                        selectedTask = updatedSelected,
                        loading = false,
                        loadError = null,
                    )
                }
                val requested = initialTask
                initialTask = null
                if (requested != null && initialSession != null) {
                    filterSessionSchedules(list, initialSession).singleOrNull { it.id == requested }?.let(::openDetail)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active || gen != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        loadError = t.message ?: t::class.simpleName ?: "error",
                    )
                }
            }
        }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun setFilter(filter: ScheduleFilter) {
        _state.update { it.copy(filter = filter) }
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun dismissActionError() {
        _state.update { it.copy(actionError = null) }
    }

    fun openDetail(task: ScheduleTask) {
        if (!active) return
        historyJob?.cancel()
        _state.update {
            it.copy(
                mode = SchedulePageMode.Detail,
                selectedTask = task,
                history = null,
                historyLoading = true,
                historyLoadingMore = false,
                historyError = null,
                actionError = null,
                notice = null,
                pendingConfirm = null,
            )
        }
        loadHistory(task, before = null, append = false)
    }

    fun retryHistory() {
        val task = _state.value.selectedTask ?: return
        _state.update { it.copy(historyLoading = true, historyError = null) }
        loadHistory(task, before = null, append = false)
    }

    fun loadMoreHistory() {
        val current = _state.value
        val task = current.selectedTask ?: return
        val cursor = current.history?.nextBefore ?: return
        if (current.historyLoading || current.historyLoadingMore) return
        _state.update { it.copy(historyLoadingMore = true, historyError = null) }
        loadHistory(task, before = cursor, append = true)
    }

    private fun loadHistory(task: ScheduleTask, before: String?, append: Boolean) {
        historyJob?.cancel()
        historyJob = scope.launch {
            try {
                val page = gateway.readHistory(task, limit = 20, before = before)
                if (!active || _state.value.selectedTask?.id != task.id) return@launch
                _state.update { current ->
                    val merged = if (append && current.history != null && page.missing == null) {
                        page.copy(runs = current.history.runs + page.runs)
                    } else {
                        page
                    }
                    current.copy(
                        history = merged,
                        historyLoading = false,
                        historyLoadingMore = false,
                        historyError = null,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active || _state.value.selectedTask?.id != task.id) return@launch
                _state.update {
                    it.copy(
                        historyLoading = false,
                        historyLoadingMore = false,
                        historyError = t.message ?: t::class.simpleName ?: "error",
                    )
                }
            }
        }
    }

    fun openCreate() {
        if (!active || _state.value.busy) return
        openEditor(ScheduleEditorState(
            isEdit = false,
            sessionId = initialSession.orEmpty(),
            supportsNewChats = gateway.supportsNewChats,
            target = if (initialSession.isNullOrBlank() && gateway.supportsNewChats) {
                ScheduleTarget.NewOnce
            } else ScheduleTarget.Session,
            draft = ScheduleDraft(timeZone = defaultTimeZone),
        ))
    }

    fun openEdit(task: ScheduleTask) {
        if (!active || _state.value.busy || !task.active) return
        openEditor(ScheduleEditorState(
            isEdit = true,
            originalTask = task,
            title = task.title,
            prompt = task.prompt,
            customRule = task.isCustomRule,
            draft = ScheduleDraft.fromTask(task, defaultZone = defaultTimeZone),
        ))
    }

    private fun openEditor(editor: ScheduleEditorState) {
        initialEditor = editor
        // Opening the form supersedes a deep link still waiting on the initial catalog.
        initialTask = null
        _state.update {
            it.copy(
                mode = if (editor.isEdit) SchedulePageMode.Edit else SchedulePageMode.Create,
                selectedTask = editor.originalTask,
                actionError = null,
                notice = null,
                pendingConfirm = null,
                confirmDiscard = false,
                editor = editor,
            )
        }
    }

    /** Returns true if the caller should pop out of [ScheduleSettings]. */
    fun navigateBack(): Boolean {
        val current = _state.value
        if (current.pendingConfirm != null || current.confirmDiscard) {
            dismissConfirm()
            return false
        }
        current.editor?.let { editor ->
            if (current.busy) return false
            // Validation and transport messages do not change the user's input.
            if (editor.copy(titleError = null, promptError = null, sessionError = null,
                    timingError = null, saveError = null) != initialEditor) {
                _state.update { it.copy(confirmDiscard = true) }
                return false
            }
        }
        return leavePage(current.mode)
    }

    private fun leavePage(mode: SchedulePageMode): Boolean {
        initialEditor = null
        return when (mode) {
            SchedulePageMode.Edit -> {
                _state.update { it.copy(mode = SchedulePageMode.Detail, editor = null, confirmDiscard = false, actionError = null) }
                false
            }
            SchedulePageMode.Create, SchedulePageMode.Detail -> {
                historyJob?.cancel()
                _state.update {
                    it.copy(
                        mode = SchedulePageMode.List,
                        editor = null,
                        confirmDiscard = false,
                        selectedTask = null,
                        history = null,
                        historyLoading = false,
                        historyLoadingMore = false,
                        historyError = null,
                        actionError = null,
                    )
                }
                false
            }
            SchedulePageMode.List -> true
        }
    }

    // ── Editor draft mutations ──────────────────────────────────────────────

    fun updateEditor(transform: (ScheduleEditorState) -> ScheduleEditorState) {
        _state.update { current ->
            if (current.busy || current.confirmDiscard || current.pendingConfirm != null) return@update current
            val ed = current.editor ?: return@update current
            current.copy(editor = transform(ed).copy(saveError = null))
        }
    }

    fun submitEditor() {
        val current = _state.value
        if (!active || current.busy || current.confirmDiscard || current.pendingConfirm != null) return
        val editor = current.editor ?: return
        val title = editor.title.trim()
        val prompt = editor.prompt.trim()
        val titleErr = if (title.isEmpty() || title.length > MAX_SCHEDULE_TITLE) {
            strings?.featuresScheduleInvalidPrompt ?: "Invalid title"
        } else {
            null
        }
        val promptErr = if (prompt.isEmpty()) {
            strings?.featuresScheduleInvalidPrompt ?: "Invalid prompt"
        } else {
            null
        }
        val sessionErr = if (!editor.isEdit && editor.target == ScheduleTarget.Session && editor.sessionId.trim().isEmpty()) {
            "session_required"
        } else {
            null
        }
        val parsedDraft = if (editor.customRule) {
            editor.draft
        } else {
            val withClock = if (editor.draft.kind != ScheduleRepeatKind.Interval && editor.draft.kind != ScheduleRepeatKind.Cron) {
                val clockMatch = STRICT_CLOCK_REGEX.matchEntire(editor.timeText.trim())
                if (clockMatch == null) {
                    editor.draft.copy(hour = -1)
                } else {
                    val h = clockMatch.groupValues[1].toIntOrNull() ?: -1
                    val m = clockMatch.groupValues[2].toIntOrNull() ?: -1
                    val s = clockMatch.groupValues[3].toIntOrNull() ?: 0
                    editor.draft.copy(hour = h, minute = m, second = s)
                }
            } else {
                editor.draft
            }
            if (withClock.kind == ScheduleRepeatKind.Interval) {
                withClock.copy(interval = editor.intervalText.trim().toIntOrNull() ?: 0)
            } else {
                withClock
            }
        }
        val timingErr = if (editor.customRule) null else parsedDraft.validate(strings)
        if (titleErr != null || promptErr != null || sessionErr != null || timingErr != null) {
            _state.update {
                it.copy(
                    editor = editor.copy(
                        titleError = titleErr,
                        promptError = promptErr,
                        sessionError = sessionErr,
                        timingError = timingErr,
                    ),
                )
            }
            return
        }

        val timing = if (editor.customRule) null else parsedDraft.toTiming()
        if (!editor.isEdit) {
            if (timing == null) return
            val ruleText = parsedDraft.describe(strings ?: L10n.of(io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale.En))
            val reqText = formatScheduleCreatePrompt(
                title = title,
                prompt = prompt,
                timing = timing,
                rule = ruleText,
                strings = strings ?: L10n.of(io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale.En),
            )
            // Creating requires explicit user authorization before sending to any conversation.
            _state.update {
                it.copy(
                    editor = editor.copy(titleError = null, promptError = null, sessionError = null, timingError = null),
                    pendingConfirm = ScheduleConfirmAction.Create(
                        sessionId = editor.sessionId.trim(),
                        title = title,
                        prompt = prompt,
                        timing = timing,
                        requestText = reqText,
                        target = editor.target,
                        rule = ruleText,
                    ),
                )
            }
            return
        }

        val original = editor.originalTask ?: return
        _state.update {
            it.copy(
                busy = true,
                actionError = null,
                editor = editor.copy(titleError = null, promptError = null, timingError = null, saveError = null),
            )
        }
        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                // Single revision-checked write; never replay on conflict.
                val res = gateway.updateTask(
                    task = original,
                    title = title,
                    prompt = prompt,
                    timing = timing,
                )
                if (!active) return@launch
                if (res.updated) {
                    initialEditor = null
                    val saved = res.task ?: original.copy(title = title, prompt = prompt)
                    _state.update { cur ->
                        val nextTasks = cur.tasks.map { if (it.id == saved.id) saved else it }
                        cur.copy(
                            busy = false,
                            tasks = nextTasks,
                            selectedTask = saved,
                            editor = null,
                            mode = SchedulePageMode.Detail,
                            notice = "saved",
                        )
                    }
                } else {
                    val msg = if (strings != null) {
                        describeScheduleCode(res.code, strings, res.message ?: res.code ?: "save_failed")
                    } else {
                        res.code ?: res.message ?: "save_failed"
                    }
                    _state.update { cur ->
                        cur.copy(
                            busy = false,
                            editor = cur.editor?.copy(saveError = msg),
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (!active) return@launch
                val msg = t.message ?: t::class.simpleName ?: "save_failed"
                _state.update { cur ->
                    cur.copy(busy = false, editor = cur.editor?.copy(saveError = msg))
                }
            }
        }
    }

    // ── Dangerous / side-effecting actions (explicit confirmation required) ─

    fun requestDelete(task: ScheduleTask) {
        if (!active || _state.value.busy || task.executionActive) return
        _state.update { it.copy(pendingConfirm = ScheduleConfirmAction.Delete(task)) }
    }

    fun requestRunNow(task: ScheduleTask) {
        if (!active || _state.value.busy || !task.canRunNow()) return
        _state.update { it.copy(pendingConfirm = ScheduleConfirmAction.RunNow(task)) }
    }

    fun requestToggle(task: ScheduleTask, enable: Boolean) {
        if (!active || _state.value.busy || task.executionActive || !gateway.canToggle(task)) return
        _state.update { it.copy(pendingConfirm = ScheduleConfirmAction.Toggle(task, enable)) }
    }

    fun dismissConfirm() {
        _state.update { it.copy(pendingConfirm = null, confirmDiscard = false) }
    }

    fun confirmPending() {
        val current = _state.value
        if (!active || current.busy) return
        if (current.confirmDiscard) {
            leavePage(current.mode)
            return
        }
        val action = current.pendingConfirm ?: return
        _state.update { it.copy(pendingConfirm = null, busy = true, actionError = null, notice = null) }
        actionJob?.cancel()
        actionJob = scope.launch {
            try {
                when (action) {
                    is ScheduleConfirmAction.Delete -> executeDelete(action.task)
                    is ScheduleConfirmAction.RunNow -> executeRunNow(action.task)
                    is ScheduleConfirmAction.Toggle -> executeToggle(action.task, action.enable)
                    is ScheduleConfirmAction.Create -> executeCreate(action)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: DshRemoteException) {
                if (!active) return@launch
                val msg = if (strings != null) describeScheduleCode(e.code, strings, e.message) else e.code
                _state.update { it.copy(busy = false, actionError = msg) }
            } catch (t: Throwable) {
                if (!active) return@launch
                _state.update { it.copy(busy = false, actionError = t.message ?: t::class.simpleName ?: "error") }
            }
        }
    }

    private suspend fun executeDelete(task: ScheduleTask) {
        val deleted = gateway.deleteTask(task)
        if (!active) return
        _state.update { cur ->
            val remaining = cur.tasks.filterNot { it.id == task.id }
            cur.copy(
                busy = false,
                tasks = remaining,
                selectedTask = if (cur.selectedTask?.id == task.id) null else cur.selectedTask,
                mode = if (cur.selectedTask?.id == task.id) SchedulePageMode.List else cur.mode,
                history = if (cur.selectedTask?.id == task.id) null else cur.history,
                notice = if (deleted) "deleted" else "not_found",
            )
        }
    }

    private suspend fun executeRunNow(task: ScheduleTask) {
        val updated = gateway.runTaskNow(task, timeZone = defaultTimeZone)
        if (!active) return
        _state.update { cur ->
            val nextTasks = if (updated != null) {
                cur.tasks.map { if (it.id == updated.id) updated else it }
            } else {
                cur.tasks
            }
            cur.copy(
                busy = false,
                tasks = nextTasks,
                selectedTask = if (updated != null && cur.selectedTask?.id == updated.id) updated else cur.selectedTask,
                notice = "sent",
            )
        }
    }

    private suspend fun executeToggle(task: ScheduleTask, enable: Boolean) {
        val res = gateway.setTaskEnabled(task, enable)
        if (!active) return
        if (res.updated) {
            val saved = res.task ?: task.copy(
                active = enable,
                status = if (enable) "active" else "paused",
            )
            _state.update { cur ->
                val nextTasks = cur.tasks.map { if (it.id == saved.id) saved else it }
                cur.copy(
                    busy = false,
                    tasks = nextTasks,
                    selectedTask = if (cur.selectedTask?.id == saved.id) saved else cur.selectedTask,
                    notice = "saved",
                )
            }
        } else {
            val msg = if (strings != null) {
                describeScheduleCode(res.code, strings, res.message ?: res.code ?: "toggle_failed")
            } else {
                res.code ?: res.message ?: "toggle_failed"
            }
            _state.update { it.copy(busy = false, actionError = msg) }
        }
    }

    private suspend fun executeCreate(action: ScheduleConfirmAction.Create) {
        val created = gateway.createTask(action)
        if (!active) return
        if (created == null) {
            if (action.target != ScheduleTarget.Session) throw DshProtocolException("schedule/create unavailable")
            gateway.sendCreateRequest(action.sessionId, action.requestText, timeZone = defaultTimeZone)
            if (!active) return
        } else {
            generation++
            catalogJob?.cancel()
        }
        initialEditor = null
        _state.update {
            it.copy(
                busy = false,
                editor = null,
                mode = SchedulePageMode.List,
                loading = created == null && it.loading,
                tasks = if (created == null) it.tasks else listOf(created) + it.tasks.filterNot { old -> old.id == created.id },
                notice = if (created == null) "sent" else "created",
            )
        }
    }

    fun cancel() {
        active = false
        catalogJob?.cancel()
        historyJob?.cancel()
        actionJob?.cancel()
    }
}

// -----------------------------------------------------------------------------
// Narrow JSON helpers (private to ScheduleSettings)
// -----------------------------------------------------------------------------

private fun JsonElement?.scheduleStrOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonElement?.scheduleIntOrNull(): Int? =
    (this as? JsonPrimitive)?.let { p ->
        if (p.isString) null else p.intOrNull ?: p.doubleOrNull?.takeIf { it % 1.0 == 0.0 }?.toInt()
    }

private fun JsonObject.scheduleStr(key: String): String? = this[key].scheduleStrOrNull()
private fun JsonObject.scheduleInt(key: String): Int? = this[key].scheduleIntOrNull()
private fun JsonObject.scheduleBool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
private fun JsonObject.scheduleObj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.scheduleArr(key: String): JsonArray? = this[key] as? JsonArray
