package io.github.kouzakiumi.dsh_pocket

import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import io.github.kouzakiumi.dsh_pocket.shell.EngineReport
import io.github.kouzakiumi.dsh_pocket.shell.EngineSettingsHost
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity

/** Private debug destination. Uses the application's existing controller and never owns chat. */
class PocketNativeActivity : NativeMainActivity() {
    override val engineSettings: EngineSettingsHost = object : EngineSettingsHost {
        private val runtime get() = RuntimeController.get(applicationContext)
        override fun read() = EngineReport.from(runtime.status())
        override fun automaticSafeMode(enabled: Boolean) = runtime.setAutoSafe(enabled)
    }
}
