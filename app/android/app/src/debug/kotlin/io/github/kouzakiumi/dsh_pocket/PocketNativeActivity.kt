package io.github.kouzakiumi.dsh_pocket

import io.github.kouzakiumi.dsh_pocket.shell.EngineSettingsHost
import io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity

/** Private debug destination. Uses the application's existing controller and never owns chat. */
class PocketNativeActivity : NativeMainActivity() {
    override val engineSettings: EngineSettingsHost by lazy { PocketEngineSettings(applicationContext) }
}
