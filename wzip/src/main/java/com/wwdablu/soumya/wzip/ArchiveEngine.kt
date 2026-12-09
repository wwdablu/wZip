package com.wwdablu.soumya.wzip

import android.content.ContentResolver
import android.content.Context
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.wwdablu.soumya.wzip.WZipOptions.CompressionMethod
import com.wwdablu.soumya.wzip.WZipOptions.ConflictPolicy
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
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
 * Blocking zip/unzip/list implementation shared by the thread-based and suspend APIs, built only
 * on `java.util.zip` and the Android SDK. Every failure is thrown to the caller; cancellation is
 * thrown as [CancellationException] after the partial output has been deleted.
 */
internal object ArchiveEngine {

    private const val BUFFER_SIZE = 256 * 1024
    private const val FALLBACK_MIME = "application/octet-stream"

    // ---------------------------------------------------------------- zip

    fun zip(
        context: Context,
        sources: List<WZipSource>,
        target: WZipTarget,
        options: WZipOptions,
        control: OperationControl
    ) {
        val output = Resolver.archiveOutput(context, target)
        val stored = options.compressionMethod == CompressionMethod.STORED
        var completed = false
        try {
            val items = Resolver.zipItems(context, sources, output.location, control)
            val sizesKnown = items.all { it.isDirectory || it.length >= 0 }
            val totalBytes = if (sizesKnown) items.sumOf { it.length } else WZipProgress.UNKNOWN.toLong()
            val progress = ProgressReporter(totalBytes, items.size, control.onProgress)

            ZipOutputStream(BufferedOutputStream(output.open(), BUFFER_SIZE), options.charset).use { zos ->
                zos.setMethod(if (stored) ZipOutputStream.STORED else ZipOutputStream.DEFLATED)
                if (!stored) zos.setLevel(options.compressionLevel)
                options.archiveComment?.let { zos.setComment(it) }

                val buffer = ByteArray(BUFFER_SIZE)
                var written = 0L
                for (item in items) {
                    control.throwIfCancelled()
                    progress.entryStarted(item.path)
                    val entry = ZipEntry(item.path)
                    if (options.preserveTimestamps && item.lastModified > 0) entry.time = item.lastModified
                    if (stored) {
                        // STORED entries must declare their size and CRC before their data.
                        val (crc, size) = if (item.isDirectory) 0L to 0L else checksum(item, buffer, control)
                        entry.method = ZipEntry.STORED
                        entry.size = size
                        entry.compressedSize = size
                        entry.crc = crc
                    }
                    zos.putNextEntry(entry)
                    if (!item.isDirectory) {
                        item.open!!().use { input ->
                            copy(input, zos, buffer, control) { count ->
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
                runCatching { output.discard() }
            }
        }
    }

    private fun checksum(item: ZipItem, buffer: ByteArray, control: OperationControl): Pair<Long, Long> {
        val crc = CRC32()
        var size = 0L
        item.open!!().use { input ->
            while (true) {
                control.throwIfCancelled()
                val count = input.read(buffer)
                if (count == -1) break
                crc.update(buffer, 0, count)
                size += count
            }
        }
        return crc.value to size
    }

    // ---------------------------------------------------------------- unzip

    fun unzip(
        context: Context,
        source: WZipSource,
        destinationFolder: DocumentFile,
        options: WZipOptions,
        control: OperationControl
    ) {
        val created = mutableListOf<DocumentFile>()
        val folderTimes = mutableListOf<Pair<DocumentFile, Long>>()
        var completed = false
        try {
            val input = Resolver.archiveInput(context, source)
            val totalBytes = input.length.takeIf { it > 0 } ?: WZipProgress.UNKNOWN.toLong()
            val progress = ProgressReporter(totalBytes, WZipProgress.UNKNOWN, control.onProgress)
            val folders = FolderIndex(destinationFolder, created, options.conflictPolicy)
            val counting = CountingInputStream(input.open())

            ZipInputStream(BufferedInputStream(counting, BUFFER_SIZE), options.charset).use { zis ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    control.throwIfCancelled()
                    val entry = zis.nextEntry ?: break
                    progress.entryStarted(entry.name)
                    if (options.entryFilter?.accept(entry.toWZipEntry()) != false) {
                        extractEntry(context, zis, entry, folders, created, folderTimes, options, buffer, control) {
                            progress.bytesProcessed(counting.count)
                        }
                    }
                    progress.bytesProcessed(counting.count)
                    progress.entryFinished()
                }
            }

            // Writing children updates a folder's time, so folders are stamped last, deepest first.
            if (options.preserveTimestamps) {
                folderTimes.asReversed().forEach { (folder, time) -> setLastModified(folder, time) }
            }
            progress.finish()
            completed = true
        } finally {
            if (!completed && control.isCancelled()) {
                created.asReversed().forEach { runCatching { it.delete() } }
            }
        }
    }

    private inline fun extractEntry(
        context: Context,
        zis: ZipInputStream,
        entry: ZipEntry,
        folders: FolderIndex,
        created: List<DocumentFile>,
        folderTimes: MutableList<Pair<DocumentFile, Long>>,
        options: WZipOptions,
        buffer: ByteArray,
        control: OperationControl,
        onChunk: () -> Unit
    ) {
        val segments = EntryPaths.sanitize(entry.name)
        if (entry.isDirectory) {
            val folder = folders.folder(segments) ?: return
            // Only stamp folders this run created, never ones that were already there.
            if (entry.time > 0 && created.any { it === folder }) folderTimes += folder to entry.time
            return
        }
        if (segments.isEmpty()) throw IOException("Archive entry has no file name: '${entry.name}'")
        val parent = folders.folder(segments.dropLast(1)) ?: return
        val target = folders.fileForWriting(parent, segments) ?: return
        val output = context.contentResolver.openOutputStream(target.uri, "wt")
            ?: throw IOException("Unable to open ${target.uri} for writing")
        output.use { copy(zis, it, buffer, control) { onChunk() } }
        if (options.preserveTimestamps) setLastModified(target, entry.time)
    }

    /** Only possible for `file://` documents: the Storage Access Framework can't set times. */
    private fun setLastModified(doc: DocumentFile, time: Long) {
        if (time <= 0 || doc.uri.scheme != ContentResolver.SCHEME_FILE) return
        doc.uri.path?.let { File(it).setLastModified(time) }
    }

    // ---------------------------------------------------------------- list

    fun list(context: Context, source: WZipSource, charset: Charset): WZipArchive {
        val input = Resolver.archiveInput(context, source)
        val fromDirectory = try {
            readCentralDirectory(context, input, charset)
        } catch (e: CentralDirectory.Zip64Exception) {
            null // ZipInputStream can still scan these
        }
        return fromDirectory ?: listByScanning(input, charset)
    }

    /** Returns null when the archive can't be read with random access. */
    private fun readCentralDirectory(context: Context, input: ArchiveInput, charset: Charset): WZipArchive? {
        input.localFile?.let { file ->
            return FileInputStream(file).use { CentralDirectory.read(it.channel, charset) }
        }
        // A content:// document backed by a real file gives a seekable descriptor, so its central
        // directory can be read directly. Pipes and network-backed providers fall back to a scan.
        val uri = input.contentUri ?: return null
        val descriptor = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return null
        descriptor.use { pfd ->
            val channel = FileInputStream(pfd.fileDescriptor).channel
            val seekable = runCatching { channel.size() > 0 }.getOrDefault(false)
            return if (seekable) CentralDirectory.read(channel, charset) else null
        }
    }

    private fun listByScanning(input: ArchiveInput, charset: Charset): WZipArchive {
        val entries = mutableListOf<WZipEntry>()
        ZipInputStream(BufferedInputStream(input.open(), BUFFER_SIZE), charset).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                // Reading to the end fills in sizes and CRC stored after the data.
                zis.closeEntry()
                entries += entry.toWZipEntry()
            }
        }
        return WZipArchive(entries, comment = null)
    }

    // ---------------------------------------------------------------- shared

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
     * Resolves and creates folders under the extraction root, listing each folder at most once,
     * and applies the [policy] to name clashes. Everything it creates is added to [created] so a
     * cancelled run can remove it. Keys are paths as they appear in the archive, so a renamed
     * folder still receives the entries meant for it.
     */
    private class FolderIndex(
        private val root: DocumentFile,
        private val created: MutableList<DocumentFile>,
        private val policy: ConflictPolicy
    ) {
        private val folders = HashMap<String, DocumentFile>().apply { put("", root) }
        private val skipped = HashSet<String>()
        private val children = HashMap<String, MutableMap<String, DocumentFile>>()

        /** Returns the folder for [segments], or null when the conflict policy skips it. */
        fun folder(segments: List<String>): DocumentFile? {
            var current = root
            var key = ""
            for (segment in segments) {
                val parentKey = key
                key = if (key.isEmpty()) segment else "$key/$segment"
                if (key in skipped) return null
                val cached = folders[key]
                if (cached != null) {
                    current = cached
                    continue
                }
                val parent = current
                val siblings = childrenOf(parentKey, parent)
                val existing = siblings[segment]
                val folder = when {
                    existing == null -> createFolder(parent, siblings, segment, key)
                    existing.isDirectory -> existing
                    policy == ConflictPolicy.SKIP -> null
                    policy == ConflictPolicy.RENAME ->
                        createFolder(parent, siblings, UniqueNames.next(segment, true) { it in siblings }, key)
                    else -> throw IOException("Cannot create folder '$key': a file with that name exists")
                }
                if (folder == null) {
                    skipped += key
                    return null
                }
                folders[key] = folder
                current = folder
            }
            return current
        }

        /** Returns the document to write [segments] into, or null when the conflict policy skips it. */
        fun fileForWriting(parent: DocumentFile, segments: List<String>): DocumentFile? {
            val name = segments.last()
            val path = segments.joinToString("/")
            val siblings = childrenOf(segments.dropLast(1).joinToString("/"), parent)
            val existing = siblings[name]
            return when {
                existing == null -> createFile(parent, siblings, name, path)
                policy == ConflictPolicy.SKIP -> null
                policy == ConflictPolicy.RENAME ->
                    createFile(parent, siblings, UniqueNames.next(name, false) { it in siblings }, path)
                existing.isDirectory ->
                    throw IOException("Cannot extract '$path': a folder with that name exists")
                else -> existing
            }
        }

        private fun createFolder(
            parent: DocumentFile,
            siblings: MutableMap<String, DocumentFile>,
            name: String,
            key: String
        ): DocumentFile =
            (parent.createDirectory(name) ?: throw IOException("Unable to create folder '$key'")).also {
                created += it
                siblings[name] = it
            }

        private fun createFile(
            parent: DocumentFile,
            siblings: MutableMap<String, DocumentFile>,
            name: String,
            path: String
        ): DocumentFile {
            val file = parent.createFile(mimeTypeFor(name), name)
                ?: throw IOException("Unable to create file '$path'")
            // Some providers append an extension derived from the MIME type; restore the exact name.
            if (file.name != name && !file.renameTo(name)) {
                runCatching { file.delete() }
                throw IOException("Unable to name extracted file '$path'")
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
}
