package com.wwdablu.soumya.wzip

/**
 * Handle to a zip or unzip operation started with [WZip.zip] or [WZip.unzip].
 */
class WZipTask internal constructor(
    val workerIdentifier: String,
    val mode: WZipCallback.Mode
) {
    @Volatile
    private var cancelRequested = false

    @Volatile
    var isFinished: Boolean = false
        private set

    /** True once [cancel] has been called. */
    val isCancelled: Boolean
        get() = cancelRequested

    /**
     * Requests cancellation. The worker stops at the next buffer boundary, deletes the output it
     * created (the zip file, or the files and folders it created while extracting) and calls
     * [WZipCallback.onCancelled]. Has no effect once the task has finished.
     */
    fun cancel() {
        if (!isFinished) cancelRequested = true
    }

    internal fun markFinished() {
        isFinished = true
    }
}
