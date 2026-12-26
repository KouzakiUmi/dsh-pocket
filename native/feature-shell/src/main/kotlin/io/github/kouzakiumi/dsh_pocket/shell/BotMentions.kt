// Mention rules adapted from ds-bot/src/shared/mentions.js and bot_mention.dart.
// SPDX-FileCopyrightText: 2026 Fei2411 and the DS Bot contributors
// SPDX-License-Identifier: Apache-2.0. See THIRD_PARTY_NOTICES.md.
package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

internal data class BotMention(val start: Int, val end: Int, val query: String)

internal fun activeMention(text: String, caret: Int): BotMention? {
    if (caret !in 1..text.length) return null
    var at = caret - 1
    while (at >= 0 && text[at] != '@') {
        if (caret - at > 40 || text[at].isWhitespace()) return null
        at--
    }
    if (at < 0 || at > 0 && text[at - 1] in "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_.") return null
    return BotMention(at, caret, text.substring(at + 1, caret))
}

private data class Pick(val label: String, val insert: String, val bot: JsonObject?)

internal class BotMentions(private val input: TextFieldState) {
    private var dismissed by mutableStateOf<Int?>(null)
    private var cursor by mutableIntStateOf(0)
    private val query: BotMention?
        get() = if (!input.selection.collapsed) null else activeMention(input.text.toString(), input.selection.start)

    fun start() {
        val range = input.selection
        val marker = if (range.min == 0 || input.text[range.min - 1].isWhitespace()) "@" else " @"
        dismissed = null
        input.edit {
            replace(range.min, range.max, marker)
            selection = TextRange(range.min + marker.length)
        }
    }

    @Composable
    fun Picker(
        client: BotClient, s: L10n, room: JsonObject, team: JsonObject, enabled: Boolean,
    ): (KeyEvent) -> Boolean {
        val mention = query
        LaunchedEffect(mention) {
            if (dismissed != mention?.start) dismissed = null
            cursor = 0
        }
        if (mention == null || mention.start == dismissed || !enabled) return { false }
        val word = mention.query.lowercase()
        val options = buildList {
            room.orderedMembers(team).forEach { member ->
                val name = member.textValue("name") ?: return@forEach
                if (word in name.lowercase()) add(Pick(name, "@$name ", member))
            }
            if (listOf("所有人", s.botsEveryone, "all", "everyone").any { word in it.lowercase() })
                add(Pick(s.botsEveryone, "@所有人 ", null))
        }
        if (options.isEmpty()) return { false }
        fun pick(option: Pick) {
            if (query != mention || !client.current()) return
            input.edit {
                replace(mention.start, mention.end, option.insert)
                selection = TextRange(mention.start + option.insert.length)
            }
        }
        val active = cursor.coerceIn(0, options.lastIndex)
        Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("mentions")) {
            Column(Modifier.heightIn(max = 178.dp).verticalScroll(rememberScrollState())) {
                options.forEachIndexed { index, option ->
                    val bot = option.bot
                    Surface(color = if (active == index) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                        DshSettingsRow(option.label,
                            leading = { if (bot == null) ChatGlyph(0xe0c5) else BotFace(client, bot, 28) },
                            value = if (bot != null && bot["id"] == room["admin"]) s.botsAdmin else null,
                            showChevron = false, onClick = { pick(option) })
                    }
                }
            }
        }
        return { event ->
            if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                Key.Escape -> { dismissed = mention.start; true }
                Key.DirectionUp -> { cursor = (active + options.size - 1) % options.size; true }
                Key.DirectionDown -> { cursor = (active + 1) % options.size; true }
                Key.Enter, Key.Tab -> { pick(options[active]); true }
                else -> false
            }
        }
    }
}
