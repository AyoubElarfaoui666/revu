package org.rivu.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class SearchFiltersTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z").toEpochMilli()
    private val utc = ZoneId.of("UTC")
    private fun video(id: String, duration: Long = 0, views: Long = -1, uploaded: String? = null) = Video(
        url = id, title = id, duration = duration, views = views,
        uploadedAt = uploaded?.let { Instant.parse(it).toEpochMilli() } ?: 0,
    )

    @Test fun durationBoundariesExcludeLiveUnknownAndNonVideoItems() {
        val items = listOf(video("unknown"), video("live", -1), video("short", 179), video("mediumStart", 180), video("mediumEnd", 1200), video("long", 1201), Video("channel", "Channel", duration = 200, kind = ItemKind.CHANNEL))
        fun results(duration: SearchDuration) = refineSearchResults(items, SearchRefinements(duration = duration), now, utc).map { it.url }
        assertEquals(listOf("short"), results(SearchDuration.SHORT))
        assertEquals(listOf("mediumStart", "mediumEnd"), results(SearchDuration.MEDIUM))
        assertEquals(listOf("long"), results(SearchDuration.LONG))
    }

    @Test fun uploadDateUsesTheLocalDayAndDoesNotGuessUnknownDates() {
        val items = listOf(video("yesterday", uploaded = "2026-12-08T23:59:59Z"), video("today", uploaded = "2026-12-09T00:00:00Z"), video("future", uploaded = "2026-12-10T00:00:00Z"), video("unknown"))
        val result = refineSearchResults(items, SearchRefinements(date = SearchDate.TODAY), now, utc)
        assertEquals(listOf("today"), result.map { it.url })
    }

    @Test fun sortIsStableAndKeepsMissingMetadataAndChannelsAfterVideos() {
        val items = listOf(video("unknown"), Video("channel", "Channel", views = 9999, kind = ItemKind.CHANNEL), video("small", views = 5), video("large", views = 100))
        assertEquals(listOf("large", "small", "unknown", "channel"), refineSearchResults(items, SearchRefinements(order = SearchOrder.POPULAR), now, utc).map { it.url })
        assertEquals(items, refineSearchResults(items, SearchRefinements(), now, utc))
    }

    @Test fun shortsAndRegularVideosHaveSeparateSearchViews() {
        val regular = video("regular", duration = 120)
        val short = video("short", duration = 30).copy(short = true)
        val channel = Video("channel", "Channel", kind = ItemKind.CHANNEL)
        val items = listOf(regular, short, channel)
        assertEquals(items, searchItemsForType(items, "all"))
        assertEquals(listOf(regular), searchItemsForType(items, "videos"))
        assertEquals(listOf(short), searchItemsForType(items, "shorts"))
        assertEquals(listOf(channel), searchItemsForType(listOf(channel), "channels"))
    }

    @Test fun liveFilterKeepsOnlyActiveBroadcasts() {
        val live = video("live", duration = -1).copy(liveNow = true)
        val replay = video("replay", duration = 3600)
        val unknownDuration = video("unknown", duration = -1)
        val channel = Video("channel", "Channel", duration = -1, kind = ItemKind.CHANNEL)
        assertEquals(listOf(live), searchItemsForType(listOf(replay, channel, unknownDuration, live), "live"))
        assertEquals(true, Route(RouteKind.HOME, "live now", "Live").isLiveDiscovery())
        assertEquals("NASA live", searchTermForRoute(Route(RouteKind.SEARCH, "NASA", filter = "live")))
        assertEquals("NASA LIVE", searchTermForRoute(Route(RouteKind.SEARCH, "NASA LIVE", filter = "live")))
    }

    @Test fun extractorSeparatesUnknownDurationFromLiveBroadcasts() {
        val unknown = org.schabi.newpipe.extractor.stream.StreamInfoItem(0, "unknown", "Unknown", org.schabi.newpipe.extractor.stream.StreamType.VIDEO_STREAM)
        unknown.duration = -1
        val live = org.schabi.newpipe.extractor.stream.StreamInfoItem(0, "live", "Live", org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM)
        assertEquals(false, ExtractorRepository.mapItem(unknown)!!.isLiveNow())
        assertEquals(0L, ExtractorRepository.mapItem(unknown)!!.duration)
        assertEquals(true, ExtractorRepository.mapItem(live)!!.isLiveNow())
    }
}
