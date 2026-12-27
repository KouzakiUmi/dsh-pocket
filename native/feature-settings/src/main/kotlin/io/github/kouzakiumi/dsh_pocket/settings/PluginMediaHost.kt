package io.github.kouzakiumi.dsh_pocket.settings

import android.app.Activity
import java.io.File

/** The application owns a single player, listening indicator and floating caption. Main thread only. */
interface PluginMediaHost {
    val available: Boolean
    val microphone: Boolean
    fun activate(
        activity: Activity, owner: String, pluginTitle: String, topDp: Float,
        event: (kind: String, reason: String?, localStopped: Boolean) -> Unit,
    ): PluginMediaDevice?
}

/** Bound to one activation. Old handles cannot manipulate a replacement device. */
interface PluginMediaDevice {
    fun play(file: File, contentType: String): Boolean
    fun pause(): Boolean
    fun resume(): Boolean
    fun stop(): Boolean
    /** Called only after the per-host plugin consent and Android permission. Null means started. */
    fun startVoice(): String?
    fun stopVoice(): Boolean
    fun caption(text: String, update: Boolean): Boolean
    fun hideCaption()
    /** A failed close is not proof of silence. Retain the clip and stop advertising capabilities. */
    fun close(): Boolean
}
