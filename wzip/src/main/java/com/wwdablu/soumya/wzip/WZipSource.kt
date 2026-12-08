package com.wwdablu.soumya.wzip

import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Opens a fresh stream each time it is called. */
fun interface WZipStreamOpener {
    @Throws(IOException::class)
    fun open(): InputStream
}

/**
 * Something wZip reads: a file or folder to zip, or an archive to extract or list.
 *
 * - [DocumentFile], [File] and [Uri] sources can be files or folders. A `Uri` can be a
 *   `content://` document, a `content://` tree from `ACTION_OPEN_DOCUMENT_TREE`, or a `file://` path.
 * - Stream sources are a single file. When zipping, they need an entry name.
 *
 * wZip never closes a stream you pass in.
 */
sealed class WZipSource {
    internal class Document(val document: DocumentFile) : WZipSource()
    internal class LocalFile(val file: File) : WZipSource()
    internal class ContentUri(val uri: Uri) : WZipSource()
    internal class Stream(val name: String?, val opener: WZipStreamOpener, val reusable: Boolean) : WZipSource()

    companion object {
        @JvmStatic
        fun of(document: DocumentFile): WZipSource = Document(document)

        @JvmStatic
        fun of(file: File): WZipSource = LocalFile(file)

        @JvmStatic
        fun of(uri: Uri): WZipSource = ContentUri(uri)

        /**
         * A stream that can be read once. [name] is the entry name to use when zipping; it isn't
         * needed for an archive to extract or list. Can't be used with STORED compression, which
         * reads each source twice; use the [WZipStreamOpener] variant for that.
         */
        @JvmStatic
        @JvmOverloads
        fun of(stream: InputStream, name: String? = null): WZipSource {
            var used = false
            return Stream(name, {
                if (used) throw IOException("This stream source has already been read")
                used = true
                NonClosingInputStream(stream)
            }, reusable = false)
        }

        /** Content zipped under the entry [name], read from a new stream from [opener] each time. */
        @JvmStatic
        fun of(name: String, opener: WZipStreamOpener): WZipSource = Stream(name, opener, reusable = true)
    }
}

/**
 * Something wZip writes: the archive created by [WZip.zip], or the folder [WZip.unzip] extracts into.
 *
 * - Archive: [DocumentFile] (must exist), [File] (created or replaced), [Uri] (`content://`
 *   document or `file://` path) or [OutputStream].
 * - Extraction folder: [DocumentFile], [File] (created if missing) or [Uri] (`content://` tree or
 *   `file://` path). A stream can't be an extraction folder.
 *
 * wZip never closes a stream you pass in.
 */
sealed class WZipTarget {

    /** The target as a [DocumentFile], once wZip has resolved it; null for stream targets. */
    @Volatile
    var documentFile: DocumentFile? = null
        internal set

    internal class Document(val document: DocumentFile) : WZipTarget() {
        init {
            documentFile = document
        }
    }

    internal class LocalFile(val file: File) : WZipTarget()
    internal class ContentUri(val uri: Uri) : WZipTarget()
    internal class Stream(val stream: OutputStream) : WZipTarget()

    companion object {
        @JvmStatic
        fun of(document: DocumentFile): WZipTarget = Document(document)

        @JvmStatic
        fun of(file: File): WZipTarget = LocalFile(file)

        @JvmStatic
        fun of(uri: Uri): WZipTarget = ContentUri(uri)

        @JvmStatic
        fun of(stream: OutputStream): WZipTarget = Stream(stream)
    }
}
