package org.rivu.app

/** Look ahead locally when a search has no cursor. Never expand the network budget. */
internal fun availableHomeSearches(
    profile: LibraryData, page: Int, limit: Int, used: Set<String>,
    now: Long = System.currentTimeMillis()
): List<RecommendationEngine.HomeSource.Search> {
    val seen = used.toMutableSet()
    return (0 until 4).asSequence()
        .flatMap { RecommendationEngine.homeColdStartPlan(profile, page + it, now) }
        .filterIsInstance<RecommendationEngine.HomeSource.Search>()
        .filter { seen.add("search:${it.query}") }
        .take(limit).toList()
}

/** Give each source a turn before ranking. Duplicates must not consume creator slots. */
internal fun mixHomeSources(
    sources: List<List<Video>>, allowed: (Video) -> Boolean,
    explain: (Video, Int) -> Unit
): List<Video> = buildList {
    val seen = hashSetOf<String>()
    val counts = mutableMapOf<String, Int>()
    repeat(sources.maxOfOrNull { it.size } ?: 0) { row ->
        sources.forEachIndexed { index, source ->
            val video = source.getOrNull(row) ?: return@forEachIndexed
            if (!allowed(video) || !seen.add(canonicalVideoUrl(video.url))) return@forEachIndexed
            val creator = video.creator()
            val count = counts[creator] ?: 0
            if (count >= 6) return@forEachIndexed
            counts[creator] = count + 1
            explain(video, index)
            add(video)
        }
    }
}

/** Move already displayed cards down on explicit refresh, keeping useful
 * repeats for sparse profiles. Keep the ranker's order within each group. */
internal fun rotateHomeResults(ranked: List<Video>, previous: List<Video>): List<Video> {
    val seen = previous.take(12).mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
    if (seen.isEmpty()) return ranked
    val (repeats, fresh) = ranked.partition { canonicalVideoUrl(it.url) in seen }
    if (fresh.isEmpty() || repeats.isEmpty()) return ranked
    val promoted = fresh.take(6)
    val order = promoted + ranked.filterNot { it in promoted }
    return mix(order.mapIndexed { i, video -> Ranked(video, -i.toDouble(), "") }).map { it.video }
}

internal const val SUBS_PAGE_ERROR = "Couldn’t load more videos. Please retry."

/** Keep cached uploads only for channels that failed or are still pending.
 * A successful empty first page clears old uploads from that channel. */
internal fun subscriptionPage(
    data: LibraryData, previous: List<Video>, incoming: List<Video>, refreshed: List<String>,
    now: Long = System.currentTimeMillis(),
): List<Video> {
    val replaced = refreshed.mapTo(hashSetOf(), ::canonicalChannelUrl)
    val retained = previous.filterNot { canonicalChannelUrl(it.authorUrl) in replaced }
    return FeedPolicy(data, Route.subs(), now).publish(incoming + retained)
}

private val explicitDateFilter = Regex("""(?i)(?:^|\s)(?:after|before):\d{4}-\d{2}-\d{2}\b""")

/** Narrow only generated foreground searches. The provider uses calendar dates,
 * so allow one boundary day and keep enforcing the exact rolling window locally. */
internal fun discoverySearch(
    target: Route, query: String, prefs: Preferences,
    now: Long = System.currentTimeMillis(),
): Route {
    val recent = target.destination == DestinationId.HOME ||
        target.destination == DestinationId.PODCASTS || target.destination == DestinationId.CUSTOM_FEED
    val text = if (recent && !explicitDateFilter.containsMatchIn(query)) {
        val cutoffDay = java.time.Instant.ofEpochMilli(now - prefs.hours * HOUR)
            .atZone(java.time.ZoneOffset.UTC).toLocalDate().minusDays(1)
        "$query after:$cutoffDay"
    } else query
    return Route(RouteKind.SEARCH, text, filter = "videos")
}
