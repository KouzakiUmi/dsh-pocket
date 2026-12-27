package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val engineVoiceProvider = "sensevoice-local"
internal const val engineVoiceBundle = "@deepseek-ai/dsh-experimental-voice-input-bundle"
private const val wanted = "voice_model_wanted"
private const val handled = "voice_model_onboarding_handled"
private val engineWriter = Mutex()

internal class VoiceRequest(private val read: (String) -> Boolean?, private val write: (String, Boolean) -> Boolean) {
    fun load(): Boolean {
        if (read("onboarding_wants_voice") == true && read(handled) != true) {
            // Commit the wish first. A killed process must not lose the one-time choice.
            save(true)
            check(write(handled, true))
            return true
        }
        return read(wanted) == true
    }

    fun save(value: Boolean) {
        if (read(wanted) != value && (value || read(wanted) == true)) check(write(wanted, value))
    }
}

internal enum class EngineVoicePhase { Waiting, Unsupported, Absent, Downloading, Preparing, Ready, Failed, Stopping }
internal data class EngineVoiceState(
    val phase: EngineVoicePhase = EngineVoicePhase.Waiting,
    val done: Long = 0, val total: Long = 0, val failure: String? = null, val needed: Long? = null,
    val retryReplacement: Boolean = false,
) {
    val running get() = phase == EngineVoicePhase.Downloading || phase == EngineVoicePhase.Preparing
    val percent get() = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
}

private class PreparationFailure(val reason: String?) : Exception()

/** One owner per authenticated managed engine. A stale answer cannot enable a bundle, change
 * the next login's preference or publish model files. No subscription to the main session. */
