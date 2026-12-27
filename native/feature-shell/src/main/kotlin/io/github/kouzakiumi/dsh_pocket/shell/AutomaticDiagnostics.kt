package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

/** Android supplies a fresh foreground token per resume and a worker-only, log-free snapshot. */
interface AutomaticDiagnosticHost {
    val diagnosticForeground: StateFlow<Any?>
    fun diagnosticFacts(): Map<String, Any?>
}

internal class DiagnosticStorage(
    val optedIn: () -> Boolean,
    val setOptIn: (Boolean) -> Boolean,
    val read: () -> String?,
    val write: (String) -> Boolean,
) {
    constructor(prefs: PrefsStore) : this(
        { prefs.boolean(ENABLED) == true }, { prefs.putBoolean(ENABLED, it) },
        { prefs.string(CHECKPOINT) }, { prefs.putString(CHECKPOINT, it) },
    )

    companion object {
        const val ENABLED = "automatic_diagnostics"
        const val CHECKPOINT = "automatic_diagnostics_checkpoint"
    }
}

internal data class DiagnosticCheckpoint(
    val through: Map<String, Long> = emptyMap(),
    val fingerprints: Map<String, Long> = emptyMap(),
    val sessionId: String? = null,
    val phase: String = "waiting",
    val failureCode: String? = null,
) {
    val locked get() = failureCode == "store_failed"

    fun failed(code: String) = copy(phase = "failed", failureCode = code)

    fun encode() = buildJsonObject {
        put("through", JsonObject(through.mapValues { JsonPrimitive(it.value) }))
        put("fingerprints", JsonObject(fingerprints.mapValues { JsonPrimitive(it.value) }))
        put("sessionId", sessionId)
        put("phase", phase)
        put("failureCode", failureCode)
    }.toString()

    fun merge(saved: DiagnosticCheckpoint): DiagnosticCheckpoint {
        fun maxima(first: Map<String, Long>, second: Map<String, Long>) = first.toMutableMap().apply {
            for ((key, at) in second) if (at > (this[key] ?: 0L)) put(key, at)
        }
        return copy(
            through = maxima(through, saved.through), fingerprints = maxima(fingerprints, saved.fingerprints),
            sessionId = sessionId ?: saved.sessionId,
        )
    }

    /** Failures sharing a timestamp are a single batch. Never move a watermark backwards. */
    fun advance(facts: AutomaticDiagnosticFacts, now: Long, recovery: Boolean): DiagnosticCheckpoint {
        val next = through.toMutableMap()
        val hashes = fingerprints.filterValues { it >= now - 86_400_000L }.toMutableMap()
        var analyze = false
        for ((kind, at, hash) in facts.failures()) {
            if (at <= (through[kind] ?: 0L) && !recovery) continue
            if (at > (next[kind] ?: 0L)) next[kind] = at
            if (hash !in hashes) {
                hashes[hash] = now
                analyze = true
            }
        }
        if (!recovery && next == through) return this
        while (hashes.size > 32) hashes.remove(hashes.keys.first())
        return copy(
            through = next, fingerprints = hashes,
            phase = when { recovery -> "waiting"; analyze -> "analyzing"; else -> phase },
            failureCode = if (recovery || analyze) null else failureCode,
        )
    }

    companion object {
        private val fingerprint = Regex("[0-9a-f]{64}")

        fun decode(raw: String?): DiagnosticCheckpoint {
            if (raw == null) return DiagnosticCheckpoint()
            require(raw.length <= 32 * 1024)
            val json = Json.parseToJsonElement(raw).jsonObject
            fun marks(key: String): Map<String, Long> = json.getValue(key).jsonObject.mapValues { (name, value) ->
                require(if (key == "through") name in evidenceKinds else fingerprint.matches(name))
                require(!value.jsonPrimitive.isString)
                value.jsonPrimitive.long.also { require(it >= 0) }
            }
            val code = json["failureCode"]?.jsonPrimitive?.contentOrNull
            val restored = when (json["phase"]?.jsonPrimitive?.contentOrNull) {
                "complete" -> "complete"
                "analyzing", "collecting", "cancelled" -> "cancelled"
                "failed" -> "failed"
                else -> "waiting"
            }
            return DiagnosticCheckpoint(
                marks("through"), marks("fingerprints").also { require(it.size <= 32) },
                json["sessionId"]?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() },
                if (code == "store_failed") "failed" else restored, code,
            )
        }
    }
}

internal fun interface DiagnosticSender {
    suspend fun send(carrier: DshCarrier, prompt: String, current: () -> Boolean, created: suspend (String) -> Unit)
}

