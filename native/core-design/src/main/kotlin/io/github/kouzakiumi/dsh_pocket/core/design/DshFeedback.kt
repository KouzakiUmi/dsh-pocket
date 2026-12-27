package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.runtime.staticCompositionLocalOf

/** UI beats and the original short sounds in assets/sounds. */
enum class DshBeat(val sound: String? = null) {
    Tick, Tap, Press("press"), Thud("thud"), Detent, Threshold, On("switch_on"), Off("switch_off"),
    Send("send"), Stream, StreamBreak, StreamCode, ToolStart, ToolDone, ToolFail,
    Settle("settle"), Success("done"), Approval("approval"), Question("question"), Error("error"),
    Stopped("stopped"), Launch, ModeWork("mode_work"), MicOn("mic_on"), MicOff("mic_off");

    val texture: Boolean get() = this in Stream..ToolFail
    val fine: Boolean get() = texture || this == Detent
    val wire: String get() = name.replaceFirstChar { it.lowercaseChar() }
}

interface DshFeedback {
    val fineMotor: Boolean get() = false
    fun emit(beat: DshBeat, haptic: Boolean = true, sound: Boolean = true) {}
}

val LocalDshFeedback = staticCompositionLocalOf<DshFeedback> { object : DshFeedback {} }
