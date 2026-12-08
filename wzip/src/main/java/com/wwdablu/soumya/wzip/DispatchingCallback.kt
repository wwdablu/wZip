package com.wwdablu.soumya.wzip

import androidx.documentfile.provider.DocumentFile
import java.util.concurrent.Executor

/** Forwards callbacks through [executor], or directly on the calling thread when it is null. */
internal class DispatchingCallback(
    private val delegate: WZipCallback,
    private val executor: Executor?
) : WZipCallback {

    private fun post(block: () -> Unit) {
        val exec = executor
        if (exec == null) block() else exec.execute(block)
    }

    override fun onStart(worker: String, mode: WZipCallback.Mode) =
        post { delegate.onStart(worker, mode) }

    override fun onZipComplete(worker: String, zipFile: DocumentFile) =
        post { delegate.onZipComplete(worker, zipFile) }

    override fun onZipComplete(worker: String, target: WZipTarget) =
        post { delegate.onZipComplete(worker, target) }

    override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) =
        post { delegate.onUnzipComplete(worker, extractedFolder) }

    override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) =
        post { delegate.onError(worker, e, mode) }

    override fun onProgress(worker: String, mode: WZipCallback.Mode, progress: WZipProgress) =
        post { delegate.onProgress(worker, mode, progress) }

    override fun onCancelled(worker: String, mode: WZipCallback.Mode) =
        post { delegate.onCancelled(worker, mode) }
}
