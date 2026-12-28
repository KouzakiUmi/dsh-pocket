package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.chat.hostUiIcon

// 147aa2cb0 native_icons.dart -> AppIcons -> DshGlyphs. Keep the closed plugin vocabulary
// separate from ui.json. An unknown name never gets to supply its own glyph or trust badge.
private val pluginGlyphs = mapOf(
    "coin" to 0xe0bc, "money" to 0xe0bc, "speaker" to 0xe09f, "read" to 0xe09f,
    "copy" to 0xe01e, "quote" to 0xe01f, "share" to 0xe020, "edit" to 0xe025,
    "write" to 0xe03f, "save" to 0xe02d, "paste" to 0xe038, "add" to 0xe030,
    "remove" to 0xe033, "delete" to 0xe035, "clear" to 0xe036, "fork" to 0xe023,
    "regenerate" to 0xe024, "reply" to 0xe02b, "select-text" to 0xe022, "qr" to 0xe021,
    "download" to 0xe02d, "downloads" to 0xe02d, "external" to 0xe00a, "info" to 0xe062,
    "warning" to 0xe061, "check" to 0xe02f, "done" to 0xe02f, "success" to 0xe053,
    "error" to 0xe060, "question" to 0xe063, "pending" to 0xe054, "running" to 0xe06b,
    "tip" to 0xe0b5, "list" to 0xe02a, "table" to 0xe099, "panel" to 0xe0b2,
    "sidebar" to 0xe0e4, "menu" to 0xe003, "more" to 0xe004, "expand" to 0xe007,
    "collapse" to 0xe008, "file" to 0xe08f, "folder-open" to 0xe01c, "workspace" to 0xe089,
    "storage" to 0xe07a, "pdf" to 0xe092, "zip" to 0xe097, "slides" to 0xe098,
    "article" to 0xe09a, "text" to 0xe06d, "diff" to 0xe091, "gallery" to 0xe01b,
    "audio" to 0xe096, "music" to 0xe095, "video" to 0xe094, "video-file" to 0xe093,
    "play-video" to 0xe0da, "pause" to 0xe0e6, "stop" to 0xe0e7, "replay" to 0xe039,
    "generate-image" to 0xe01d, "generate-video" to 0xe094, "diagram" to 0xe09c, "plugin" to 0xe0a0,
    "bot" to 0xe0c4, "agent" to 0xe0a3, "skill" to 0xe0a2, "model" to 0xe077,
    "tool" to 0xe0b4, "workflow" to 0xe0a4, "goal" to 0xe0a5, "plan" to 0xe0a6,
    "job" to 0xe0a7, "automation" to 0xe0a8, "command" to 0xe04d, "trajectory" to 0xe0b0,
    "web" to 0xe07c, "web-search" to 0xe0ab, "browser" to 0xe00d, "history" to 0xe0ae,
    "time" to 0xe018, "today" to 0xe0cf, "timezone" to 0xe07c, "schedule" to 0xe018,
    "repeat" to 0xe0a9, "reminder" to 0xe0a8, "user" to 0xe0ba, "account" to 0xe0b9,
    "group" to 0xe0c5, "chats" to 0xe0c5, "mention" to 0xe0ac, "invite" to 0xe0c6,
    "announcement" to 0xe0cb, "reaction" to 0xe0d8, "poll" to 0xe0bd, "notification" to 0xe05d,
    "send" to 0xe014, "community" to 0xe0d6, "forum" to 0xe0c5, "feedback" to 0xe0b3,
    "wechat" to 0xe0e0, "qq" to 0xe0e1, "telegram" to 0xe0e2, "discord" to 0xe0e3,
    "phone" to 0xe07a, "computer" to 0xe079, "cloud" to 0xe078, "server" to 0xe07b,
    "power" to 0xe048, "restart" to 0xe039, "retry" to 0xe024, "theme" to 0xe0ce,
    "color" to 0xe0ce, "text-size" to 0xe0b8, "featured" to 0xe09e, "badge" to 0xe0d9,
    "favorite" to 0xe057, "settings" to 0xe03b,
)

internal fun pluginGlyph(name: String?): Int? =
    name?.takeIf { it.length in 1..32 }?.let { hostUiIcon(it) ?: pluginGlyphs[it] }
