package org.rivu.app

import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Stream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

internal data class MediaTrack(val url: String, val mime: String?)
internal data class PlaybackSource(val primary: MediaTrack, val audio: MediaTrack? = null)
internal data class AudioChoice(val id: String, val label: String, val language: String?)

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
internal fun resolutionHeight(label: String): Int = label.takeWhile(Char::isDigit).toIntOrNull() ?: 0
internal fun resolutionFps(label: String): Int =
    label.substringAfter('p', "").takeWhile(Char::isDigit).toIntOrNull() ?: 30
private fun height(label: String) = resolutionHeight(label)

/** Prefer broadly supported H.264/MP4 over VP9/AV1 at the same resolution to reduce decoder failures. */
private fun codecCompatibilityRank(stream: VideoStream): Int {
    val codec = runCatching { stream.codec.orEmpty().lowercase() }.getOrDefault("")
    val mime = stream.format?.mimeType.orEmpty().lowercase()
    return when {
        codec.startsWith("avc") || (mime == "video/mp4" && !codec.startsWith("av01") && !codec.startsWith("vp")) -> 0
        codec.startsWith("vp9") || codec.startsWith("vp09") || mime == "video/webm" -> 1
        codec.startsWith("av01") -> 2
        else -> 1
    }
}

internal class PlaybackSources(info: StreamInfo) {
    private val audioStreams = info.audioStreams.filter { it.direct() }.sortedWith(
        compareByDescending<AudioStream> { it.audioTrackType == AudioTrackType.ORIGINAL }
            .thenByDescending { it.format?.mimeType == "audio/mp4" }
            .thenByDescending { it.averageBitrate },
    )
    private fun audioId(stream: AudioStream): String = stream.audioTrackId?.takeIf { it.isNotBlank() }
        ?: stream.audioLocale?.toLanguageTag()?.takeIf { it.isNotBlank() && it != "und" }
        ?: stream.audioTrackName?.takeIf { it.isNotBlank() }
        ?: "default"
    private val audio = audioStreams.firstOrNull()?.track()

    // Direct streams contain one language per URL. Offer them only when there is a
    // separate video stream that can actually be paired with the chosen audio.
    val audioChoices: List<AudioChoice> = if (info.videoOnlyStreams.any { it.direct() }) {
        audioStreams.distinctBy(::audioId).map { stream ->
            val language = stream.audioLocale?.toLanguageTag()?.takeIf { it.isNotBlank() && it != "und" }
            val name = stream.audioTrackName?.takeIf { it.isNotBlank() }
                ?: stream.audioLocale?.getDisplayName(java.util.Locale.getDefault())?.takeIf { it.isNotBlank() }
                ?: "Original audio"
            AudioChoice(audioId(stream), name, language)
        }
    } else emptyList()

    private val video = (info.videoStreams + info.videoOnlyStreams).filter {
        it.direct() && (!it.isVideoOnly() || audio != null)
    }

    val qualities = video.map { it.getResolution() }.filter { it.isNotBlank() }.distinct().sortedWith(
        compareByDescending<String>(::resolutionHeight).thenByDescending(::resolutionFps)
    )

    private val audioOnly = info.streamType in setOf(
        StreamType.AUDIO_STREAM,
        StreamType.AUDIO_LIVE_STREAM,
        StreamType.POST_LIVE_AUDIO_STREAM,
    )

    private val manifests = (
        listOfNotNull(
            info.hlsUrl?.takeIf { it.isNotBlank() }?.let { PlaybackSource(MediaTrack(it, "application/x-mpegURL")) },
            info.dashMpdUrl?.takeIf { it.isNotBlank() }?.let { PlaybackSource(MediaTrack(it, "application/dash+xml")) },
        ) + info.videoStreams.mapNotNull { it.manifest() } +
            info.videoOnlyStreams.filter { !it.manifestUrl.isNullOrBlank() }.mapNotNull { it.manifest() } +
            (if (audioOnly) info.audioStreams.mapNotNull { it.manifest() } else emptyList())
        ).distinct()

