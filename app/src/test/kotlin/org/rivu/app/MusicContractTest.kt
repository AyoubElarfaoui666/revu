package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class MusicContractTest {
    private val now = 1_800_000_000_000L
    private fun song(id: String, channel: Char, time: Long) = Video(
        url = "https://youtu.be/${id.padEnd(11, '_')}",
        title = "Artist $channel - Favorite song (Official Audio)",
        author = "Artist $channel - Topic",
        authorUrl = "https://www.youtube.com/channel/UC${channel.toString().repeat(22)}",
        duration = 240,
        uploadedAt = time,
        observed = now,
        details = "Music ",
    )

    @Test fun oldFavoriteStaysOutOfFreshFeedsButCanAppearInUpNext() {
        val old = song("favorite", 'A', now - 10L * 365 * 24 * HOUR)
        val fresh = song("new_song", 'A', now - HOUR)
        val unknown = song("unknown", 'B', 0)
        val feed = UserFeed(id = "music-feed", name = "My Music", topic = "music")
        for (mode in ModeId.entries) {
            val data = LibraryData(
                liked = listOf(old),
                subscriptions = listOf(Subscription(old.authorUrl, old.author, "")),
                custom = listOf(feed),
                prefs = Preferences(mode = mode),
            )
            assertEquals(listOf(old, fresh, unknown), FeedPolicy(data, Route.music(), now).filter(listOf(old, fresh, unknown)))
            for (route in listOf(Route.home(), Route.subs(), Route.podcasts(), feed.route())) {
                assertFalse("${mode.label}: ${route.destination}", old in FeedPolicy(data, route, now).filter(listOf(old)))
            }
            assertTrue(old in FeedPolicy(data, Route.upNext(), now).filter(listOf(old)))
            assertTrue(fresh in FeedPolicy(data, Route.home(), now).filter(listOf(fresh)))
            assertTrue(fresh in FeedPolicy(data, Route.subs(), now).filter(listOf(fresh)))
            assertEquals(listOf(old), FeedPolicy(data, Route(RouteKind.SEARCH, "favorite"), now).filter(listOf(old)))
        }
    }

    @Test fun musicNeverUsesAgeToBreakEqualScores() {
        val a = song("first", 'A', now - 12L * 365 * 24 * HOUR)
        val b = song("second", 'B', now - HOUR)
        val original = listOf(Ranked(a, .5, ""), Ranked(b, .5, ""))
        val swappedDates = original.map { it.copy(video = it.video.copy(uploadedAt = if (it.video == a) b.uploadedAt else a.uploadedAt)) }
        assertEquals(MusicPolicy.mixMusic(original, emptyMap()).map { it.video.url }, MusicPolicy.mixMusic(swappedDates, emptyMap()).map { it.video.url })
    }

    @Test fun futureOrScheduledLiveStreamsAreNotEligible() {
        val future = song("future", 'A', now + HOUR).copy(liveNow = true, duration = -1)
        val scheduled = song("scheduled", 'B', now - HOUR).copy(liveNow = true, duration = -1, uploaded = "Premieres tomorrow")
        assertTrue(FeedPolicy(LibraryData(), Route.live(), now).filter(listOf(future, scheduled)).isEmpty())
    }

    @Test fun musicRejectsBlockedAndNonMusicAndKeepsUnknownDates() {
        val allowed = song("allowed", 'A', 0)
        val blocked = song("blocked", 'B', 0)
        val interview = song("interview", 'C', 0).copy(title = "Interview with the artist")
        val data = LibraryData(prefs = Preferences(blocked = setOf(blocked.authorUrl)))
        assertEquals(listOf(allowed), FeedPolicy(data, Route.music(), now).filter(listOf(allowed, blocked, interview)))
    }
}
