package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.TileStyle

import android.content.Intent
import io.github.kouzakiumi.dsh_pocket.chat.ChatPreferences
import io.github.kouzakiumi.dsh_pocket.chat.ChatMotion
import io.github.kouzakiumi.dsh_pocket.chat.ChatTableTint
import io.github.kouzakiumi.dsh_pocket.core.design.DshAccent
import io.github.kouzakiumi.dsh_pocket.core.design.ThemePack
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.AppearanceSnapshot
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlinx.coroutines.flow.StateFlow

/** Implemented only by the application that owns Android's local runtime. */
interface DeviceSettingsHost {
    val remoteProtection: RemoteProtectionHost? get() = null
    /** Called on a worker. Hardware and thermal readings must not block composition. */
    fun lightweight(mode: String): Boolean
    /** Background protection belongs to DshService and is controlled on the main thread. */
    fun background(): Map<String, Any?>
    fun protection(audio: Boolean? = null, location: Boolean? = null)
    /** Only covers a login bound to this device's managed engine, never a loopback client. */
    val localServiceRunning: StateFlow<Boolean>? get() = null
    fun localTurn(running: Boolean)
    fun liveEnabled(enabled: Boolean)
    fun liveTurn(owner: Any, running: Boolean, strings: L10n)
    /** May probe SystemUI. Call off the main thread. */
    fun liveStatus(): Map<String, Any?>
    fun liveSettings(): Intent
    fun diagnostics(): DeviceReport
    fun publishDiagnostics(): Boolean
    suspend fun collectIme(activity: android.app.Activity): Map<String, Any?>
}

internal enum class SwitchKey(val pref: String) {
    Alerts("notify_enabled"),
    Live("notify_live"),
    Completed("notify_done"),
    Failed("notify_failed"),
    Approval("notify_approval"),
    Question("notify_question"),
    HardwareEnter("hardware_enter_sends"),
    Suggestions("chat_suggestions"),
    FoldTurns("fold_completed_turns"),
    Haptics("feel.haptics"),
    StreamHaptics("feel.stream_haptics"),
    Sounds("feel.sounds"),
    VisualReplies("visual_replies"),
    AutoStart("auto_start_local"),
    Blur("performance.blur"),
    Animations("performance.animations"),
    Fluid("performance.fluid"),
    ProgressiveBlur("performance.progressive_blur"),
    TextShimmer("performance.text_shimmer"),
    TextScramble("performance.text_scramble"),
    DynamicToolbar("performance.dynamic_toolbar"),
}

internal val motionDetails = setOf(SwitchKey.ProgressiveBlur, SwitchKey.TextShimmer, SwitchKey.TextScramble, SwitchKey.DynamicToolbar)
internal val effectKeys = motionDetails + setOf(SwitchKey.Blur, SwitchKey.Animations, SwitchKey.Fluid)

internal enum class PerformanceMode(val pref: String) { Auto("auto"), Full("full"), Light("light") }
internal enum class RefreshMode(val pref: String) { Auto("auto"), Max("max"), System("system") }

internal data class FeedbackPreferences(
    val haptics: Boolean = true,
    val stream: Boolean = true,
    val sounds: Boolean = true,
)

internal data class ShellOptions(
    val alerts: ShellNotificationPrefs,
    val chat: ChatPreferences,
    val visualReplies: Boolean,
    val performance: PerformanceMode,
    val refresh: RefreshMode,
    val autoStart: Boolean,
    val blur: Boolean,
    val animations: Boolean,
    val lightweight: Boolean,
    val simple: Boolean,
    val recentSearches: List<String>,
    val overrides: Set<SwitchKey>,
    val webHome: Boolean = false,
    val webPhoneLayout: Boolean = true,
    val feedback: FeedbackPreferences = FeedbackPreferences(),
    val tiles: TileStyle = TileStyle.duotone,
)

internal data class ShellConfiguration(
    val appearance: AppearanceSnapshot,
    val options: ShellOptions,
    val accent: DshAccent,
    val pack: ThemePack? = null,
)

