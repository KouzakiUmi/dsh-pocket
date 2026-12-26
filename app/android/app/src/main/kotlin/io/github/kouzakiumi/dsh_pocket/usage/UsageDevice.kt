package io.github.kouzakiumi.dsh_pocket.usage

import java.util.Locale

object UsageDevice {
    /** The installer's library folder names (`lib/arm64`) by Android ABI name. */
    private val ABIS = mapOf("arm64" to "arm64-v8a", "arm" to "armeabi-v7a", "x86_64" to "x86_64", "x86" to "x86")

    /**
     * The ABI this APK runs as, in Android's naming (`arm64-v8a`): from its native library
     * folder, else the phone's first supported ABI. Empty when neither says.
     */
    fun abiOf(libraryDir: String?, supported: List<String>): String =
        ABIS[libraryDir] ?: supported.firstOrNull()?.takeIf { it.isNotBlank() } ?: ""

    /**
     * `Build.MANUFACTURER` the way the share host takes it: lower case, ASCII letters, digits,
     * spaces and `. _ -` only, starting with a letter or digit, 32 at most (`vivo`); `unknown`
     * when nothing is left. lib/usage/usage_ledger.dart `usageMaker` does the same.
     */
    fun makerOf(manufacturer: String?): String {
        val kept = manufacturer.orEmpty().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9 ._-]"), "")
            .replaceFirst(Regex("^[^a-z0-9]+"), "")
            .take(32)
            .trim()
        return kept.ifEmpty { "unknown" }
    }

    /**
     * The maker's system and its version from [property] (a system property by name), the way
     * [makerOf] cleans text: `originos 5.0`, `hyperos os2.0`, `coloros v15.0.0`. `android` when
     * none of the known ones is set. OnePlus phones report ColorOS's property under OxygenOS too.
     */
    fun romOf(property: (String) -> String?): String {
        fun named(name: String, key: String) = property(key)?.let { "$name $it" }
        val vivo = property("ro.vivo.os.name")?.let { name -> "$name ${property("ro.vivo.os.version").orEmpty()}" }
        val found = named("harmonyos", "hw_sc.build.platform.version")
            ?: named("hyperos", "ro.mi.os.version.name")
            ?: named("miui", "ro.miui.ui.version.name")
            ?: vivo
            ?: named("realme ui", "ro.build.version.realmeui")
            ?: named("coloros", "ro.build.version.oplusrom")
            ?: named("coloros", "ro.build.version.opporom")
            ?: named("magicos", "ro.build.version.magic")
            ?: named("emui", "ro.build.version.emui")
            ?: named("oneui", "ro.build.version.oneui")
            ?: return "android"
        return makerOf(found)
    }
}
