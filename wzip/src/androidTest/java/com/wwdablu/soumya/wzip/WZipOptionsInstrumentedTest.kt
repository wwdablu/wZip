package com.wwdablu.soumya.wzip

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wwdablu.soumya.wzip.WZipOptions.CompressionMethod
import com.wwdablu.soumya.wzip.WZipOptions.ConflictPolicy
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.InvalidParameterException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.random.Random

/** Covers compression, listing, selective extraction, conflicts, metadata and source/target types. */
@RunWith(AndroidJUnit4::class)
class WZipOptionsInstrumentedTest {

    private lateinit var context: Context
    private lateinit var root: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "wzip-options-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(path: String, text: String) = file(path, text.toByteArray())

    private fun file(path: String, bytes: ByteArray): File =
        File(root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun options(block: WZipOptions.Builder.() -> Unit) = WZipOptions.Builder().apply(block).build()

    /** a.txt, dir/b.txt, dir/c.txt, other/d.txt zipped from the `src` folder's contents. */
    private fun sampleArchive(options: WZipOptions = WZipOptions.DEFAULT): File {
        file("src/a.txt", "A")
        file("src/dir/b.txt", "B")
        file("src/dir/c.txt", "C")
        file("src/other/d.txt", "D")
        val archive = File(root, "sample.zip")
        val sources = File(root, "src").listFiles()!!.sortedBy { it.name }.map { WZipSource.of(it) }
        runBlocking { WZip.zipAwait(context, sources, WZipTarget.of(archive), options) }
        return archive
    }

    // ---- item 9: compression

    @Test
    fun storedEntriesAreUncompressedAndRoundTrip() = runBlocking {
        val data = Random(1).nextBytes(200_000)
        file("src/data.bin", data)
        file("src/sub/text.txt", "hello")
        val archive = File(root, "stored.zip")

        WZip.zipAwait(context, listOf(WZipSource.of(File(root, "src"))), WZipTarget.of(archive),
            options { compressionMethod(CompressionMethod.STORED) })

        ZipFile(archive).use { zip ->
            zip.entries().toList().forEach { e ->
                assertEquals(e.name, ZipEntry.STORED, e.method)
                assertEquals(e.name, e.size, e.compressedSize)
            }
        }
        val out = File(root, "out")
        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out))
        assertArrayEquals(data, File(out, "src/data.bin").readBytes())
        assertEquals("hello", File(out, "src/sub/text.txt").readText())
    }

    @Test
    fun higherCompressionLevelGivesSmallerArchive() = runBlocking {
        file("src/text.txt", (1..20_000).joinToString(" ") { "word${it % 50}" })
        val fast = File(root, "fast.zip")
        val small = File(root, "small.zip")
        val src = listOf(WZipSource.of(File(root, "src/text.txt")))

        WZip.zipAwait(context, src, WZipTarget.of(fast), options { compressionLevel(0) })
        WZip.zipAwait(context, src, WZipTarget.of(small), options { compressionLevel(9) })

        assertTrue("level 9 ${small.length()} < level 0 ${fast.length()}", small.length() < fast.length())
    }

    @Test
    fun storedRejectsSingleUseStreams() = runBlocking {
        try {
            WZip.zipAwait(context, listOf(WZipSource.of(ByteArrayInputStream(byteArrayOf(1)), "x.bin")),
                WZipTarget.of(File(root, "x.zip")), options { compressionMethod(CompressionMethod.STORED) })
            fail("Expected InvalidParameterException")
        } catch (expected: InvalidParameterException) {
        }
    }

    // ---- item 11: listing

    @Test
    fun listReadsCentralDirectoryFromFile() = runBlocking {
        val archive = sampleArchive(options { archiveComment("release notes") })
        val listing = WZip.listAwait(context, WZipSource.of(archive))

        assertEquals("release notes", listing.comment)
        assertEquals(
            listOf("a.txt", "dir/", "dir/b.txt", "dir/c.txt", "other/", "other/d.txt"),
            listing.entries.map { it.name }
        )
        val b = listing.entries.single { it.name == "dir/b.txt" }
        assertEquals(1L, b.size)
        assertTrue(b.crc >= 0)
        assertEquals(CompressionMethod.DEFLATED, b.method)
        assertTrue(listing.entries.single { it.name == "dir/" }.isDirectory)
    }

    @Test
    fun listFromStreamScansEntries() = runBlocking {
        val archive = sampleArchive(options { archiveComment("ignored when streaming") })
        val listing = FileInputStream(archive).use { WZip.listAwait(context, WZipSource.of(it)) }

        assertNull(listing.comment)
        assertEquals(6, listing.entries.size)
        // Sizes written after the data are filled in by reading each entry.
        assertTrue(listing.entries.filter { !it.isDirectory }.all { it.size == 1L && it.crc >= 0 })
    }

    @Test
    fun listThroughDocumentUsesCentralDirectory() = runBlocking {
        val archive = sampleArchive(options { archiveComment("via document") })
        val listing = WZip.listAwait(context, WZipSource.of(DocumentFile.fromFile(archive)))
        assertEquals("via document", listing.comment)
    }

    @Test
    fun contentUriListsWithRandomAccessAndExtracts() = runBlocking {
        val archive = sampleArchive(options { archiveComment("via content uri") })
        val resolver = context.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Downloads.DISPLAY_NAME, "wzip-${System.nanoTime()}.zip")
            put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/zip")
        }
        val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
        try {
            resolver.openOutputStream(uri)!!.use { it.write(archive.readBytes()) }

            val listing = WZip.listAwait(context, WZipSource.of(uri))
            // The comment is only readable through the central directory, so this proves random access.
            assertEquals("via content uri", listing.comment)
            assertEquals(6, listing.entries.size)

            val out = File(root, "out")
            WZip.unzipAwait(context, WZipSource.of(uri), WZipTarget.of(out))
            assertEquals("B", File(out, "dir/b.txt").readText())
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    // ---- item 12: selective extraction

    @Test
    fun extractOnlySelectedEntries() = runBlocking {
        val archive = sampleArchive()
        val out = File(root, "out")

        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out),
            options { extractOnly(listOf("a.txt", "dir/")) })

        assertEquals(setOf("a.txt", "dir"), out.list()!!.toSet())
        assertEquals(setOf("b.txt", "c.txt"), File(out, "dir").list()!!.toSet())
    }

    @Test
    fun customFilterCreatesParentFoldersOnlyForSelectedFiles() = runBlocking {
        val archive = sampleArchive()
        val out = File(root, "out")

        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out),
            options { entryFilter { it.name.endsWith("d.txt") } })

        assertEquals(listOf("other"), out.list()!!.toList())
        assertEquals("D", File(out, "other/d.txt").readText())
    }

    // ---- item 14: conflict policy

    @Test
    fun skipKeepsExistingFiles() = runBlocking {
        val archive = sampleArchive()
        val out = File(root, "out").apply { mkdirs() }
        File(out, "a.txt").writeText("existing")

        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out),
            options { conflictPolicy(ConflictPolicy.SKIP) })

        assertEquals("existing", File(out, "a.txt").readText())
        assertEquals("B", File(out, "dir/b.txt").readText())
    }

    @Test
    fun renameExtractsBesideExistingFiles() = runBlocking {
        val archive = sampleArchive()
        val out = File(root, "out").apply { mkdirs() }
        File(out, "a.txt").writeText("existing")
        File(out, "other").writeText("a file where a folder should be")

        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out),
            options { conflictPolicy(ConflictPolicy.RENAME) })

        assertEquals("existing", File(out, "a.txt").readText())
        assertEquals("A", File(out, "a (1).txt").readText())
        assertEquals("D", File(out, "other (1)/d.txt").readText())
    }

    @Test
    fun skipLeavesOutFolderBlockedByFile() = runBlocking {
        val archive = sampleArchive()
        val out = File(root, "out").apply { mkdirs() }
        File(out, "other").writeText("blocker")

        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out),
            options { conflictPolicy(ConflictPolicy.SKIP) })

        assertTrue(File(out, "other").isFile)
        assertEquals("C", File(out, "dir/c.txt").readText())
    }

    // ---- item 15: metadata

    @Test
    fun timestampsSurviveRoundTripToFiles() = runBlocking {
        val time = 1_600_000_000_000L
        file("src/old.txt", "x").setLastModified(time)
        File(root, "src/folder").mkdirs()
        file("src/folder/inner.txt", "y")
        File(root, "src/folder").setLastModified(time)
        val archive = File(root, "t.zip")

        WZip.zipAwait(context, listOf(WZipSource.of(File(root, "src"))), WZipTarget.of(archive))
        val out = File(root, "out")
        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out))

        // Zip stores times with 2-second precision.
        assertTrue(abs(File(out, "src/old.txt").lastModified() - time) <= 2000)
        assertTrue(abs(File(out, "src/folder").lastModified() - time) <= 2000)
    }

    @Test
    fun timestampsCanBeTurnedOff() = runBlocking {
        val time = 1_600_000_000_000L
        file("src/old.txt", "x").setLastModified(time)
        val archive = File(root, "t.zip")
        WZip.zipAwait(context, listOf(WZipSource.of(File(root, "src/old.txt"))), WZipTarget.of(archive))
        val out = File(root, "out")

        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out), options { preserveTimestamps(false) })

        assertTrue(abs(File(out, "old.txt").lastModified() - System.currentTimeMillis()) < 60_000)
    }

    @Test
    fun charsetAppliesToEntryNames() = runBlocking {
        // An archive written by a tool that uses Latin-1 instead of UTF-8.
        val archive = File(root, "latin1.zip")
        ZipOutputStream(FileOutputStream(archive), Charsets.ISO_8859_1).use { zos ->
            zos.putNextEntry(ZipEntry("café.txt")); zos.write(1); zos.closeEntry()
        }
        val latin1 = options { charset(Charsets.ISO_8859_1) }

        assertEquals("café.txt", WZip.listAwait(context, WZipSource.of(archive), latin1).entries.single().name)
        val out = File(root, "out")
        WZip.unzipAwait(context, WZipSource.of(archive), WZipTarget.of(out), latin1)
        assertEquals(listOf("café.txt"), out.list()!!.toList())
    }

    // ---- item 16: stream, File and Uri sources and targets

    @Test
    fun streamsInAndOut() = runBlocking {
        val payload = Random(2).nextBytes(100_000)
        val sink = TrackingOutputStream()
        val oneShot = ByteArrayInputStream("one shot".toByteArray())

        WZip.zipAwait(context, listOf(
            WZipSource.of("data/payload.bin") { ByteArrayInputStream(payload) },
            WZipSource.of(oneShot, "note.txt")
        ), WZipTarget.of(sink))
        assertFalse("wZip must not close the caller's stream", sink.closed)

        val out = File(root, "out")
        WZip.unzipAwait(context, WZipSource.of(ByteArrayInputStream(sink.toByteArray())), WZipTarget.of(out))
        assertArrayEquals(payload, File(out, "data/payload.bin").readBytes())
        assertEquals("one shot", File(out, "note.txt").readText())
    }

    @Test
    fun fileUrisWorkAsSourceAndTarget() = runBlocking {
        file("src/a.txt", "A")
        val archive = File(root, "u.zip")
        WZip.zipAwait(context, listOf(WZipSource.of(Uri.fromFile(File(root, "src")))), WZipTarget.of(Uri.fromFile(archive)))
        val out = File(root, "out").apply { mkdirs() }
        WZip.unzipAwait(context, WZipSource.of(Uri.fromFile(archive)), WZipTarget.of(Uri.fromFile(out)))
        assertEquals("A", File(out, "src/a.txt").readText())
    }

    @Test
    fun zipIntoFolderBeingZippedSkipsTheArchive() = runBlocking {
        file("src/a.txt", "A")
        val archive = File(root, "src/self.zip").apply { createNewFile() }
        WZip.zipAwait(context, listOf(WZipSource.of(File(root, "src"))), WZipTarget.of(archive))
        ZipFile(archive).use { zip ->
            assertEquals(setOf("src/", "src/a.txt"), zip.entries().toList().map { it.name }.toSet())
        }
    }

    @Test
    fun callbackApiReportsFileTargetAndStreamTarget() {
        file("src/a.txt", "A")
        val archive = File(root, "cb.zip")
        val documents = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val targets = java.util.Collections.synchronizedList(mutableListOf<WZipTarget>())
        val latch = CountDownLatch(2)
        val callback = object : WZipCallback {
            override fun onStart(worker: String, mode: WZipCallback.Mode) {}
            override fun onZipComplete(worker: String, zipFile: DocumentFile) {
                documents += zipFile.name
                latch.countDown()
            }
            override fun onZipComplete(worker: String, target: WZipTarget) {
                targets += target
                super.onZipComplete(worker, target)
                if (target.documentFile == null) latch.countDown()
            }
            override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) {}
            override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) = fail(e.toString())
        }
        val src = listOf(WZipSource.of(File(root, "src")))
        WZip.zip(context, src, WZipTarget.of(archive), "file", callback, deliverOnMainThread = false)
        WZip.zip(context, src, WZipTarget.of(ByteArrayOutputStream()), "stream", callback, deliverOnMainThread = false)

        assertTrue(latch.await(30, TimeUnit.SECONDS))
        assertEquals(listOf("cb.zip"), documents)
        assertEquals(2, targets.size)
    }

    private class TrackingOutputStream : ByteArrayOutputStream() {
        @Volatile var closed = false
        override fun close() {
            closed = true
            super.close()
        }
    }
}
