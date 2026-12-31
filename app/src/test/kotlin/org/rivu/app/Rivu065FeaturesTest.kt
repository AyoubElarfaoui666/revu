package org.rivu.app

import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import java.util.Locale

class Rivu065FeaturesTest {
    private val now = 1_800_000_000_000L
    private fun ch(letter: Char) = "https://www.youtube.com/channel/UC" + letter.toString().repeat(22)
    private fun vid(
        id: String,
        title: String,
        author: String = "Creator",
        authorUrl: String = ch('A'),
        duration: Long = 240,
        uploadedAt: Long = now - HOUR,
        liveNow: Boolean = false,
        short: Boolean = false,
        views: Long = 10_000,
        uploaded: String = "",
        details: String = "",
        language: String = "",
    ) = Video(
        url = "https://www.youtube.com/watch?v=" + id.padEnd(11, '0'),
        title = title,
        author = author,
        authorUrl = authorUrl,
        duration = duration,
        views = views,
        uploaded = uploaded,
        short = short,
        uploadedAt = uploadedAt,
        liveNow = liveNow,
        details = details,
        language = language,
        observed = now,
    )

    @Test fun downloadOptionsOfferEveryAdaptiveVideoResolutionAndAudioQuality() {
        val info = StreamInfo(0, "https://www.youtube.com/watch?v=dltest00001", "https://www.youtube.com/watch?v=dltest00001", StreamType.VIDEO_STREAM, "dltest00001", "Demo", 0).apply {
            duration = 600
            videoStreams = emptyList() // Mirrors live YouTube where combined=0!
            videoOnlyStreams = listOf(
                VideoStream.Builder().setId("v2160").setContent("https://cdn.example/2160.webm", true).setMediaFormat(MediaFormat.WEBM).setIsVideoOnly(true).setResolution("2160p60").build(),
                VideoStream.Builder().setId("v1080p60").setContent("https://cdn.example/1080p60.mp4", true).setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("1080p60").build(),
                VideoStream.Builder().setId("v1080").setContent("https://cdn.example/1080.mp4", true).setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("1080p").build(),
                VideoStream.Builder().setId("v720").setContent("https://cdn.example/720.mp4", true).setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("720p").build(),
                VideoStream.Builder().setId("v480").setContent("https://cdn.example/480.mp4", true).setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("480p").build(),
                VideoStream.Builder().setId("v360").setContent("https://cdn.example/360.mp4", true).setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("360p").build(),
            )
            audioStreams = listOf(
                AudioStream.Builder().setId("a_m4a_128").setContent("https://cdn.example/audio128.m4a", true).setMediaFormat(MediaFormat.M4A).setAverageBitrate(128).setAudioTrackType(AudioTrackType.ORIGINAL).setAudioLocale(Locale.ENGLISH).build(),
                AudioStream.Builder().setId("a_webm_160").setContent("https://cdn.example/audio160.webm", true).setMediaFormat(MediaFormat.WEBMA).setAverageBitrate(160).setAudioTrackType(AudioTrackType.ORIGINAL).setAudioLocale(Locale.ENGLISH).build(),
                AudioStream.Builder().setId("a_m4a_48").setContent("https://cdn.example/audio48.m4a", true).setMediaFormat(MediaFormat.M4A).setAverageBitrate(48).setAudioTrackType(AudioTrackType.ORIGINAL).setAudioLocale(Locale.ENGLISH).build(),
            )
        }
        val options = buildDownloadOptions(info, sdkInt = 35)
        val videos = options.filterNot { it.isAudioOnly }
        val audios = options.filter { it.isAudioOnly }

        assertEquals(listOf("2160p60", "1080p60", "1080p", "720p", "480p", "360p"), videos.map { it.resolution })
        // 4K WebM pairs with WebM audio; 1080p60 MP4 pairs with M4A audio for clean lossless muxing.
        assertEquals("webm", videos.first { it.resolution == "2160p60" }.extension)
        assertEquals("https://cdn.example/audio160.webm", videos.first { it.resolution == "2160p60" }.audioUrl)
        assertEquals("mp4", videos.first { it.resolution == "1080p60" }.extension)
        assertEquals("https://cdn.example/audio128.m4a", videos.first { it.resolution == "1080p60" }.audioUrl)

        assertEquals(listOf(160, 128, 48), audios.map { it.bitrateKbps })
        assertTrue(audios.all { it.audioUrl == null })
    }

