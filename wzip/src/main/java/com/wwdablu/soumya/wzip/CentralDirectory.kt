package com.wwdablu.soumya.wzip

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.zip.ZipException

/**
 * Reads a zip's central directory through a seekable channel, so an archive can be listed
 * without reading its data. Works for plain files and for file descriptors from a content
 * provider. Zip64 archives are rejected with [Zip64Exception].
 */
internal object CentralDirectory {

    class Zip64Exception : ZipException("Zip64 archives are not supported")

    private const val EOCD_SIGNATURE = 0x06054b50
    private const val CEN_SIGNATURE = 0x02014b50
    private const val EOCD_SIZE = 22
    private const val CEN_SIZE = 46
    private const val MAX_COMMENT = 0xFFFF
    private const val FLAG_UTF8 = 0x800
    private const val EXTENDED_TIMESTAMP = 0x5455

    fun read(channel: FileChannel, charset: Charset): WZipArchive {
        val size = channel.size()
        if (size < EOCD_SIZE) throw ZipException("Not a zip file: too short")

        // The end record sits in the last 22 bytes plus an optional comment of up to 64 KiB.
        val tailLength = minOf(size, (EOCD_SIZE + MAX_COMMENT).toLong()).toInt()
        val tail = readAt(channel, size - tailLength, tailLength)
        val eocd = (tailLength - EOCD_SIZE downTo 0).firstOrNull { i ->
            tail.getInt(i) == EOCD_SIGNATURE && i + EOCD_SIZE + u16(tail, i + 20) <= tailLength
        } ?: throw ZipException("Not a zip file: end of central directory not found")

        val entryCount = u16(tail, eocd + 10)
        val directorySize = u32(tail, eocd + 12)
        val directoryOffset = u32(tail, eocd + 16)
        if (entryCount == 0xFFFF || directorySize == 0xFFFFFFFFL || directoryOffset == 0xFFFFFFFFL) {
            throw Zip64Exception()
        }
        if (directoryOffset + directorySize > size) throw ZipException("Central directory is outside the file")
        val comment = text(tail, eocd + EOCD_SIZE, u16(tail, eocd + 20), charset)

        val directory = readAt(channel, directoryOffset, directorySize.toInt())
        val entries = ArrayList<WZipEntry>(entryCount)
        var p = 0
        repeat(entryCount) {
            if (p + CEN_SIZE > directory.limit() || directory.getInt(p) != CEN_SIGNATURE) {
                throw ZipException("Corrupt central directory at entry ${entries.size}")
            }
            val flags = u16(directory, p + 8)
            val method = u16(directory, p + 10)
            val dosTime = u32(directory, p + 12)
            val crc = u32(directory, p + 16)
            val compressedSize = u32(directory, p + 20)
            val uncompressedSize = u32(directory, p + 24)
            val nameLength = u16(directory, p + 28)
            val extraLength = u16(directory, p + 30)
            val commentLength = u16(directory, p + 32)
            val end = p + CEN_SIZE + nameLength + extraLength + commentLength
            if (end > directory.limit()) throw ZipException("Corrupt central directory at entry ${entries.size}")

            val entryCharset = if (flags and FLAG_UTF8 != 0) Charsets.UTF_8 else charset
            val name = text(directory, p + CEN_SIZE, nameLength, entryCharset) ?: ""
            val extraStart = p + CEN_SIZE + nameLength
            val time = extendedTime(directory, extraStart, extraLength) ?: dosToMillis(dosTime)

            entries += WZipEntry(
                name = name,
                isDirectory = name.endsWith("/"),
                size = uncompressedSize,
                compressedSize = compressedSize,
                crc = crc,
                lastModified = time,
                comment = text(directory, extraStart + extraLength, commentLength, entryCharset),
                method = when (method) {
                    0 -> WZipOptions.CompressionMethod.STORED
                    8 -> WZipOptions.CompressionMethod.DEFLATED
                    else -> null
                }
            )
            p = end
        }
        return WZipArchive(entries, comment)
    }

    private fun readAt(channel: FileChannel, position: Long, length: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
        var offset = position
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, offset)
            if (read < 0) throw ZipException("Unexpected end of file")
            offset += read
        }
        buffer.flip()
        return buffer
    }

    private fun u16(b: ByteBuffer, i: Int) = b.getShort(i).toInt() and 0xFFFF

    private fun u32(b: ByteBuffer, i: Int) = b.getInt(i).toLong() and 0xFFFFFFFFL

    private fun text(b: ByteBuffer, start: Int, length: Int, charset: Charset): String? {
        if (length == 0) return null
        val bytes = ByteArray(length)
        b.duplicate().apply { position(start) }.get(bytes)
        return String(bytes, charset)
    }

    /** The UTC modification time from an "extended timestamp" extra field, if there is one. */
    private fun extendedTime(b: ByteBuffer, start: Int, length: Int): Long? {
        var p = start
        val end = start + length
        while (p + 4 <= end) {
            val id = u16(b, p)
            val size = u16(b, p + 2)
            if (id == EXTENDED_TIMESTAMP && size >= 5 && p + 4 + size <= end && (b.get(p + 4).toInt() and 1) != 0) {
                return u32(b, p + 5) * 1000
            }
            p += 4 + size
        }
        return null
    }

    /** MS-DOS date/time, stored in local time like `java.util.zip.ZipEntry` reads it. */
    private fun dosToMillis(dos: Long): Long {
        val date = (dos shr 16).toInt()
        val time = (dos and 0xFFFF).toInt()
        if (date == 0) return -1
        return GregorianCalendar(
            ((date shr 9) and 0x7F) + 1980,
            ((date shr 5) and 0x0F) - 1,
            date and 0x1F,
            (time shr 11) and 0x1F,
            (time shr 5) and 0x3F,
            (time and 0x1F) * 2
        ).apply { set(Calendar.MILLISECOND, 0) }.timeInMillis
    }
}
