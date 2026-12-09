package com.wwdablu.soumya.wzip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WZipOptionsTest {

    private fun entry(name: String) = WZipEntry(name, name.endsWith("/"), -1, -1, -1, -1, null, null)

    @Test
    fun defaults() {
        val o = WZipOptions.DEFAULT
        assertEquals(WZipOptions.CompressionMethod.DEFLATED, o.compressionMethod)
        assertEquals(6, o.compressionLevel)
        assertEquals(WZipOptions.ConflictPolicy.OVERWRITE, o.conflictPolicy)
        assertEquals(Charsets.UTF_8, o.charset)
        assertNull(o.archiveComment)
        assertTrue(o.preserveTimestamps)
        assertNull(o.entryFilter)
    }

    @Test
    fun compressionLevelIsValidated() {
        WZipOptions.Builder().compressionLevel(0).compressionLevel(9)
        assertThrows(IllegalArgumentException::class.java) { WZipOptions.Builder().compressionLevel(-1) }
        assertThrows(IllegalArgumentException::class.java) { WZipOptions.Builder().compressionLevel(10) }
    }

    @Test
    fun newBuilderCopiesEverySetting() {
        val original = WZipOptions.Builder()
            .compressionMethod(WZipOptions.CompressionMethod.STORED)
            .compressionLevel(1)
            .conflictPolicy(WZipOptions.ConflictPolicy.RENAME)
            .charset(Charsets.ISO_8859_1)
            .archiveComment("hi")
            .preserveTimestamps(false)
            .extractOnly(listOf("a"))
            .build()
        val copy = original.newBuilder().build()
        assertEquals(original.compressionMethod, copy.compressionMethod)
        assertEquals(original.compressionLevel, copy.compressionLevel)
        assertEquals(original.conflictPolicy, copy.conflictPolicy)
        assertEquals(original.charset, copy.charset)
        assertEquals(original.archiveComment, copy.archiveComment)
        assertEquals(original.preserveTimestamps, copy.preserveTimestamps)
        assertTrue(original.entryFilter === copy.entryFilter)
    }

    @Test
    fun extractOnlyMatchesNamesAndFolderPrefixes() {
        val filter = WZipOptions.Builder().extractOnly(listOf("a.txt", "docs/")).build().entryFilter!!
        assertTrue(filter.accept(entry("a.txt")))
        assertTrue(filter.accept(entry("docs/")))
        assertTrue(filter.accept(entry("docs/x/y.txt")))
        assertFalse(filter.accept(entry("b.txt")))
        assertFalse(filter.accept(entry("dir/a.txt")))
        assertFalse(filter.accept(entry("docs2/z.txt")))
    }
}
