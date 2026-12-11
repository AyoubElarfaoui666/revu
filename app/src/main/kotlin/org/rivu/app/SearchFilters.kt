package org.rivu.app

import java.time.Instant
import java.time.ZoneId

enum class SearchDuration(val label: String) {
    ANY("Any"), SHORT("Under 3 minutes"), MEDIUM("3–20 minutes"), LONG("Over 20 minutes")
}

enum class SearchDate(val label: String) {
    ANY("Any time"), TODAY("Today"), WEEK("Past week"), MONTH("Past month"), YEAR("Past year")
}

enum class SearchOrder(val label: String) {
    RELEVANCE("Relevance"), POPULAR("Most viewed"), NEWEST("Newest")
}

data class SearchRefinements(
    val duration: SearchDuration = SearchDuration.ANY,
    val date: SearchDate = SearchDate.ANY,
    val order: SearchOrder = SearchOrder.RELEVANCE,
) {
    val activeCount: Int get() = listOf(duration != SearchDuration.ANY, date != SearchDate.ANY, order != SearchOrder.RELEVANCE).count { it }
}

/** Keep short-form and regular videos in separate search views. */
fun searchItemsForType(items: List<Video>, type: String): List<Video> = when (type) {
    "shorts" -> items.filter { it.kind == ItemKind.VIDEO && it.short }
    "videos" -> items.filter { it.kind == ItemKind.VIDEO && !it.short }
    "channels" -> items.filter { it.kind == ItemKind.CHANNEL }
    "playlists" -> items.filter { it.kind == ItemKind.PLAYLIST }
    "live" -> items.filter { it.isLiveNow() }
    "all" -> items
    else -> items
}

/** Refines only items that have already been loaded; unknown metadata is never guessed. */
fun refineSearchResults(items: List<Video>, filters: SearchRefinements, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): List<Video> {
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val cutoff = when (filters.date) {
        SearchDate.ANY -> null
        SearchDate.TODAY -> now.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        SearchDate.WEEK -> now.minusDays(7).toInstant().toEpochMilli()
        SearchDate.MONTH -> now.minusMonths(1).toInstant().toEpochMilli()
        SearchDate.YEAR -> now.minusYears(1).toInstant().toEpochMilli()
    }
    val matching = items.filter { item ->
        val durationMatches = when (filters.duration) {
            SearchDuration.ANY -> true
            SearchDuration.SHORT -> item.kind == ItemKind.VIDEO && item.duration in 1 until 180
            SearchDuration.MEDIUM -> item.kind == ItemKind.VIDEO && item.duration in 180..1200
            SearchDuration.LONG -> item.kind == ItemKind.VIDEO && item.duration > 1200
        }
        val dateMatches = cutoff == null || item.kind == ItemKind.VIDEO && item.uploadedAt in cutoff..nowMillis
        durationMatches && dateMatches
    }
    return when (filters.order) {
        SearchOrder.RELEVANCE -> matching
        SearchOrder.POPULAR -> matching.sortedWith(compareBy<Video> { it.kind != ItemKind.VIDEO || it.views < 0 }.thenByDescending { if (it.kind == ItemKind.VIDEO) it.views else -1L })
        SearchOrder.NEWEST -> matching.sortedWith(compareBy<Video> { it.kind != ItemKind.VIDEO || it.uploadedAt <= 0 }.thenByDescending { if (it.kind == ItemKind.VIDEO) it.uploadedAt else 0L })
    }
}
