package org.rivu.app

import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

internal data class MediaTrack(val url: String, val mime: String?)
internal data class PlaybackSource(val primary: MediaTrack, val audio: MediaTrack? = null)

private fun Stream.direct() = isUrl && content.isNotBlank() && deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
private fun Stream.track() = MediaTrack(content, format?.mimeType)
private fun Stream.manifest(): PlaybackSource? {
    val mime = when (deliveryMethod) {
        DeliveryMethod.HLS -> "application/x-mpegURL"
        DeliveryMethod.DASH -> "application/dash+xml"
        else -> return null
    }
    val url = manifestUrl?.takeIf { it.isNotBlank() } ?: content.takeIf { isUrl && it.isNotBlank() } ?: return null
    return PlaybackSource(MediaTrack(url, mime))
}
private fun height(label: String) = label.takeWhile(Char::isDigit).toIntOrNull() ?: 0

internal class PlaybackSources(info: StreamInfo) {
    private val audio = info.audioStreams.filter { it.direct() }.sortedWith(
        compareByDescending<AudioStream> { it.audioTrackType == AudioTrackType.ORIGINAL }
            .thenByDescending { it.format?.mimeType == "audio/mp4" }
            .thenByDescending { it.averageBitrate }
    ).firstOrNull()?.track()
    private val video = (info.videoStreams + info.videoOnlyStreams).filter {
        it.direct() && (!it.isVideoOnly() || audio != null)
    }
    val qualities = video.map { it.getResolution() }.filter { it.isNotBlank() }.distinct().sortedByDescending(::height)
    private val audioOnly = info.streamType in setOf(StreamType.AUDIO_STREAM, StreamType.AUDIO_LIVE_STREAM, StreamType.POST_LIVE_AUDIO_STREAM)
    private val manifests = listOfNotNull(
        info.hlsUrl?.takeIf { it.isNotBlank() }?.let { PlaybackSource(MediaTrack(it, "application/x-mpegURL")) },
        info.dashMpdUrl?.takeIf { it.isNotBlank() }?.let { PlaybackSource(MediaTrack(it, "application/dash+xml")) },
    ) + info.videoStreams.mapNotNull { it.manifest() } +
        info.videoOnlyStreams.filter { !it.manifestUrl.isNullOrBlank() }.mapNotNull { it.manifest() } +
        (if (audioOnly) info.audioStreams.mapNotNull { it.manifest() } else emptyList())

    fun candidates(quality: String): List<PlaybackSource> {
        val target = if (quality == "Auto") 720 else height(quality)
        val sorted = video.sortedWith(compareBy<VideoStream> {
            if (it.getResolution() == quality) 0 else if (height(it.getResolution()) in 1..target) 1 else 2
        }.thenBy { kotlin.math.abs(target - height(it.getResolution())) }
            .thenBy { it.isVideoOnly() }.thenByDescending { it.format?.mimeType == "video/mp4" })
        fun pick(stream: VideoStream) =
            PlaybackSource(stream.track(), if (stream.isVideoOnly()) audio else null)
        // Try distinct delivery paths before spending retries on another encode of the same format.
        return buildList {
            if (quality == "Auto") addAll(manifests.take(1))
            sorted.firstOrNull()?.let { add(pick(it)) }
            sorted.firstOrNull { !it.isVideoOnly() }?.let { add(pick(it)) }
            addAll(manifests)
            sorted.forEach { add(pick(it)) }
            if (audioOnly) audio?.let { add(PlaybackSource(it)) }
        }.distinct().take(5)
    }
}
