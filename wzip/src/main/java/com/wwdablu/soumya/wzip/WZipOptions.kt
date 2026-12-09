package com.wwdablu.soumya.wzip

import java.nio.charset.Charset

/** Decides which archive entries [WZip.unzip] extracts. */
fun interface WZipEntryFilter {
    fun accept(entry: WZipEntry): Boolean
}

/**
 * Settings for zip, unzip and list operations. Build one with [Builder]; [DEFAULT] holds the
 * defaults. Each setting applies only to the operations named in its description.
 */
class WZipOptions private constructor(builder: Builder) {

    /** Zip: how entries are stored. Default [CompressionMethod.DEFLATED]. */
    val compressionMethod: CompressionMethod = builder.compressionMethod

    /** Zip: DEFLATE level from 0 (fastest) to 9 (smallest). Default 6. Ignored for STORED. */
    val compressionLevel: Int = builder.compressionLevel

    /** Unzip: what to do when an extracted file or folder already exists. Default [ConflictPolicy.OVERWRITE]. */
    val conflictPolicy: ConflictPolicy = builder.conflictPolicy

    /**
     * All operations: charset for entry names and comments that are not flagged as UTF-8 in the
     * archive. Default UTF-8. Older Windows tools often write names in the system code page.
     */
    val charset: Charset = builder.charset

    /** Zip: comment stored in the archive. Default none. */
    val archiveComment: String? = builder.archiveComment

    /**
     * Zip: store each file's last-modified time. Unzip: apply the stored times to extracted files
     * and folders. Applying times needs a `File` destination (a `file://` location), because the
     * Storage Access Framework has no way to set them. Default true.
     */
    val preserveTimestamps: Boolean = builder.preserveTimestamps

    /** Unzip: extract only the entries this filter accepts. Default extracts everything. */
    val entryFilter: WZipEntryFilter? = builder.entryFilter

    enum class CompressionMethod { STORED, DEFLATED }

    enum class ConflictPolicy {
        /** Replace existing files. A folder in the way of a file is an error. */
        OVERWRITE,

        /** Keep the existing file or folder and skip the entry (and, for a folder, its contents). */
        SKIP,

        /** Extract under a free name such as `report (1).pdf`. */
        RENAME
    }

    fun newBuilder(): Builder = Builder(this)

    class Builder() {
        internal var compressionMethod = CompressionMethod.DEFLATED
        internal var compressionLevel = DEFAULT_LEVEL
        internal var conflictPolicy = ConflictPolicy.OVERWRITE
        internal var charset: Charset = Charsets.UTF_8
        internal var archiveComment: String? = null
        internal var preserveTimestamps = true
        internal var entryFilter: WZipEntryFilter? = null

        internal constructor(options: WZipOptions) : this() {
            compressionMethod = options.compressionMethod
            compressionLevel = options.compressionLevel
            conflictPolicy = options.conflictPolicy
            charset = options.charset
            archiveComment = options.archiveComment
            preserveTimestamps = options.preserveTimestamps
            entryFilter = options.entryFilter
        }

        fun compressionMethod(method: CompressionMethod) = apply { compressionMethod = method }

        /** @throws IllegalArgumentException if [level] is not between 0 and 9 */
        fun compressionLevel(level: Int) = apply {
            require(level in 0..9) { "Compression level must be between 0 and 9, was $level" }
            compressionLevel = level
        }

        fun conflictPolicy(policy: ConflictPolicy) = apply { conflictPolicy = policy }

        fun charset(charset: Charset) = apply { this.charset = charset }

        fun archiveComment(comment: String?) = apply { archiveComment = comment }

        fun preserveTimestamps(preserve: Boolean) = apply { preserveTimestamps = preserve }

        fun entryFilter(filter: WZipEntryFilter?) = apply { entryFilter = filter }

        /**
         * Extract only the entries with these exact names. A name ending in `/` selects that
         * folder and everything inside it, for example `docs/`.
         */
        fun extractOnly(names: Collection<String>) = apply { entryFilter = nameFilter(names) }

        fun build(): WZipOptions = WZipOptions(this)
    }

    companion object {
        private const val DEFAULT_LEVEL = 6

        @JvmField
        val DEFAULT: WZipOptions = Builder().build()

        internal fun nameFilter(names: Collection<String>): WZipEntryFilter {
            val exact = names.toHashSet()
            val folders = names.filter { it.endsWith("/") }
            return WZipEntryFilter { entry ->
                entry.name in exact || folders.any { entry.name.startsWith(it) }
            }
        }
    }
}
