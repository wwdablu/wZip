package com.wwdablu.soumya.wzip

import android.content.Context
import android.os.Looper
import androidx.documentfile.provider.DocumentFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class WZipInstrumentedTest {

    private lateinit var context: Context
    private lateinit var root: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "wzip-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun file(path: String, bytes: ByteArray): File =
        File(root, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun doc(f: File) = DocumentFile.fromFile(f)

    private fun emptyFile(path: String) = File(root, path).apply { parentFile!!.mkdirs(); createNewFile() }

    @Test
    fun zipAndUnzipKeepFolderTree() = runBlocking {
        val big = Random(1).nextBytes(3 * 1024 * 1024)
        file("src/a.txt", "hello".toByteArray())
        file("src/sub/deeper/b.bin", big)
        File(root, "src/empty").mkdirs()
        val archive = emptyFile("out.zip")

        val progress = mutableListOf<WZipProgress>()
        WZip.zipAwait(context, listOf(doc(File(root, "src"))), doc(archive)) { progress += it }

        ZipFile(archive).use { zip ->
            val names = zip.entries().toList().map { it.name }.toSet()
            assertEquals(
                setOf("src/", "src/a.txt", "src/empty/", "src/sub/", "src/sub/deeper/", "src/sub/deeper/b.bin"),
                names
            )
        }
        assertEquals(1f, progress.last().fraction)
        assertEquals(6, progress.last().entriesProcessed)

        val out = File(root, "out").apply { mkdirs() }
        WZip.unzipAwait(context, doc(archive), doc(out))

        assertEquals("hello", File(out, "src/a.txt").readText())
        assertArrayEquals(big, File(out, "src/sub/deeper/b.bin").readBytes())
        assertTrue(File(out, "src/empty").isDirectory)
        // No MIME-derived extension left on the extracted names.
        assertEquals(setOf("a.txt", "sub", "empty"), File(out, "src").list()!!.toSet())
    }

    @Test
    fun unzipOverwritesExistingFiles() = runBlocking {
        file("src/a.txt", "new".toByteArray())
        val archive = emptyFile("out.zip")
        WZip.zipAwait(context, listOf(doc(File(root, "src/a.txt"))), doc(archive))

        val out = File(root, "out").apply { mkdirs() }
        File(out, "a.txt").writeText("old contents that are longer")
        WZip.unzipAwait(context, doc(archive), doc(out))

        assertEquals("new", File(out, "a.txt").readText())
        assertEquals(listOf("a.txt"), out.list()!!.toList())
    }

    @Test
    fun unzipRejectsZipSlipEntries() = runBlocking {
        val archive = File(root, "evil.zip")
        ZipOutputStream(FileOutputStream(archive)).use { zos ->
            zos.putNextEntry(ZipEntry("ok.txt")); zos.write(1); zos.closeEntry()
            zos.putNextEntry(ZipEntry("../escaped.txt")); zos.write(2); zos.closeEntry()
        }
        val out = File(root, "nested/out").apply { mkdirs() }

        try {
            WZip.unzipAwait(context, doc(archive), doc(out))
            fail("Expected ZipException")
        } catch (e: ZipException) {
            assertTrue(e.message!!.contains("../escaped.txt"))
        }
        assertFalse(File(root, "nested/escaped.txt").exists())
    }

    @Test
    fun streamFailuresReachOnError() {
        // A valid archive cut short in the middle of its data.
        file("src/data.bin", Random(2).nextBytes(512 * 1024))
        val archive = emptyFile("full.zip")
        runBlocking { WZip.zipAwait(context, listOf(doc(File(root, "src/data.bin"))), doc(archive)) }
        val truncated = file("truncated.zip", archive.readBytes().copyOf(archive.length().toInt() / 2))
        val out = File(root, "out").apply { mkdirs() }

        val result = Recorder()
        WZip.unzip(context, doc(truncated), doc(out), "t", result, deliverOnMainThread = false)
        assertTrue(result.done.await(30, TimeUnit.SECONDS))
        assertNotNull(result.error)
        assertEquals(WZipCallback.Mode.UNZIP, result.errorMode)
    }

    @Test
    fun invalidParametersReachOnError() {
        val result = Recorder()
        WZip.zip(context, emptyList(), doc(emptyFile("x.zip")), "t", result, deliverOnMainThread = false)
        assertTrue(result.done.await(5, TimeUnit.SECONDS))
        assertTrue(result.error is java.security.InvalidParameterException)
    }

    @Test
    fun cancellingZipDeletesArchive() {
        file("src/big.bin", Random(3).nextBytes(16 * 1024 * 1024))
        val archive = emptyFile("out.zip")
        val result = Recorder(cancelOnFirstProgress = true)

        result.task = WZip.zip(context, listOf(doc(File(root, "src"))), doc(archive), "z", result,
            deliverOnMainThread = false)
        assertTrue(result.done.await(30, TimeUnit.SECONDS))

        assertTrue("completed=${result.completed} error=${result.error}", result.cancelled)
        assertFalse(result.completed)
        assertFalse(archive.exists())
        assertTrue(result.task!!.isFinished)
    }

    @Test
    fun cancellingUnzipRemovesExtractedFiles() {
        file("src/one.bin", Random(4).nextBytes(8 * 1024 * 1024))
        file("src/sub/two.bin", Random(5).nextBytes(8 * 1024 * 1024))
        val archive = emptyFile("out.zip")
        runBlocking { WZip.zipAwait(context, listOf(doc(File(root, "src"))), doc(archive)) }
        val out = File(root, "out").apply { mkdirs() }
        File(out, "keep.txt").writeText("pre-existing")

        val result = Recorder(cancelOnFirstProgress = true)
        result.task = WZip.unzip(context, doc(archive), doc(out), "u", result, deliverOnMainThread = false)
        assertTrue(result.done.await(30, TimeUnit.SECONDS))

        assertTrue("completed=${result.completed} error=${result.error}", result.cancelled)
        assertEquals(listOf("keep.txt"), out.list()!!.toList())
    }

    @Test
    fun cancellingCoroutineDeletesArchive() = runBlocking {
        file("src/big.bin", Random(6).nextBytes(16 * 1024 * 1024))
        val archive = emptyFile("out.zip")
        val started = CompletableDeferred<Unit>()

        val job = async(Dispatchers.Default) {
            WZip.zipAwait(context, listOf(doc(File(root, "src"))), doc(archive)) { started.complete(Unit) }
        }
        started.await()
        job.cancel()
        try {
            job.await()
            fail("Expected cancellation")
        } catch (expected: CancellationException) {
        }
        assertFalse(archive.exists())
    }

    @Test
    fun callbacksArriveOnMainThreadByDefault() {
        file("src/a.txt", "hi".toByteArray())
        val threads = mutableListOf<Boolean>()
        val done = CountDownLatch(1)
        val callback = object : Recorder() {
            override fun onStart(worker: String, mode: WZipCallback.Mode) {
                threads += Looper.myLooper() == Looper.getMainLooper()
            }

            override fun onZipComplete(worker: String, zipFile: DocumentFile) {
                threads += Looper.myLooper() == Looper.getMainLooper()
                done.countDown()
            }
        }
        WZip.zip(context, listOf(doc(File(root, "src"))), doc(emptyFile("out.zip")), "m", callback)
        assertTrue(done.await(30, TimeUnit.SECONDS))
        assertEquals(listOf(true, true), threads)
    }

    private open class Recorder(private val cancelOnFirstProgress: Boolean = false) : WZipCallback {
        val done = CountDownLatch(1)
        @Volatile var task: WZipTask? = null
        @Volatile var error: Exception? = null
        @Volatile var errorMode: WZipCallback.Mode? = null
        @Volatile var cancelled = false
        @Volatile var completed = false

        override fun onStart(worker: String, mode: WZipCallback.Mode) {}

        override fun onProgress(worker: String, mode: WZipCallback.Mode, progress: WZipProgress) {
            if (cancelOnFirstProgress) {
                // The task handle is assigned right after zip()/unzip() returns.
                while (task == null) Thread.sleep(1)
                task!!.cancel()
            }
        }

        override fun onZipComplete(worker: String, zipFile: DocumentFile) {
            completed = true; done.countDown()
        }

        override fun onUnzipComplete(worker: String, extractedFolder: DocumentFile) {
            completed = true; done.countDown()
        }

        override fun onError(worker: String, e: Exception, mode: WZipCallback.Mode) {
            error = e; errorMode = mode; done.countDown()
        }

        override fun onCancelled(worker: String, mode: WZipCallback.Mode) {
            cancelled = true; done.countDown()
        }
    }
}