class VoiceEngineModel internal constructor(
    private val carrier: DshCarrier,
    private val request: VoiceRequest,
    private val files: VoiceEngineFiles,
    private val scope: CoroutineScope,
    private val current: () -> Boolean,
    private val pollMillis: Long = 700,
) : AutoCloseable {
    constructor(carrier: HttpWsCarrier, prefs: PrefsStore, root: File, scope: CoroutineScope, current: () -> Boolean) :
        this(carrier, VoiceRequest(prefs::boolean, prefs::putBoolean), VoiceEngineFiles(root), scope, current)

    private enum class Action { Refresh, Download, Replace, Cancel, Delete }
    private val plugins = CarrierPluginSettingsGateway(carrier, ::alive)
    internal val state = MutableStateFlow(EngineVoiceState())
    @Volatile private var closed = false
    @Volatile private var preparing = false
    private var job: Job? = null
    private fun alive() = !closed && carrier.kind == "http" && current()
    internal fun owns(source: DshCarrier?) = carrier === source && alive()
    fun refresh() = submit(Action.Refresh)
    internal fun download(again: Boolean) = submit(if (again) Action.Replace else Action.Download)
    internal fun cancel() = submit(Action.Cancel)
    internal fun delete() = submit(Action.Delete)

    @Synchronized
    override fun close() {
        closed = true
        job?.cancel()
        files.cancel()
        state.value = EngineVoiceState()
    }

    @Synchronized
    private fun submit(action: Action): Job? {
        if (!alive()) return null
        val previous = job
        val old = state.value
        if (old.phase == EngineVoicePhase.Stopping) return previous
        if (action == Action.Cancel) {
            if (!old.running) return previous
            previous?.cancel()
            files.cancel()
        } else if (previous?.isCompleted == false) return previous
        if (action == Action.Cancel || action == Action.Delete) state.value = old.copy(phase = EngineVoicePhase.Stopping)
        return scope.launch(Dispatchers.IO) {
            previous?.join()
            engineWriter.withLock {
                val owner = coroutineContext.job
                fun guard() {
                    owner.ensureActive()
                    if (!alive()) throw CancellationException()
                }
                guard()
                var items: List<EngineAsset>? = null
                var keep = action == Action.Replace && old.phase == EngineVoicePhase.Ready
                try {
                    val assets = files.assets()
                    if (assets == null) {
                        state.value = EngineVoiceState(EngineVoicePhase.Unsupported)
                        return@withLock
                    }
                    items = assets
                    val total = assets.sumOf { it.file.size }
                    guard()
                    files.remove(assets, staged = true)
                    guard()
                    val asked = request.load()
                    val present = files.present(assets)
                    val absent = EngineVoiceState(EngineVoicePhase.Absent, present, total)
                    if (action == Action.Cancel || action == Action.Delete) {
                        request.save(false)
                        if (preparing) stopPreparation(::guard)
                        preparing = false
                        guard()
                        if (action == Action.Delete) {
                            bundle(false, ::guard)
                            files.remove(assets, staged = false)
                            state.value = absent.copy(done = 0)
                        } else {
                            val ready = settled(::guard)?.ready == true
                            state.value = if (ready) absent.copy(phase = EngineVoicePhase.Ready, done = total) else absent
                        }
                        return@withLock
                    }
                    val existing = catalog(::guard)?.sense()
                    guard()
                    if (action == Action.Refresh && existing?.ready == true) {
                        request.save(false)
                        state.value = EngineVoiceState(EngineVoicePhase.Ready, total, total,
                            old.failure.takeIf { old.phase == EngineVoicePhase.Ready }, old.needed, old.retryReplacement)
                        return@withLock
                    }
                    val follow = existing?.preparing == true
                    if (action == Action.Refresh && !asked && !follow) {
                        state.value = if (old.phase == EngineVoicePhase.Failed) old.copy(done = present, total = total) else absent
                        return@withLock
                    }
                    if (keep && (!files.mirrored(assets) || assets.any { files.path(it).length() != it.file.size })) {
                        bundle(false, ::guard)
                        files.remove(assets, staged = false)
                        keep = false
                    }
                    if (!keep && !asked && !follow) {
                        request.save(true)
                    }
                    state.value = absent.copy(phase = if (follow) EngineVoicePhase.Preparing else EngineVoicePhase.Downloading,
                        done = if (keep) 0 else files.present(assets))
                    voiceTransferGate.withLock transfer@{
                        guard()
                        if (!follow) {
                            try {
                                files.install(assets, keep, ::guard) { done ->
                                    guard()
                                    state.value = EngineVoiceState(EngineVoicePhase.Downloading, done, total)
                                }
                            } catch (failure: VoiceMirrorUnavailable) {
                                if (keep) throw failure // A failed replacement never destroys the working model.
                                // The engine can use its own official sources on a mirror outage.
                            }
                            guard()
                            check(files.assets() == assets)
                            state.value = EngineVoiceState(EngineVoicePhase.Preparing, total, total)
                            val inputBundle = plugins.listBundles().singleOrNull { it.name == engineVoiceBundle }
                            guard()
                            if (inputBundle == null) {
                                state.value = EngineVoiceState(EngineVoicePhase.Unsupported)
                                return@transfer
                            }
                            if (!inputBundle.enabled) bundle(true, ::guard)
                        }
                        preparing = true
                        val ready = prepare(assets, follow, ::guard)
                        guard()
                        preparing = false
                        request.save(false)
                        state.value = if (ready) EngineVoiceState(EngineVoicePhase.Ready, total, total)
                            else absent.copy(done = files.present(assets))
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    guard()
                    preparing = false
                    runCatching { request.save(false) }
                    val reason = when {
                        action == Action.Delete -> "delete"
                        failure is PreparationFailure -> failure.reason ?: "unknown"
                        failure is VoiceDigestMismatch -> "integrity"
                        failure is VoiceMirrorUnavailable -> "network"
                        failure is VoiceSpaceShort -> "storage"
                        else -> "engine"
                    }
                    val needed = (failure as? VoiceSpaceShort)?.needed
                    val done = items?.let { runCatching { files.present(it) }.getOrNull() } ?: 0
                    state.value = if (keep || (action == Action.Delete && old.phase == EngineVoicePhase.Ready))
                        old.copy(failure = reason, needed = needed, retryReplacement = keep)
                    else EngineVoiceState(EngineVoicePhase.Failed, done, items?.sumOf { it.file.size } ?: 0, reason, needed)
                }
            }
        }.also { job = it }
    }

    private suspend fun bundle(enabled: Boolean, guard: () -> Unit) {
        guard()
        val result = plugins.setBundleEnabled(engineVoiceBundle, enabled)
        guard()
        check(result.application == PluginApplication.Applied && (result.enabled == null || result.enabled == enabled))
    }

    private fun VoiceCatalog.sense() = providers.singleOrNull { it.id == engineVoiceProvider && !it.cloud }

    private suspend fun catalog(guard: () -> Unit): VoiceCatalog? {
        guard()
        return try {
            carrier.voiceCatalog()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: DshHttpException) {
            if (failure.requiresSignIn) throw CancellationException()
            null
        } catch (_: Exception) {
            null // A disabled or still activating optional bundle may not expose speech/catalog yet.
        }.also { guard() }
    }

    private suspend fun stopPreparation(guard: () -> Unit) {
        val provider = catalog(guard)?.sense()?.takeIf { it.preparing && it.phase != "cancelling" } ?: return
        guard()
        withTimeoutOrNull(20_000) { carrier.updateVoice(provider) }
        guard()
    }

    private suspend fun settled(guard: () -> Unit): VoiceProvider? {
        repeat(10) {
            val current = catalog(guard)?.sense()
            if (current?.preparing != true) return current
            delay(pollMillis)
        }
        throw PreparationFailure("timeout")
    }

    private suspend fun prepare(assets: List<EngineAsset>, follow: Boolean, guard: () -> Unit): Boolean {
        val total = assets.sumOf { it.file.size }
        var started = follow
        var misses = 0
        var last = -1L
        var moved = System.nanoTime()
        while (true) {
            val snapshot = catalog(guard)
            val provider = snapshot?.sense()
            if (provider == null) {
                check(++misses < if (started) 10 else 20)
            } else {
                misses = 0
                when {
                    provider.ready -> {
                        if (snapshot.selected != engineVoiceProvider) {
                            guard()
                            // As in Flutter, failure to change the default does not invalidate a verified model.
                            runCatching { carrier.updateVoice(provider) }
                        }
                        return true
                    }
                    !started && !provider.preparing -> {
                        guard()
                        carrier.updateVoice(provider)
                        started = true
                    }
                    provider.phase == "failed" -> throw PreparationFailure(provider.failure)
                    provider.phase in setOf("cancelled", "unprepared") -> {
                        if (follow) return false
                        throw PreparationFailure("unknown")
                    }
                    provider.phase == "downloading" -> {
                        started = true
                        val complete = assets.filter { it.file.name != provider.resource && files.path(it).length() == it.file.size }
                            .sumOf { it.file.size }
                        val done = complete + provider.completed.coerceAtMost(total - complete)
                        state.value = EngineVoiceState(EngineVoicePhase.Downloading, done, total)
                        if (done != last) {
                            last = done
                            moved = System.nanoTime()
                        } else if (System.nanoTime() - moved > 60_000_000_000L) {
                            stopPreparation(guard)
                            throw PreparationFailure("timeout")
                        }
                    }
                    else -> {
                        started = true
                        last = -1
                        state.value = EngineVoiceState(EngineVoicePhase.Preparing, total, total)
                    }
                }
            }
            delay(pollMillis)
        }
    }
}
