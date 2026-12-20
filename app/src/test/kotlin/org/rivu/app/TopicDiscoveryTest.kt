package org.rivu.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TopicDiscoveryTest {
    private val now = 1_800_000_000_000L
    private val feed = UserFeed(id = "german", name = "German", topic = "German", language = "ar", under = 900)
    private fun video(id: String, title: String = "German lesson", age: Long = HOUR, language: String = "") = Video(
        url = "https://www.youtube.com/watch?v=${id.padEnd(11, '_')}", title = title,
        authorUrl = "https://www.youtube.com/@teacher", duration = 600, uploadedAt = now - age, language = language,
    )

    @Test fun verifiesLikelyFreshCandidatesAndKeepsStrictLanguageAndFreshnessFilters() = runBlocking {
        val arabic = video("arabic")
        val french = video("french")
        val missing = video("missing")
        val old = video("old", age = 200 * HOUR)
        val unrelated = video("other", title = "Football highlights")
        val requested = mutableListOf<String>()
        val enriched = enrichCustomFeedLanguage(listOf(arabic, french, missing, old, unrelated), feed, Preferences(), now) {
            requested.add(it.url)
            when (it.url) {
                arabic.url -> it.copy(language = "ar")
                french.url -> it.copy(language = "fr")
                else -> null
            }
        }
        assertEquals(setOf(arabic.url, french.url, missing.url), requested.toSet())
        val policy = FeedPolicy(LibraryData(custom = listOf(feed)), feed.route(), now)
        assertEquals(listOf(arabic.url), policy.filter(enriched).map { it.url })
    }

    @Test fun recentTopicFeedsAcceptProviderHandlesButStillHonorBlocks() {
        val podcast = video("podcast", title = "بودكاست حلقة كاملة").copy(duration = 1800)
        assertEquals(listOf(podcast), FeedPolicy(LibraryData(), Route.podcasts(), now).filter(listOf(podcast)))
        val blocked = LibraryData(prefs = Preferences(blocked = setOf(podcast.authorUrl)))
        assertTrue(FeedPolicy(blocked, Route.podcasts(), now).filter(listOf(podcast)).isEmpty())
        val blockedAlias = LibraryData(prefs = Preferences(blocked = setOf("https://m.youtube.com/@teacher/")))
        assertTrue(FeedPolicy(blockedAlias, Route.podcasts(), now).filter(listOf(podcast)).isEmpty())
        val blockedId = LibraryData(prefs = Preferences(blocked = setOf("https://www.youtube.com/channel/UC" + "A".repeat(22))))
        assertTrue(FeedPolicy(blockedId, Route.podcasts(), now).filter(listOf(podcast)).isEmpty())
        assertTrue(FeedPolicy(LibraryData(), Route.podcasts(), now).filter(listOf(podcast.copy(authorUrl = "https://example.com/@teacher"))).isEmpty())
        assertTrue(FeedPolicy(LibraryData(), Route.home(), now).filter(listOf(podcast)).isEmpty())
    }

    @Test fun creatorHandlesAreResolvedBeforeApplyingIdBasedBlocks() = runBlocking {
        val blockedUrl = "https://www.youtube.com/channel/UC" + "A".repeat(22)
        val allowedUrl = "https://www.youtube.com/channel/UC" + "B".repeat(22)
        val prefs = Preferences(blocked = setOf(blockedUrl))
        val blocked = video("blocked", title = "Science podcast episode").copy(duration = 1800)
        val allowed = video("allowed", title = "Science podcast episode").copy(duration = 1800)
        val resolved = enrichTopicCreators(listOf(blocked, allowed), prefs, now) {
            it.copy(authorUrl = if (it.url == blocked.url) blockedUrl else allowedUrl)
        }
        assertEquals(listOf(allowed.url), FeedPolicy(LibraryData(prefs = prefs), Route.podcasts(), now).filter(resolved).map { it.url })
    }

    @Test fun topicFeedsUseDistinctSearchesWithoutDroppingTheUsersTopic() {
        val custom = topicDiscoveryQueries(feed.route(), feed)
        assertTrue(custom.size >= 2)
        assertTrue(custom.all { it.contains("German", ignoreCase = true) })
        assertEquals(custom.size, custom.distinct().size)
        assertTrue(topicDiscoveryQueries(Route.podcasts(), null).size >= 2)
        assertTrue(topicDiscoveryQueries(Route.home(), null).isEmpty())
    }

    @Test fun personalizedPodcastsAndLiveRespectTopicsAndExcludedLanguages() {
        val prefs = Preferences(topics = listOf("Science", "AI"), languages = listOf("fr", "en"), excludedLanguages = setOf("ar"))
        val lib = LibraryData(prefs = prefs)
        val podcasts = topicDiscoveryQueries(Route.podcasts(), null, lib, slot = 0L)
        assertTrue(podcasts.any { it.contains("Science", ignoreCase = true) || it.contains("AI", ignoreCase = true) })
        assertTrue(podcasts.any { it.contains("français", ignoreCase = true) })
        assertTrue(podcasts.none { it.contains("بودكاست") })

        val liveQueries = topicDiscoveryQueries(Route.live(), null, lib, slot = 0L)
        assertTrue(liveQueries.size >= 2)
        assertTrue(liveQueries.any { it.contains("live", ignoreCase = true) || it.contains("direct", ignoreCase = true) })
        assertTrue(liveQueries.none { it.contains("بث") })
    }

    @Test fun podcastRegexHandlesArabicDefiniteArticleAndCompoundsAndLiveAcceptsHandles() {
        val arabicDefinite = video("ar_pod", title = "البودكاست الأسبوعي مع ضيف جديد").copy(duration = 1800)
        val germanCompound = video("de_pod", title = "Wissenschaftspodcast Folge 42").copy(duration = 1800)
        val nonPodcast = video("match", title = "Full football match 90 min").copy(duration = 5400)
        val filtered = FeedPolicy(LibraryData(), Route.podcasts(), now).filter(listOf(arabicDefinite, germanCompound, nonPodcast))
        assertEquals(listOf(arabicDefinite.url, germanCompound.url), filtered.map { it.url })

        val liveHandle = video("live_h", title = "Live coding session").copy(liveNow = true, duration = -1, observed = now - 5_000L)
        assertEquals(listOf(liveHandle.url), FeedPolicy(LibraryData(), Route.live(), now).filter(listOf(liveHandle)).map { it.url })
        val blockedLive = LibraryData(prefs = Preferences(blocked = setOf(liveHandle.authorUrl)))
        assertTrue(FeedPolicy(blockedLive, Route.live(), now).filter(listOf(liveHandle)).isEmpty())
    }

    @Test fun customFeedStemMatchingAndLanguageProbePrioritization() = runBlocking {
        val recipeFeed = UserFeed(id = "cook", name = "Cooking", topic = "recipes", origin = "user")
        assertTrue(recipeFeed.matches(video("r1", title = "Moroccan Tagine Recipe Step by Step")))
        val docFeed = UserFeed(id = "docs", name = "Docs", topic = "documentaries", origin = "user")
        assertTrue(docFeed.matches(video("d1", title = "Space Exploration Documentary")))
        val arabicFeed = UserFeed(id = "code", name = "Code", topic = "البرمجة", origin = "user")
        assertTrue(arabicFeed.matches(video("c1", title = "تعلم برمجة التطبيقات للمبتدئين")))

        // When >8 candidates exist, candidates whose title hints the requested language are probed first.
        val englishDistractors = List(9) { i -> video("en$i", title = "German lesson part $i for beginners") }
        val arabicTarget = video("ar_target", title = "German lesson شرح دروس الألمانية بالعربية")
        val probed = mutableListOf<String>()
        val enriched = enrichCustomFeedLanguage(englishDistractors + arabicTarget, feed, Preferences(), now) { v ->
            probed.add(v.url)
            if (v.url == arabicTarget.url) v.copy(language = "ar") else v.copy(language = "en")
        }
        assertEquals(8, probed.size)
        assertEquals(arabicTarget.url, probed.first())
        val matched = FeedPolicy(LibraryData(custom = listOf(feed)), feed.route(), now).filter(enriched)
        assertEquals(listOf(arabicTarget.url), matched.map { it.url })
    }

    @Test fun subsAcceptsHandleSubscriptionUntilUpgradedToChannelId() {
        val handle = "https://www.youtube.com/@favcreator"
        val lib = LibraryData(subscriptions = listOf(Subscription(handle, "Fav Creator", "")))
        val upload = video("sub1", title = "Fresh upload").copy(authorUrl = handle)
        val stranger = video("sub2", title = "Stranger upload").copy(authorUrl = "https://www.youtube.com/@other")
        assertEquals(listOf(upload.url), FeedPolicy(lib, Route.subs(), now).filter(listOf(upload, stranger)).map { it.url })
    }
}