    @Test fun downloadsKeepTheSelectedAudioLanguageAcrossContainerChoices() {
        val info = StreamInfo(0, "https://example.org/watch", "https://example.org/watch", StreamType.VIDEO_STREAM, "test", "Demo", 0).apply {
            videoStreams = listOf(VideoStream.Builder().setId("combined").setContent("https://example.org/combined.mp4", true)
                .setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(false).setResolution("360p").build())
            videoOnlyStreams = listOf(
                VideoStream.Builder().setId("mp4").setContent("https://example.org/video.mp4", true)
                    .setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("720p").build(),
                VideoStream.Builder().setId("webm").setContent("https://example.org/video.webm", true)
                    .setMediaFormat(MediaFormat.WEBM).setIsVideoOnly(true).setResolution("480p").build(),
            )
            audioStreams = listOf(
                AudioStream.Builder().setId("original").setAudioTrackId("original").setAudioTrackType(AudioTrackType.ORIGINAL)
                    .setAudioLocale(Locale.ENGLISH).setContent("https://example.org/english.m4a", true)
                    .setMediaFormat(MediaFormat.M4A).setAverageBitrate(128).build(),
                AudioStream.Builder().setId("dubbed").setAudioTrackId("arabic").setAudioTrackType(AudioTrackType.DUBBED)
                    .setAudioLocale(Locale.forLanguageTag("ar")).setContent("https://example.org/arabic.webm", true)
                    .setMediaFormat(MediaFormat.WEBMA).setAverageBitrate(128).build(),
            )
        }
        val choices = buildDownloadOptions(info, "arabic", sdkInt = 35)
        assertTrue(choices.any { !it.isAudioOnly })
        assertTrue(choices.none { it.url == "https://example.org/video.mp4" || it.url == "https://example.org/combined.mp4" })
        assertTrue(choices.filterNot { it.isAudioOnly }.all { it.audioUrl == "https://example.org/arabic.webm" })
        assertTrue(choices.filter { it.isAudioOnly }.all { it.url == "https://example.org/arabic.webm" })
        assertTrue("A missing selected track must not silently use another language", buildDownloadOptions(info, "missing", sdkInt = 35).isEmpty())
    }

    @Test fun defaultDownloadDoesNotSwitchOriginalLanguageToMatchAContainer() {
        val info = StreamInfo(0, "https://example.org/watch", "https://example.org/watch", StreamType.VIDEO_STREAM, "test", "Demo", 0).apply {
            videoOnlyStreams = listOf(
                VideoStream.Builder().setId("mp4").setContent("https://example.org/video.mp4", true)
                    .setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("720p").build(),
                VideoStream.Builder().setId("webm").setContent("https://example.org/video.webm", true)
                    .setMediaFormat(MediaFormat.WEBM).setIsVideoOnly(true).setResolution("480p").build(),
            )
            audioStreams = listOf(
                AudioStream.Builder().setId("orig").setAudioTrackId("orig").setAudioTrackType(AudioTrackType.ORIGINAL)
                    .setContent("https://example.org/original.webm", true).setMediaFormat(MediaFormat.WEBMA).setAverageBitrate(128).build(),
                AudioStream.Builder().setId("dub").setAudioTrackId("dub").setAudioTrackType(AudioTrackType.DUBBED)
                    .setContent("https://example.org/dubbed.m4a", true).setMediaFormat(MediaFormat.M4A).setAverageBitrate(128).build(),
            )
        }
        val video = buildDownloadOptions(info, sdkInt = 35).single { !it.isAudioOnly }
        assertEquals("https://example.org/original.webm", video.audioUrl)
        assertEquals("https://example.org/video.webm", video.url)
    }

