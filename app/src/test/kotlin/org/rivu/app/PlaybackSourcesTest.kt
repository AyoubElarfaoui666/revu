package org.rivu.app

import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.*
import java.util.Locale

class PlaybackSourcesTest {
    private fun details() = StreamInfo(0, "https://example.org/v", "https://example.org/v", StreamType.VIDEO_STREAM, "test", "Test", 0)
    private fun video(quality: String, separate: Boolean = false) = VideoStream.Builder()
        .setId(quality).setContent("https://example.org/$quality", true).setMediaFormat(MediaFormat.MPEG_4)
        .setIsVideoOnly(separate).setResolution(quality).build()
    private fun audio() = AudioStream.Builder().setId("audio").setContent("https://example.org/audio", true)
        .setMediaFormat(MediaFormat.M4A).setAverageBitrate(128).build()

    @Test fun autoCanRecoverFromABrokenManifestAndAvoidsDuplicates() {
        val info = details().apply {
            hlsUrl = "https://example.org/index.m3u8"
            videoStreams = listOf(video("360p"), video("360p"))
        }
        assertEquals(listOf(info.hlsUrl, info.videoStreams.first().content),
            PlaybackSources(info).candidates("Auto").map { it.primary.url })
    }
    @Test fun qualityChooserOmitsUnpairedVideoAndKeepsCombinedFallback() {
        val info = details().apply {
            videoOnlyStreams = listOf(video("720p60", true))
            videoStreams = listOf(video("360p"))
        }
        assertEquals(listOf("360p"), PlaybackSources(info).qualities)
        info.audioStreams = listOf(audio())
        val choices = PlaybackSources(info)
        assertEquals(listOf("720p60", "360p"), choices.qualities)
        val attempts = choices.candidates("720p60")
        assertEquals(info.audioStreams.first().content, attempts.first().audio?.url)
        assertNull(attempts.last().audio)
    }
    @Test fun autoUses720p60AheadOf4kAndHonorsManualResolution() {
        val info = details().apply { videoStreams = listOf(video("2160p"), video("720p60"), video("1080p")) }
        val choices = PlaybackSources(info)
        assertTrue(choices.candidates("Auto").first().primary.url.endsWith("720p60"))
        assertTrue(choices.candidates("1080p").first().primary.url.endsWith("1080p"))
    }
    @Test fun audioOnlyDoesNotLookLikeSuccessfulVideoPlayback() {
        val info = details().apply { audioStreams = listOf(audio()) }
        assertTrue(PlaybackSources(info).candidates("Auto").isEmpty())
        info.streamType = StreamType.AUDIO_STREAM
        assertEquals(1, PlaybackSources(info).candidates("Auto").size)
    }
    @Test fun audioOnlyKeepsDirectFallbackWhenManyManifestsExist() {
        val manifests = (1..8).map { index ->
            AudioStream.Builder().setId("hls$index").setMediaFormat(MediaFormat.M4A).setAverageBitrate(128)
                .setDeliveryMethod(DeliveryMethod.HLS).setContent("https://example.org/$index.m3u8", true).build()
        }
        val info = details().apply {
            streamType = StreamType.AUDIO_LIVE_STREAM
            audioStreams = manifests + audio()
        }
        val candidates = PlaybackSources(info).candidates("Auto")
        assertTrue("The first candidate should use a manifest", candidates.first().primary.url.endsWith(".m3u8"))
        assertTrue("Direct audio must remain available within the bounded fallback list",
            candidates.any { it.primary.url == "https://example.org/audio" })
        assertTrue(candidates.size <= 6)
    }
    @Test fun adaptiveLiveManifestFromStreamIsUsable() {
        val info = details().apply {
            streamType = StreamType.LIVE_STREAM
            videoStreams = listOf(VideoStream.Builder().setId("live").setResolution("720p")
                .setIsVideoOnly(false).setMediaFormat(MediaFormat.MPEG_4)
                .setDeliveryMethod(DeliveryMethod.HLS).setManifestUrl("https://example.org/live.m3u8")
                .setContent("https://example.org/variant.m3u8", true).build())
        }
        assertEquals("https://example.org/live.m3u8", PlaybackSources(info).candidates("Auto").first().primary.url)
        assertEquals("application/x-mpegURL", PlaybackSources(info).candidates("Auto").first().primary.mime)
    }
    @Test fun audioOnlyManifestIsNotPresentedAsVideo() {
        val stream = AudioStream.Builder().setId("audio-live").setMediaFormat(MediaFormat.M4A).setAverageBitrate(128)
            .setDeliveryMethod(DeliveryMethod.HLS).setContent("https://example.org/audio.m3u8", true).build()
        val info = details().apply { audioStreams = listOf(stream) }
        assertTrue(PlaybackSources(info).candidates("Auto").isEmpty())
        info.streamType = StreamType.AUDIO_LIVE_STREAM
        assertEquals("https://example.org/audio.m3u8", PlaybackSources(info).candidates("Auto").first().primary.url)
    }
    @Test fun autoKeepsLowerQualityAndProgressiveFallbacksBeyondTwoCandidates() {
        val info = details().apply {
            hlsUrl = "https://example.org/index.m3u8"
            videoOnlyStreams = listOf(video("720p", true), video("480p", true))
            videoStreams = listOf(video("360p", false))
            audioStreams = listOf(audio())
        }
        val candidates = PlaybackSources(info).candidates("Auto")
        assertEquals(4, candidates.size)
        assertEquals("https://example.org/index.m3u8", candidates[0].primary.url)
        assertEquals("https://example.org/720p", candidates[1].primary.url)
        assertEquals("https://example.org/480p", candidates[2].primary.url)
        assertEquals("https://example.org/360p", candidates[3].primary.url)
        assertNull(candidates[3].audio)
    }
    @Test fun selectingADubKeepsThatAudioAcrossQualityAndFallbackCandidates() {
        fun dubbed(id: String, language: String, type: AudioTrackType) = AudioStream.Builder()
            .setId(id).setContent("https://example.org/$id", true).setMediaFormat(MediaFormat.M4A)
            .setAverageBitrate(128).setAudioTrackId(id).setAudioLocale(Locale.forLanguageTag(language))
            .setAudioTrackName(language).setAudioTrackType(type).build()
        val info = details().apply {
            hlsUrl = "https://example.org/master.m3u8"
            videoOnlyStreams = listOf(video("1080p", true), video("480p", true))
            videoStreams = listOf(video("360p"))
            audioStreams = listOf(dubbed("english", "en", AudioTrackType.ORIGINAL), dubbed("arabic", "ar", AudioTrackType.DUBBED))
        }
        val sources = PlaybackSources(info)
        assertEquals(listOf("english", "arabic"), sources.audioChoices.map { it.id })
        for (quality in listOf("Auto", "1080p", "480p")) {
            val attempts = sources.candidates(quality, "arabic")
            assertTrue(attempts.isNotEmpty())
            assertTrue(attempts.all { it.audio?.url == "https://example.org/arabic" })
            assertTrue(attempts.none { it.primary.url == info.hlsUrl || it.primary.url.endsWith("360p") })
        }
        assertTrue(sources.candidates("Auto", "missing").isEmpty())
        info.videoOnlyStreams = emptyList()
        assertTrue(PlaybackSources(info).audioChoices.isEmpty())
    }

    @Test fun alternateAudioCodecFallbackIsIncludedForAdaptivePlayback() {
        val aac = AudioStream.Builder().setId("aac").setContent("https://example.org/audio.m4a", true)
            .setMediaFormat(MediaFormat.M4A).setAverageBitrate(128).setAudioTrackId("orig").build()
        val opus = AudioStream.Builder().setId("opus").setContent("https://example.org/audio.webm", true)
            .setMediaFormat(MediaFormat.WEBMA).setAverageBitrate(160).setAudioTrackId("orig").build()
        val info = details().apply {
            videoOnlyStreams = listOf(video("720p", true), video("480p", true))
            audioStreams = listOf(aac, opus)
        }
        val candidates = PlaybackSources(info).candidates("Auto")
        assertTrue("Primary candidate uses M4A audio", candidates.first().audio?.url == "https://example.org/audio.m4a")
        assertTrue("Fallback list includes alternate WebM/Opus audio", candidates.any { it.audio?.url == "https://example.org/audio.webm" })
    }
}
