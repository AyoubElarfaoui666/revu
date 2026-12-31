package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class FeedContinuityTest {
    private val now = 1_800_000_000_000L
    private fun channel(id: Int) = "https://www.youtube.com/channel/UC" + id.toString().padStart(22, '0')
    private fun clip(id: Int, creator: Int = id) = Video(
        url = "https://youtu.be/" + id.toString().padStart(11, '0'),
        title = "Astronomy telescope science $id", author = "Creator $creator", authorUrl = channel(creator),
        duration = 1800, uploadedAt = now - HOUR, observed = now,
    )

    @Test fun discoveryChangesSubjectMatchesWithoutRewardingUnrelatedHomeResults() {
        val match = clip(1)
        val unrelated = clip(2).copy(title = "Baking sourdough bread")
        fun scores(level: Int) = HybridRanker.rank(listOf(match, unrelated),
            LibraryData(prefs = Preferences(topics = listOf("astronomy"), discovery = level)),
            Route.home(), now).associate { it.video to it.score }
        val low = scores(0)
        val high = scores(40)
        assertTrue(high.getValue(match) > low.getValue(match))
        assertEquals(low[unrelated], high[unrelated])
        assertNotEquals(LibraryData().previewKey(), LibraryData(prefs = Preferences(discovery = 40)).previewKey())
    }

    @Test fun musicDiscoveryFavorsUnplayedTracksFromTrustedArtistsWithoutBoostingRepeats() {
        fun song(id: Int) = clip(id, 1).copy(title = "Singer - Track $id (Official Audio)", author = "Singer - Topic", duration = 240)
        val liked = song(1)
        val unheard = song(2)
        val repeated = song(3)
        fun scores(level: Int) = HybridRanker.rank(listOf(liked, unheard, repeated),
            LibraryData(liked = listOf(liked), prefs = Preferences(discovery = level,
                impressions = mapOf(canonicalVideoUrl(repeated.url) to 4))), Route.music(), now).associate { it.video to it.score }
        val low = scores(0)
        val high = scores(40)
        assertTrue(high.getValue(unheard) > low.getValue(unheard))
        assertEquals(low[liked], high[liked])
        assertEquals(low[repeated], high[repeated])
    }

    @Test fun localEpisodesAreBoundedRecentAndRespectPrivacyAndFeedback() {
        val episodes = (1..9).map { clip(it).copy(title = "Astronomy podcast $it") }
        val data = LibraryData(history = episodes, signals = episodes.mapIndexed { i, v ->
            ViewSignal(v.url, 100_000, now - i, coverageMs = if (i == 0) 1_800_000 else 100_000, abandoned = i == 1)
        }, prefs = Preferences(hidden = setOf(canonicalVideoUrl(episodes[2].url))))
        assertEquals(episodes.drop(3).take(3), startedEpisodes(data, now))
        assertTrue(startedEpisodes(data, now + 168 * HOUR).isEmpty())
        assertTrue(startedEpisodes(data.copy(prefs = Preferences(privateMode = true)), now).isEmpty())
        assertTrue(startedEpisodes(data.copy(prefs = Preferences(enabled = false)), now).isEmpty())
    }

    @Test fun staleAliasesCannotOverrideNewerDismissalsOrCompletion() {
        val item = clip(1).copy(title = "Science podcast")
        val old = ViewSignal(canonicalVideoUrl(item.url), 90_000, now - HOUR, coverageMs = 90_000)
        val recent = old.copy(url = item.url, updatedAt = now, dismissed = true)
        for (signals in listOf(listOf(old, recent), listOf(recent, old))) {
            val data = LibraryData(history = listOf(item), liked = listOf(item), signals = signals)
            assertTrue(data.profile().liked.isEmpty())
            assertTrue(FeedPolicy(data, Route.home(), now).filter(listOf(item)).isEmpty())
            assertTrue(HybridRanker.rank(listOf(item), data, Route.home(), now).isEmpty())
            assertTrue(startedEpisodes(data, now).isEmpty())
        }
    }

    @Test fun liveObservationsPreferFreshMetadataAndRemoveEndedStreams() {
        val old = clip(1).copy(liveNow = true, observed = now - 10_000)
        val updated = old.copy(url = canonicalVideoUrl(old.url), observed = now, views = 80)
        val ended = updated.copy(liveNow = false)
        val policy = FeedPolicy(LibraryData(), Route.live(), now)
        assertEquals(listOf(updated), policy.publish(listOf(old, updated)))
        assertEquals(listOf(updated), policy.publish(listOf(updated, old)))
        assertTrue(policy.publish(listOf(old, ended)).isEmpty())
        assertTrue(policy.publish(listOf(ended, updated)).isEmpty())
        assertEquals(listOf(old), policy.publish(listOf(old, ended.copy(observed = now + 1))))
    }

    @Test fun resolvingHandlesPreservesMutedAndResetSubscriptionsWithoutCreatingNewSignals() {
        val handle = "https://www.youtube.com/@science"
        val sub = Subscription(handle, "Science", "")
        val pages = mapOf(handle to FeedState(channelUrl = channel(1), title = "Science Today"))
        val data = LibraryData(subscriptions = listOf(sub), prefs = Preferences(actions = emptySet(), muted = setOf(handle)))
        val resolved = data.resolveSubscriptions(pages)
        assertTrue(resolved.prefs.actions!!.isEmpty())
        assertTrue(resolved.profile().subscriptions.isEmpty())
        assertTrue(RecommendationEngine.suppressedChannel(channel(1), resolved.prefs))
        assertEquals(listOf(clip(1)), subscriptionPage(resolved, emptyList(), listOf(clip(1)), listOf(handle), now))
        val learning = data.copy(prefs = Preferences(actions = setOf("C$handle"))).resolveSubscriptions(pages)
        assertEquals(channel(1), learning.profile().subscriptions.single().url)
        assertSame(learning, learning.resolveSubscriptions(mapOf(channel(1) to FeedState(channelUrl = channel(2)))))
    }

    @Test fun regionAndDialectLanguageExclusionsAreConsistent() {
        val data = LibraryData(prefs = Preferences(excludedLanguages = setOf("ar", "in", "fr-CA")))
        val excluded = listOf("ary", "ar-MA", "id-ID", "fr").mapIndexed { i, tag -> clip(i).copy(language = tag) }
        assertTrue(FeedPolicy(data, Route.home(), now).filter(excluded).isEmpty())
        assertEquals(listOf(clip(5)), FeedPolicy(data, Route.home(), now).filter(excluded + clip(5)))
    }

    @Test fun playbackRechecksAtCompletionOrNegativeFeedbackInsteadOfEveryProgressTick() {
        val item = clip(1)
        fun signal(ms: Long) = ViewSignal(item.url, ms, now, coverageMs = ms)
        val started = listOf(signal(100_000))
        val done = listOf(signal(1_710_000))
        assertFalse(requiresFeedRecheck(started, listOf(signal(1_700_000)), item))
        assertTrue(requiresFeedRecheck(started, done, item))
        assertFalse(requiresFeedRecheck(done, listOf(signal(1_780_000)), item))
        assertTrue(requiresFeedRecheck(started, listOf(signal(101_000).copy(dismissed = true)), item))
        assertTrue(requiresFeedRecheck(started, emptyList(), null))
    }

    @Test fun styleChoicesDoNotReintroduceExcludedStarterLanguages() {
        val prefs = Preferences(musicSeeds = listOf("Arabic Classics", "French Chanson", "Jazz & Soul"),
            excludedLanguages = setOf("ar", "fr"))
        val styles = MusicPolicy.availableStyles(prefs)
        assertFalse("Arabic Classics" in styles)
        assertFalse("French Chanson" in styles)
        val queries = MusicPolicy.discoveryQueries(LibraryData(prefs = prefs), 0, now)
        assertTrue(queries.any { "jazz" in it })
        assertFalse(queries.any { "أغنية" in it || "chanson française" in it })
    }
}
