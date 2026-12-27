package io.github.kouzakiumi.dsh_pocket.core.design

import androidx.compose.runtime.staticCompositionLocalOf

/** In-process only. Pages may request an editable question, never a send or arbitrary attachment. */
enum class GuideTopic(val page: String) {
    Overview("10-settings"), PhoneControl("04-phone-control"), PhoneAlways("04-phone-control"),
    AppRules("04-phone-control"), FullAccess("10-settings"), PhoneFiles("10-settings"),
    AllowForChat("01-chat"), Plugins("08-plugins"), Remote("03-engine-hosts"),
}

fun interface AskGuide {
    fun question(topic: GuideTopic, query: String?)
    fun open(topic: GuideTopic) = question(topic, null)
}

val LocalAskGuide = staticCompositionLocalOf<AskGuide?> { null }
