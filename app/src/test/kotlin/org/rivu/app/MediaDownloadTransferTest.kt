package org.rivu.app

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class MediaDownloadTransferTest {
    @get:Rule val files = TemporaryFolder()

    private fun response(request: Request, code: Int, range: String?, body: ResponseBody): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
            .apply { if (range != null) header("Content-Range", range) }.body(body).build()

    private fun interruptedBody(bytes: ByteArray, limit: Int): ResponseBody = object : ResponseBody() {
        private val data = object : Source {
            private var offset = 0
            override fun read(sink: Buffer, byteCount: Long): Long {
                if (offset >= limit) throw IOException("simulated connection loss")
                val count = minOf(byteCount.toInt(), limit - offset, 64)
                sink.write(bytes, offset, count)
                offset += count
                return count.toLong()
            }
            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = bytes.size.toLong()
        override fun source(): BufferedSource = data
    }

    @Test fun interruptedRangeResumesAtTheLastWrittenByte() = runBlocking {
        val bytes = ByteArray(1024) { (it * 31).toByte() }
        val ranges = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val range = requireNotNull(request.header("Range"))
            ranges += range
            val start = range.substringAfter("bytes=").substringBefore('-').toInt()
            val slice = bytes.copyOfRange(start, bytes.size)
            val body = if (ranges.size == 1) interruptedBody(slice, 256) else slice.toResponseBody()
            response(request, 206, "bytes $start-${bytes.lastIndex}/${bytes.size}", body)
        }.build()
        val target = files.newFile()
        MediaDownloader.downloadStreamToFile("https://example.test/media", target, client) { _, _ -> }
        assertArrayEquals(bytes, target.readBytes())
        assertTrue("Retry must resume after bytes already written: $ranges", ranges[1].startsWith("bytes=256-"))
    }

    @Test fun aServerIgnoringARangeRestartsInsteadOfAppendingTheFullFile() = runBlocking {
        val bytes = ByteArray(4 * 1024 * 1024 + 73) { (it * 17).toByte() }
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls++
            if (calls == 1) {
                val end = 4 * 1024 * 1024 - 1
                response(request, 206, "bytes 0-$end/${bytes.size}", bytes.copyOfRange(0, end + 1).toResponseBody())
            } else response(request, 200, null, bytes.toResponseBody())
        }.build()
        val target = files.newFile()
        MediaDownloader.downloadStreamToFile("https://example.test/media", target, client) { _, _ -> }
        assertEquals(2, calls)
        assertArrayEquals(bytes, target.readBytes())
    }

    @Test fun mismatchedContentRangeCannotBeAcceptedAsACompleteDownload() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 206, "bytes 5-7/10", byteArrayOf(1, 2, 3).toResponseBody())
        }.build()
        val target = files.newFile()
        try {
            MediaDownloader.downloadStreamToFile("https://example.test/media", target, client) { _, _ -> }
            fail("A response for the wrong byte range must fail")
        } catch (_: IOException) { }
    }

    @Test fun invalidRangeCompletionDoesNotMarkATruncatedFileAsComplete() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (calls == 1) response(chain.request(), 206, "bytes 0-2/*", byteArrayOf(1, 2, 3).toResponseBody())
            else response(chain.request(), 416, "bytes */10", byteArrayOf().toResponseBody())
        }.build()
        try {
            MediaDownloader.downloadStreamToFile("https://example.test/media", files.newFile(), client) { _, _ -> }
            fail("A 416 response cannot complete a partial file")
        } catch (_: IOException) { }
    }

    @Test fun unknownLengthCanFinishOnlyWhenTheServerConfirmsTheExactSize() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (calls == 1) response(chain.request(), 206, "bytes 0-2/*", byteArrayOf(1, 2, 3).toResponseBody())
            else response(chain.request(), 416, "bytes */3", byteArrayOf().toResponseBody())
        }.build()
        val target = files.newFile()
        MediaDownloader.downloadStreamToFile("https://example.test/media", target, client) { _, _ -> }
        assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
    }

    @Test fun aCompleteRangeDoesNotRequireReadingPastItsDeclaredEnd() = runBlocking {
        val bytes = ByteArray(128) { it.toByte() }
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (calls == 1) response(chain.request(), 206, "bytes 0-${bytes.lastIndex}/${bytes.size}", interruptedBody(bytes, bytes.size))
            else response(chain.request(), 416, "bytes */${bytes.size}", byteArrayOf().toResponseBody())
        }.build()
        val target = files.newFile()
        MediaDownloader.downloadStreamToFile("https://example.test/media", target, client) { _, _ -> }
        assertArrayEquals(bytes, target.readBytes())
        assertEquals("A fully received range should not need a second request", 1, calls)
    }

    @Test fun rapidProgressUpdatesAreThrottledButStateChangesAreImmediate() {
        var now = 0L
        val gate = DownloadProgressGate { now }
        assertTrue(gate.shouldPublish(DownloadState.DOWNLOADING))
        now = 249L
        assertFalse(gate.shouldPublish(DownloadState.DOWNLOADING))
        now = 250L
        assertTrue(gate.shouldPublish(DownloadState.DOWNLOADING))
        assertTrue(gate.shouldPublish(DownloadState.MUXING))
        assertTrue(gate.shouldPublish(DownloadState.COMPLETED))
    }

    @Test fun concurrentDownloadsKeepTheirProgressAndUniqueIds() = runBlocking {
        val ids = (1..8).map {
            async(Dispatchers.Default) {
                List(32) {
                    val id = MediaDownloader.nextDownloadId(42)
                    MediaDownloader.updateProgress(ActiveDownloadProgress(id, DownloadState.DOWNLOADING))
                    id
                }
            }
        }.awaitAll().flatten()
        try {
            assertEquals(ids.size, ids.toSet().size)
            assertTrue(ids.all { it in MediaDownloader.progress.value })
        } finally {
            ids.forEach(MediaDownloader::clearProgress)
        }
    }

    @Test fun localCopyHonorsCancellationBeforePublishingTheNextChunk() = runBlocking {
        val file = files.newFile()
        val bytes = ByteArray(200_000) { it.toByte() }
        file.writeBytes(bytes)
        val result = java.io.ByteArrayOutputStream()
        MediaDownloader.copyDownload(file, result)
        assertArrayEquals(bytes, result.toByteArray())

        val job = kotlinx.coroutines.Job()
        val interrupted = object : java.io.ByteArrayOutputStream() {
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                super.write(buffer, offset, length)
                job.cancel()
            }
        }
        val stopped = runCatching {
            kotlinx.coroutines.withContext(job) { MediaDownloader.copyDownload(file, interrupted) }
        }
        assertTrue(stopped.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(interrupted.size() in 1 until bytes.size)
    }

    @Test fun emptyLocalFileCannotBePublished() = runBlocking {
        val failure = runCatching { MediaDownloader.copyDownload(files.newFile(), java.io.ByteArrayOutputStream()) }
        assertTrue(failure.exceptionOrNull() is IOException)
    }
}
