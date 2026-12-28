package io.github.kouzakiumi.dsh_pocket

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PowerManager
import io.github.kouzakiumi.dsh_pocket.icons.LauncherIcons
import io.github.kouzakiumi.dsh_pocket.shell.PictureShortcutHost
import io.github.kouzakiumi.dsh_pocket.shell.withLauncherChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Production and side installs use the same alias class names but distinct package names. */
internal class PocketLauncherIcons(private val app: Application) : PictureShortcutHost, Application.ActivityLifecycleCallbacks {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences by lazy { app.getSharedPreferences("launcher_icon", Context.MODE_PRIVATE) }
    private val started = mutableSetOf<Activity>()
    @Volatile private var visible = true // Protect the launch task until its first lifecycle callback.
    private val resumedTask = LauncherIcons.ResumedTask()
    @Volatile private var pending = true

    override val images = linkedMapOf(
        LauncherIcons.MIST to R.mipmap.ic_launcher,
        LauncherIcons.NIGHT to R.mipmap.ic_launcher_night,
        LauncherIcons.FROST to R.mipmap.ic_launcher_frost,
        LauncherIcons.INK to R.mipmap.ic_launcher_ink,
    )

    override fun install() {
        app.registerActivityLifecycleCallbacks(this)
        settle()
    }

    private fun component(name: String) = ComponentName(app.packageName, name)
    private fun state(name: String) = app.packageManager.getComponentEnabledSetting(component(name))
    private fun chosen() = preferences.all["chosen"] as? String
    override fun current() = LauncherIcons.current(::state, chosen())

    override suspend fun pinPicture(
        label: String, bitmap: android.graphics.Bitmap, onPinned: android.content.IntentSender,
    ) = pinPictureShortcut(app, this, label, bitmap, onPinned)

    override fun entry(): ComponentName {
        val alias = LauncherIcons.aliasFor(current(), ::state)
        check(LauncherIcons.isOn(alias, state(alias.className)))
        return component(alias.className)
    }

    override suspend fun select(id: String): String {
        require(id in LauncherIcons.variants)
        return change(id).also { if (pending && !visible) settle() }
    }

    private fun settle() {
        worker.launch { runCatching { change(null) } }
    }

    private suspend fun change(id: String?): String = withLauncherChange(app) { rebind ->
        val previous = chosen()
        if (id != null && !preferences.edit().putString("chosen", id).commit()) {
            preferences.edit().putString("chosen", previous).apply()
            error("Launcher choice could not be saved")
        }
        pending = true
        val plan = LauncherIcons.settlePlan(::state, id ?: previous, protectOriginal())
        fun set(step: LauncherIcons.Step) {
            app.packageManager.setComponentEnabledSetting(
                component(step.className), step.state, PackageManager.DONT_KILL_APP,
            )
        }
        plan.enable.forEach(::set)
        check(LauncherIcons.isOn(plan.target, state(plan.target.className)))
        // Do not retire an alias until its shortcuts belong to the new one.
        check(rebind(component(plan.target.className)))
        var deferred = plan.deferred
        for (step in plan.disable) {
            if (step.className == LauncherIcons.ORIGINAL.className && protectOriginal()) deferred = true
            else set(step)
        }
        pending = deferred
        current()
    }

    @Suppress("DEPRECATION")
    private fun protectOriginal(): Boolean = try {
        val manager = checkNotNull(app.getSystemService(ActivityManager::class.java))
        val tasks = manager.appTasks.map {
            val task = it.taskInfo
            LauncherIcons.Task(
                listOf(task.baseIntent.component?.className, task.origActivity?.className),
                task.numActivities, task.id, task.topActivity?.packageName,
            )
        }
        LauncherIcons.keepOriginal(
            tasks, app.packageName, visible, resumedTask.id,
            app.getSystemService(PowerManager::class.java)?.isInteractive == true,
            app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false,
        )
    } catch (_: Exception) { true }

    override fun onActivityStarted(activity: Activity) {
        started += activity
        visible = true
    }

    override fun onActivityResumed(activity: Activity) {
        resumedTask.resume(activity, (activity as? MainActivity)?.taskId)
        if (pending) settle()
    }

    override fun onActivityPaused(activity: Activity) {
        resumedTask.pause(activity)
    }

    override fun onActivityStopped(activity: Activity) {
        started.remove(activity)
        visible = started.isNotEmpty()
        if (!visible && !activity.isChangingConfigurations && pending) settle()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        resumedTask.pause(activity)
        if (activity in started) onActivityStopped(activity)
    }
}
