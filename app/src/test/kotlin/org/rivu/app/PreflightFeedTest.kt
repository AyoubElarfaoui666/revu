package org.rivu.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PreflightFeedTest {
    private val now = 1_800_000_000_000L
    private fun channel(id: Int) = "https://www.youtube.com/channel/UC" + id.toString().padStart(22, '0')
    private fun video(id: Int, creator: Int = id) = Video(
        url = "https://youtu.be/" + id.toString().padStart(11, '0'),
        title = "Science and space episode $id", author = "Channel $creator", authorUrl = channel(creator),
        duration = 1800, observed = now, uploadedAt = now - HOUR,
    )
    private fun song(id: Int, creator: Int = id) = video(id, creator).copy(
        title = "Artist $creator - Track $id (Official Audio)", duration = 200, author = "Artist $creator - Topic",
    )

    @Test fun refreshPromotesDifferentVideosWithoutLosingTheRest() {
        val input = (1..15).map { video(it) }
        val seen = input.take(12).map { it.copy(url = canonicalVideoUrl(it.url)) }
        val refreshed = rotateHomeResults(input, seen)
        assertEquals(input.drop(12), refreshed.take(3))
        assertEquals(input.toSet(), refreshed.toSet())
        assertEquals(input.take(4), rotateHomeResults(input.take(4), input.take(4)))
    }

    @Test fun explicitInterestAndNewSourcesSurviveSuccessivePages() {
        val data = LibraryData(prefs = Preferences(topics = listOf("Science", "History", "Cooking", "Travel", "Cars")))
        val pages = (0..3).map { page ->
            RecommendationEngine.homeDiscoveryPlan(data, page, now).filterIsInstance<RecommendationEngine.HomeSource.Search>()
        }
        assertTrue(pages.all { page -> page.size <= 3 && page.first().label == "Science" })
        assertEquals(5, pages.flatten().distinctBy { it.label }.size)
    }

    @Test fun generatedSearchesAvoidPersonalIdentifiersAndUrls() {
        val data = LibraryData(searches = listOf("name@example.org", "https://example.org", "phone 12345678", "Science"))
        val queries = RecommendationEngine.homeDiscoveryPlan(data, 0, now)
            .filterIsInstance<RecommendationEngine.HomeSource.Search>().map { it.query } +
            topicDiscoveryQueries(Route.live(), null, data)
        assertTrue(queries.any { "Science" in it })
        assertTrue(queries.none { "example" in it || "12345678" in it })
        assertNull(DiscoveryTopics.sanitizeOutboundPhrase("word ".repeat(20) + "name@example.org"))
    }

    @Test fun singleCreatorStillHasAFullPageIncludingAtTheBoundary() {
        val clips = (1..7).map { video(it, 1) }
        val ranked = HybridRanker.rank(clips, LibraryData(), Route.home(), now, priorTail = clips.take(1))
        assertEquals(clips.drop(1).toSet(), ranked.map { it.video }.toSet())
        val songs = (1..7).map { song(it, 1) }
        val music = HybridRanker.rank(songs, LibraryData(), Route.music(), now, priorTail = songs.take(1))
        assertEquals(songs.drop(1).toSet(), music.map { it.video }.toSet())
        assertEquals(songs, FeedPolicy(LibraryData(), Route.music(), now).publish(songs))
    }

    @Test fun subscriptionRefreshKeepsOnlyPendingOrUnavailableChannelsAndStillFiltersThem() {
        val old = (1..4).map { video(it) }
        val latest = video(5, 1).copy(uploadedAt = now - 50)
        val data = LibraryData(subscriptions = old.map { Subscription(it.authorUrl, it.author, "") },
            prefs = Preferences(hidden = setOf(canonicalVideoUrl(old[3].url))))
        val result = subscriptionPage(data, old, listOf(latest), listOf(channel(1), channel(2)), now)
        assertEquals(listOf(latest, old[2]), result)
        assertTrue(subscriptionPage(data, old, emptyList(), emptyList(), now + 200 * HOUR).isEmpty())
    }

    @Test fun smallSubscriptionsGetATurnWithoutMovingTopChannels() {
        val subs = (1..35).map { Subscription(channel(it), "Creator $it", "") }
        val data = LibraryData(subscriptions = subs, prefs = Preferences(muted = setOf(channelId(channel(1))!!)))
        val batches = (0L..5L).map { RecommendationEngine.subscriptionOrder(data, it, now).take(16) }
        assertEquals(1, batches.map { it.take(12) }.distinct().size)
        assertEquals(subs.toSet(), batches.flatten().toSet())
        assertFalse(channel(1) in RecommendationEngine.liveSubscriptionChannels(data, 0, now, 50))
    }

    @Test fun musicRotatesToAvailableQueriesWhenSourcesAreSpent() {
        val data = LibraryData(liked = listOf(song(3)), prefs = Preferences(languages = listOf("fr")))
        val first = MusicPolicy.discoveryQueries(data, 0, now)
        assertTrue(first.any { it == "Artist 3 official audio" })
        val refreshed = MusicPolicy.discoveryQueries(data, 0, now, first.toSet())
        assertTrue(refreshed.size in 1..4)
        assertTrue(refreshed.none { it in first })
    }

    @Test fun mutedAbandonedAndResetTracksDoNotDriveMusicSearches() {
        val songs = (1..3).map { song(it) }
        val data = LibraryData(liked = listOf(songs[0]), history = listOf(songs[1]),
            signals = listOf(ViewSignal(songs[1].url, 6000, now, abandoned = true)),
            playlists = listOf(SavedPlaylist("songs", "My Music", listOf(songs.last()))),
            prefs = Preferences(muted = setOf(channelId(songs.first().authorUrl)!!)))
        val queries = MusicPolicy.discoveryQueries(data, 0, now)
        assertTrue(queries.any { it.startsWith("Artist 3") })
        assertFalse(queries.any { it.startsWith("Artist 1") || it.startsWith("Artist 2") })
        val reset = data.copy(prefs = data.prefs.copy(actions = emptySet()))
        assertTrue(MusicPolicy.localLibraryTracks(reset.profile()).isEmpty())
        assertEquals(1, reset.playlists.size)
        val restored = reset.copy(prefs = reset.prefs.copy(actions = reset.actionIds()))
        assertEquals(listOf(songs.last()), restored.profile().playlists.single().videos)
    }

    @Test fun allDiscoveryScriptsCanSurfacePodcastEpisodesButNotShortClips() {
        for ((code, language) in discoveryLanguages) {
            val episode = video(4).copy(title = language.podcast)
            val policy = FeedPolicy(LibraryData(), Route.podcasts(), now)
            assertNull(code, policy.rejection(episode))
            assertNotNull(code, policy.rejection(episode.copy(duration = 45)))
            assertFalse(code, MusicPolicy.isCredibleMusic(episode.copy(author = "Music - Topic")))
        }
        assertFalse(video(1).hasPodcastEvidence())
    }

    @Test fun completedEpisodesAreRemovedWhileStartedEpisodesCanResume() {
        val episodes = (1..2).map { video(it).copy(title = "Science podcast episode $it") }
        val data = LibraryData(history = episodes, signals = listOf(
            ViewSignal(episodes.first().url, 1_800_000, now, coverageMs = 1_800_000),
            ViewSignal(episodes.last().url, 260_000, now, coverageMs = 260_000),
        ))
        val eligible = FeedPolicy(data, Route.podcasts(), now).filter(episodes)
        assertEquals(episodes.takeLast(1), eligible)
        assertTrue(HybridRanker.rank(eligible, data, Route.podcasts(), now).single().reason.startsWith("Continue"))
    }

    @Test fun liveChecksNeverRenewExpiredEvidenceOrMatchAnotherChannelByName() {
        val live = video(4).copy(liveNow = true)
        val keys = channelIdentityKeys(live.authorUrl, live.author).toSet()
        assertFalse(isChannelInKeySet(keys, channel(5), live.author))
        assertTrue(isChannelInKeySet(keys, live.authorUrl + "/streams", "renamed"))
        assertTrue(live.isFreshBroadcast(now))
        assertFalse(live.isFreshBroadcast(now + LIVE_TTL_MS))
        assertFalse(live.isFreshBroadcast(now - 1))
        val data = LibraryData(subscriptions = listOf(Subscription(live.authorUrl, live.author, "")))
        val other = video(5).copy(liveNow = true, author = live.author)
        assertEquals(listOf(live, other), FeedPolicy(data, Route.live(), now).publish(listOf(other, live)))
    }

    @Test fun simultaneousRefreshDoesNotCancelAnActiveScreen() = runTest {
        val cache = ExtractionCache<String, String>(2, 1000, backgroundScope)
        val gate = CompletableDeferred<String>()
        val first = async { cache.get("page") { gate.await() } }
        testScheduler.runCurrent()
        cache.invalidate("page")
        val second = async { cache.get("page") { error("duplicate load") } }
        testScheduler.runCurrent()
        gate.complete("fresh")
        assertEquals("fresh", first.await())
        assertEquals("fresh", second.await())
        cache.invalidate("page")
        assertEquals("new", cache.get("page") { "new" })
    }

    @Test fun recentDiscoveryTargetsTheWindowAndStillChecksExactUploadTimes() {
        val midnight = java.time.Instant.parse("2026-12-29T00:00:00Z").toEpochMilli()
        for ((hours, day) in listOf(24 to 27, 72 to 25, 168 to 21)) {
            val p = Preferences(hours = hours)
            for (target in listOf(Route.home(), Route.podcasts(), UserFeed(id = "x", topic = "space").route())) {
                assertEquals("space after:2026-12-$day", discoverySearch(target, "space", p, midnight).value)
                val direct = "space after:2025-01-01"
                assertEquals(direct, discoverySearch(target, direct, p, midnight).value)
            }
            val stale = video(1).copy(uploadedAt = midnight - hours * HOUR - 1)
            assertTrue(FeedPolicy(LibraryData(prefs = p), Route.home(), midnight).filter(listOf(stale)).isEmpty())
            for (target in listOf(Route.music(), Route.live(), Route.upNext(), Route(RouteKind.SEARCH, "space"))) {
                assertEquals("space", discoverySearch(target, "space", p, midnight).value)
            }
        }
    }
}
