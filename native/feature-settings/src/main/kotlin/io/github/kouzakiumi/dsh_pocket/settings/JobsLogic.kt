package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshHttpException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

// The Dart decoder also accepts integral JSON doubles from a forwarded host.
private fun JsonElement?.jobNumber(): Long? {
    val value = (this as? JsonPrimitive)?.takeUnless { it.isString } ?: return null
    value.longOrNull?.let { return it }
    val decimal = value.doubleOrNull ?: return null
    return decimal.toLong().takeIf { it.toDouble() == decimal && decimal.isFinite() }
}

internal data class BackgroundJob(
    val id: String,
    val label: String,
    val status: String,
    val kind: String = "bash",
    val started: Long? = null,
    val finished: Long? = null,
    val exitCode: Long? = null,
    val progress: String? = null,
    val detail: String? = null,
    val description: String? = null,
    val attached: Boolean = false,
) {
    val displayName get() = description?.takeIf { it.isNotBlank() } ?: label
    val live get() = status == "running" || status == "stopping"

    fun matches(other: BackgroundJob) =
        id == other.id && (started == null || other.started == null || started == other.started)

    fun summary(s: L10n, now: Long = System.currentTimeMillis()) = buildList<String> {
        add(when (status) {
            "running" -> s.commonRunning
            "stopping" -> s.commonStopping
            "completed" -> s.commonCompleted
            "killed" -> s.commonStopped
            "failed" -> s.commonFailed
            else -> status
        })
        if (kind != "bash") add(when (kind) {
            "pty-send" -> s.jobTerminalInput
            "pwsh" -> "PowerShell"
            "workflow" -> s.botsGlyphWorkflow
            else -> kind
        })
        if (exitCode != null && exitCode != 0L) add(s.remoteExitCode(exitCode))
        if (started != null) {
            val span = jobDuration(s, (finished ?: now) - started)
            add(if (live) s.featuresJobElapsed(span) else s.featuresJobDuration(span))
        }
        (if (live) progress else detail ?: progress)?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
    }.joinToString(" · ")

    companion object {
        fun parse(value: JsonElement?): BackgroundJob? {
            val row = value as? JsonObject ?: return null
            val id = row["id"].presetString()?.takeIf { it.isNotBlank() } ?: return null
            return BackgroundJob(
                id, row["label"].presetString() ?: id, row["status"].presetString() ?: "running",
                row["kind"].presetString() ?: "bash", row["startedAt"].jobNumber(), row["finishedAt"].jobNumber(),
                row["exitCode"].jobNumber(), row["progress"].presetString(), row["detail"].presetString(),
                row["description"].presetString(), row["attached"] == JsonPrimitive(true),
            )
        }
    }
}

private fun jobDuration(s: L10n, ms: Long): String {
    if (ms < 0) return s.activitySpanZero
    if (ms < 100) return s.activitySpanTiny
    if (ms < 10_000) {
        val tenths = (ms + 50) / 100
        val whole = (tenths / 10).toString()
        return s.activitySpanSecondsText(if (tenths % 10 == 0L) whole else whole + "." + tenths % 10)
    }
    val seconds = ms / 1000 + if (ms % 1000 >= 500) 1 else 0
    fun two(value: Long) = (value % 60).toString().padStart(2, '0')
    return when {
        seconds < 60 -> s.activitySpanSeconds(seconds)
        seconds < 3600 -> s.activitySpanMinutesSeconds(seconds / 60, two(seconds))
        else -> s.activitySpanHoursMinutes(seconds / 3600, two(seconds / 60))
    }
}

internal data class JobTranscript(
    val job: BackgroundJob,
    val lines: List<String> = emptyList(),
    val trimmed: Boolean = false,
)

/** Streaming job output is plain text. Retain partial CRLF, CSI and OSC state across frame boundaries. */
internal class JobOutputBuffer {
    companion object {
        const val MAX_LINES = 1000
        private const val MAX_LINE = 4000
    }

    private enum class Escape { Text, Start, Csi, Osc, OscEnd }
    private var escape = Escape.Text
    private val completed = ArrayDeque<String>()
    private val line = StringBuilder()
    private var redraw = false
    var trimmed = false
        private set

    val lines: List<String> get() = buildList {
        addAll(completed)
        if (line.isNotEmpty()) add(line.toString())
    }

    fun append(frame: JsonObject) {
        if (frame["lossy"].presetFlag() == true) trimmed = true
        for (chunk in frame["chunks"] as? JsonArray ?: return) {
            if (chunk !is JsonObject) continue
            if (chunk["gapBefore"].presetFlag() == true) trimmed = true
            chunk["text"].presetString()?.let(::append)
        }
    }

