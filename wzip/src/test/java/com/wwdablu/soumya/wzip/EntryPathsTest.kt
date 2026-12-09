package com.wwdablu.soumya.wzip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.zip.ZipException

class EntryPathsTest {

    @Test
    fun plainAndNestedNames() {
        assertEquals(listOf("a.txt"), EntryPaths.sanitize("a.txt"))
        assertEquals(listOf("dir", "sub", "b.txt"), EntryPaths.sanitize("dir/sub/b.txt"))
        assertEquals(listOf("dir"), EntryPaths.sanitize("dir/"))
    }

    @Test
    fun normalisesSeparatorsAndDotSegments() {
        assertEquals(listOf("dir", "b.txt"), EntryPaths.sanitize("dir\\b.txt"))
        assertEquals(listOf("dir", "b.txt"), EntryPaths.sanitize("./dir//./b.txt"))
        assertEquals(listOf("..name", "x"), EntryPaths.sanitize("..name/x"))
    }

    @Test
    fun rejectsTraversalAndAbsolutePaths() {
        listOf(
            "../evil.txt",
            "dir/../../evil.txt",
            "dir\\..\\evil.txt",
            "/etc/passwd",
            "\\server\\share",
            "C:/Windows/evil.dll",
            "c:evil",
            "bad\u0000name"
        ).forEach { name ->
            assertThrows(name, ZipException::class.java) { EntryPaths.sanitize(name) }
        }
    }
}
