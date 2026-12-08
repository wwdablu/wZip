package com.wwdablu.soumya.wzip

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Hooks a running operation uses to check for cancellation and report progress. */
internal class OperationControl(
    val isCancelled: () -> Boolean,
    val onProgress: (WZipProgress) -> Unit
) {
    fun throwIfCancelled() {
        if (isCancelled()) throw CancellationException("wZip operation cancelled")
    }
}

/**
 * Blocking zip/unzip implementation shared by the thread-based and suspend APIs.
 * Every failure is thrown to the caller; cancellation is thrown as [CancellationException]
 * after the partial output has been deleted.
 */
internal object ArchiveEngine {

    private const val BUFFER_SIZE = 256 * 1024
    private const val FALLBACK_MIME = "application/octet-stream"

    private class PendingEntry(val file: DocumentFile, val path: String, val isDirectory: Boolean)

    fun zip(
        context: Context,
        sources: List<DocumentFile>,
        destination: DocumentFile,
        control: OperationControl
    ) {
        var completed = false
        try {
            val entries = collectEntries(sources, destination.uri, control)
            val totalBytes = entries.sumOf { if (it.isDirectory) 0L else it.file.length() }
            val progress = ProgressReporter(totalBytes, entries.size, control.onProgress)
            val output = context.contentResolver.openOutputStream(destination.uri, "wt")
                ?: throw IOException("Unable to open ${destination.uri} for writing")

            ZipOutputStream(BufferedOutputStream(output, BUFFER_SIZE)).use { zos ->
                val buffer = ByteArray(BUFFER_SIZE)
                var written = 0L
                for (entry in entries) {
                    control.throwIfCancelled()
                    progress.entryStarted(entry.path)
                    val zipEntry = ZipEntry(entry.path)
                    entry.file.lastModified().takeIf { it > 0 }?.let { zipEntry.time = it }
                    zos.putNextEntry(zipEntry)
                    if (!entry.isDirectory) {
                        val input = context.contentResolver.openInputStream(entry.file.uri)
                            ?: throw IOException("Unable to open ${entry.file.uri} for reading")
                        input.use {
                            copy(it, zos, buffer, control) { count ->
                                written += count
                                progress.bytesProcessed(written)
                            }
                        }
                    }
                    zos.closeEntry()
                    progress.entryFinished()
                }
            }
            progress.finish()
            completed = true
        } finally {
            if (!completed && control.isCancelled()) {
                runCatching { destination.delete() }
            }
        }
    }