    fun append(text: String) {
        for (c in text) {
            when {
                c == '\n' -> {
                    completed.addLast(line.toString())
                    line.clear()
                    redraw = false
                    escape = Escape.Text
                }
                escape == Escape.Osc -> escape = when (c) {
                    '\u0007' -> Escape.Text
                    '\u001b' -> Escape.OscEnd
                    else -> Escape.Osc
                }
                escape == Escape.OscEnd -> escape = if (c == '\\') Escape.Text else Escape.Osc
                c == '\u001b' -> escape = Escape.Start
                escape == Escape.Start -> escape = when (c) {
                    '[' -> Escape.Csi
                    ']' -> Escape.Osc
                    else -> Escape.Text
                }
                escape == Escape.Csi -> if (c in '@'..'~') escape = Escape.Text
                c == '\r' -> redraw = true
                else -> {
                    if (redraw) {
                        line.clear()
                        redraw = false
                    }
                    if (line.length < MAX_LINE) line.append(c)
                }
            }
            if (completed.size > MAX_LINES || (completed.size == MAX_LINES && line.isNotEmpty())) {
                completed.removeFirst()
                trimmed = true
            }
        }
    }
}

internal fun Exception.jobError(strings: L10n, endpoint: String, fallback: String): String {
    val absent = when (this) {
        is DshHttpException -> statusCode == 404
        is DshRemoteException -> code == "gateway/invocation-unavailable" &&
            details?.get("endpoint").presetString() == endpoint
        is PresetFailure -> issue == PresetIssue.Unavailable
        else -> false
    }
    return if (absent) strings.remoteWorkspaceErrUnsupported else fallback
}

/** DSH session jobs use the feature API, separate from an external Agent's task channel. */
internal class JobsClient(private val host: PresetHost, val sessionId: String) {
    private fun request(jobId: String?) = buildJsonObject {
        putJsonObject("request") {
            put("sessionId", sessionId)
            if (jobId != null) put("jobId", jobId)
        }
    }

    suspend fun watch(update: (List<BackgroundJob>) -> Unit) {
        stream("job/list", null, update) { frame ->
            val rows = frame["jobs"] as? JsonArray ?: throw DshProtocolException("Invalid job list")
            rows.mapNotNull { BackgroundJob.parse(it)?.takeUnless { job -> job.attached } }
                .sortedWith(compareByDescending<BackgroundJob> { it.live }.thenByDescending { it.started })
        }
    }

    suspend fun follow(selected: BackgroundJob, update: (JobTranscript) -> Unit) {
        val log = JobOutputBuffer()
        var current = selected
        stream("job/follow", selected.id, update) { frame ->
            when (frame["type"].presetString()) {
                "opened", "status" -> {
                    val job = BackgroundJob.parse(frame["job"])
                    if (job == null || !current.matches(job) || !selected.matches(job)) {
                        throw DshProtocolException("Job identity changed")
                    }
                    current = job
                }
                "output" -> log.append(frame)
                else -> return@stream null
            }
            JobTranscript(current, log.lines, log.trimmed)
        }
        if (current.live) throw DshProtocolException("Job follow ended without a terminal state")
    }

    fun canStop(job: BackgroundJob) = job.live && host.live() && host.allows("job/kill")

    /** Never retry a write. An already-finished job has a separate user-facing outcome. */
    suspend fun stop(confirmed: BackgroundJob, current: BackgroundJob): Boolean {
        if (!confirmed.live || !current.live || !confirmed.matches(current) || confirmed.label != current.label) {
            return false
        }
        val result = host.request("job/kill", request(confirmed.id)) as? JsonObject
        return when (result?.get("outcome").presetString()) {
            "requested" -> true
            "already-finished" -> false
            else -> throw DshProtocolException("Invalid job stop response")
        }
    }

    private suspend fun <T : Any> stream(
        endpoint: String,
        jobId: String?,
        update: (T) -> Unit,
        reduce: (JsonObject) -> T?,
    ) {
        host.verify()
        if (!host.allows(endpoint)) presetFail(PresetIssue.Unavailable)
        // Reduce every chunk in wire order. When the UI lags, only superseded *snapshots*
        // may be skipped. Dropping raw chunks would corrupt split lines and escape sequences.
        val frames = Channel<T>(8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val id = UUID.randomUUID().toString()
        val link = host.carrier.openLink()
        try {
            host.verify()
            link.start({ frame ->
                if (frame["streamId"].presetString() == id) when (frame["type"].presetString()) {
                    "item" -> try {
                        val value = frame["value"] as? JsonObject ?: throw DshProtocolException("Invalid job frame")
                        reduce(value)?.let { frames.trySend(it) }
                    } catch (failure: Exception) {
                        frames.close(failure)
                    }
                    "end" -> frames.close()
                    "error" -> frames.close(DshProtocolException("Job stream failed"))
                }
            }, { failure, _ -> frames.close(failure) })
            host.verify()
            link.open(id, endpoint, buildJsonObject { put("args", request(jobId)) })
            var received = false
            for (frame in frames) {
                host.verify()
                update(frame)
                received = true
            }
            if (!received) throw DshProtocolException("Missing job data")
        } finally {
            frames.cancel()
            runCatching { link.cancel(id) }
            withContext(NonCancellable) { runCatching { link.close() } }
        }
    }
}
