package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*

internal fun uiPointer(parent: String, token: String) =
    parent + "/" + token.replace("~", "~0").replace("/", "~1")

internal class HostUiSyntax(message: String) : Exception(message)

/**
 * ui_json_reader.dart and the shipped check.mjs count UTF-16 columns from 1, retain duplicate
 * pointers, and distinguish 1 from 1.0. The generic JSON decoder discards duplicate key positions.
 */
internal class HostUiReader(private val source: String, private val s: L10n) {
    private var pos = 0
    private val char get() = source.getOrNull(pos)
    val duplicates = mutableListOf<String>()

    private fun fail(reason: String, at: Int = pos): Nothing {
        val line = source.take(at).count { it == '\n' } + 1
        val column = at - source.lastIndexOf('\n', at - 1)
        throw HostUiSyntax(s.shellJsonPosition(line.toLong(), column.toLong(), reason))
    }

    private fun whitespace() {
        while (pos < source.length && source[pos] in " \t\n\r") pos++
    }

    fun read(): JsonElement {
        if (char == '\uFEFF') pos++
        whitespace()
        if (char == null) fail(s.shellJsonEmptyFile)
        val result = value("", 0)
        whitespace()
        if (char != null) fail(s.shellJsonExtraContent)
        return result
    }

    private fun value(pointer: String, depth: Int): JsonElement {
        whitespace()
        val c = char ?: fail(s.shellJsonIncompleteFile)
        return when {
            c == '{' || c == '[' -> container(c == '{', pointer, depth + 1)
            c == '"' -> JsonPrimitive(string())
            c == '-' || c in '0'..'9' -> number()
            source.startsWith("true", pos) -> JsonPrimitive(true).also { pos += 4 }
            source.startsWith("false", pos) -> JsonPrimitive(false).also { pos += 5 }
            source.startsWith("null", pos) -> JsonNull.also { pos += 4 }
            c == '/' -> fail(s.shellJsonCommentsUnsupported)
            c == '\'' -> fail(s.shellJsonDoubleQuotes)
            c in "}]," -> fail(s.shellJsonMissingValue)
            else -> fail(s.shellJsonUnknownContent(c.toString()))
        }
    }

    private fun container(obj: Boolean, path: String, depth: Int): JsonElement {
        if (depth > 32) fail(s.shellJsonTooDeep)
        pos++
        val map = linkedMapOf<String, JsonElement>()
        val list = mutableListOf<JsonElement>()
        val end = if (obj) '}' else ']'
        var comma = -1
        while (true) {
            whitespace()
            val c = char ?: fail(s.shellJsonIncompleteFile)
            if (c == end) {
                if (comma >= 0) fail(s.shellJsonExtraComma, comma)
                pos++
                break
            }
            if (obj) {
                when {
                    c == '/' -> fail(s.shellJsonCommentsUnsupported)
                    c == '\'' -> fail(s.shellJsonDoubleQuotes)
                    c in 'A'..'Z' || c in 'a'..'z' || c in "_$" -> fail(s.shellJsonQuotedKey)
                    c != '"' -> fail(s.shellJsonExpectedKey)
                }
                val key = string()
                whitespace()
                if (char == null) fail(s.shellJsonIncompleteFile)
                if (char != ':') fail(s.shellJsonMissingColon)
                pos++
                val pointer = uiPointer(path, key)
                val child = value(pointer, depth)
                if (map.put(key, child) != null) duplicates.add(pointer)
            } else list.add(value(path + "/" + list.size, depth))
            whitespace()
            val next = char ?: fail(s.shellJsonIncompleteFile)
            when {
                next == ',' -> comma = pos++
                next == end -> {
                    pos++
                    break
                }
                next == '/' -> fail(s.shellJsonCommentsUnsupported)
                next in "\"{[-tfn" || next in '0'..'9' -> fail(s.shellJsonMissingComma)
                else -> fail(s.shellJsonUnexpectedContent(next.toString()))
            }
        }
        return if (obj) JsonObject(map) else JsonArray(list)
    }

    private fun string(): String {
        val start = pos++
        val out = StringBuilder()
        while (true) {
            val c = char ?: fail(s.shellJsonUnterminatedString, start)
            when (c) {
                '"' -> {
                    pos++
                    return out.toString()
                }
                '\\' -> {
                    val esc = source.getOrNull(pos + 1) ?: fail(s.shellJsonUnterminatedString, start)
                    out.append(when (esc) {
                        '"', '\\', '/' -> esc
                        'b' -> '\b'
                        'f' -> '\u000C'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {
                            if (pos + 6 > source.length) fail(s.shellJsonBadEscape)
                            val digits = source.substring(pos + 2, pos + 6)
                            if (digits.any { it !in "0123456789abcdefABCDEF" }) fail(s.shellJsonBadEscape)
                            pos += 4
                            digits.toInt(16).toChar()
                        }
                        else -> fail(s.shellJsonBadEscape)
                    })
                    pos += 2
                }
                '\n', '\r' -> fail(s.shellJsonStringNewline)
                in '\u0000'..'\u001f' -> fail(s.shellJsonControlCharacter)
                else -> { out.append(c); pos++ }
            }
        }
    }

    private fun digits() {
        val first = pos
        while (pos < source.length && source[pos] in '0'..'9') pos++
        if (first == pos) fail(s.shellJsonBadNumber)
    }

    private fun number(): JsonPrimitive {
        val start = pos
        if (char == '-') pos++
        val first = pos
        if (char == '0') pos++ else digits()
        val end = pos
        if (char == '.') { pos++; digits() }
        if (char == 'e' || char == 'E') {
            pos++
            if (char == '-' || char == '+') pos++
            digits()
        }
        val text = source.substring(start, pos)
        return if (end == pos && end - first <= 9) JsonPrimitive(text.toInt())
        else JsonPrimitive(text.toDouble())
    }
}