    fun candidates(quality: String, audioTrackId: String? = null): List<PlaybackSource> {
        val matchingAudios = if (audioTrackId != null) {
            audioStreams.filter { audioId(it) == audioTrackId }
        } else {
            val defaultId = audioStreams.firstOrNull()?.let(::audioId)
            if (defaultId != null) audioStreams.filter { audioId(it) == defaultId } else audioStreams
        }
        val selectedAudio = matchingAudios.firstOrNull()?.track()
        val alternateAudio = matchingAudios.drop(1).firstOrNull {
            it.content != selectedAudio?.url && it.format?.mimeType != selectedAudio?.mime
        }?.track() ?: matchingAudios.drop(1).firstOrNull { it.content != selectedAudio?.url }?.track()
        // Never silently substitute a different language after the user selected one.
        if (audioTrackId != null && selectedAudio == null) return emptyList()
        val target = if (quality == "Auto") 720 else height(quality)
        val sorted = video.filter { audioTrackId == null || it.isVideoOnly() }.sortedWith(
            compareBy<VideoStream> {
                if (it.getResolution() == quality) 0 else if (height(it.getResolution()) in 1..target) 1 else 2
            }.thenBy { kotlin.math.abs(target - height(it.getResolution())) }
                .thenBy { it.isVideoOnly() }
                .thenBy(::codecCompatibilityRank)
                .thenByDescending { it.format?.mimeType == "video/mp4" },
        )
        fun pick(stream: VideoStream, overrideAudio: MediaTrack? = null) =
            PlaybackSource(stream.track(), if (stream.isVideoOnly()) overrideAudio ?: selectedAudio ?: audio else null)

        // Order distinct delivery paths + compatible codec/lower quality + progressive + alternate audio fallback
        // so an expired/blocked HLS manifest, incompatible AV1 stream, or failed audio stream recovers cleanly.
        return buildList {
            if (quality == "Auto" && audioTrackId == null) addAll(manifests.take(1))
            sorted.firstOrNull()?.let { add(pick(it)) }
            val initial = sorted.firstOrNull()?.let { height(it.getResolution()) } ?: target
            val initialCodec = sorted.firstOrNull()?.let(::codecCompatibilityRank) ?: 0
            // Compatible codec alternative (e.g. H.264 if best pick was AV1/VP9)
            if (initialCodec > 0) {
                sorted.firstOrNull { codecCompatibilityRank(it) == 0 && height(it.getResolution()) in 1..initial }
                    ?.let { add(pick(it)) }
            }
            // Compatible lower quality step-down
            sorted.firstOrNull { height(it.getResolution()) in 1 until initial && codecCompatibilityRank(it) == 0 }
                ?.let { add(pick(it)) }
                ?: sorted.firstOrNull { height(it.getResolution()) in 1 until initial }?.let { add(pick(it)) }
            // Muxed progressive fallback when available
            sorted.firstOrNull { !it.isVideoOnly() }?.let { add(pick(it)) }
            // Alternate audio codec/stream fallback for adaptive video-only playback
            if (alternateAudio != null) {
                val compatVideo = sorted.firstOrNull { it.isVideoOnly() && codecCompatibilityRank(it) == 0 }
                    ?: sorted.firstOrNull { it.isVideoOnly() }
                compatVideo?.let { add(pick(it, alternateAudio)) }
            }
            // Reserve space for direct audio before adding further manifests: the
            // bounded fallback list must not discard it when many manifests exist.
            if (audioOnly) {
                (selectedAudio ?: audio)?.let { add(PlaybackSource(it)) }
                alternateAudio?.let { add(PlaybackSource(it)) }
            }
            if (audioTrackId == null) addAll(manifests)
            sorted.forEach { add(pick(it)) }
        }.distinct().take(6)
    }
}
