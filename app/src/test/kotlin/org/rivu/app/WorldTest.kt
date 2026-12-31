package org.rivu.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class WorldTest {
    @Test fun scriptHintsNeverOverrideVerifiedAudio() {
        val video = Video("id", "科学ドキュメンタリー")
        assertEquals("ja", Terms.language(video))
        assertEquals("zh", Terms.language(video.copy(title = "科学纪录片")))
        assertEquals("ko", Terms.language(video.copy(title = "한국어")))
        assertEquals("ur", Terms.language(video.copy(title = "اردو میں")))
        assertEquals("en", Terms.language(video.copy(language = "en-US")))
    }
    @Test fun regionsCoverIsoAndValidateSavedValues() {
        assertTrue(countryCodes.containsAll(Locale.getISOCountries().toList()))
        assertTrue(countryCodes.size >= 249)
        assertEquals("BR", validRegion("br"))
        assertTrue(validRegion("invalid") in countryCodes)
    }

    @Test fun everyLanguageGetsRotatingHomeAndLocalizedDiscovery() {
        assertEquals(21, discoveryLanguages.size)
        discoveryLanguages.forEach { (code, language) ->
            val data = LibraryData(prefs = Preferences(languages = listOf(code)))
            fun queries(page: Int) = RecommendationEngine.homeColdStartPlan(data, page, 0L)
                .filterIsInstance<RecommendationEngine.HomeSource.Search>().map { it.query }
            assertEquals(language.topics, (0 until 4).flatMap(::queries))
            assertEquals(12, language.topics.distinct().size)
            assertTrue(topicDiscoveryQueries(Route.podcasts(), null, data).isNotEmpty())
            assertTrue(topicDiscoveryQueries(Route.live(), null, data).isNotEmpty())
            assertTrue(DiscoveryTopics.query("travel", code).contains(language.hint))
        }
    }

    @Test fun mixedPreferencesRespectExclusionsAndKeepRequestBudget() {
        val prefs = Preferences(languages = listOf("ja", "es", "ko"), excludedLanguages = setOf("es"))
        val data = LibraryData(prefs = prefs)
        val plan = RecommendationEngine.homeColdStartPlan(data, 0, 0)
            .filterIsInstance<RecommendationEngine.HomeSource.Search>().map { it.query }
        assertEquals(3, plan.size)
        assertTrue(plan.first() in discoveryLanguages.getValue("ja").topics)
        assertTrue(plan[1] in discoveryLanguages.getValue("ko").topics)
        assertFalse(plan.any { it in discoveryLanguages.getValue("es").topics })
    }

    @Test fun privacyPreventsHistoryFromDeterminingColdStartLanguage() {
        val data = LibraryData(history = listOf(Video("id", "title", language = "ja")),
            prefs = Preferences(privateMode = true))
        assertEquals(listOf(deviceLanguage()), data.discoveryCodes())
        assertEquals("id", languageCode("in-ID"))
        assertEquals("pt", languageCode("pt_BR"))
    }
}
