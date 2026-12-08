package com.wwdablu.soumya.wzip

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.security.InvalidParameterException
import java.util.concurrent.CancellationException

class WZip {

    companion object {

        /**
         * Zips files and folders on a new background thread. Folders are added recursively and
         * entries keep their paths relative to each item in [filesAndDirectories].
         *
         * @param filesAndDirectories Files and folders to zip
         * @param destinationFile Existing file the archive is written to (its contents are replaced)
         * @param workerIdentifier Identifier passed back in every callback; also names the thread
         * @param callback Receives start, progress, completion, error and cancellation
         * @param deliverOnMainThread Call [callback] on the main thread (default) or on the worker thread
         * @return A [WZipTask] that can cancel the operation
         */
        @JvmStatic
        @JvmOverloads
        fun zip(
            context: Context,
            filesAndDirectories: List<DocumentFile>,
            destinationFile: DocumentFile,
            workerIdentifier: String,
            callback: WZipCallback,
            deliverOnMainThread: Boolean = true
        ): WZipTask {
            val appContext = context.applicationContext
            val sources = filesAndDirectories.toList()
            return launch(appContext, workerIdentifier, WZipCallback.Mode.ZIP, callback, deliverOnMainThread,
                validate = { validateZip(sources, destinationFile) },
                work = { control -> ArchiveEngine.zip(appContext, sources, destinationFile, control) },
                onSuccess = { it.onZipComplete(workerIdentifier, destinationFile) })
        }

        /**
         * Extracts a zip archive on a new background thread, recreating its folder structure.
         * Existing files with the same path are overwritten. Entries whose paths are absolute or
         * contain `..` make the whole operation fail with a [java.util.zip.ZipException].
         *
         * @param zipFile Zip file to extract
         * @param destinationFolder Existing folder to extract into
         * @param workerIdentifier Identifier passed back in every callback; also names the thread
         * @param callback Receives start, progress, completion, error and cancellation
         * @param deliverOnMainThread Call [callback] on the main thread (default) or on the worker thread
         * @return A [WZipTask] that can cancel the operation
         */
        @JvmStatic
        @JvmOverloads
        fun unzip(
            context: Context,
            zipFile: DocumentFile,
            destinationFolder: DocumentFile,
            workerIdentifier: String,
            callback: WZipCallback,
            deliverOnMainThread: Boolean = true
        ): WZipTask {
            val appContext = context.applicationContext
            return launch(appContext, workerIdentifier, WZipCallback.Mode.UNZIP, callback, deliverOnMainThread,
                validate = { validateUnzip(zipFile, destinationFolder) },
                work = { control -> ArchiveEngine.unzip(appContext, zipFile, destinationFolder, control) },
                onSuccess = { it.onUnzipComplete(workerIdentifier, destinationFolder) })
        }

        /**
         * Suspending version of [zip]. Runs on [Dispatchers.IO] and returns [destinationFile].
         * Cancelling the coroutine stops the operation and deletes the partial archive.
         *
         * @param onProgress Called on the IO thread at most every 100 ms
         * @throws InvalidParameterException if the inputs are invalid
         */
        suspend fun zipAwait(
            context: Context,
            filesAndDirectories: List<DocumentFile>,
            destinationFile: DocumentFile,
            onProgress: ((WZipProgress) -> Unit)? = null
        ): DocumentFile {
            val sources = filesAndDirectories.toList()
            validateZip(sources, destinationFile)?.let { throw it }
            val appContext = context.applicationContext
            return withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                ArchiveEngine.zip(appContext, sources, destinationFile,
                    OperationControl({ !job.isActive }, onProgress ?: {}))
                destinationFile
            }
        }

        /**
         * Suspending version of [unzip]. Runs on [Dispatchers.IO] and returns [destinationFolder].
         * Cancelling the coroutine stops the operation and deletes what it had extracted.
         *
         * @param onProgress Called on the IO thread at most every 100 ms
         * @throws InvalidParameterException if the inputs are invalid
         */
        suspend fun unzipAwait(
            context: Context,
            zipFile: DocumentFile,
            destinationFolder: DocumentFile,
            onProgress: ((WZipProgress) -> Unit)? = null
        ): DocumentFile {
            validateUnzip(zipFile, destinationFolder)?.let { throw it }
            val appContext = context.applicationContext
            return withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                ArchiveEngine.unzip(appContext, zipFile, destinationFolder,
                    OperationControl({ !job.isActive }, onProgress ?: {}))
                destinationFolder
            }
        }

        private fun validateZip(sources: List<DocumentFile>, destination: DocumentFile): Exception? = when {
            sources.isEmpty() -> InvalidParameterException("No files or folders to zip")
            !destination.exists() || !destination.isFile ->
                InvalidParameterException("Destination must be an existing file: ${destination.uri}")
            else -> null
        }

        private fun validateUnzip(zipFile: DocumentFile, destination: DocumentFile): Exception? = when {
            !zipFile.exists() || !zipFile.isFile ->
                InvalidParameterException("Zip file must be an existing file: ${zipFile.uri}")
            !destination.exists() || !destination.isDirectory || destination.isVirtual ->
                InvalidParameterException("Destination must be an existing folder: ${destination.uri}")
            else -> null
        }

        private fun launch(
            appContext: Context,
            workerIdentifier: String,
            mode: WZipCallback.Mode,
            callback: WZipCallback,
            deliverOnMainThread: Boolean,
            validate: () -> Exception?,
            work: (OperationControl) -> Unit,
            onSuccess: (WZipCallback) -> Unit
        ): WZipTask {
            val dispatcher = DispatchingCallback(callback, if (deliverOnMainThread) appContext.mainExecutor else null)
            val task = WZipTask(workerIdentifier, mode)

            validate()?.let {
                task.markFinished()
                dispatcher.onError(workerIdentifier, it, mode)
                return task
            }

            Thread({
                dispatcher.onStart(workerIdentifier, mode)
                val control = OperationControl(
                    isCancelled = { task.isCancelled },
                    onProgress = { dispatcher.onProgress(workerIdentifier, mode, it) }
                )
                val succeeded = try {
                    work(control)
                    true
                } catch (e: CancellationException) {
                    task.markFinished()
                    dispatcher.onCancelled(workerIdentifier, mode)
                    false
                } catch (e: Exception) {
                    task.markFinished()
                    if (task.isCancelled) dispatcher.onCancelled(workerIdentifier, mode)
                    else dispatcher.onError(workerIdentifier, e, mode)
                    false
                }
                if (succeeded) {
                    task.markFinished()
                    onSuccess(dispatcher)
                }
            }, "wZip-$workerIdentifier").start()

            return task
        }
    }
}
