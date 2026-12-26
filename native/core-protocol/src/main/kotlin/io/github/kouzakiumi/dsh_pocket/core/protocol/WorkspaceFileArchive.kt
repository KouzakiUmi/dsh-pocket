package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.CRC32

data class WorkspaceFileArchive(val entries: List<WorkspaceArchiveEntry>, val stat: WorkspaceFileStat)
data class WorkspaceArchiveEntry(val path: String, val bytes: Long, val encrypted: Boolean)

private fun invalidZip(): Nothing = throw DshRemoteException("workspace-file/invalid-zip", "Invalid ZIP directory")
private fun ByteArray.view() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xffff
private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xffffffffL

/** Port of preview/zip_listing.dart. Decode names only. Never extract a path,
 * inflate an entry, or follow a symlink supplied by an archive. */
internal suspend fun readWorkspaceZip(
    size: Long,
    read: suspend (offset: Long, count: Int) -> ByteArray,
): List<WorkspaceArchiveEntry> {
    if (size < 22) invalidZip()
    val footerLength = minOf(size, 22L + 0xffff).toInt()
    val start = size - footerLength
    val tail = read(start, footerLength).view()
    val end = (footerLength - 22 downTo 0).firstOrNull {
        tail.getInt(it) == 0x06054b50 && it + 22 + tail.u16(it + 20) == footerLength
    } ?: invalidZip()
    if (tail.getInt(end + 4) != 0 || tail.u16(end + 8) != tail.u16(end + 10)) invalidZip()
    var count = tail.u16(end + 10).toLong()
    var length = tail.u32(end + 12)
    var offset = tail.u32(end + 16)
    if (count == 0xffffL || length == 0xffffffffL || offset == 0xffffffffL) {
        val locatorAt = start + end - 20
        if (locatorAt < 0) invalidZip()
        val locator = read(locatorAt, 20).view()
        if (locator.getInt(0) != 0x07064b50 || locator.getInt(4) != 0 || locator.getInt(16) != 1) invalidZip()
        val at = locator.getLong(8)
        if (at < 0 || at > locatorAt - 56) invalidZip()
        val record = read(at, 56).view()
        if (record.getInt(0) != 0x06064b50 || record.getLong(16) != 0L || record.getLong(24) != record.getLong(32)) invalidZip()
        count = record.getLong(32)
        length = record.getLong(40)
        offset = record.getLong(48)
    }
    if (count < 0 || length < 0 || offset < 0 || offset > start + end - length) invalidZip()
    if (count > 10_000 || length > 4 * 1024 * 1024) {
        throw DshRemoteException("workspace-file/too-large", "Oversized ZIP directory")
    }
    val raw = if (offset >= start) tail.array().copyOfRange((offset - start).toInt(), (offset - start + length).toInt())
        else read(offset, length.toInt())
    val data = raw.view()
    return buildList {
        var at = 0
        while (at + 46 <= raw.size && data.getInt(at) == 0x02014b50) {
            if (this.size >= count) invalidZip()
            val flags = data.u16(at + 8)
            var unpacked = data.u32(at + 24)
            val nameLength = data.u16(at + 28)
            val nameAt = at + 46
            val extraAt = nameAt + nameLength
            val extraEnd = extraAt + data.u16(at + 30)
            val next = extraEnd + data.u16(at + 32)
            if (next > raw.size || nameLength !in 1..4096) invalidZip()
            var unicode: String? = null
            var field = extraAt
            while (field + 4 <= extraEnd) {
                val tag = data.u16(field)
                val len = data.u16(field + 2)
                val body = field + 4
                if (body + len > extraEnd) invalidZip()
                if (tag == 1 && len >= 8 && unpacked == 0xffffffffL) {
                    unpacked = data.getLong(body)
                    if (unpacked < 0) invalidZip()
                }
                if (tag == 0x7075 && len in 6..4101 && raw[body].toInt() == 1) {
                    val checksum = CRC32().apply { update(raw, nameAt, nameLength) }.value
                    if (checksum == data.u32(body + 1)) unicode = raw.decodeToString(body + 5, body + len)
                }
                field = body + len
            }
            val name = unicode ?: try {
                raw.decodeToString(nameAt, extraAt, throwOnInvalidSequence = flags and 0x800 == 0)
            } catch (_: java.nio.charset.CharacterCodingException) {
                val fallback = if (Charset.isSupported("IBM437")) Charset.forName("IBM437") else Charsets.ISO_8859_1
                String(raw, nameAt, nameLength, fallback)
            }
            add(WorkspaceArchiveEntry(name.replace('\\', '/'), unpacked, flags and 1 != 0))
            at = next
        }
        if (this.size.toLong() != count) invalidZip()
    }
}
