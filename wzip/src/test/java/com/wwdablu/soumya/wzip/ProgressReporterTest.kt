package com.wwdablu.soumya.wzip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressReporterTest {

    private var now = 0L
    private val reports = mutableListOf<WZipProgress>()
    private fun reporter(totalBytes: Long = 1000, totalEntries: Int = 2) =
        ProgressReporter(totalBytes, totalEntries, { reports += it }, intervalMs = 100, clock = { now })

    @Test
    fun throttlesToInterval() {
        val r = reporter()
        r.entryStarted("a")
        r.bytesProcessed(10)   // first report is immediate
        now = 50
        r.bytesProcessed(20)   // throttled
        now = 100
        r.bytesProcessed(30)   // interval elapsed
        assertEquals(listOf(10L, 30L), reports.map { it.bytesProcessed })
        assertEquals("a", reports.last().currentEntry)
    }

    @Test
    fun finishAlwaysReportsCompletion() {
        val r = reporter()
        r.bytesProcessed(400)
        r.entryFinished()
        r.entryFinished()
        r.finish()
        val last = reports.last()
        assertEquals(1000L, last.bytesProcessed)
        assertEquals(2, last.entriesProcessed)
        assertEquals(1f, last.fraction)
        assertNull(last.currentEntry)
    }

    @Test
    fun unknownTotalGivesNegativeFraction() {
        val r = reporter(totalBytes = -1, totalEntries = WZipProgress.UNKNOWN)
        r.bytesProcessed(5)
        r.finish()
        assertEquals(-1f, reports.last().fraction)
        assertEquals(5L, reports.last().bytesProcessed)
    }
}
