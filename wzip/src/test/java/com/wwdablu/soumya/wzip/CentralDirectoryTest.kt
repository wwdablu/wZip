package com.wwdablu.soumya.wzip

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.Charset
import java.nio.file.attribute.FileTime
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class CentralDirectoryTest {

    private val file: File = File.createTempFile("wzip-cd", ".zip")

    @After
    fun tearDown() {
        file.delete()
    }

    private fun read(charset: Charset = Charsets.UTF_8) =
        FileInputStream(file).use { CentralDirectory.read(it.channel, charset) }

    @Test
    fun matchesJavaZipFile() {
        val stored = "stored bytes".toByteArray()
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.setComment("archive comment")
            zos.putNextEntry(ZipEntry("dir/").apply { time = 1_500_000_000_000L })
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("dir/deflated.txt").apply { comment = "entry comment"; time = 1_600_000_000_000L })
            zos.write("hello hello hello hello".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("stored.bin").apply {
                method = ZipEntry.STORED
                size = stored.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(stored) }.value
            })
            zos.write(stored)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("ünïcödé/名前.txt").apply { lastModifiedTime = FileTime.fromMillis(1_700_000_000_000L) })
            zos.write(1)
            zos.closeEntry()
        }

        val ours = read()
        val expected = ZipFile(file).use { zip ->
            assertEquals(zip.comment, ours.comment)
            zip.entries().toList().map { it.toWZipEntry() }
        }
        assertEquals("archive comment", ours.comment)
        assertEquals(expected, ours.entries)
        // Extended timestamps are read at full-second precision.
        assertEquals(1_700_000_000_000L, ours.entries.last().lastModified)
    }

    @Test
    fun usesCharsetForNamesNotFlaggedUtf8() {
        val latin1 = Charsets.ISO_8859_1
        ZipOutputStream(FileOutputStream(file), latin1).use { zos ->
            zos.putNextEntry(ZipEntry("café.txt"))
            zos.closeEntry()
        }
        assertEquals("café.txt", read(latin1).entries.single().name)
        assertEquals(ZipFile(file, latin1).use { it.entries().nextElement().name }, read(latin1).entries.single().name)
    }

    @Test
    fun emptyArchive() {
        ZipOutputStream(FileOutputStream(file)).use { it.setComment("only a comment") }
        val archive = read()
        assertEquals(emptyList<WZipEntry>(), archive.entries)
        assertEquals("only a comment", archive.comment)
    }

    @Test
    fun noCommentIsNull() {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry("a")); zos.closeEntry()
        }
        assertNull(read().comment)
        assertNull(read().entries.single().comment)
    }

    @Test
    fun rejectsNonZipAndZip64() {
        file.writeText("definitely not a zip file, but long enough to search")
        assertThrows(ZipException::class.java) { read() }

        // An end record whose entry count says "see Zip64".
        val eocd = ByteArray(22).apply {
            byteArrayOf(0x50, 0x4b, 0x05, 0x06).copyInto(this)
            this[10] = 0xFF.toByte(); this[11] = 0xFF.toByte()
        }
        file.writeBytes(eocd)
        assertThrows(CentralDirectory.Zip64Exception::class.java) { read() }
    }
}
