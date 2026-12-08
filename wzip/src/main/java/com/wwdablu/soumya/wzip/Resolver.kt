package com.wwdablu.soumya.wzip

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.InvalidParameterException

/** One file or folder that will become a zip entry. */
internal class ZipItem(
    val path: String,
    val isDirectory: Boolean,
    val lastModified: Long,
    val length: Long,
    val open: (() -> InputStream)?
)

/** An archive to read. [localFile] is set when random access through `java.util.zip.ZipFile` is possible. */
internal class ArchiveInput(
    val length: Long,
    val localFile: File?,
    val contentUri: Uri?,
    private val opener: () -> InputStream
) {
    fun open(): InputStream = opener()
}

/** An archive to write. [discard] removes it after a cancelled run. */
internal class ArchiveOutput(
    val location: Uri?,
    private val opener: () -> OutputStream,
    val discard: () -> Unit
) {
    fun open(): OutputStream = opener()
}

/** Turns public sources and targets into streams and documents, and validates them. */
internal object Resolver {

    fun documentFor(context: Context, uri: Uri): DocumentFile? = when {
        uri.scheme == ContentResolver.SCHEME_FILE -> uri.path?.let { DocumentFile.fromFile(File(it)) }
        DocumentsContract.isTreeUri(uri) -> DocumentFile.fromTreeUri(context, uri)
        else -> DocumentFile.fromSingleUri(context, uri)
    }

    private fun localFileOf(uri: Uri): File? =
        if (uri.scheme == ContentResolver.SCHEME_FILE) uri.path?.let { File(it) } else null

    private fun invalid(message: String): Nothing = throw InvalidParameterException(message)

    // ---- validation (runs on the caller's thread) ----

    fun prepareZip(context: Context, sources: List<WZipSource>, target: WZipTarget, options: WZipOptions) {
        if (sources.isEmpty()) invalid("No files or folders to zip")
        for (source in sources) {
            when (source) {
                is WZipSource.Document ->
                    if (!source.document.exists()) invalid("Source does not exist: ${source.document.uri}")
                is WZipSource.LocalFile ->
                    if (!source.file.exists()) invalid("Source does not exist: ${source.file}")
                is WZipSource.ContentUri -> Unit
                is WZipSource.Stream -> {
                    if (source.name.isNullOrEmpty()) invalid("A stream source needs an entry name to be zipped")
                    if (!source.reusable && options.compressionMethod == WZipOptions.CompressionMethod.STORED) {
                        invalid("STORED compression reads every source twice; use WZipSource.of(name, opener) for streams")
                    }
                }
            }
        }
        when (target) {
            is WZipTarget.Document ->
                if (!target.document.exists() || !target.document.isFile) {
                    invalid("Destination must be an existing file: ${target.document.uri}")
                }
            is WZipTarget.LocalFile -> {
                if (target.file.isDirectory) invalid("Destination is a folder: ${target.file}")
                if (target.file.absoluteFile.parentFile?.isDirectory != true) {
                    invalid("Destination folder does not exist: ${target.file.absoluteFile.parent}")
                }
                target.documentFile = DocumentFile.fromFile(target.file)
            }
            is WZipTarget.ContentUri -> target.documentFile = documentFor(context, target.uri)
            is WZipTarget.Stream -> Unit
        }
    }

    fun checkArchiveSource(source: WZipSource) {
        when (source) {
            is WZipSource.Document ->
                if (!source.document.exists() || !source.document.isFile) {
                    invalid("Zip file must be an existing file: ${source.document.uri}")
                }
            is WZipSource.LocalFile ->
                if (!source.file.isFile) invalid("Zip file must be an existing file: ${source.file}")
            is WZipSource.ContentUri, is WZipSource.Stream -> Unit
        }
    }

