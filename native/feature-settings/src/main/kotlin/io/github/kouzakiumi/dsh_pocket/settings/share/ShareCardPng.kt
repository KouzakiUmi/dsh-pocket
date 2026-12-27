package io.github.kouzakiumi.dsh_pocket.settings.share

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** PNG scanlines from strips feed the same zlib stream. A very long reply never
 * allocates a single full-size Bitmap. The image is opaque on every template. */
internal suspend fun ShareCard.png(output: OutputStream, current: () -> Boolean) {
    val pixelRatio = pixelRatio(height)
    val width = 390 * pixelRatio
    val rows = height * pixelRatio
    val sink = DataOutputStream(output)
    sink.writeLong(0x89504e470d0a1a0aUL.toLong())
    fun chunk(type: String, bytes: ByteArray, offset: Int = 0, size: Int = bytes.size) {
        val name = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32()
        crc.update(name)
        crc.update(bytes, offset, size)
        sink.writeInt(size)
        sink.write(name)
        sink.write(bytes, offset, size)
        sink.writeInt(crc.value.toInt())
    }
    val header = ByteArrayOutputStream(13)
    DataOutputStream(header).apply {
        writeInt(width)
        writeInt(rows)
        write(byteArrayOf(8, 2, 0, 0, 0))
    }
    chunk("IHDR", header.toByteArray())
    val data = object : OutputStream() {
        override fun write(b: Int) { chunk("IDAT", byteArrayOf(b.toByte())) }
        override fun write(b: ByteArray, off: Int, len: Int) { chunk("IDAT", b, off, len) }
    }
    DeflaterOutputStream(BufferedOutputStream(data, 64 * 1024)).use { deflater ->
        val pixels = IntArray(width)
        val line = ByteArray(1 + 3 * width)
        for (top in 0 until rows step 4096) {
            currentCoroutineContext().ensureActive()
            check(current())
            val tile = strip(top, minOf(rows - top, 4096), pixelRatio)
            try {
                for (row in 0 until tile.height) {
                    if (row % 64 == 0) {
                        currentCoroutineContext().ensureActive()
                        check(current())
                    }
                    tile.getPixels(pixels, 0, width, 0, row, width, 1)
                    var i = 1
                    for (argb in pixels) {
                        line[i++] = (argb ushr 16).toByte()
                        line[i++] = (argb ushr 8).toByte()
                        line[i++] = argb.toByte()
                    }
                    deflater.write(line)
                }
            } finally {
                tile.recycle()
            }
        }
    }
    chunk("IEND", byteArrayOf())
    sink.flush()
}
