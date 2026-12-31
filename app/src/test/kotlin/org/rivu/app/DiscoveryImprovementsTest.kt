package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class DiscoveryImprovementsTest {
    @Test fun languageUsesEngagementAndRespectsPrivacyAndExclusions() {
        val videos = listOf("ja", "ko", "es", "ar", "fr", "de").map { Video(it, it, language = it) }
        val data = LibraryData(history = videos, liked = listOf(videos[2], videos[4]), signals = listOf(
            ViewSignal("ko", 200_000, skipped = true), ViewSignal("es", 60_000, dismissed = true),
            ViewSignal("ar", 180_000, abandoned = true), ViewSignal("de", 75_000)
        ))
        assertEquals(listOf("fr", "de"), RecommendationEngine.inferredUserLanguages(data))
        assertEquals(listOf("de"), RecommendationEngine.inferredUserLanguages(data.copy(
            prefs = Preferences(excludedLanguages = setOf("fr-FR")))))
        assertTrue(RecommendationEngine.inferredUserLanguages(data.copy(prefs = Preferences(privateMode = true))).isEmpty())
    }

    @Test fun eightLikesFromOneCreatorDoNotCrowdOutAnother() {
        val data = LibraryData(liked = (1..9).map { Video("id$it", "video", authorUrl = if (it < 9) "one" else "two") })
        val results = RecommendationEngine.seeds(data, false)
        assertEquals(8, results.distinct().size)
        assertEquals(listOf("one", "two"), results.take(2).map { it.authorUrl })
    }

    @Test fun mutedHandlesDoNotDriveHomeOrLanguageInference() {
        val channel = "https://www.youtube.com/@muted"
        val data = LibraryData(liked = listOf(Video("v", "Video", authorUrl = channel, language = "fr")),
            subscriptions = listOf(Subscription(channel, "Hidden", "")), prefs = Preferences(muted = setOf(channel)))
        assertTrue(RecommendationEngine.inferredUserLanguages(data).isEmpty())
        assertTrue(RecommendationEngine.discoveryChannelUrls(data).isEmpty())
        assertTrue(RecommendationEngine.seeds(data, false).isEmpty())
    }

    @Test fun searchPrioritizesPrefixesAndRetainsHistoryRemoval() {
        val history = listOf("learn Kotlin", "Kotlin Android", "kotlin DSL", "Kotlin tests")
        val results = searchSuggestions(" kot ", history, listOf(" kotlin android ", "Kotlin tips", "Learn kotlin"))
        assertEquals("Kotlin Android" to true, results.first())
        assertEquals("Kotlin tips" to false, results[3])
        assertEquals("learn Kotlin" to true, results.last())
        assertEquals(5, results.size)
        assertTrue(searchSuggestions("", emptyList(), listOf("old result")).isEmpty())
    }
}
