package org.rivu.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BackgroundFeedsTest {
    private val now = 1_800_000_000_000L
    private fun channel(id: Int) = "https://www.youtube.com/channel/UC" + id.toString().padStart(22, '0')
    private fun clip(id: Int, creator: Int = id) = Video(
        url = "https://youtu.be/" + id.toString().padStart(11, '0'),
        title = "Astronomy telescope science $id", author = "Creator $creator", authorUrl = channel(creator),
        duration = 1800, uploadedAt = now - HOUR, observed = now,
    )

    @Test fun sharedPoolIsRankedByDestinationAndRespectsLiveFreshness() = runBlocking {
        val data = LibraryData(subscriptions = listOf(Subscription(channel(1), "One", "")),
            prefs = Preferences(ai = true, hidden = setOf(canonicalVideoUrl(clip(9).url))))
        val recent = clip(2, 1).copy(uploadedAt = now - 1000)
        val track = clip(3).copy(title = "Artist - Song (Official Audio)", duration = 190, uploadedAt = now - 1000 * HOUR)
        val live = clip(4, 1).copy(liveNow = true)
        val podcast = clip(5).copy(title = "Astronomy podcast")
        val stale = clip(6).copy(liveNow = true, observed = now - LIVE_TTL_MS)
        val otherLive = clip(7).copy(liveNow = true)
        val pool = listOf(clip(1), recent, track, otherLive, live, podcast, stale, clip(9), podcast)
        val calls = mutableListOf<DestinationId>()
        val feeds = prepareBackgroundFeeds(data, pool, now, 100) { route, items ->
            assertTrue(items.isNotEmpty())
            calls.add(route.destination)
            null
        }
        fun videos(dest: DestinationId) = feeds.getValue(dest).map { it.video }
        assertEquals(setOf(clip(1), recent, podcast), videos(DestinationId.HOME).toSet())
        assertEquals(listOf(recent, clip(1)), videos(DestinationId.SUBS))
        assertEquals(listOf(track), videos(DestinationId.MUSIC))
        assertEquals(listOf(live, otherLive), videos(DestinationId.LIVE))
        assertEquals(listOf(podcast), videos(DestinationId.PODCASTS))
        assertEquals(feeds.keys - DestinationId.SUBS, calls.toSet())
    }

    @Test fun localizedPublicSearchesRequirePermissionAndNeverSendPrivateSeeds() {
        val options = DiscoveryOptions(enabled = true, refreshSubscriptions = false)
        val data = LibraryData(country = "JP", searches = listOf("private query"),
            prefs = Preferences(languages = listOf("ja"), topics = listOf("private topic"), musicSeeds = listOf("private artist")))
        fun plan(o: DiscoveryOptions, d: LibraryData = data) = DiscoveryTopics.planBackgroundSources(d, o, 0, false)
        val enabled = options.copy(publicFeeds = true)
        assertTrue(plan(options).isEmpty())
        assertTrue(plan(enabled.copy(enabled = false)).isEmpty())
        assertTrue(plan(enabled, data.copy(prefs = data.prefs.copy(privateMode = true))).isEmpty())
        val ja = discoveryLanguages.getValue("ja")
        assertEquals(setOf(ja.songs, ja.podcast, ja.live, ja.topics.first()), plan(enabled).map { it.route.value }.toSet())
        assertEquals(ja.live, plan(enabled).single { it.route.isLiveDiscovery() }.route.value)
        val approved = plan(enabled.copy(approvedTopics = setOf("astronomy")))
        assertTrue(approved.first().route.value.contains("astronomy"))
        assertEquals(4, approved.size)
        assertFalse(plan(enabled.copy(excluded = setOf(ja.songs))).any { it.route.value == ja.songs })
    }

    @Test fun coldStartMusicDoesNotAssumeRegionalStylesButKeepsExplicitChoices() {
        val data = LibraryData(country = "BR", prefs = Preferences(languages = listOf("pt")))
        val queries = (0..20).flatMap { MusicPolicy.discoveryQueries(data, it, now) }
        assertTrue(queries.contains(discoveryLanguages.getValue("pt").songs))
        assertFalse(queries.any { "gnawa" in it || "أغنية" in it || "chanson française" in it })
        val chosen = data.copy(prefs = data.prefs.copy(musicSeeds = listOf("Gnawa & Maghreb")))
        assertTrue(MusicPolicy.discoveryQueries(chosen, 0, now).any { "gnawa" in it })
    }
}