/** Read each optional key separately. A corrupt preference cannot block sign-in or change other keys. */
internal class ShellPreferences(private val store: PrefsStore, private val device: DeviceSettingsHost?) {
    fun read(): ShellOptions {
        val selected = optional { store.string(MODE) }
        val refresh = optional { store.string(REFRESH) }
        val mode = PerformanceMode.entries.firstOrNull { it.pref == selected } ?: PerformanceMode.Auto
        val rate = RefreshMode.entries.firstOrNull { it.pref == refresh } ?: RefreshMode.Auto
        val light = optional { device?.lightweight(mode.pref) } ?: (mode == PerformanceMode.Light)
        val overrides = mutableSetOf<SwitchKey>()
        fun flag(key: SwitchKey, default: Boolean = true): Boolean {
            val value = optional { store.boolean(key.pref) } ?: return default
            overrides += key
            return value
        }
        val ratio = optional { store.double(SCALE) }?.takeIf { it in 0.5..2.0 }?.toFloat() ?: 1f
        val tint = optional { store.string(TABLE_TINT) }
        val blur = flag(SwitchKey.Blur, !light)
        val animations = flag(SwitchKey.Animations, !light)
        // Read every override even when a parent switch suppresses it. Reset must clear
        // dormant overrides too, and toggling animation back on must remember them.
        val extra = mode == PerformanceMode.Full && !light
        val motion = ChatMotion(
            fluid = flag(SwitchKey.Fluid, extra) && animations,
            progressiveBlur = flag(SwitchKey.ProgressiveBlur, extra) && animations && blur,
            textShimmer = flag(SwitchKey.TextShimmer, extra) && animations,
            textScramble = flag(SwitchKey.TextScramble, false) && animations,
            dynamicToolbar = flag(SwitchKey.DynamicToolbar, extra) && animations,
        )
        return ShellOptions(
            ShellNotificationPrefs(
                enabled = flag(SwitchKey.Alerts), done = flag(SwitchKey.Completed),
                failed = flag(SwitchKey.Failed), approval = flag(SwitchKey.Approval),
                question = flag(SwitchKey.Question), live = flag(SwitchKey.Live),
            ),
            ChatPreferences(hardwareEnterSends = flag(SwitchKey.HardwareEnter, false), textScale = ratio,
                tableTint = ChatTableTint.entries.firstOrNull { it.pref == tint } ?: ChatTableTint.Follow,
                animations = animations, motion = motion,
                suggestions = flag(SwitchKey.Suggestions), foldCompletedTurns = flag(SwitchKey.FoldTurns)),
            visualReplies = flag(SwitchKey.VisualReplies),
            performance = mode, refresh = rate,
            autoStart = flag(SwitchKey.AutoStart, !light),
            blur = blur, animations = animations,
            lightweight = light,
            simple = optional { "community" in store.stringList(SIMPLE).orEmpty() } == true,
            recentSearches = optional { searches() }.orEmpty(),
            overrides = overrides,
            feedback = FeedbackPreferences(flag(SwitchKey.Haptics), flag(SwitchKey.StreamHaptics), flag(SwitchKey.Sounds)),
            webHome = optional { store.string(INTERFACE) } == "web",
            webPhoneLayout = optional { store.boolean(WEB_PHONE) } ?: true,
            tiles = TileStyle.from(optional { store.string("tile_style") }),
        )
    }

    fun tileStyle(style: TileStyle): Boolean = store.putString("tile_style", style.name)

    fun set(key: SwitchKey, value: Boolean?): Boolean {
        if (value == null) {
            require(key == SwitchKey.AutoStart || key in effectKeys)
            return store.remove(key.pref) && !store.contains(key.pref)
        }
        return store.putBoolean(key.pref, value) && store.boolean(key.pref) == value
    }

    fun textSize(points: Int): Boolean = textSize(points.toDouble())

    fun textSize(points: Double): Boolean {
        require(points in 8.0..32.0)
        val ratio = points / 16.0
        return store.putDouble(SCALE, ratio) && store.double(SCALE) == ratio
    }

    fun simple(enabled: Boolean): Boolean {
        val hidden = store.stringList(SIMPLE).orEmpty().toMutableSet()
        if (enabled) hidden += "community" else hidden -= "community"
        return store.putStringList(SIMPLE, hidden.toList()) && store.stringList(SIMPLE)?.toSet() == hidden
    }

    private fun searches() = store.stringList(RECENT).orEmpty().filter { it.length in 1..160 }.distinct().take(5)

    fun rememberSearch(text: String): Boolean {
        val query = text.trim()
        if (query.length !in 1..160) return true
        return store.putStringList(RECENT, (listOf(query) + searches()).distinct().take(5))
    }

    fun performance(mode: PerformanceMode) = store.putString(MODE, mode.pref) && store.string(MODE) == mode.pref
    fun resetEffects() = effectKeys.all { !store.contains(it.pref) || set(it, null) }
    fun tableTint(value: ChatTableTint) = store.putString(TABLE_TINT, value.pref) && store.string(TABLE_TINT) == value.pref
    fun interfaceMode(web: Boolean): Boolean {
        val mode = if (web) "web" else "native"
        return store.putString(INTERFACE, mode) && store.string(INTERFACE) == mode
    }
    fun phoneLayout(value: Boolean) = store.putBoolean(WEB_PHONE, value) && store.boolean(WEB_PHONE) == value
    fun refresh(mode: RefreshMode) = store.putString(REFRESH, mode.pref) && store.string(REFRESH) == mode.pref

    private inline fun <T> optional(block: () -> T?): T? = try { block() } catch (_: Exception) { null }

    private companion object {
        const val SCALE = "chat_text_scale"
        const val TABLE_TINT = "chat.table_tint"
        const val MODE = "performance.mode"
        const val INTERFACE = "ui.mode"
        const val WEB_PHONE = "web_phone_layout"
        const val REFRESH = "performance.refresh_rate"
        const val SIMPLE = "slim_mode.hidden"
        const val RECENT = "settings_search.recent"
    }
}
