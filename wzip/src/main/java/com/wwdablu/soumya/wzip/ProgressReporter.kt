package com.wwdablu.soumya.wzip

/**
 * Collects progress and forwards it to [sink] at most once per [intervalMs], plus a final report.
 */
internal class ProgressReporter(
    private val totalBytes: Long,
    private val totalEntries: Int,
    private val sink: (WZipProgress) -> Unit,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private var bytes = 0L
    private var entries = 0
    private var current: String? = null
    private var lastEmit: Long? = null

    fun entryStarted(name: String) {
        current = name
    }

    fun bytesProcessed(processed: Long) {
        bytes = processed
        maybeEmit(force = false)
    }

    fun entryFinished() {
        entries++
        maybeEmit(force = false)
    }

    fun finish() {
        if (totalBytes > 0) bytes = totalBytes
        current = null
        maybeEmit(force = true)
    }

    private fun maybeEmit(force: Boolean) {
        val now = clock()
        val last = lastEmit
        if (force || last == null || now - last >= intervalMs) {
            lastEmit = now
            sink(WZipProgress(bytes, totalBytes, entries, totalEntries, current))
        }
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 100L
    }
}
