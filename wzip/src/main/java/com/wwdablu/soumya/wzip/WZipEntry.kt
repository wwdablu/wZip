package com.wwdablu.soumya.wzip

import java.util.zip.ZipEntry

/**
 * One entry of a zip archive. Values the archive doesn't provide are -1 (sizes, CRC, time) or
 * null (comment, method).
 *
 * @property lastModified Milliseconds since the epoch. Zip stores times with 2-second precision.
 */
data class WZipEntry(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val compressedSize: Long,
    val crc: Long,
    val lastModified: Long,
    val comment: String?,
    val method: WZipOptions.CompressionMethod?
)

/**
 * Result of [WZip.list].
 *
 * @property comment The archive comment. Always null when the archive had to be read as a
 * stream (an `InputStream` source, or a provider that can't give random access), because the
 * comment is only stored at the end of the file.
 */
data class WZipArchive(
    val entries: List<WZipEntry>,
    val comment: String?
)

internal fun ZipEntry.toWZipEntry() = WZipEntry(
    name = name,
    isDirectory = isDirectory,
    size = size,
    compressedSize = compressedSize,
    crc = crc,
    lastModified = time,
    comment = comment,
    method = when (method) {
        ZipEntry.STORED -> WZipOptions.CompressionMethod.STORED
        ZipEntry.DEFLATED -> WZipOptions.CompressionMethod.DEFLATED
        else -> null
    }
)
