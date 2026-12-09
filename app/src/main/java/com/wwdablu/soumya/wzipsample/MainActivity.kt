package com.wwdablu.soumya.wzipsample

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.widget.Button
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import com.wwdablu.soumya.wzip.WZip
import com.wwdablu.soumya.wzip.WZipCallback
import com.wwdablu.soumya.wzip.WZipOptions
import com.wwdablu.soumya.wzip.WZipProgress
import com.wwdablu.soumya.wzip.WZipSource
import com.wwdablu.soumya.wzip.WZipTarget
import com.wwdablu.soumya.wzip.WZipTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.random.Random

/**
 * Shows the wZip 2.0 API, one button per feature:
 *
 * 1. `zip` / `unzip` with callbacks, `File` sources and targets, `WZipOptions` (level, comment),
 *    progress and cancellation.
 * 2. `listAwait`: entries and comment without extracting.
 * 3. `unzipAwait` with `extractOnly` and `ConflictPolicy.RENAME`.
 * 4. Stream sources and an `OutputStream` target, kept in memory.
 * 5. Unzip into a folder picked with the Storage Access Framework (`content://` tree `Uri`).
 *
 * Files live in Documents/wZipSample (see [documentsDir]).
 */
class MainActivity : AppCompatActivity(), WZipCallback {

    private val scope = MainScope()
    private var currentTask: WZipTask? = null
    private var currentJob: Job? = null

    private lateinit var output: TextView
    private lateinit var progressBar: ProgressBar

