package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.plugslotsPanelOffline
import android.app.Activity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject

/** One role may be started at most once per lease. A late clip cannot restart after interruption. */
internal class PluginMediaRoles {
    private val active = linkedSetOf<String>()
    private val claimed = linkedSetOf<String>()
    var speaking = false
        private set
    val empty get() = active.isEmpty()
    val audioFinished get() = "audio" in claimed && "audio" !in active

    operator fun contains(role: String) = role in active
    fun start(role: String) = !audioFinished && claimed.add(role) && active.add(role)
    fun end(role: String): Boolean {
        if (role == "voice") speaking = false
        return active.remove(role)
    }

    fun edge(kind: String, localStopped: Boolean): Boolean {
        if ("voice" !in active) return false
        when (kind) {
            "voice.speechStart" -> {
                if (!localStopped || speaking) return false
                speaking = true
                end("audio")
            }
            "voice.speechEnd" -> {
                if (!speaking) return false
                speaking = false
            }
            else -> return false
        }
        return true
    }

    fun terminals() = active.map { if (it == "overlay") "overlay.closed" else "$it.stopped" }
}

/** Lives with one composition, login and conversation. Device callbacks and role changes run on main. */
internal class PluginMediaRuntime(
    private val runtime: PluginRuntime, private val activity: Activity?, private val jobs: CoroutineScope,
    private val catalog: () -> ConversationPlugins?,
) {
    private val stream get() = runtime.stream
    private val voice get() = runtime.voice
    private val denied = linkedSetOf<String>()
    private var owner: Owner? = null
    private var processing = false
    var foreground = Any()
        private set
    var topDp = 0f

    private inner class Owner(
        val pkg: String, val scope: JsonObject, val instance: String, val lease: String,
        val connected: () -> Boolean, val declarations: PluginCapabilities,
    ) {
        val token = UUID.randomUUID().toString().replace("-", "")
        val roles = PluginMediaRoles()
        val pending = ArrayDeque<Pair<String, String?>>()
        var flush: Job? = null
        var captions: Job? = null
        var clip: Job? = null
        var file: File? = null
        var seq = 0
        lateinit var release: () -> Unit
        lateinit var device: PluginMediaDevice

        fun current() = owner === this && connected() && valid(pkg, declarations)
        fun send(kind: String, reason: String?) = stream.event(connected, lease, ++seq, kind, reason)
    }

    private fun valid(pkg: String, caps: PluginCapabilities): Boolean {
        val visible = catalog() ?: return false
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return false
        return jobs.isActive && runtime.host.live() && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            visible.revision == pluginSurfaceRevision.longValue && visible.media[pkg] == caps
    }

    fun revalidate() {
        val o = owner ?: return
        if (!o.current()) revoke(o)
        else if ("voice" in o.roles && !voice.allowed(o.pkg)) stop(o, "voice", "declined")
    }

    fun dispose() {
        foreground = Any()
        owner?.let { revoke(it) }
    }

    suspend fun execute(
        call: PluginInvocation, caps: PluginCapabilities, effects: List<PluginMediaEffect>,
        connected: () -> Boolean, current: () -> Boolean,
    ) {
        val host = activity ?: return
        val platform = PluginWebHost.views?.pluginMedia ?: return
        fun validTap() = current() && connected() && valid(call.pkg, caps) && platform.available
        if (processing || !validTap()) return
        val allowed = effects.filter { caps.permits(it, stream.negotiated) &&
            !(it.type == "voice" && it.starts && it.lease in denied) }
        if (allowed.isEmpty()) return
        processing = true
        try {
            // The tap deadline was checked when the answer arrived. Permission dialogs may take longer.
            val listen = allowed.any { it.type == "voice" && it.starts } &&
                voice.ask(call.pkg, caps.title, ::validTap)
            for (effect in allowed) {
                if (!validTap()) return
                val previous = owner
                val o = if (previous != null && previous.pkg == call.pkg && previous.scope == call.scope &&
                    previous.lease == effect.lease && previous.instance == effect.instance && previous.current()) {
                    previous
                } else {
                    if (!effect.starts) continue
                    if (previous != null) revoke(previous)
                    if (!validTap()) return
                    val next = Owner(call.pkg, call.scope, effect.instance, effect.lease, connected, caps)
                    next.device = platform.activate(host, next.token, caps.title, topDp) { kind, reason, stopped ->
                        onEvent(next, kind, reason, stopped)
                    } ?: return
                    next.release = stream.hold(runtime.host::live) { revoke(next) }
                    owner = next
                    next
                }
                if (!o.current()) return revoke(o)
                if (!effect.starts) {
                    if (effect.type !in o.roles) continue
                    when (effect.op) {
                        "pause" -> if (!o.device.pause()) revoke(o)
                        "resume" -> if (!o.device.resume()) revoke(o)
                        else -> stop(o, effect.type, null)
                    }
                    continue
                }
                if (effect.type in o.roles || o.roles.audioFinished) continue
                when (effect.type) {
                    "audio" -> if (o.roles.start("audio")) o.clip = prepare(o, host, effect)
                    "overlay" -> if (o.roles.start("overlay")) show(o, caps.overlays.getValue(checkNotNull(effect.resource)))
                    "voice" -> {
                        val permitted = listen && voice.allowed(call.pkg) && voice.grant(host) {
                            validTap() && o.current() && voice.allowed(o.pkg) && !o.roles.audioFinished
                        }
                        if (!o.current() || !validTap()) return revoke(o)
                        if (!o.roles.start("voice")) continue
                        if (!permitted) {
                            denied.add(o.lease)
                            if (denied.size > 32) denied.remove(denied.first())
                            end(o, "voice.error", if (listen) "permission" else "declined")
                        } else o.device.startVoice()?.let { end(o, "voice.error", it) }
                    }
                }
            }
        } catch (cancel: CancellationException) {
            dispose()
            throw cancel
        } catch (_: Exception) {
            dispose()
            if (runtime.host.live()) runtime.notice(runtime.strings.plugslotsPanelOffline)
        } finally { processing = false }
    }

    private fun show(o: Owner, overlay: PluginCaption) {
        if (!o.device.caption(overlay.text.orEmpty(), update = false)) return end(o, "overlay.closed", "unsupported")
        val id = overlay.channel ?: return
        if (id !in o.declarations.channels || "micro" !in stream.negotiated) return
        o.captions = jobs.launch {
            stream.micro(o.pkg, id, o.scope, o::current) { data ->
                val text = data["text"].presetString() ?: return@micro
                if (o.current() && "overlay" in o.roles && !o.device.caption(text, update = true)) {
                    stop(o, "overlay", "error")
                }
            }
        }
    }

    private fun prepare(o: Owner, activity: Activity, effect: PluginMediaEffect) = jobs.launch {
        val clip = File(File(File(activity.cacheDir, "native-media"), o.token), "clip")
        try {
            withContext(Dispatchers.IO) {
                val dir = checkNotNull(clip.parentFile)
                check(dir.mkdirs())
                val old = System.currentTimeMillis() - 3_600_000L
                dir.parentFile?.listFiles()?.filter {
                    it != dir && it.name.matches(Regex("[0-9a-f]{16,64}")) && it.lastModified() < old
                }?.forEach { deleteClip(File(it, "clip")) }
            }
            val job = currentCoroutineContext().job
            val type = runtime.web.pluginClip(runtime.scope.local, o.pkg, effect, clip) {
                job.isActive && o.connected() && runtime.host.live()
            }
            if (o.current() && "audio" in o.roles) {
                o.file = clip
                if (!o.device.play(clip, type)) end(o, "audio.error", "media")
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (o.current()) end(o, "audio.error", "media")
        } finally {
            if (o.file == null) withContext(NonCancellable + Dispatchers.IO) { deleteClip(clip) }
        }
    }

    private fun onEvent(o: Owner, kind: String, reason: String?, localStopped: Boolean) {
        if (!o.current() || kind == "owner.revoked") return revoke(o)
        if (kind in pluginTerminals) return end(o, kind, reason)
        if (!o.roles.edge(kind, localStopped)) return
        if (kind == "voice.speechStart") o.clip?.cancel()
        queue(o, kind, null)
        afterAudio(o, if (kind == "voice.speechEnd") "speech-ended" else "audio-ended")
    }

    private fun end(o: Owner, kind: String, reason: String?) {
        val role = kind.substringBefore('.')
        if (!o.roles.end(role)) return
        if (role == "overlay") o.captions?.cancel()
        queue(o, kind, reason)
        if (role == "audio") afterAudio(o, "audio-ended")
    }

    private fun afterAudio(o: Owner, reason: String) {
        if (!o.roles.audioFinished) return
        stop(o, "overlay", "audio-ended")
        if (!o.roles.speaking) stop(o, "voice", reason)
    }

    private fun stop(o: Owner, role: String, reason: String?) {
        if (owner !== o || role !in o.roles) return
        when (role) {
            "overlay" -> o.device.hideCaption()
            "voice" -> if (!o.device.stopVoice()) return revoke(o)
            "audio" -> {
                o.clip?.cancel()
                if (!o.device.stop()) return revoke(o)
            }
        }
        end(o, if (role == "overlay") "overlay.closed" else "$role.stopped", reason)
    }

    private fun queue(o: Owner, kind: String, reason: String?) {
        if (!o.current()) return revoke(o)
        val event = kind to reason
        if (o.pending.lastOrNull() == event) return
        if (o.pending.size >= 4) return revoke(o, kind)
        o.pending.addLast(event)
        if (o.flush?.isActive == true) return
        o.flush = jobs.launch {
            while (o.pending.isNotEmpty() && o.current()) {
                val (next, detail) = o.pending.removeFirst()
                o.send(next, detail)
                delay(100)
            }
            if (!o.current() || o.roles.empty) revoke(o)
        }
    }

    private fun revoke(o: Owner, overflow: String? = null) {
        if (owner !== o) return
        owner = null
        o.clip?.cancel()
        o.captions?.cancel()
        o.flush?.cancel()
        val closed = runCatching { o.device.close() }.getOrDefault(false)
        if (!closed) pluginSurfaceRevision.longValue++
        val ended = (listOfNotNull(overflow) + o.pending.map { it.first } + o.roles.terminals())
            .filter { it in pluginTerminals }.distinct().take(3)
        // A short drain survives leaving the composable. The device is already closed. Never replay
        // on a different socket and never claim a stop or delete a clip after an unconfirmed close.
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                if (closed) for (kind in ended) {
                    delay(100)
                    if (!o.connected() || !runtime.host.live()) break
                    o.send(kind, null)
                }
            } finally {
                o.release()
                if (closed) o.file?.let { withContext(Dispatchers.IO) { deleteClip(it) } }
            }
        }
    }
}

private fun deleteClip(file: File) {
    file.delete()
    file.parentFile?.delete()
}
