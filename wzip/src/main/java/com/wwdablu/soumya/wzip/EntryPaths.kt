package com.wwdablu.soumya.wzip

import java.util.zip.ZipException

internal object EntryPaths {

    private val DRIVE_LETTER = Regex("^[A-Za-z]:")

    /**
     * Splits an archive entry name into safe path segments relative to the extraction folder.
     * Backslashes are treated as separators, and empty and `.` segments are dropped.
     *
     * @throws ZipException if the name is absolute, has a drive letter, contains a `..` segment
     * or a NUL character (Zip Slip protection).
     */
    @Throws(ZipException::class)
    fun sanitize(rawName: String): List<String> {
        val name = rawName.replace('\\', '/')
        if (name.startsWith("/") || DRIVE_LETTER.containsMatchIn(name)) {
            throw ZipException("Unsafe entry path (absolute): $rawName")
        }
        if (name.contains('\u0000')) {
            throw ZipException("Unsafe entry path (NUL character): $rawName")
        }
        val segments = name.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.any { it == ".." }) {
            throw ZipException("Unsafe entry path (parent traversal): $rawName")
        }
        return segments
    }
}
