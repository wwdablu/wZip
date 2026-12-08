package com.wwdablu.soumya.wzip

import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Leaves a caller's stream open when wZip closes its wrappers. */
internal class NonClosingInputStream(input: InputStream) : FilterInputStream(input) {
    override fun close() {}
}

/** Leaves a caller's stream open (but flushed) when wZip closes its wrappers. */
internal class NonClosingOutputStream(output: OutputStream) : FilterOutputStream(output) {
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

    override fun close() = flush()
}

internal class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    @Volatile
    var count = 0L
        private set

    override fun read(): Int = super.read().also { if (it != -1) count++ }

    override fun read(b: ByteArray, off: Int, len: Int): Int =
        super.read(b, off, len).also { if (it > 0) count += it }

    override fun skip(n: Long): Long = super.skip(n).also { count += it }
}

internal object UniqueNames {
    /** Returns the first of `name (1)`, `name (2)`… (numbered before the extension for files) that is not taken. */
    fun next(name: String, isFolder: Boolean, isTaken: (String) -> Boolean): String {
        val dot = if (isFolder) -1 else name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = "$base ($index)$extension"
            if (!isTaken(candidate)) return candidate
            index++
        }
    }
}
