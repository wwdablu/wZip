package com.wwdablu.soumya.wzip

import androidx.documentfile.provider.DocumentFile
import java.util.concurrent.Executor

/** Forwards callbacks through [executor], or directly on the calling thread when it is null. */
internal class DispatchingCallback(
    private val target: WZipCallback,
    private val executor: Executor?
) : WZipCallback {

    private fun post(block: () -> Unit) {
        val exec = executor
        if (exec == null) block() else exec.execute(block)
    }

    override fun onStart(worker: String, mode: WZipCallback.Mode) =
        post { target.onStart(worker, mode) }

    override fun onZipComplete(worker: String, zipFile: DocumentFile) =
        post { target.onZipComplete(worker, zipFile) }

    override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) =
        post { target.onUnzipComplete(worker, extractedFolder) }

    override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) =
        post { target.onError(worker, e, mode) }

    override fun onProgress(worker: String, mode: WZipCallback.Mode, progress: WZipProgress) =
        post { target.onProgress(worker, mode, progress) }

    override fun onCancelled(worker: String, mode: WZipCallback.Mode) =
        post { target.onCancelled(worker, mode) }
}