    fun unzip(
        context: Context,
        zipFile: DocumentFile,
        destinationFolder: DocumentFile,
        control: OperationControl
    ) {
        val created = mutableListOf<DocumentFile>()
        var completed = false
        try {
            val totalBytes = zipFile.length().takeIf { it > 0 } ?: WZipProgress.UNKNOWN.toLong()
            val progress = ProgressReporter(totalBytes, WZipProgress.UNKNOWN, control.onProgress)
            val folders = FolderIndex(destinationFolder, created)
            val raw = context.contentResolver.openInputStream(zipFile.uri)
                ?: throw IOException("Unable to open ${zipFile.uri} for reading")
            val counting = CountingInputStream(raw)

            ZipInputStream(BufferedInputStream(counting, BUFFER_SIZE)).use { zis ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    control.throwIfCancelled()
                    val entry = zis.nextEntry ?: break
                    val segments = EntryPaths.sanitize(entry.name)
                    progress.entryStarted(entry.name)

                    if (entry.isDirectory) {
                        folders.folder(segments)
                    } else {
                        if (segments.isEmpty()) throw IOException("Archive entry has no file name: '${entry.name}'")
                        val parent = folders.folder(segments.dropLast(1))
                        val target = folders.fileForWriting(parent, segments, segments.last())
                        val output = context.contentResolver.openOutputStream(target.uri, "wt")
                            ?: throw IOException("Unable to open ${target.uri} for writing")
                        output.use {
                            copy(zis, it, buffer, control) { progress.bytesProcessed(counting.count) }
                        }
                    }
                    progress.bytesProcessed(counting.count)
                    progress.entryFinished()
                }
            }
            progress.finish()
            completed = true
        } finally {
            if (!completed && control.isCancelled()) {
                created.asReversed().forEach { runCatching { it.delete() } }
            }
        }
    }

    private fun collectEntries(
        sources: List<DocumentFile>,
        exclude: Uri,
        control: OperationControl
    ): List<PendingEntry> {
        val result = mutableListOf<PendingEntry>()

        fun walk(doc: DocumentFile, path: String) {
            control.throwIfCancelled()
            if (doc.uri == exclude) return
            if (doc.isDirectory) {
                result += PendingEntry(doc, "$path/", isDirectory = true)
                doc.listFiles()
                    .sortedBy { it.name.orEmpty() }
                    .forEach { child -> walk(child, "$path/${requireName(child)}") }
            } else {
                result += PendingEntry(doc, path, isDirectory = false)
            }
        }

        sources.forEach { walk(it, requireName(it)) }
        return result
    }

    private fun requireName(doc: DocumentFile): String =
        doc.name?.takeIf { it.isNotEmpty() } ?: throw IOException("Document has no name: ${doc.uri}")

    private inline fun copy(
        input: InputStream,
        output: OutputStream,
        buffer: ByteArray,
        control: OperationControl,
        onChunk: (Int) -> Unit
    ) {
        while (true) {
            control.throwIfCancelled()
            val count = input.read(buffer)
            if (count == -1) break
            output.write(buffer, 0, count)
            onChunk(count)
        }
    }

    /**
     * Resolves and creates folders under the extraction root, listing each folder at most once.
     * Everything it creates is added to [created] so a cancelled run can remove it.
     */
    private class FolderIndex(
        private val root: DocumentFile,
        private val created: MutableList<DocumentFile>
    ) {
        private val folders = HashMap<String, DocumentFile>().apply { put("", root) }
        private val children = HashMap<String, MutableMap<String, DocumentFile>>()

        fun folder(segments: List<String>): DocumentFile {
            var current = root
            var key = ""
            for (segment in segments) {
                val parentKey = key
                key = if (key.isEmpty()) segment else "$key/$segment"
                val cached = folders[key]
                if (cached != null) {
                    current = cached
                    continue
                }
                val parent = current
                val siblings = childrenOf(parentKey, parent)
                val existing = siblings[segment]
                current = when {
                    existing == null -> (parent.createDirectory(segment)
                        ?: throw IOException("Unable to create folder '$key'"))
                        .also {
                            created += it
                            siblings[segment] = it
                        }
                    existing.isDirectory -> existing
                    else -> throw IOException("Cannot create folder '$key': a file with that name exists")
                }
                folders[key] = current
            }
            return current
        }

        /** Returns the existing file to overwrite, or creates a new one named exactly [name]. */
        fun fileForWriting(parent: DocumentFile, segments: List<String>, name: String): DocumentFile {
            val parentKey = segments.dropLast(1).joinToString("/")
            val siblings = childrenOf(parentKey, parent)
            val existing = siblings[name]
            if (existing != null) {
                if (existing.isDirectory) {
                    throw IOException("Cannot extract '${segments.joinToString("/")}': a folder with that name exists")
                }
                return existing
            }
            val file = parent.createFile(mimeTypeFor(name), name)
                ?: throw IOException("Unable to create file '${segments.joinToString("/")}'")
            // Some providers append an extension derived from the MIME type; restore the exact name.
            if (file.name != name && !file.renameTo(name)) {
                runCatching { file.delete() }
                throw IOException("Unable to name extracted file '$name'")
            }
            created += file
            siblings[name] = file
            return file
        }

        private fun childrenOf(key: String, folder: DocumentFile): MutableMap<String, DocumentFile> =
            children.getOrPut(key) {
                folder.listFiles().associateByTo(HashMap()) { it.name.orEmpty() }
            }

        private fun mimeTypeFor(name: String): String {
            val extension = name.substringAfterLast('.', "").lowercase()
            if (extension.isEmpty()) return FALLBACK_MIME
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: FALLBACK_MIME
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        @Volatile
        var count = 0L
            private set

        override fun read(): Int = super.read().also { if (it != -1) count++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) count += it }

        override fun skip(n: Long): Long = super.skip(n).also { count += it }
    }
}