/** One coordinator per conversation host, independent of which settings route is visible. */
internal class AutomaticDiagnostics(
    private val scope: CoroutineScope,
    private val host: AutomaticDiagnosticHost,
    private val storage: DiagnosticStorage,
    private val local: () -> DshCarrier?,
    private val sender: DiagnosticSender,
    private val clock: () -> Long = System::currentTimeMillis,
    private val worker: CoroutineDispatcher = Dispatchers.IO,
) {
    var loaded by mutableStateOf(false)
        private set
    var enabled by mutableStateOf(false)
        private set
    var changing by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var preferenceError by mutableStateOf(false)
        private set
    var checkpoint by mutableStateOf(DiagnosticCheckpoint())
        private set
    private var collecting by mutableStateOf(false)
    val phase get() = if (collecting) "collecting" else checkpoint.phase
    val foreground get() = host.diagnosticForeground
    private val agreement = MutableStateFlow<Any?>(null)
    private var consent: Any?
        get() = agreement.value
        set(value) { agreement.value = value }

    init {
        scope.launch {
            val saved = withContext(worker) { runCatching { storage.optedIn() } }
            preferenceError = saved.isFailure
            checkpoint = runCatching { read() }.getOrElse { checkpoint.failed("store_failed") }
            enabled = saved.getOrDefault(false)
            if (enabled) consent = Any()
            loaded = true
            combine(agreement, snapshotFlow { local() }, foreground) { receipt, carrier, token ->
                if (receipt == null || carrier == null || token == null) null else Triple(receipt, carrier, token)
            }.distinctUntilChanged().collectLatest { owner ->
                if (owner == null) return@collectLatest
                val (receipt, carrier, token) = owner
                fun current() = scope.isActive && consent === receipt && local() === carrier && foreground.value === token
                while (current()) {
                    checkOnce(carrier, ::current)
                    delay(60_000)
                }
            }
        }
    }

    /** Only a confirmed local action can enable. Disabling from any host revokes synchronously. */
    fun change(value: Boolean, origin: DshCarrier?) {
        if (!loaded || changing || enabled == value) return
        if (value && (origin == null || local() !== origin || foreground.value == null)) return
        changing = true
        if (!value) {
            consent = null
            enabled = false
        }
        scope.launch {
            try {
                val committed = withContext(NonCancellable + worker) {
                    val success = runCatching { storage.setOptIn(value) }.getOrDefault(false)
                    // Android can change its in-memory mirror even on a failed commit.
                    if (!success) runCatching { storage.setOptIn(false) }
                    success
                }
                preferenceError = !committed
                enabled = value && committed
                consent = if (enabled) Any() else null
            } finally {
                changing = false
            }
        }
    }

    private suspend fun read() = withContext(worker) { DiagnosticCheckpoint.decode(storage.read()) }

    private suspend fun facts() = withTimeout(5_000) {
        withContext(worker) { AutomaticDiagnosticFacts(host.diagnosticFacts(), clock()) }
    }

    private suspend fun save(next: DiagnosticCheckpoint) = withContext(NonCancellable) {
        // A cancellation on the return from IO must not make the in-memory watermarks lag
        // a completed disk write. The caller rechecks its owner before the next RPC.
        val committed = withContext(worker) {
            val success = runCatching { storage.write(next.encode()) }.getOrDefault(false)
            if (!success) runCatching { storage.write(next.failed("store_failed").encode()) }
            success
        }
        checkpoint = if (committed) next else next.failed("store_failed")
        check(committed)
    }

    /** An explicit foreground recovery only baselines retained evidence. It never invokes the sender. */
    suspend fun recover(origin: DshCarrier, onPage: () -> Boolean) {
        val token = foreground.value ?: return
        val original = consent
        fun current() = scope.isActive && onPage() && local() === origin && foreground.value === token && consent === original
        if (!loaded || changing || busy || !checkpoint.locked || !current()) return
        changing = true
        busy = true
        try {
            val saved = runCatching { withTimeout(5_000) { read() } }.getOrNull()
            currentCoroutineContext().ensureActive()
            if (!current()) return
            val facts = facts()
            if (!current() || !facts.recoverable) return
            val base = saved?.let(checkpoint::merge) ?: checkpoint
            val baseline = base.advance(facts, clock(), recovery = true)
            val caller = currentCoroutineContext().job
            withContext(NonCancellable) {
                val success = withContext(worker) { storage.write(baseline.encode()) }
                if (success && caller.isActive && current()) checkpoint = baseline
                else {
                    // A dismissed page must not silently unlock polling on the next restart.
                    // Keep any valid watermarks consumed, including after a failed Android commit.
                    save(baseline.failed("store_failed"))
                }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // Preserve the lock on partial evidence, storage failure or timeout.
        } finally {
            busy = false
            changing = false
        }
    }

    internal suspend fun checkOnce(origin: DshCarrier, current: () -> Boolean) {
        if (busy || !loaded || !enabled || checkpoint.locked || !current()) return
        busy = true
        collecting = true
        try {
            val facts = facts()
            if (!current() || !facts.running) return
            val next = checkpoint.advance(facts, clock(), recovery = false)
            if (next === checkpoint) return
            collecting = false
            // Consume the entire batch durably BEFORE any create/prompt RPC, including ambiguous failures.
            save(next)
            currentCoroutineContext().ensureActive()
            if (!current() || next.phase != "analyzing") return
            sender.send(origin, facts.prompt(), current) { id ->
                check(current())
                save(next.copy(sessionId = id))
            }
            if (current()) save(checkpoint.copy(phase = "complete"))
        } catch (failure: Exception) {
            when {
                checkpoint.locked -> Unit
                failure is DiagnosticCancellationFailed -> runCatching { save(checkpoint.failed("cancel_failed")) }
                !current() || !currentCoroutineContext().isActive -> checkpoint = checkpoint.copy(phase = "cancelled")
                // Failure of the analysis must not feed the diagnostic evidence log.
                else -> runCatching { save(checkpoint.failed("analysis_failed")) }
            }
            currentCoroutineContext().ensureActive()
        } finally {
            if (!current() && checkpoint.phase == "analyzing") checkpoint = checkpoint.copy(phase = "cancelled")
            collecting = false
            busy = false
        }
    }
}
