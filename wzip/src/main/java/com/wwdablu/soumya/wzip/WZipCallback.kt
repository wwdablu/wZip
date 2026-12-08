package com.wwdablu.soumya.wzip

import androidx.documentfile.provider.DocumentFile

/**
 * Receives the state of a zip or unzip operation. By default every method is called on the main
 * thread; pass `deliverOnMainThread = false` to [WZip.zip] / [WZip.unzip] to receive them on the
 * worker thread instead.
 *
 * Exactly one of [onZipComplete] / [onUnzipComplete], [onError] or [onCancelled] is called at the
 * end of each operation.
 */
interface WZipCallback {

    enum class Mode {
        ZIP,
        UNZIP
    }

    fun onStart(worker: String, mode: Mode)

    fun onZipComplete(worker: String, zipFile: DocumentFile)

    fun onUnzipComplete(worker: String, extractedFolder: DocumentFile)

    fun onError(worker: String, e: Exception, mode: Mode)

    /** Called at most every 100 ms while the operation runs, and once at the end. Optional. */
    fun onProgress(worker: String, mode: Mode, progress: WZipProgress) {}

    /** Called after [WZipTask.cancel] stopped the operation and its partial output was removed. Optional. */
    fun onCancelled(worker: String, mode: Mode) {}
}
