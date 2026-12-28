package io.github.kouzakiumi.dsh_pocket.shell

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.CRC32

/** Bounds the decoded canvas before passing an installed image to a platform decoder.
 * A GIF's screen can be smaller than its first frame, including the frame offset. */
internal data class ThemeArtwork(
    val suffix: String, val width: Int, val height: Int, val animated: Boolean = suffix == ".gif",
) {
    init {
        require(width in 1..4096 && height in 1..4096 && width * height <= 4 * 1024 * 1024)
    }
}

internal fun inspectThemeArtwork(input: InputStream, complete: Boolean = true): ThemeArtwork =
    DataInputStream(input.buffered()).use { bytes ->
        fun skip(n: Int) = require(bytes.skipBytes(n) == n)
        fun le16() = bytes.readUnsignedByte() or (bytes.readUnsignedByte() shl 8)
        fun le24() = le16() or (bytes.readUnsignedByte() shl 16)
        when (bytes.readInt()) {
            0x47494638 -> {
                val version = bytes.readUnsignedShort()
                require(version == 0x3761 || version == 0x3961)
                val w = le16()
                val h = le16()
                val flags = bytes.readUnsignedByte()
                skip(2)
                if (flags and 0x80 != 0) skip(3 shl ((flags and 7) + 1))
                while (true) {
                    val marker = bytes.readUnsignedByte()
                    if (marker == 0x2c) break
                    require(marker == 0x21)
                    skip(1)
                    while (true) {
                        val length = bytes.readUnsignedByte()
                        if (length == 0) break
                        skip(length)
                    }
                }
                val left = le16()
                val top = le16()
                val right = left + le16()
                val bottom = top + le16()
                bytes.readUnsignedByte()
                ThemeArtwork(".gif", maxOf(w, right), maxOf(h, bottom))
            }
            0x52494646 -> {
                skip(4)
                require(bytes.readInt() == 0x57454250)
                when (bytes.readInt()) {
                    0x56503858 -> { // VP8X
                        skip(4) // chunk length
                        val animated = bytes.readUnsignedByte() and 2 != 0
                        skip(3) // reserved
                        ThemeArtwork(".webp", le24() + 1, le24() + 1, animated)
                    }
                    0x56503820 -> { // VP8
                        skip(10)
                        ThemeArtwork(".webp", le16() and 0x3fff, le16() and 0x3fff)
                    }
                    0x5650384c -> { // VP8L
                        skip(5)
                        val bits = le16() or (le16() shl 16)
                        bytes.readFully(ByteArray(5))
                        ThemeArtwork(".webp", (bits and 0x3fff) + 1, (bits ushr 14 and 0x3fff) + 1)
                    }
                    else -> error("WebP layout")
                }
            }
            0x89504e47.toInt() -> {
                require(bytes.readInt() == 0x0d0a1a0a && bytes.readInt() == 13 && bytes.readInt() == 0x49484452)
                val image = ThemeArtwork(".png", bytes.readInt(), bytes.readInt())
                if (complete) bytes.checkPng(image)
                image
            }
            else -> error("Unknown artwork")
        }
    }

/** Port of pngIntact. Stream chunks with a fixed scratch buffer, then let BitmapFactory
 * decode the bounded single frame once during import, pick, save or export. */
private fun DataInputStream.checkPng(image: ThemeArtwork) {
    val crc = CRC32()
    val buffer = ByteArray(8192)
    val type = ByteArray(4)
    crc.update("IHDR".encodeToByteArray())
    for (n in listOf(image.width, image.height)) {
        for (shift in 24 downTo 0 step 8) crc.update(n ushr shift)
    }
    readFully(buffer, 0, 5)
    crc.update(buffer, 0, 5)
    require(readInt() == crc.value.toInt())
    var sawData = false
    var finishedData = false
    while (true) {
        val length = readInt()
        require(length in 0..8 * 1024 * 1024)
        readFully(type)
        require(type.all { it.toInt().toChar() in 'A'..'Z' || it.toInt().toChar() in 'a'..'z' })
        val kind = type.decodeToString()
        require(kind != "IHDR" && kind != "acTL" && kind != "fcTL" && kind != "fdAT")
        require(kind[0] in 'a'..'z' || kind == "PLTE" || kind == "IDAT" || kind == "IEND")
        if (kind == "IDAT") {
            require(!finishedData)
            sawData = true
        } else if (sawData) finishedData = true
        crc.reset()
        crc.update(type)
        var left = length
        while (left > 0) {
            val count = minOf(buffer.size, left)
            readFully(buffer, 0, count)
            crc.update(buffer, 0, count)
            left -= count
        }
        require(readInt() == crc.value.toInt())
        if (kind == "IEND") {
            require(length == 0 && sawData && read() == -1)
            return
        }
    }
}
