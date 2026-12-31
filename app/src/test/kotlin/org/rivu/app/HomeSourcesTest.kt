package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class HomeSourcesTest {
    @Test fun exhaustedSearchesAreReplacedWithinBudget() {
        val data = LibraryData(prefs = Preferences(languages = listOf("es")))
        val topics = discoveryLanguages.getValue("es").topics
        val used = topics.take(7).map { "search:$it" }.toSet()
        assertEquals(topics.drop(7).take(3), availableHomeSearches(data, 0, 3, used, 0).map { it.query })
    }

    @Test fun eachLanguageSeesEverySubjectAcrossCycles() {
        val languages = listOf("ko", "ar", "fr")
        val data = LibraryData(prefs = Preferences(languages = languages))
        val queries = (0 until 12).flatMap { availableHomeSearches(data, it, 3, emptySet(), 0) }
        assertEquals(languages.flatMap { discoveryLanguages.getValue(it).topics }.toSet(), queries.map { it.query }.toSet())
    }

    @Test fun duplicateLinksDoNotCrowdOutOtherVideosOrChangeAttribution() {
        val a = Video("https://youtu.be/abcdefghijk", "One", author = "A")
        val alias = a.copy(url = "https://www.youtube.com/watch?v=abcdefghijk")
        val b = Video("b", "Two", author = "B")
        val rest = (1..8).map { a.copy(url = "url$it") }
        val attribution = mutableListOf<Int>()
        val result = mixHomeSources(listOf(listOf(a) + rest, listOf(b, alias)), { it.url != "url1" }) { _, i -> attribution.add(i) }
        assertEquals(listOf(a, b) + rest.drop(1).take(5), result)
        assertEquals(listOf(0,1,0,0,0,0,0), attribution)
    }

    @Test fun musicUsesSelectedLanguageOnFirstVisit() {
        for ((code, language) in discoveryLanguages) {
            val data = LibraryData(prefs = Preferences(languages = listOf(code)))
            val queries = MusicPolicy.discoveryQueries(data, 0, 0)
            assertEquals(language.songs, queries.first())
            assertEquals(3, queries.size)
        }
    }
}