    @Test fun webmAudioIsNotOfferedForMuxingOnOlderAndroidWhenItsCodecIsUnknown() {
        val info = StreamInfo(0, "https://example.org/watch", "https://example.org/watch", StreamType.VIDEO_STREAM, "test", "Demo", 0).apply {
            videoOnlyStreams = listOf(VideoStream.Builder().setId("webm").setContent("https://example.org/video.webm", true)
                .setMediaFormat(MediaFormat.WEBM).setIsVideoOnly(true).setResolution("720p").build())
            audioStreams = listOf(AudioStream.Builder().setId("webm-audio").setContent("https://example.org/audio.webm", true)
                .setMediaFormat(MediaFormat.WEBMA).setAverageBitrate(128).build())
        }
        assertTrue(buildDownloadOptions(info, sdkInt = 26).none { !it.isAudioOnly })
        assertTrue(buildDownloadOptions(info, sdkInt = 29).any { !it.isAudioOnly })
        assertTrue("Audio can still be downloaded directly", buildDownloadOptions(info, sdkInt = 26).any { it.isAudioOnly })
    }

    @Test fun av1Mp4MuxingIsOfferedOnlyOnSupportedAndroidVersions() {
        val tag = ItagItem(9001, ItagItem.ItagType.VIDEO_ONLY, MediaFormat.MPEG_4, "720p").apply { codec = "av01.0.05M.08" }
        val info = StreamInfo(0, "https://example.org/watch", "https://example.org/watch", StreamType.VIDEO_STREAM, "test", "Demo", 0).apply {
            videoOnlyStreams = listOf(VideoStream.Builder().setId("av1").setContent("https://example.org/video.mp4", true)
                .setMediaFormat(MediaFormat.MPEG_4).setIsVideoOnly(true).setResolution("720p").setItagItem(tag).build())
            audioStreams = listOf(AudioStream.Builder().setId("aac").setContent("https://example.org/audio.m4a", true)
                .setMediaFormat(MediaFormat.M4A).setAverageBitrate(128).build())
        }
        assertTrue(buildDownloadOptions(info, sdkInt = 33).none { !it.isAudioOnly })
        assertTrue(buildDownloadOptions(info, sdkInt = 34).any { !it.isAudioOnly })
    }