    /** Resolves and checks the extraction folder, creating a missing `File` folder. */
    fun prepareUnzip(context: Context, source: WZipSource, destination: WZipTarget): DocumentFile {
        checkArchiveSource(source)
        val folder = when (destination) {
            is WZipTarget.Document -> destination.document
            is WZipTarget.LocalFile -> {
                destination.file.mkdirs()
                DocumentFile.fromFile(destination.file)
            }
            is WZipTarget.ContentUri -> documentFor(context, destination.uri)
            is WZipTarget.Stream -> invalid("A stream can't be an extraction folder")
        }
        if (folder == null || !folder.exists() || !folder.isDirectory || folder.isVirtual) {
            invalid("Destination must be an existing folder: ${folder?.uri ?: destination}")
        }
        destination.documentFile = folder
        return folder
    }

    // ---- resolution (runs on the worker thread) ----

    fun archiveOutput(context: Context, target: WZipTarget): ArchiveOutput {
        val resolver = context.contentResolver
        return when (target) {
            is WZipTarget.Document -> ArchiveOutput(target.document.uri,
                { resolver.openOutputStream(target.document.uri, "wt") ?: cannotOpen(target.document.uri) },
                { target.document.delete() })
            is WZipTarget.LocalFile -> ArchiveOutput(Uri.fromFile(target.file),
                { FileOutputStream(target.file) },
                { target.file.delete() })
            is WZipTarget.ContentUri -> ArchiveOutput(target.uri,
                { resolver.openOutputStream(target.uri, "wt") ?: cannotOpen(target.uri) },
                { target.documentFile?.delete() })
            is WZipTarget.Stream -> ArchiveOutput(null, { NonClosingOutputStream(target.stream) }, {})
        }
    }

    fun archiveInput(context: Context, source: WZipSource): ArchiveInput {
        val resolver = context.contentResolver
        return when (source) {
            is WZipSource.Document -> {
                val uri = source.document.uri
                ArchiveInput(source.document.length(), localFileOf(uri), uri) {
                    resolver.openInputStream(uri) ?: cannotOpen(uri)
                }
            }
            is WZipSource.LocalFile ->
                ArchiveInput(source.file.length(), source.file, null) { FileInputStream(source.file) }
            is WZipSource.ContentUri -> {
                val length = documentFor(context, source.uri)?.length() ?: -1L
                ArchiveInput(length, localFileOf(source.uri), source.uri) {
                    resolver.openInputStream(source.uri) ?: cannotOpen(source.uri)
                }
            }
            is WZipSource.Stream -> ArchiveInput(-1L, null, null) { source.opener.open() }
        }
    }

    fun zipItems(
        context: Context,
        sources: List<WZipSource>,
        exclude: Uri?,
        control: OperationControl
    ): List<ZipItem> {
        val resolver = context.contentResolver
        val excluded = exclude?.let { canonical(it) }
        val result = mutableListOf<ZipItem>()

        fun walk(doc: DocumentFile, path: String) {
            control.throwIfCancelled()
            if (excluded != null && canonical(doc.uri) == excluded) return
            if (doc.isDirectory) {
                result += ZipItem("$path/", true, doc.lastModified(), 0L, null)
                doc.listFiles()
                    .sortedBy { it.name.orEmpty() }
                    .forEach { child -> walk(child, "$path/${requireName(child)}") }
            } else {
                result += ZipItem(path, false, doc.lastModified(), doc.length()) {
                    resolver.openInputStream(doc.uri) ?: cannotOpen(doc.uri)
                }
            }
        }

        for (source in sources) {
            when (source) {
                is WZipSource.Document -> walk(source.document, requireName(source.document))
                is WZipSource.LocalFile -> DocumentFile.fromFile(source.file).let { walk(it, requireName(it)) }
                is WZipSource.ContentUri -> {
                    val doc = documentFor(context, source.uri) ?: throw IOException("Unable to open ${source.uri}")
                    walk(doc, requireName(doc))
                }
                is WZipSource.Stream ->
                    result += ZipItem(source.name!!, false, 0L, -1L) { source.opener.open() }
            }
        }
        return result
    }

    private fun canonical(uri: Uri): String =
        localFileOf(uri)?.let { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) } ?: uri.toString()

    private fun requireName(doc: DocumentFile): String =
        doc.name?.takeIf { it.isNotEmpty() } ?: throw IOException("Document has no name: ${doc.uri}")

    private fun cannotOpen(uri: Uri): Nothing = throw IOException("Unable to open $uri")
}
