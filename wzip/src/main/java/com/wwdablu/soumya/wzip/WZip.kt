package com.wwdablu.soumya.wzip

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.InvalidParameterException
import java.util.concurrent.CancellationException

class WZip {

    companion object {

        // ------------------------------------------------------------ zip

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
        ): WZipTask = zip(
            context, filesAndDirectories.map { WZipSource.of(it) }, WZipTarget.of(destinationFile),
            workerIdentifier, callback, WZipOptions.DEFAULT, deliverOnMainThread
        )

        /**
         * Zips files, folders and streams on a new background thread. Folders are added
         * recursively and entries keep their paths relative to each source.
         *
         * @param sources What to zip: documents, files, `Uri`s or named streams
         * @param target Where the archive is written: a document, file, `Uri` or stream
         * @param workerIdentifier Identifier passed back in every callback; also names the thread
         * @param callback Receives start, progress, completion, error and cancellation. Completion
         * is reported through [WZipCallback.onZipComplete] with the [target].
         * @param options Compression method and level, archive comment, timestamps, charset
         * @param deliverOnMainThread Call [callback] on the main thread (default) or on the worker thread
         * @return A [WZipTask] that can cancel the operation
         */
        @JvmStatic
        @JvmOverloads
        fun zip(
            context: Context,
            sources: List<WZipSource>,
            target: WZipTarget,
            workerIdentifier: String,
            callback: WZipCallback,
            options: WZipOptions = WZipOptions.DEFAULT,
            deliverOnMainThread: Boolean = true
        ): WZipTask {
            val appContext = context.applicationContext
            val sourceList = sources.toList()
            return launch(appContext, workerIdentifier, WZipCallback.Mode.ZIP, callback, deliverOnMainThread,
                prepare = { Resolver.prepareZip(appContext, sourceList, target, options) },
                work = { _, control -> ArchiveEngine.zip(appContext, sourceList, target, options, control) },
                onSuccess = { it.onZipComplete(workerIdentifier, target) })
        }

