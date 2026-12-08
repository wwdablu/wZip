package com.wwdablu.soumya.wzipsample

import android.os.Bundle
import android.os.Environment
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import com.wwdablu.soumya.wzip.WZip.Companion.unzip
import com.wwdablu.soumya.wzip.WZip.Companion.zip
import com.wwdablu.soumya.wzip.WZipCallback
import com.wwdablu.soumya.wzip.WZipProgress
import com.wwdablu.soumya.wzip.WZipTask

class MainActivity : AppCompatActivity(), WZipCallback {

    private var currentTask: WZipTask? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prepare()
    }

    override fun onDestroy() {
        currentTask?.cancel()
        super.onDestroy()
    }

    private fun prepare() {
        val documents = DocumentFile.fromFile(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        )

        // Source folder with a nested sub-folder, so the archive keeps a folder tree.
        val source = documents.createDirectory("msdir") ?: return showConsole("Unable to create msdir")
        createDummyFile(source, "test_1.txt")
        createDummyFile(source, "test_2.txt")
        source.createDirectory("inner")?.let { createDummyFile(it, "test_3.txt") }

        val archive = documents.findFile("wzip_test.zip")
            ?: documents.createFile("application/zip", "wzip_test.zip")?.also { it.renameTo("wzip_test.zip") }
            ?: return showConsole("Unable to create wzip_test.zip")

        showConsole("Zipping folder ${source.name}")
        currentTask = zip(this, listOf(source), archive, "Zipper", this)
    }

    private fun createDummyFile(folder: DocumentFile, name: String) {
        try {
            val file = folder.findFile(name)
                ?: folder.createFile("text/plain", name)?.also { it.renameTo(name) }
                ?: return
            contentResolver.openOutputStream(file.uri, "wt")?.use { it.write("Hello World".toByteArray()) }
            showConsole("Created dummy file: ${folder.name}/${file.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Unable to create $name", e)
        }
    }

    private fun showConsole(text: String) {
        runOnUiThread {
            findViewById<TextView>(R.id.tv_output).append("\n$text")
        }
    }

    override fun onStart(worker: String, mode: WZipCallback.Mode) {
        showConsole("$worker: ${mode.name} started")
    }

    override fun onProgress(worker: String, mode: WZipCallback.Mode, progress: WZipProgress) {
        val percent = if (progress.fraction >= 0) "${(progress.fraction * 100).toInt()}%" else "?"
        showConsole("$worker: $percent, ${progress.entriesProcessed} entries")
    }

    override fun onZipComplete(worker: String, zipFile: DocumentFile) {
        showConsole("$worker: created ${zipFile.name} (${zipFile.length()} bytes)")

        val documents = DocumentFile.fromFile(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        )
        documents.createDirectory("msdir_extracted")?.let {
            showConsole("Extracting files")
            currentTask = unzip(this, zipFile, it, "Unzipper", this)
        }
    }

    override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) {
        showConsole("$worker: extracted into ${extractedFolder.name}")
    }

    override fun onCancelled(worker: String, mode: WZipCallback.Mode) {
        showConsole("$worker: ${mode.name} cancelled")
    }

    override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) {
        Log.e(TAG, "$worker failed during ${mode.name}", e)
        showConsole("$worker: ${mode.name} failed: ${e.message}")
    }

    companion object {
        private val TAG = MainActivity::class.java.simpleName
    }
}
