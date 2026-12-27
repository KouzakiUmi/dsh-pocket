// SPDX-FileCopyrightText: 2026 CikeSeven
// SPDX-License-Identifier: MIT
// Android counterpart of chat/dsh_ui/dsh_ui_app_document.dart in 2.3.25.
package io.github.kouzakiumi.dsh_pocket.chat

import java.net.URI
import java.security.MessageDigest

internal const val MINI_APP_LIMIT = 128 * 1024
internal const val APP_SIGNAL = "\u2063dshapp:"
private val whiteSpace = Regex("\\s+")
private val title = Regex("(?is)<title(?:\\s[^>]*)?>(.{0,512}?)</title\\s*>")
private val raw = Regex("(?is)<(script|style|template)\\b[^>]*>.*?(?:</\\1\\s*>|\\z)")
private val heading = Regex("(?is)<(h[123])(?:\\s[^>]*)?>(.{0,512}?)</\\1\\s*>")
private val entity = Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos|nbsp);")
private val tags = Regex("<[^<>]*>")

internal fun miniAppTitle(source: String): String? {
    val html = source.take(8192)
    fun plain(value: String?): String? {
        if (value == null) return null
        val text = entity.replace(tags.replace(value, " ")) { m ->
            when (val name = m.groupValues[1]) {
                "quot" -> "\""
                "apos" -> "'"
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "nbsp" -> " "
                else -> {
                    val point = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                    point?.takeIf { it in 1..0x10ffff && it !in 0xd800..0xdfff }?.let { String(Character.toChars(it)) } ?: m.value
                }
            }
        }.replace(whiteSpace, " ").trim()
        return when {
            text.isEmpty() -> null
            text.length <= 48 -> text
            else -> text.take(47).dropLastWhile(Char::isHighSurrogate) + "…"
        }
    }
    return plain(title.find(html)?.groupValues?.get(1)) ?: heading.findAll(raw.replace(html, " "))
        .firstNotNullOfOrNull { plain(it.groupValues[2]) }
}

// Preserve the exact 2.3.25 localStorage namespace. This is an address, not an authentication token.
internal fun miniAppOrigin(source: String): URI {
    val digest = MessageDigest.getInstance("SHA-1").digest(source.encodeToByteArray())
    val id = digest.take(8).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    return URI("https://$id.app.dsh-go.invalid/")
}

internal enum class AppNavigation { Stay, Confirm, Block }

internal fun miniAppNavigation(origin: URI, url: String): AppNavigation {
    val target = try { URI(url) } catch (_: Exception) { return AppNavigation.Block }
    if (target.scheme != "https" || target.rawUserInfo != null) return AppNavigation.Block
    val host = target.host?.lowercase() ?: return AppNavigation.Block
    if (host == origin.host) return if (target.port == origin.port && target.path in listOf("", "/") &&
        target.rawQuery == null) AppNavigation.Stay else AppNavigation.Block
    val h = host.removeSuffix(".")
    if (h.endsWith(".local") || h.endsWith(".localhost") || h.endsWith(".invalid") ||
        h.endsWith(".internal") || h.endsWith(".localdomain")) return AppNavigation.Block
    if (':' in h) {
        val ip = try { java.net.InetAddress.getByName(h) } catch (_: Exception) { return AppNavigation.Block }
        if (ip !is java.net.Inet6Address || ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isSiteLocalAddress ||
            ip.isLinkLocalAddress || ip.isMulticastAddress || (ip.address[0].toInt() and 254) == 252) return AppNavigation.Block
    } else {
        if ('.' !in h) return AppNavigation.Block
        val parts = h.split('.')
        if (parts.last().toIntOrNull() != null || parts.last().startsWith("0x")) {
            if (parts.size != 4) return AppNavigation.Block
            val octets = parts.map { part ->
                part.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == part } ?: return AppNavigation.Block
            }
            val (a, b) = octets
            if (a == 0 || a == 10 || a == 127 || a >= 224 || a == 100 && b in 64..127 ||
                a == 169 && b == 254 || a == 172 && b in 16..31 || a == 192 && b == 168) return AppNavigation.Block
        }
    }
    return AppNavigation.Confirm
}

private val viewport = Regex("""(?i)<meta\b[^>]*\bname\s*=\s*["']?viewport\b""")
internal const val APP_POLICY = "default-src https: data: blob: 'unsafe-inline' 'unsafe-eval'; " +
    "connect-src https: wss: data: blob:; frame-src 'self' data: blob:; object-src 'none'; form-action 'none'"

internal fun miniAppDocument(source: String, nonce: String, css: String, hidden: Boolean): String {
    require(source.encodeToByteArray().size <= MINI_APP_LIMIT)
    require(nonce.matches(Regex("[a-zA-Z0-9-]{1,48}")))
    val meta = if (viewport.containsMatchIn(source)) "" else
        """<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">"""
    val js = appReporter.replace("__NONCE__", nonce).replace("__HIDDEN__", hidden.toString())
    return """<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="$APP_POLICY">""" +
        "$meta<style data-dsh-app>$css</style><script>$js</script>$source"
}

internal fun miniAppError(raw: String): String? {
    val text = raw.take(2048).replace(whiteSpace, " ").trim()
    return when {
        text.isEmpty() || text.startsWith("Failed to load resource") -> null
        text.length > 400 -> text.take(400) + "…"
        else -> text
    }
}