        // ------------------------------------------------------------ unzip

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
        ): WZipTask = unzip(
            context, WZipSource.of(zipFile), WZipTarget.of(destinationFolder),
            workerIdentifier, callback, WZipOptions.DEFAULT, deliverOnMainThread
        )

        /**
         * Extracts a zip archive on a new background thread, recreating its folder structure.
         * Entries whose paths are absolute or contain `..` make the operation fail with a
         * [java.util.zip.ZipException].
         *
         * @param source The archive: a document, file, `Uri` or stream
         * @param destination The folder to extract into: a document, file or tree `Uri`
         * @param workerIdentifier Identifier passed back in every callback; also names the thread
         * @param callback Receives start, progress, completion, error and cancellation
         * @param options Conflict policy, entry filter, timestamps, charset
         * @param deliverOnMainThread Call [callback] on the main thread (default) or on the worker thread
         * @return A [WZipTask] that can cancel the operation
         */
        @JvmStatic
        @JvmOverloads
        fun unzip(
            context: Context,
            source: WZipSource,
            destination: WZipTarget,
            workerIdentifier: String,
            callback: WZipCallback,
            options: WZipOptions = WZipOptions.DEFAULT,
            deliverOnMainThread: Boolean = true
        ): WZipTask {
            val appContext = context.applicationContext
            return launch(appContext, workerIdentifier, WZipCallback.Mode.UNZIP, callback, deliverOnMainThread,
                prepare = { Resolver.prepareUnzip(appContext, source, destination) },
                work = { folder, control -> ArchiveEngine.unzip(appContext, source, folder, options, control) },
                onSuccess = { it.onUnzipComplete(workerIdentifier, destination.documentFile!!) })
        }

        // ------------------------------------------------------------ list

        /**
         * Reads the entries and comment of an archive without extracting it. Blocks: call it from
         * a background thread, or use [listAwait].
         *
         * Files and file-backed documents are read through their central directory. Streams, and
         * providers that can't give random access, are scanned from start to end instead, and
         * the archive comment and entry comments are not available then.
         *
         * @param options Only [WZipOptions.charset] is used
         * @throws InvalidParameterException if the source is not an existing file
         * @throws IOException if the archive can't be read
         */
        @JvmStatic
        @JvmOverloads
        @Throws(IOException::class)
        fun list(
            context: Context,
            source: WZipSource,
            options: WZipOptions = WZipOptions.DEFAULT
        ): WZipArchive {
            Resolver.checkArchiveSource(source)
            return ArchiveEngine.list(context.applicationContext, source, options.charset)
        }

        // ------------------------------------------------------------ coroutines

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
            zipAwait(context, filesAndDirectories.map { WZipSource.of(it) }, WZipTarget.of(destinationFile),
                WZipOptions.DEFAULT, onProgress)
            return destinationFile
        }

        /**
         * Suspending version of [zip] for any sources and target. Runs on [Dispatchers.IO].
         * Cancelling the coroutine stops the operation and deletes the partial archive.
         *
         * @param onProgress Called on the IO thread at most every 100 ms
         * @throws InvalidParameterException if the inputs are invalid
         */
        suspend fun zipAwait(
            context: Context,
            sources: List<WZipSource>,
            target: WZipTarget,
            options: WZipOptions = WZipOptions.DEFAULT,
            onProgress: ((WZipProgress) -> Unit)? = null
        ) {
            val appContext = context.applicationContext
            val sourceList = sources.toList()
            Resolver.prepareZip(appContext, sourceList, target, options)
            withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                ArchiveEngine.zip(appContext, sourceList, target, options,
                    OperationControl({ !job.isActive }, onProgress ?: {}))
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
        ): DocumentFile =
            unzipAwait(context, WZipSource.of(zipFile), WZipTarget.of(destinationFolder), WZipOptions.DEFAULT, onProgress)

        /**
         * Suspending version of [unzip] for any source and destination. Runs on [Dispatchers.IO]
         * and returns the extraction folder. Cancelling the coroutine stops the operation and
         * deletes what it had extracted.
         *
         * @param onProgress Called on the IO thread at most every 100 ms
         * @throws InvalidParameterException if the inputs are invalid
         */
        suspend fun unzipAwait(
            context: Context,
            source: WZipSource,
            destination: WZipTarget,
            options: WZipOptions = WZipOptions.DEFAULT,
            onProgress: ((WZipProgress) -> Unit)? = null
        ): DocumentFile {
            val appContext = context.applicationContext
            val folder = Resolver.prepareUnzip(appContext, source, destination)
            return withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                ArchiveEngine.unzip(appContext, source, folder, options,
                    OperationControl({ !job.isActive }, onProgress ?: {}))
                folder
            }
        }

        /** Suspending version of [list]. Runs on [Dispatchers.IO]. */
        suspend fun listAwait(
            context: Context,
            source: WZipSource,
            options: WZipOptions = WZipOptions.DEFAULT
        ): WZipArchive = withContext(Dispatchers.IO) { list(context, source, options) }

        // ------------------------------------------------------------ threading

        private fun <T> launch(
            appContext: Context,
            workerIdentifier: String,
            mode: WZipCallback.Mode,
            callback: WZipCallback,
            deliverOnMainThread: Boolean,
            prepare: () -> T,
            work: (T, OperationControl) -> Unit,
            onSuccess: (WZipCallback) -> Unit
        ): WZipTask {
            val dispatcher = DispatchingCallback(callback, if (deliverOnMainThread) appContext.mainExecutor else null)
            val task = WZipTask(workerIdentifier, mode)

            val prepared = try {
                prepare()
            } catch (e: InvalidParameterException) {
                task.markFinished()
                dispatcher.onError(workerIdentifier, e, mode)
                return task
            }

            Thread({
                dispatcher.onStart(workerIdentifier, mode)
                val control = OperationControl(
                    isCancelled = { task.isCancelled },
                    onProgress = { dispatcher.onProgress(workerIdentifier, mode, it) }
                )
                val succeeded = try {
                    work(prepared, control)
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
