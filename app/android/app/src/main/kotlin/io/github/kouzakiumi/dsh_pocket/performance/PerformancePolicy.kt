package io.github.kouzakiumi.dsh_pocket.performance

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock

/** Launch-side adapter shared by the activity shortcut and every engine launch mode. */
object PerformancePolicy {
    private const val PREFS = "FlutterSharedPreferences"
    private const val MODE = "flutter.performance.mode"
    private const val AUTO_START = "flutter.auto_start_local"

    fun lightweight(context: Context, profile: DeviceProfile, mode: String): Boolean =
        PerformanceRules.lightweight(profile.tier, mode, hot(context))

    /** Facts were read on a worker. Re-read preferences at the decision, never store a derived default. */
    fun autoStart(context: Context, profile: DeviceProfile): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(AUTO_START)) return prefs.getBoolean(AUTO_START, true)
        return PerformanceRules.autoStart(profile.tier, prefs.getString(MODE, null), null, hot(context))
    }

    /** Mutates only the two budget entries; manifest flags and explicit launch values remain intact. */
    fun applyEngineEnvironment(context: Context, env: MutableMap<String, String>, argv: List<String>, launchEnv: Map<String, String>) {
        val p = DevicePerformance.read(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val light = PerformanceRules.lightweight(p.tier, prefs.getString(MODE, null), hot(context))
        env.putAll(PerformanceRules.engineEnvironment(p, light, env, PerformanceRules.manifestEnvironment(argv, launchEnv)))
    }

    // One listener per process, shared by UI and runtime launch decisions. Evaluate the
    // cooling delay on demand so there is no timer or activity reference to retain.
    private val thermal = ThermalPolicy()
    private var listening = false

    private fun hot(context: Context): Boolean = synchronized(thermal) {
        if (Build.VERSION.SDK_INT < 29) return@synchronized false
        if (!listening) {
            val power = context.applicationContext.getSystemService(PowerManager::class.java) ?: return@synchronized false
            listening = runCatching {
                power.addThermalStatusListener { status ->
                    synchronized(thermal) { thermal.update(status, SystemClock.uptimeMillis()) }
                }
            }.isSuccess
            runCatching { power.currentThermalStatus }.getOrNull()?.let {
                thermal.update(it, SystemClock.uptimeMillis())
            }
        }
        thermal.advance(SystemClock.uptimeMillis())
        thermal.lightweight
    }
}
