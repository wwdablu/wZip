package com.wwdablu.soumya.wzip

import org.junit.Assert.assertEquals
import org.junit.Test

class UniqueNamesTest {

    @Test
    fun numbersBeforeTheExtension() {
        assertEquals("report (1).pdf", UniqueNames.next("report.pdf", false) { false })
        assertEquals("archive.tar (1).gz", UniqueNames.next("archive.tar.gz", false) { false })
    }

    @Test
    fun skipsTakenNames() {
        val taken = setOf("a (1).txt", "a (2).txt")
        assertEquals("a (3).txt", UniqueNames.next("a.txt", false) { it in taken })
    }

    @Test
    fun foldersAndDotFilesKeepTheirWholeName() {
        assertEquals("v1.2 (1)", UniqueNames.next("v1.2", true) { false })
        assertEquals(".profile (1)", UniqueNames.next(".profile", false) { false })
        assertEquals("README (1)", UniqueNames.next("README", false) { false })
    }
}
