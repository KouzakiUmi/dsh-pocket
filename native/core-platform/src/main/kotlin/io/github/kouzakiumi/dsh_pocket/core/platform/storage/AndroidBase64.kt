package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import java.util.Base64

/**
 * JVM implementation of `android.util.Base64` flag `DEFAULT`: LF-wrapped at
 * 76 columns with a trailing LF. Keeping this pure-JVM lets the compatibility
 * codec run in host unit tests while matching bytes written by Flutter plugins.
 */
internal object AndroidBase64 {
    private val encoder = Base64.getMimeEncoder(76, byteArrayOf('\n'.code.toByte()))
    private val decoder = Base64.getDecoder()

    fun encode(bytes: ByteArray): String {
        val encoded = encoder.encodeToString(bytes)
        return if (encoded.isEmpty()) encoded else encoded + '\n'
    }

    fun decode(value: String): ByteArray {
        // Android's decoder accepts ASCII whitespace introduced by MIME wrapping but
        // rejects other non-alphabet bytes. java.util's MIME decoder is too lenient
        // for a fail-closed compatibility format, so strip only that whitespace first.
        val canonical = value.filterNot { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
        return decoder.decode(canonical)
    }
}