    @Test fun musicTopSongsPlaylistDynamicallyScalesFromOneToTwentyFiveWithNoDuplicatesAndOfficialOnly() {
        val song1Official = vid("song1off", "Kifak Inta", author = "Fairuz - Topic", authorUrl = ch('A'), details = "Music")
        val song1Mv = vid("song1mv0", "Fairuz - Kifak Inta (Official Music Video)", author = "Fairuz Official", authorUrl = ch('B'), details = "Music")
        val song1Lyrics = vid("song1lyr", "Fairuz - Kifak Inta (Lyrics Video)", author = "Lyrics Fan", authorUrl = ch('C'), details = "Music")
        val song1SpedUp = vid("song1spd", "Fairuz - Kifak Inta (Sped Up + Reverb)", author = "Speed Edits", authorUrl = ch('D'), details = "Music")

        // 1. Only 1 liked song -> playlist contains exactly 1 song!
        val oneSongData = LibraryData(liked = listOf(song1Official))
        val singlePlaylist = MusicPolicy.topLikedSongsPlaylist(oneSongData, maxSize = 25)
        assertEquals(1, singlePlaylist.size)
        assertEquals(song1Official.url, singlePlaylist.single().video.url)

        // 2. Duplicate uploads collapse into 1 official song with aggregated listen counts; unofficial sped-up excluded!
        val dupData = LibraryData(
            liked = listOf(song1Lyrics),
            history = listOf(song1Official, song1Mv, song1Lyrics, song1SpedUp),
            signals = listOf(
                ViewSignal(song1Official.url, 400_000, now - HOUR, title = song1Official.title, authorUrl = song1Official.authorUrl, effectiveMs = 400_000, coverageMs = 240_000, playCount = 3),
                ViewSignal(song1Mv.url, 300_000, now - 2 * HOUR, title = song1Mv.title, authorUrl = song1Mv.authorUrl, effectiveMs = 300_000, coverageMs = 240_000, playCount = 2),
                ViewSignal(song1Lyrics.url, 300_000, now - 3 * HOUR, title = song1Lyrics.title, authorUrl = song1Lyrics.authorUrl, effectiveMs = 300_000, coverageMs = 240_000, playCount = 4),
                ViewSignal(song1SpedUp.url, 500_000, now - HOUR, title = song1SpedUp.title, authorUrl = song1SpedUp.authorUrl, effectiveMs = 500_000, coverageMs = 240_000, playCount = 10),
            ),
        )
        val deduped = MusicPolicy.topLikedSongsPlaylist(dupData, maxSize = 25)
        assertEquals("Duplicates of the same song must collapse to 1 official entry", 1, deduped.size)
        assertEquals("Official Topic track must win over lyrics reupload", song1Official.url, deduped.single().video.url)
        assertEquals("Listen counts across duplicates must aggregate (3 + 2 + 4 = 9)", 9, deduped.single().listenCount)

        // 3. 32 distinct official songs -> capped at 25 and ranked strictly by listen count descending!
        val manySongs = List(32) { i ->
            vid(
                id = "trk${i.toString().padStart(5, '0')}",
                title = "Artist $i - Symphony Song Number $i (Official Audio)",
                author = "Artist $i - Topic",
                authorUrl = ch(('A' + (i % 20))),
                details = "Music",
            )
        }
        val manySignals = manySongs.mapIndexed { idx, v ->
            val plays = idx + 1 // Song 31 has 32 plays, Song 30 has 31 plays, ..., Song 0 has 1 play
            ViewSignal(v.url, plays * 200_000L, now - idx * 60_000L, title = v.title, authorUrl = v.authorUrl, effectiveMs = plays * 200_000L, coverageMs = 240_000L, playCount = plays)
        }
        val fullData = LibraryData(liked = manySongs, history = manySongs, signals = manySignals)
        val top25 = MusicPolicy.topLikedSongsPlaylist(fullData, maxSize = 25)
        assertEquals(25, top25.size)
        assertEquals(32, top25.first().listenCount)
        assertEquals(8, top25.last().listenCount)
        assertTrue(top25.zipWithNext().all { (a, b) -> a.listenCount >= b.listenCount })
    }

    @Test fun podcastsUseSubjectsFromLikedVideosAcrossHomeSubsAndShorts() {
        val likedHome = vid("lk1", "Anthropic Claude AI Agents Explained", author = "Tech Channel", authorUrl = ch('A'), details = "Science & Technology AI")
        val likedSubs = vid("lk2", "SpaceX Starship Mars Exploration Physics", author = "Space Daily", authorUrl = ch('B'), details = "Science Astronomy")
        val likedShort = vid("lk3", "Kotlin Programming Tips in 45 Seconds", author = "Dev Shorts", authorUrl = ch('C'), short = true, duration = 45)
        val data = LibraryData(liked = listOf(likedHome, likedSubs, likedShort))

        val subjects = RecommendationEngine.podcastSubjects(data, now)
        assertTrue("Expected AI or Space or Programming in $subjects", subjects.any { it in setOf("AI", "Space", "Programming", "Technology") })

        val queries = topicDiscoveryQueries(Route.podcasts(), null, data, slot = 0L)
        assertTrue(
            "Podcast queries should reflect liked video subjects: $queries",
            queries.any { q -> q.contains("AI", true) || q.contains("Space", true) || q.contains("Programming", true) || q.contains("Technology", true) },
        )

        val aiPodcast = vid("podAi", "Artificial Intelligence & Claude Agents Deep Dive Podcast", author = "AI Show", authorUrl = ch('D'), duration = 3600)
        val cookingPodcast = vid("podCk", "Sourdough Baking Recipe Full Podcast Episode", author = "Baker Show", authorUrl = ch('E'), duration = 3600)
        val ranked = HybridRanker.rank(listOf(cookingPodcast, aiPodcast), data, Route.podcasts(), now)
        assertEquals("Podcast matching liked-video subject must rank #1", aiPodcast.url, ranked.first().video.url)
    }

