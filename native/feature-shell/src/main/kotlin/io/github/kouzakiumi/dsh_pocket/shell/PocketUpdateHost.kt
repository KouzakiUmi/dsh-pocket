package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Activity
import java.io.File

/** Provided only by the Pocket application. The shell never receives a shell command channel. */
interface PocketUpdateHost {
    val pocketUpdateInstaller: PocketUpdateInstaller
}

interface PocketUpdateInstaller {
    fun status(): Map<String, Any?>
    fun reconcile(): Map<String, Any?>
    fun authorize(activity: Activity): Boolean
    fun acknowledge(activity: Activity, current: () -> Boolean): Map<String, Any?>
    fun install(
        activity: Activity, file: File, digest: String, code: Long, route: String, port: Int?,
        current: () -> Boolean,
    ): Map<String, Any?>
}