    private val workDir: File by lazy { File(documentsDir(), "wZipSample").apply { mkdirs() } }
    private val sourceDir get() = File(workDir, "msdir")
    private val archiveFile get() = File(workDir, "wzip_test.zip")

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) unzipIntoPickedFolder(uri) else log("No folder picked")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        output = findViewById(R.id.tv_output)
        progressBar = findViewById(R.id.progress)

        findViewById<Button>(R.id.btn_zip_unzip).setOnClickListener { zipThenUnzip() }
        findViewById<Button>(R.id.btn_list).setOnClickListener { listArchive() }
        findViewById<Button>(R.id.btn_extract_only).setOnClickListener { extractOnlyInner() }
        findViewById<Button>(R.id.btn_streams).setOnClickListener { zipStreams() }
        findViewById<Button>(R.id.btn_pick_folder).setOnClickListener {
            if (archiveFile.exists()) pickFolder.launch(null) else log("Run demo 1 first to create ${archiveFile.name}")
        }
        findViewById<Button>(R.id.btn_cancel).setOnClickListener { cancelCurrent() }

        log("Working folder: ${workDir.absolutePath}")
    }

    override fun onDestroy() {
        cancelCurrent()
        scope.cancel()
        super.onDestroy()
    }

    private fun cancelCurrent() {
        currentTask?.takeUnless { it.isFinished }?.let { log("Cancelling ${it.workerIdentifier}"); it.cancel() }
        currentJob?.takeIf { it.isActive }?.let { log("Cancelling coroutine"); it.cancel() }
    }

    // ------------------------------------------------------------------ 1. callbacks

    private fun zipThenUnzip() {
        createSampleFiles()
        val options = WZipOptions.Builder()
            .compressionMethod(WZipOptions.CompressionMethod.DEFLATED)
            .compressionLevel(9)
            .archiveComment("Created by the wZip sample")
            .build()

        log("\n[1] Zipping ${sourceDir.name}/ into ${archiveFile.name} (level 9)")
        // The 1.x form, WZip.zip(context, listOf(documentFile), zipDocumentFile, id, callback), still works.
        currentTask = WZip.zip(this, listOf(WZipSource.of(sourceDir)), WZipTarget.of(archiveFile),
            WORKER_ZIP, this, options)
    }

    override fun onStart(worker: String, mode: WZipCallback.Mode) {
        log("$worker: ${mode.name} started")
    }

    override fun onProgress(worker: String, mode: WZipCallback.Mode, progress: WZipProgress) {
        showProgress(progress)
    }

    override fun onZipComplete(worker: String, zipFile: DocumentFile) {
        log("$worker: created ${zipFile.name} (${zipFile.length()} bytes)")

        val destination = File(workDir, "msdir_extracted")
        log("[1] Extracting into ${destination.name}/ (overwrites existing files)")
        currentTask = WZip.unzip(this, WZipSource.of(archiveFile), WZipTarget.of(destination),
            WORKER_UNZIP, this, WZipOptions.Builder().conflictPolicy(WZipOptions.ConflictPolicy.OVERWRITE).build())
    }

    override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) {
        log("$worker: extracted into ${extractedFolder.name}")
        logTree(extractedFolder)
    }

    override fun onCancelled(worker: String, mode: WZipCallback.Mode) {
        log("$worker: ${mode.name} cancelled, partial output deleted")
        progressBar.progress = 0
    }

    override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) {
        Log.e(TAG, "$worker failed during ${mode.name}", e)
        log("$worker: ${mode.name} failed: ${e.message}")
    }

    // ------------------------------------------------------------------ 2. list

    private fun listArchive() = runJob("[2] List") {
        val archive = WZip.listAwait(this, WZipSource.of(archiveFile))
        log("${archiveFile.name}: ${archive.entries.size} entries, comment: ${archive.comment}")
        val dates = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        archive.entries.forEach { e ->
            if (e.isDirectory) log("  ${e.name}")
            else log("  ${e.name}  ${e.size} -> ${e.compressedSize} bytes  ${dates.format(Date(e.lastModified))}")
        }
    }

    // ------------------------------------------------------------------ 3. selective + coroutines

    private fun extractOnlyInner() = runJob("[3] Extract only msdir/inner/") {
        val destination = File(workDir, "inner_only")
        val options = WZipOptions.Builder()
            .extractOnly(listOf("msdir/inner/"))                  // a trailing "/" selects a folder
            .conflictPolicy(WZipOptions.ConflictPolicy.RENAME)    // run it twice to get "name (1).ext"
            .build()
        val folder = WZip.unzipAwait(this, WZipSource.of(archiveFile), WZipTarget.of(destination), options) {
            runOnUiThread { showProgress(it) }                    // called on the IO thread
        }
        logTree(folder)
    }

    // ------------------------------------------------------------------ 4. streams

    private fun zipStreams() = runJob("[4] Streams") {
        val zipped = ByteArrayOutputStream()
        val sources = listOf(
            // Reusable: wZip calls the opener whenever it needs the data.
            WZipSource.of("hello.txt") { "Hello from a stream opener".byteInputStream() },
            // Single use: read once, and never closed by wZip.
            WZipSource.of(ByteArrayInputStream("Read once".toByteArray()), "notes/once.txt")
        )
        WZip.zipAwait(this, sources, WZipTarget.of(zipped))
        log("Zipped ${sources.size} streams into ${zipped.size()} bytes in memory")

        // Lists the in-memory archive by scanning it; comments aren't available for streams.
        val archive = WZip.listAwait(this, WZipSource.of(ByteArrayInputStream(zipped.toByteArray())))
        archive.entries.forEach { log("  ${it.name}  ${it.size} bytes") }
    }

    // ------------------------------------------------------------------ 5. Storage Access Framework

    private fun unzipIntoPickedFolder(treeUri: Uri) {
        log("\n[5] Extracting ${archiveFile.name} into the picked folder (renames on conflict)")
        currentTask = WZip.unzip(this, WZipSource.of(archiveFile), WZipTarget.of(treeUri), WORKER_PICKED, this,
            WZipOptions.Builder().conflictPolicy(WZipOptions.ConflictPolicy.RENAME).build())
    }

    // ------------------------------------------------------------------ helpers

    private fun runJob(title: String, block: suspend () -> Unit) {
        currentJob?.cancel()
        log("\n$title")
        currentJob = scope.launch {
            try {
                block()
                log("$title: done")
            } catch (e: CancellationException) {
                log("$title: cancelled")
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "$title failed", e)
                log("$title failed: ${e.message}")
            }
        }
    }

    /** A folder with a sub-folder and a larger file, so progress and Cancel have time to show. */
    private fun createSampleFiles() {
        File(sourceDir, "inner").mkdirs()
        File(sourceDir, "test_1.txt").writeText("Hello World 1")
        File(sourceDir, "test_2.txt").writeText("Hello World 2")
        File(sourceDir, "inner/test_3.txt").writeText("Hello World 3")
        File(sourceDir, "inner/data.bin").takeUnless { it.exists() }?.writeBytes(Random.nextBytes(8 * 1024 * 1024))
    }

    /**
     * Public Documents on Android 11+, where apps may create files there without a permission.
     * Android 10's scoped storage blocks that, so it uses this app's own Documents folder
     * (Android/data/<package>/files/Documents) instead.
     */
    private fun documentsDir(): File =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        } else {
            getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: filesDir
        }

    private fun showProgress(progress: WZipProgress) {
        if (progress.fraction >= 0) progressBar.progress = (progress.fraction * 100).toInt()
    }

    private fun logTree(folder: DocumentFile, indent: String = "  ") {
        folder.listFiles().sortedBy { it.name }.forEach {
            log("$indent${it.name}${if (it.isDirectory) "/" else "  ${it.length()} bytes"}")
            if (it.isDirectory) logTree(it, "$indent  ")
        }
    }

    private fun log(text: String) {
        runOnUiThread {
            output.append("$text\n")
            findViewById<ScrollView>(R.id.scroll).post { findViewById<ScrollView>(R.id.scroll).fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    companion object {
        private val TAG = MainActivity::class.java.simpleName
        private const val WORKER_ZIP = "Zipper"
        private const val WORKER_UNZIP = "Unzipper"
        private const val WORKER_PICKED = "PickedFolder"
    }
}
