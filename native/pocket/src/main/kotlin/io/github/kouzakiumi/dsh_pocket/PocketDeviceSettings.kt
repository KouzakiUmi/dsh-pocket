package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import io.github.kouzakiumi.dsh_pocket.performance.DevicePerformance
import io.github.kouzakiumi.dsh_pocket.performance.PerformancePolicy
import io.github.kouzakiumi.dsh_pocket.runtime.AndroidBackgroundProtection
import io.github.kouzakiumi.dsh_pocket.shell.DeviceSettingsHost

internal class PocketDeviceSettings(private val app: Context) : DeviceSettingsHost {
    private val profile by lazy { DevicePerformance.read(app) }
    private val guard get() = AndroidBackgroundProtection.get(app)

    override fun lightweight(mode: String) = PerformancePolicy.lightweight(app, profile, mode)
    override fun background() = guard.status()

    override fun protection(audio: Boolean?, location: Boolean?) {
        if (location == true) check(guard.hasBackgroundLocation() && guard.locationEnabledInSystem)
        guard.setEnabled(audio, location)
    }

    override fun localTurn(running: Boolean) = guard.setTurnRunning(running)
}