    @Test fun liveFeedAlwaysPlacesRealTimeSubscribedChannelsFirstAndRejectsScheduled() {
        val subLive = vid("subLiv", "Subscribed News Live Stream", author = "My Sub Channel", authorUrl = ch('S'), duration = -1, views = 250, liveNow = true)
        val viralOtherLive = vid("othLiv", "Viral Non-Subscribed Live Stream", author = "Huge Streamer", authorUrl = ch('X'), duration = -1, views = 500_000, liveNow = true)
        val scheduledLive = vid("schLiv", "Upcoming Live Premiere", author = "My Sub Channel", authorUrl = ch('S'), duration = -1, liveNow = true, uploaded = "Premieres in 3 hours")

        assertTrue(subLive.isActiveRealTimeLive(now))
        assertFalse("Scheduled premiere must not count as real-time live", scheduledLive.isActiveRealTimeLive(now))

        val data = LibraryData(subscriptions = listOf(Subscription(ch('S'), "My Sub Channel", "")))
        val filtered = FeedPolicy(data, Route.live(), now).filter(listOf(viralOtherLive, subLive, scheduledLive))
        assertEquals(2, filtered.size)

        val ranked = HybridRanker.rank(filtered, data, Route.live(), now)
        assertEquals("Subscribed live channel must rank strictly #1 ahead of viral non-sub live", subLive.url, ranked.first().video.url)

        val published = FeedPolicy(data, Route.live(), now).publish(listOf(viralOtherLive, subLive))
        assertEquals("FeedPolicy.publish must preserve subscribed live channel first", subLive.url, published.first().url)

        // Live notification dedupe helper
        val fresh = newChannelLiveStreams(emptySet(), listOf(subLive, scheduledLive), now)
        assertEquals(listOf(subLive), fresh)
        assertTrue(newChannelLiveStreams(setOf(canonicalVideoUrl(subLive.url)), listOf(subLive), now).isEmpty())
    }

    @Test fun topSongsRouteAndDownloadCollectionSubtitlesAreConsistent() {
        val topRoute = Route.topSongs()
        assertEquals(RouteKind.TOP_SONGS, topRoute.kind)
        assertEquals(DestinationId.TOP_SONGS, topRoute.destination)
        assertEquals(AgePolicy.UNRESTRICTED, topRoute.destination.agePolicy())
        assertEquals("Your Top Songs", routeTitle(topRoute))

        val v = vid("subv1", "Clip")
        val videoDl = DownloadEntry(1L, v, label = "Video · 1080p · MP4", isAudioOnly = false, state = DownloadState.COMPLETED)
        val audioDl = DownloadEntry(2L, v, label = "Audio · 128 kbps · M4A", isAudioOnly = true, state = DownloadState.COMPLETED)
        assertEquals("On this device · 0 videos", downloadCollectionSubtitle(emptyList(), "On this device"))
        assertEquals("On this device · 1 video", downloadCollectionSubtitle(listOf(videoDl), "On this device"))
        assertEquals("On this device · 2 videos", downloadCollectionSubtitle(listOf(videoDl, videoDl.copy(id = 3L)), "On this device"))
        assertEquals("On this device · 1 audio", downloadCollectionSubtitle(listOf(audioDl), "On this device"))
        assertEquals("Playlist · On this device · 1 video · 1 audio", downloadCollectionSubtitle(listOf(videoDl, audioDl), "Playlist · On this device"))
    }
}
