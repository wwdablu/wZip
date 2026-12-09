package com.wwdablu.soumya.wzip

/**
 * Progress snapshot of a running zip or unzip operation.
 *
 * - Zip: [bytesProcessed] / [totalBytes] count the uncompressed bytes read from the source files,
 *   and [totalEntries] is the number of file and folder entries that will be written.
 * - Unzip: [bytesProcessed] / [totalBytes] count the bytes read from the archive itself, because the
 *   uncompressed size is not known in advance. [totalEntries] is [UNKNOWN].
 *
 * Any total that can't be determined is [UNKNOWN].
 */
data class WZipProgress(
    val bytesProcessed: Long,
    val totalBytes: Long,
    val entriesProcessed: Int,
    val totalEntries: Int,
    val currentEntry: String?
) {
    /** Completion as 0.0–1.0, or -1 when [totalBytes] is unknown. */
    val fraction: Float
        get() = if (totalBytes > 0) (bytesProcessed.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else -1f

    companion object {
        const val UNKNOWN = -1
    }
}
