package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class RecommendationTest {
    private fun video(id: String, channel: String, title: String, short: Boolean = false) = Video(id, title, authorUrl = channel, short = short)
    @Test fun mutedCreatorsAndAbandonedVideosDoNotSeedDiscovery() {
        val now = 100 * 86_400_000L
        val channel = "https://www.youtube.com/channel/UC1234567890123456789012"
        val id = channel.substringAfterLast('/')
        val muted = video("muted", channel, "Manhua chapter")
        val abandoned = video("abandoned", "creator", "Cooking recipe")
        val profile = LibraryData(history = listOf(muted, abandoned), liked = listOf(muted),
            subscriptions = listOf(Subscription(channel, "Muted creator", "")),
            signals = listOf(ViewSignal(muted.url, 90_000, now), ViewSignal(abandoned.url, 90_000, now, abandoned = true)),
            prefs = Preferences(muted = setOf(id)))
        assertTrue(RecommendationEngine.seeds(profile, false, now).isEmpty())
        assertTrue(RecommendationEngine.discoveryChannelUrls(profile, now).isEmpty())
        assertTrue(RecommendationEngine.dynamicTopics(profile, now).isEmpty())
        assertTrue(RecommendationEngine.dynamicTopics(profile.copy(prefs = Preferences()), now).contains("Manhua"))
    }
    @Test fun meaningfulRewatchReversesAccidentalSkipButNotAnExplicitDismissal() {
        val short = video("short", "creator", "An interesting clip", true)
        val skipped = recordWatchSignal(short, null, 800, 800, true, 10)
        assertTrue(skipped.skipped)
        val rewatched = recordWatchSignal(short, skipped, 5_000, 5_000, false, 20)
        assertFalse(rewatched.skipped)
        val dismissed = skipped.copy(dismissed = true)
        val rewatchedDismissal = recordWatchSignal(short, dismissed, 5_000, 5_000, false, 20)
        assertTrue(rewatchedDismissal.dismissed)
        assertTrue(RecommendationEngine.rank(listOf(short), LibraryData(signals = listOf(rewatchedDismissal)), true).isEmpty())
    }
    @Test fun viewingAndLikesPromoteRelevantCandidatesWithoutCrossingFormats() {
        val seed = video("seen", "space", "NASA lunar mission")
        val profile = LibraryData(history = listOf(seed), liked = listOf(seed), signals = listOf(ViewSignal(seed.url, 120_000)))
        val relevant = video("new-space", "space", "Lunar spacecraft launch")
        val unrelated = video("other", "cooking", "Baking sourdough bread")
        val short = video("short", "space", "Lunar mission", true)
        assertEquals(listOf(relevant, unrelated), RecommendationEngine.rank(listOf(unrelated, short, relevant), profile, false))
        assertEquals(listOf(short), RecommendationEngine.rank(listOf(unrelated, short, relevant), profile, true))
    }
    @Test fun quickSkipsAreExcludedAndHistoryIsNotAnEndlessRepeatQueue() {
        val seen = video("seen", "a", "Space")
        val skipped = video("skipped", "a", "Space", true)
        val fresh = video("fresh", "a", "Space")
        val profile = LibraryData(history = listOf(seen, skipped), signals = listOf(ViewSignal(skipped.url, 900, skipped = true)))
        assertEquals(fresh, RecommendationEngine.rank(listOf(seen, fresh), profile, false).first())
        assertTrue(RecommendationEngine.rank(listOf(skipped), profile, true).isEmpty())
    }
    @Test fun channelDiversityStopsBeforeUnavoidableRepeat() {
        val candidates = (0..8).map { video("a$it", "a", "Space") } + (0..4).map { video("b$it", "b", "Space") }
        val ranked = RecommendationEngine.rank(candidates + candidates.first(), LibraryData(), false)
        assertEquals(11,ranked.distinctBy{it.url}.size)
        assertTrue(ranked.zipWithNext().none{it.first.authorUrl==it.second.authorUrl})
        assertNotEquals(ranked[1].authorUrl, ranked[2].authorUrl)
    }
    @Test fun unverifiedChannelIsNotARecommendation() {
        val candidate=Video("https://youtu.be/01234567890","Clip",author="Creator A",short=true,uploadedAt=1234567)
        assertTrue(FeedPolicy(LibraryData(),Route(RouteKind.SHORTS),1234567).filter(listOf(candidate)).isEmpty())
    }
    @Test fun shortViewingDoesNotSeedLongVideoInterests() {
        val short = video("s", "creator", "Strange trend", true)
        val profile = LibraryData(history = listOf(short), signals = listOf(ViewSignal("s", 50_000)))
        assertTrue(RecommendationEngine.seeds(profile, false).isEmpty())
        assertEquals(short, RecommendationEngine.seeds(profile, true).first())
    }
    @Test fun upNextUsesCurrentTopicAndHonorsDismissalsAndSharedUrls() {
        val current = video("https://youtu.be/aqz-KE-bpKQ", "a", "Lunar landings")
        val duplicate = current.copy(url = canonicalVideoUrl(current.url))
        val related = video("space", "b", "New lunar mission")
        val dismissed = video("hidden", "a", "Lunar rockets")
        val unrelated = video("guitar", "c", "Playing guitar")
        val profile = LibraryData(signals = listOf(ViewSignal("hidden", skipped = true)))
        assertEquals(listOf(related, unrelated), RecommendationEngine.upNext(current,
            listOf(unrelated, duplicate, dismissed, related, related), profile))
        assertEquals(listOf(related), RecommendationEngine.upNext(current, listOf(duplicate), profile,
            listOf(unrelated, related, dismissed, related.copy(short = true))))
    }
    @Test fun topicChipsFollowRecentViewingAndExpire() {
        val day = 86_400_000L
        val now = 100 * day
        val manhua = video("m", "a", "New manhua chapter")
        val cooking = video("c", "b", "Easy cooking recipe")
        val library = LibraryData(history = listOf(manhua, cooking), signals = listOf(
            ViewSignal("m", 100_000, now - day), ViewSignal("c", 100_000, now - 30 * day)))
        assertEquals(listOf("Manhua"), RecommendationEngine.dynamicTopics(library, now))
        assertTrue(RecommendationEngine.dynamicTopics(library, now + 30 * day).isEmpty())
        val switched = library.copy(signals = listOf(ViewSignal("m", 100_000, now - 30 * day), ViewSignal("c", 100_000, now)))
        assertEquals(listOf("Cooking"), RecommendationEngine.dynamicTopics(switched, now))
    }
    @Test fun briefOrDismissedViewingDoesNotCreateTopicChips() {
        val now = 100 * 86_400_000L
        val m = video("m", "a", "Manhua chapter")
        assertTrue(RecommendationEngine.dynamicTopics(LibraryData(history = listOf(m), signals = listOf(ViewSignal("m", 2_000, now))), now).isEmpty())
        assertTrue(RecommendationEngine.dynamicTopics(LibraryData(history = listOf(m), signals = listOf(ViewSignal("m", 90_000, now, skipped = true))), now).isEmpty())
    }
    @Test fun recurringUnlistedSubjectsCanBecomeTopics() {
        val now = 100 * 86_400_000L
        val one = video("one", "a", "Pottery glazing techniques")
        val two = video("two", "b", "Pottery glazing workshop")
        val profile = LibraryData(history = listOf(one, two), signals = listOf(ViewSignal("one", 90_000, now), ViewSignal("two", 90_000, now)))
        assertTrue(RecommendationEngine.dynamicTopics(profile, now).contains("Pottery glazing"))
        assertFalse(RecommendationEngine.dynamicTopics(profile, now).contains("Pottery"))
        assertTrue(RecommendationEngine.dynamicTopics(profile, now + 22 * 86_400_000L).isEmpty())
    }
    @Test fun sharedUrlVariantsUseTheSameDismissalAndHistory() {
        val shared = video("https://youtu.be/aqz-KE-bpKQ", "a", "Lunar mission")
        val canonical = shared.copy(url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ")
        val fresh = video("fresh", "b", "Lunar mission")
        val dismissed = LibraryData(signals = listOf(ViewSignal(shared.url, updatedAt = 1, skipped = true)))
        assertEquals(listOf(fresh), RecommendationEngine.rank(listOf(canonical, fresh), dismissed, false))
        val watched = LibraryData(history = listOf(shared))
        assertEquals(fresh, RecommendationEngine.rank(listOf(canonical, fresh), watched, false).first())
    }
    @Test fun recentSearchInfluencesRankingButDoesNotCrossFormats() {
        val garden = video("garden", "a", "Garden design ideas")
        val music = video("music", "b", "Piano concert")
        val short = video("short", "c", "Garden ideas", true)
        val profile = LibraryData(searches = listOf("garden design"))
        assertEquals(listOf(garden, music), RecommendationEngine.rank(listOf(music, short, garden), profile, false))
    }
    @Test fun substantialViewingMattersMoreThanABriefClick() {
        val now = 100 * 86_400_000L
        val watched = video("watched", "space", "Lunar mission").copy(duration = 120)
        val clicked = video("clicked", "cooking", "Baking bread").copy(duration = 120)
        val profile = LibraryData(history = listOf(clicked, watched), signals = listOf(
            ViewSignal(clicked.url, 500, now), ViewSignal(watched.url, 90_000, now)))
        val space = video("space", "space", "Lunar spacecraft")
        val baking = video("baking", "cooking", "Baking sourdough")
        assertEquals(space, RecommendationEngine.rank(listOf(baking, space), profile, false, now).first())
    }

    @Test fun unseenFollowedUploadsRankAboveWatchedVideos() {
        val watched = video("old", "followed", "A familiar topic").copy(duration = 100)
        val fresh = video("new", "followed", "A familiar topic")
        val profile = LibraryData(history = listOf(watched), subscriptions = listOf(Subscription("followed", "Creator", "")),
            signals = listOf(ViewSignal("old", 100_000, 100)))
        assertEquals(fresh, RecommendationEngine.rank(listOf(watched, fresh), profile, false, now = 100).first())
    }

    @Test fun topicSearchUsesRecentMatchingInterestsAndHasAColdStart() {
        val profile = LibraryData(searches = listOf("garden design", "piano music"))
        assertEquals("piano music", RecommendationEngine.topicQuery("Music", profile))
        assertEquals(null, RecommendationEngine.topicQuery("Gaming", profile))
    }

    @Test fun dismissedContentTeachesTheLocalModelWithoutCrossingFormats() {
        val now = 100 * 86_400_000L
        val dismissed = ViewSignal("dismissed", updatedAt = now, skipped = true,
            title = "Pottery glazing tutorial", authorUrl = "craft", short = false)
        val similar = video("similar", "craft", "Pottery glazing basics")
        val unrelated = video("unrelated", "science", "Ocean science")
        val profile = LibraryData(signals = listOf(dismissed))
        assertEquals(unrelated, RecommendationEngine.rank(listOf(similar, unrelated), profile, false, now).first())
        val similarShort = similar.copy(short = true)
        val unrelatedShort = unrelated.copy(short = true)
        assertEquals(similarShort, RecommendationEngine.rank(listOf(similarShort, unrelatedShort), profile, true, now).first())
    }

    @Test fun recentViewingCannotCrowdFollowedChannelsOutOfDiscovery() {
        val watched = (1..8).map { video("seen$it", "watched$it", "Topic $it") }
        val followed = (1..4).map { Subscription("followed$it", "Followed $it", "") }
        val profile = LibraryData(liked = watched, subscriptions = followed)
        val channels = RecommendationEngine.discoveryChannelUrls(profile, now = 0)
        assertEquals(6, channels.size)
        assertTrue(followed.all { it.url in channels })
    }
}
