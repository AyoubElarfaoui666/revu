package org.rivu.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

data class DownloadOption(
    val id: String,
    val label: String,
    val detail: String,
    val url: String,
    val audioUrl: String? = null,
    val extension: String,
    val mime: String,
    val isAudioOnly: Boolean = false,
    val resolution: String = "",
    val bitrateKbps: Int = 0,
    val estimatedBytes: Long = 0L,
)

data class ActiveDownloadProgress(
    val id: Long,
    val state: DownloadState,
    val percent: Int = 0,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
    val fileUri: String? = null,
)

/** Keep byte-by-byte transfer updates from overwhelming the UI. */
internal class DownloadProgressGate(private val clock: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private var lastState: DownloadState? = null
    private var lastPublishedAt: Long? = null

    fun shouldPublish(state: DownloadState): Boolean {
        val now = clock()
        val previous = lastPublishedAt
        val publish = state != lastState || state == DownloadState.COMPLETED || state == DownloadState.FAILED ||
            previous == null || now < previous || now - previous >= 250L
        if (publish) {
            lastState = state
            lastPublishedAt = now
        }
        return publish
    }
}

private fun Stream.isDirectHttp(): Boolean =
    isUrl && content.isNotBlank() && deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP

private fun videoCodecRankForDownload(stream: VideoStream): Int {
    val codec = runCatching { stream.codec.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
    val mime = stream.format?.mimeType.orEmpty().lowercase(Locale.ROOT)
    return when {
        codec.startsWith("avc") || (mime == "video/mp4" && !codec.startsWith("av01") && !codec.startsWith("vp")) -> 0
        codec.startsWith("vp9") || codec.startsWith("vp09") || mime == "video/webm" -> 1
        codec.startsWith("av01") -> 2
        else -> 1
    }
}

private fun formatFileSizeApprox(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes >= 1_000_000_000L -> String.format(Locale.ROOT, "~%.1f GB", bytes / 1e9)
    bytes >= 1_000_000L -> String.format(Locale.ROOT, "~%.1f MB", bytes / 1e6)
    bytes >= 1_000L -> String.format(Locale.ROOT, "~%d KB", bytes / 1_000L)
    else -> "~$bytes B"
}

private fun estimateStreamBytes(bitrateBps: Long, durationSec: Long): Long {
    if (bitrateBps <= 0L || durationSec <= 0L) return 0L
    return (bitrateBps * durationSec) / 8L
}

private fun audioStreamTrackId(stream: AudioStream): String =
    stream.audioTrackId?.takeIf { it.isNotBlank() }
        ?: stream.audioLocale?.toLanguageTag()?.takeIf { it.isNotBlank() && it != "und" }
        ?: stream.audioTrackName?.takeIf { it.isNotBlank() }
        ?: "default"

/**
 * Build selectable Video (any available resolution, including adaptive video+audio pairs)
 * and Audio-only download options from extracted StreamInfo.
 */
internal fun buildDownloadOptions(
    info: StreamInfo,
    preferredAudioTrackId: String? = null,
    sdkInt: Int = Build.VERSION.SDK_INT,
): List<DownloadOption> {
    val duration = info.duration.coerceAtLeast(0L)
    val allAudios = info.audioStreams.filter { it.isDirectHttp() }.sortedWith(
        compareByDescending<AudioStream> { preferredAudioTrackId != null && audioStreamTrackId(it) == preferredAudioTrackId }
            .thenByDescending { it.audioTrackType == AudioTrackType.ORIGINAL }
            .thenByDescending { it.format?.mimeType == "audio/mp4" }
            .thenByDescending { it.averageBitrate },
    )
    val preferredAudios = if (preferredAudioTrackId != null) {
        // A selected language must not silently turn into a different track.
        allAudios.filter { audioStreamTrackId(it) == preferredAudioTrackId }
    } else {
        val origId = allAudios.firstOrNull()?.let(::audioStreamTrackId)
        if (origId != null) allAudios.filter { audioStreamTrackId(it) == origId }.ifEmpty { allAudios } else allAudios
    }

    val bestMp4Audio = preferredAudios.firstOrNull {
        val codec = runCatching { it.codec.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        (it.format?.mimeType.equals("audio/mp4", true) || it.format?.suffix.equals("m4a", true)) &&
            !codec.startsWith("opus") && !codec.startsWith("vorbis")
    }
    val bestWebmAudio = preferredAudios.firstOrNull {
        val codec = runCatching { it.codec.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        val isWebm = it.format?.mimeType.equals("audio/webm", true) || it.format?.suffix.equals("webm", true) || it.format?.suffix.equals("opus", true)
        // Android's WebM muxer supports Opus from API 29. For an unspecified
        // WebM codec, avoid offering a pair that may fail on older devices.
        isWebm && (codec.isBlank() || codec.startsWith("opus") || codec.startsWith("vorbis")) &&
            (codec.startsWith("vorbis") || sdkInt >= 29)
    }

    // 1. Video options across EVERY resolution (combined progressive + adaptive video-only paired with compatible audio).
    // A muxed stream does not identify its embedded language, so only use it
    // when the user has not explicitly selected a different audio track.
    val combinedVideos = if (preferredAudioTrackId == null) info.videoStreams.filter { it.isDirectHttp() && !it.isVideoOnly() } else emptyList()
    val adaptiveVideos = info.videoOnlyStreams.filter { it.isDirectHttp() }

    data class VideoChoice(
        val resolution: String,
        val video: VideoStream,
        val audio: AudioStream?,
        val containerExt: String,
        val containerMime: String,
        val rank: Int,
    )

    val videoChoicesByRes = LinkedHashMap<String, VideoChoice>()
    fun consider(choice: VideoChoice) {
        val existing = videoChoicesByRes[choice.resolution]
        if (existing == null || choice.rank < existing.rank) {
            videoChoicesByRes[choice.resolution] = choice
        }
    }

    for (v in combinedVideos) {
        val res = v.getResolution().trim()
        if (res.isEmpty()) continue
        val ext = v.format?.suffix?.takeIf { it.isNotBlank() } ?: "mp4"
        val mime = v.format?.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4"
        val rank = if (mime.equals("video/mp4", true)) 0 else 4
        consider(VideoChoice(res, v, null, ext, mime, rank))
    }

    for (v in adaptiveVideos) {
        val res = v.getResolution().trim()
        if (res.isEmpty()) continue
        val vMime = v.format?.mimeType.orEmpty().lowercase(Locale.ROOT)
        val codecRank = videoCodecRankForDownload(v)
        val codec = runCatching { v.codec.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        val isMp4Video = vMime == "video/mp4" || v.format?.suffix.equals("mp4", true)
        val isWebmVideo = vMime == "video/webm" || v.format?.suffix.equals("webm", true)
        when {
            isMp4Video && bestMp4Audio != null && !codec.startsWith("vp") &&
                (!codec.startsWith("av01") || sdkInt >= 34) -> {
                val rank = when (codecRank) {
                    0 -> 1 // H.264 + AAC -> universal lossless MP4
                    else -> 3 // AV1/other MP4 + AAC -> MP4
                }
                consider(VideoChoice(res, v, bestMp4Audio, "mp4", "video/mp4", rank))
            }
            isWebmVideo && bestWebmAudio != null && !codec.startsWith("av01") &&
                !codec.startsWith("avc") && !codec.startsWith("hev") && !codec.startsWith("hvc") -> {
                consider(VideoChoice(res, v, bestWebmAudio, "webm", "video/webm", 2))
            }
        }
    }

    val videoOptions = videoChoicesByRes.values
        .sortedWith(
            compareByDescending<VideoChoice> { resolutionHeight(it.resolution) }
                .thenByDescending { resolutionFps(it.resolution) },
        )
        .map { choice ->
            val vBitrate = runCatching { choice.video.bitrate.toLong() }.getOrDefault(0L).coerceAtLeast(0L)
            val aBitrate = (choice.audio?.averageBitrate?.toLong()?.coerceAtLeast(0L) ?: 0L) * 1000L
            val estBytes = estimateStreamBytes(vBitrate + aBitrate, duration)
            val sizeText = formatFileSizeApprox(estBytes)
            val qualityBadge = when {
                resolutionHeight(choice.resolution) >= 2160 -> "4K"
                resolutionHeight(choice.resolution) >= 1440 -> "2K"
                resolutionHeight(choice.resolution) >= 1080 -> "Full HD"
                resolutionHeight(choice.resolution) >= 720 -> "HD"
                else -> ""
            }
            val detail = listOf(
                choice.containerExt.uppercase(Locale.ROOT),
                qualityBadge,
                "Video + Audio",
                sizeText,
            ).filter(String::isNotBlank).joinToString(" · ")
            DownloadOption(
                id = "video:${choice.resolution}:${choice.containerExt}",
                label = choice.resolution,
                detail = detail,
                url = choice.video.content,
                audioUrl = choice.audio?.content,
                extension = choice.containerExt,
                mime = choice.containerMime,
                isAudioOnly = false,
                resolution = choice.resolution,
                bitrateKbps = ((vBitrate + aBitrate) / 1000L).toInt(),
                estimatedBytes = estBytes,
            )
        }

    // 2. Audio-only options across available bitrates & formats.
    val hasMultipleAudioTracks = allAudios.distinctBy(::audioStreamTrackId).size > 1
    val audioOptions = preferredAudios
        .sortedWith(
            compareByDescending<AudioStream> { it.averageBitrate }
                .thenByDescending { it.format?.mimeType == "audio/mp4" },
        )
        .distinctBy { stream ->
            val ext = stream.format?.suffix?.lowercase(Locale.ROOT) ?: "m4a"
            val br = stream.averageBitrate.coerceAtLeast(0)
            "$br|$ext|${audioStreamTrackId(stream)}"
        }
        .map { stream ->
            val ext = stream.format?.suffix?.takeIf { it.isNotBlank() } ?: "m4a"
            val mime = stream.format?.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mp4"
            val br = stream.averageBitrate.coerceAtLeast(0)
            val estBytes = estimateStreamBytes(br.toLong() * 1000L, duration)
            val sizeText = formatFileSizeApprox(estBytes)
            val trackName = stream.audioTrackName?.takeIf { it.isNotBlank() && hasMultipleAudioTracks }.orEmpty()
            val label = if (br > 0) "$br kbps · ${ext.uppercase(Locale.ROOT)}" else "Audio · ${ext.uppercase(Locale.ROOT)}"
            val detail = listOf("Audio only", trackName, sizeText).filter(String::isNotBlank).joinToString(" · ")
            DownloadOption(
                id = "audio:$br:$ext:${audioStreamTrackId(stream)}",
                label = label,
                detail = detail,
                url = stream.content,
                audioUrl = null,
                extension = ext,
                mime = mime,
                isAudioOnly = true,
                bitrateKbps = br,
                estimatedBytes = estBytes,
            )
        }

    return videoOptions + audioOptions
}

internal object MediaDownloader {
    private const val QUEUE_PREFS = "rivu_download_specs"
    private const val NOTIF_CHANNEL = "rivu_downloads"
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val CHUNK_BYTES = 4L * 1024L * 1024L
    private val contentRangePattern = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
    private val unsatisfiedRangePattern = Regex("bytes\\s+\\*/(\\d+)", RegexOption.IGNORE_CASE)

    private data class ContentRange(val start: Long, val end: Long, val total: Long?)

    private fun contentRange(value: String?): ContentRange? {
        val match = contentRangePattern.matchEntire(value?.trim().orEmpty()) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val totalText = match.groupValues[3]
        val total = if (totalText == "*") null else totalText.toLongOrNull() ?: return null
        if (end < start || end == Long.MAX_VALUE || (total != null && end >= total)) return null
        return ContentRange(start, end, total)
    }

    private val _progress = MutableStateFlow<Map<Long, ActiveDownloadProgress>>(emptyMap())
    val progress = _progress.asStateFlow()
    private val lastDownloadId = AtomicLong()
    private val downloadStateLock = Any()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun specsPrefs(context: Context) = context.getSharedPreferences(QUEUE_PREFS, Context.MODE_PRIVATE)

    internal fun updateProgress(update: ActiveDownloadProgress) {
        _progress.update { it + (update.id to update) }
    }

    internal fun clearProgress(id: Long) {
        _progress.update { it - id }
    }

    internal fun nextDownloadId(now: Long = System.currentTimeMillis()): Long =
        lastDownloadId.updateAndGet { previous -> maxOf(now, previous + 1L) }

    fun enqueue(context: Context, video: Video, option: DownloadOption): DownloadEntry {
        val downloadId = nextDownloadId()
        val displayLabel = if (option.isAudioOnly) "Audio · ${option.label}" else "Video · ${option.label} · ${option.extension.uppercase(Locale.ROOT)}"
        val entry = DownloadEntry(
            id = downloadId,
            video = video,
            label = displayLabel,
            mime = option.mime,
            fileUri = "",
            isAudioOnly = option.isAudioOnly,
            state = DownloadState.QUEUED,
        )
        val spec = JSONObject().apply {
            put("id", downloadId)
            put("title", video.title)
            put("videoUrl", canonicalVideoUrl(video.url))
            put("url", option.url)
            put("audioUrl", option.audioUrl.orEmpty())
            put("extension", option.extension)
            put("mime", option.mime)
            put("label", displayLabel)
            put("isAudioOnly", option.isAudioOnly)
        }
        specsPrefs(context).edit(commit = true) { putString("spec:$downloadId", spec.toString()) }
        updateProgress(ActiveDownloadProgress(downloadId, DownloadState.QUEUED, 0))
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val work = OneTimeWorkRequestBuilder<MediaDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putLong("downloadId", downloadId).build())
            .addTag("rivu-download-$downloadId")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("rivu_dl_$downloadId", ExistingWorkPolicy.REPLACE, work)
        return entry
    }

    fun cancel(context: Context, downloadId: Long) {
        // Keep cancellation and terminal persistence ordered, so a canceled
        // worker cannot recreate the state after it has been removed.
        synchronized(downloadStateLock) {
            specsPrefs(context).edit(commit = true) { remove("spec:$downloadId") }
            LibraryStore(context).clearDownloadState(downloadId)
        }
        WorkManager.getInstance(context).cancelUniqueWork("rivu_dl_$downloadId")
        clearProgress(downloadId)
        cancelNotification(context, downloadId)
    }

    internal fun cancelNotification(context: Context, id: Long) {
        NotificationManagerCompat.from(context).cancel((id.hashCode() and Int.MAX_VALUE) xor 0x3A21)
    }

    internal fun readSpec(context: Context, downloadId: Long): JSONObject? =
        specsPrefs(context).getString("spec:$downloadId", null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    internal fun removeSpec(context: Context, downloadId: Long) {
        specsPrefs(context).edit { remove("spec:$downloadId") }
    }

    internal fun persistFinalState(context: Context, downloadId: Long, state: DownloadState, fileUri: String) {
        synchronized(downloadStateLock) {
            val videoUrl = readSpec(context, downloadId)?.optString("videoUrl").orEmpty()
            if (videoUrl.isNotBlank()) LibraryStore(context).recordDownloadState(downloadId, videoUrl, state, fileUri)
        }
    }

    internal suspend fun downloadStreamToFile(
        url: String,
        target: File,
        httpClient: OkHttpClient = client,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ) {
        target.parentFile?.mkdirs()
        var downloaded = 0L
        var totalSize = -1L
        RandomAccessFile(target, "rw").use { output ->
            output.setLength(0L)
            val buffer = ByteArray(32 * 1024)
            var failures = 0
            while (true) {
                coroutineContext.ensureActive()
                // Roll back any bytes a failed disk write may have left behind.
                output.setLength(downloaded)
                output.seek(downloaded)
                val requestStart = downloaded
                val requestedEnd = if (totalSize > 0L) {
                    minOf(requestStart + CHUNK_BYTES - 1L, totalSize - 1L)
                } else requestStart + CHUNK_BYTES - 1L
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://www.youtube.com/")
                    .header("Range", "bytes=$requestStart-$requestedEnd")
                    .build()
                var finishedStream = false
                try {
                    httpClient.newCall(request).execute().use responseUse@{ response ->
                        when (response.code) {
                            416 -> {
                                val reported = unsatisfiedRangePattern.matchEntire(response.header("Content-Range").orEmpty().trim())
                                    ?.groupValues?.get(1)?.toLongOrNull()
                                if (downloaded <= 0L || reported != downloaded || (totalSize >= 0L && totalSize != downloaded)) {
                                    throw IOException("Media server rejected an incomplete range")
                                }
                                finishedStream = true
                                return@responseUse
                            }
                            200, 206 -> Unit
                            else -> throw IOException("HTTP ${response.code} downloading media")
                        }
                        val body = response.body ?: throw IOException("Empty media body")
                        val expectedBytes = if (response.code == 200) {
                            // A server may ignore Range even after previous chunks. Its full
                            // response replaces those chunks, never append it to them.
                            output.setLength(0L)
                            output.seek(0L)
                            downloaded = 0L
                            body.contentLength().takeIf { it >= 0L }.also { totalSize = it ?: -1L }
                        } else {
                            val range = contentRange(response.header("Content-Range"))
                                ?: throw IOException("Invalid media Content-Range")
                            if (range.start != requestStart || range.end > requestedEnd) {
                                throw IOException("Media server returned the wrong byte range")
                            }
                            if (range.total != null) {
                                if (totalSize >= 0L && totalSize != range.total) throw IOException("Media size changed during download")
                                totalSize = range.total
                            }
                            val length = range.end - range.start + 1L
                            if (body.contentLength() >= 0L && body.contentLength() != length) {
                                throw IOException("Media range length does not match response body")
                            }
                            length
                        }
                        var received = 0L
                        body.byteStream().use { input ->
                            while (expectedBytes == null || received < expectedBytes) {
                                coroutineContext.ensureActive()
                                val readSize = if (expectedBytes == null) buffer.size else minOf(buffer.size.toLong(), expectedBytes - received).toInt()
                                val count = input.read(buffer, 0, readSize)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                downloaded += count
                                received += count
                                onProgress(downloaded, totalSize)
                            }
                        }
                        if (expectedBytes != null && received != expectedBytes) {
                            throw IOException("Media response ended before its declared length")
                        }
                        if (response.code == 200 || (totalSize > 0L && downloaded == totalSize)) {
                            finishedStream = true
                        }
                    }
                    failures = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    if (++failures >= 3) throw e
                }
                if (finishedStream) break
            }
        }
        if (downloaded <= 0L) throw IOException("Downloaded file was empty")
    }

    /** Losslessly remux adaptive video-only + audio-only tracks into one playable MP4 or WebM container. */
    internal fun muxVideoAndAudio(videoFile: File, audioFile: File, outputFile: File, isWebm: Boolean) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            val videoTrackIdx = (0 until videoExtractor.trackCount).firstOrNull { idx ->
                videoExtractor.getTrackFormat(idx).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw IOException("No video track found in downloaded stream")
            videoExtractor.selectTrack(videoTrackIdx)
            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)

            audioExtractor.setDataSource(audioFile.absolutePath)
            val audioTrackIdx = (0 until audioExtractor.trackCount).firstOrNull { idx ->
                audioExtractor.getTrackFormat(idx).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("No audio track found in downloaded stream")
            audioExtractor.selectTrack(audioTrackIdx)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)

            val format = if (isWebm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            muxer = MediaMuxer(outputFile.absolutePath, format)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInput = maxOf(
                1024 * 1024,
                if (videoFormat.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) videoFormat.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                if (audioFormat.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) audioFormat.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
            )
            val buffer = ByteBuffer.allocateDirect(maxInput)
            val info = MediaCodec.BufferInfo()

            fun copyTrack(extractor: MediaExtractor, outTrack: Int) {
                var lastPts = 0L
                while (true) {
                    buffer.clear()
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    val pts = extractor.sampleTime.coerceAtLeast(0L)
                    info.presentationTimeUs = if (pts < lastPts) lastPts else pts
                    lastPts = info.presentationTimeUs
                    val rawFlags = extractor.sampleFlags
                    info.flags = if ((rawFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }
            }

            copyTrack(videoExtractor, outVideoTrack)
            copyTrack(audioExtractor, outAudioTrack)
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    /** The final local copy can take seconds on large files. Stop at a chunk
     * boundary on cancellation, before making a partial row visible. */
    internal suspend fun copyDownload(source: File, output: java.io.OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        FileInputStream(source).use { input ->
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                copied += count
            }
        }
        if (copied == 0L || copied != source.length()) throw IOException("Incomplete local download")
        coroutineContext.ensureActive()
    }

    internal suspend fun publishToDownloads(context: Context, source: File, filename: String, mime: String): String {
        return if (Build.VERSION.SDK_INT >= 29) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Rivu")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Couldn’t create destination file in Downloads/Rivu")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    copyDownload(source, out)
                } ?: throw IOException("Couldn’t write to Downloads/Rivu")
                coroutineContext.ensureActive()
                if (resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) != 1) {
                    throw IOException("Could not finalize download")
                }
                uri.toString()
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "Rivu").apply { mkdirs() }
            val dest = File(dir, filename)
            val partial = File.createTempFile("rivu-", ".part", dir)
            try {
                FileOutputStream(partial).use { copyDownload(source, it) }
                coroutineContext.ensureActive()
                if (!partial.renameTo(dest)) throw IOException("Could not finalize download")
                Uri.fromFile(dest).toString()
            } finally {
                partial.delete()
            }
        }
    }

    @SuppressLint("MissingPermission")
    internal fun notifyDownload(context: Context, downloadId: Long, title: String, subtitle: String, percent: Int?, ongoing: Boolean) {
        if (!UploadNotifications.permissionGranted(context)) return
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(NotificationChannel(NOTIF_CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Video and audio download progress"
        })
        val notifId = (downloadId.hashCode() and Int.MAX_VALUE) xor 0x3A21
        val openIntent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(context, notifId, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, NOTIF_CHANNEL)
            .setSmallIcon(R.drawable.ic_rivu_notification)
            .setColor(android.graphics.Color.rgb(255, 0, 51))
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(pending)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(ongoing)
            .setAutoCancel(!ongoing)
        if (percent != null && ongoing) {
            builder.setProgress(100, percent.coerceIn(0, 100), percent < 0)
        }
        runCatching { manager.notify(notifId, builder.build()) }
    }
}

class MediaDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        val downloadId = inputData.getLong("downloadId", -1L)
        if (downloadId < 0L) return@withContext Result.failure()
        val spec = MediaDownloader.readSpec(context, downloadId) ?: return@withContext Result.failure()
        val title = spec.optString("title", "Rivu video").ifBlank { "Rivu video" }
        val primaryUrl = spec.optString("url")
        val audioUrl = spec.optString("audioUrl")
        val extension = spec.optString("extension", "mp4").ifBlank { "mp4" }
        val mime = spec.optString("mime", "video/mp4").ifBlank { "video/mp4" }
        val label = spec.optString("label", "Media")
        val workDir = File(context.cacheDir, "rivu-dl-$downloadId").apply { mkdirs() }
        val primaryTemp = File(workDir, "primary.tmp")
        val audioTemp = File(workDir, "audio.tmp")
        val muxedTemp = File(workDir, "muxed.$extension")

        var lastNotifAt = 0L
        val progressGate = DownloadProgressGate()
        fun report(state: DownloadState, pct: Int, downloaded: Long = 0L, total: Long = 0L, error: String? = null, fileUri: String? = null) {
            if (!progressGate.shouldPublish(state)) return
            MediaDownloader.updateProgress(ActiveDownloadProgress(downloadId, state, pct, downloaded, total, error, fileUri))
            val now = System.currentTimeMillis()
            if (state == DownloadState.COMPLETED || state == DownloadState.FAILED || now - lastNotifAt >= 700L) {
                lastNotifAt = now
                val sub = when (state) {
                    DownloadState.DOWNLOADING -> if (pct >= 0) "$label · $pct%" else "$label · Downloading…"
                    DownloadState.MUXING -> "$label · Combining video & audio…"
                    DownloadState.COMPLETED -> "$label · Saved to Downloads/Rivu"
                    DownloadState.FAILED -> error ?: "Download failed"
                    else -> "$label · Preparing…"
                }
                MediaDownloader.notifyDownload(
                    context,
                    downloadId,
                    title,
                    sub,
                    percent = if (state == DownloadState.DOWNLOADING || state == DownloadState.MUXING) pct else null,
                    ongoing = state == DownloadState.DOWNLOADING || state == DownloadState.MUXING,
                )
            }
        }

        try {
            report(DownloadState.DOWNLOADING, 0)
            val needsMux = audioUrl.isNotBlank()
            val videoShare = if (needsMux) 78 else 96
            MediaDownloader.downloadStreamToFile(primaryUrl, primaryTemp) { got, total ->
                val pct = if (total > 0L) ((got * videoShare) / total).toInt().coerceIn(0, videoShare) else -1
                report(DownloadState.DOWNLOADING, pct, got, total)
            }
            val finalSource = if (needsMux) {
                MediaDownloader.downloadStreamToFile(audioUrl, audioTemp) { got, total ->
                    val audioPct = if (total > 0L) ((got * 16) / total).toInt().coerceIn(0, 16) else 8
                    report(DownloadState.DOWNLOADING, videoShare + audioPct, got, total)
                }
                report(DownloadState.MUXING, 95)
                MediaDownloader.muxVideoAndAudio(
                    videoFile = primaryTemp,
                    audioFile = audioTemp,
                    outputFile = muxedTemp,
                    isWebm = extension.equals("webm", true) || mime.equals("video/webm", true),
                )
                muxedTemp
            } else {
                primaryTemp
            }
            val safeName = title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(88).ifBlank { "Rivu_media" }
            val filename = "$safeName-$downloadId.$extension"
            val publishedUri = MediaDownloader.publishToDownloads(context, finalSource, filename, mime)
            MediaDownloader.persistFinalState(context, downloadId, DownloadState.COMPLETED, publishedUri)
            report(DownloadState.COMPLETED, 100, fileUri = publishedUri)
            MediaDownloader.removeSpec(context, downloadId)
            Result.success()
        } catch (e: CancellationException) {
            MediaDownloader.clearProgress(downloadId)
            MediaDownloader.cancelNotification(context, downloadId)
            throw e
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            android.util.Log.w("RivuDownload", "Download failed: ${e.javaClass.simpleName}")
            MediaDownloader.persistFinalState(context, downloadId, DownloadState.FAILED, "")
            report(DownloadState.FAILED, 0, error = "Download failed · Retry from video menu")
            MediaDownloader.removeSpec(context, downloadId)
            Result.failure()
        } finally {
            workDir.deleteRecursively()
        }
    }

}
