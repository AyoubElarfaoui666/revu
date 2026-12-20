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
}
