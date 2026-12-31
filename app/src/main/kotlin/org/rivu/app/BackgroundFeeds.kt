package org.rivu.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Shared retrieval, separate eligibility and scoring. Subscriptions stay in upload order. */
internal suspend fun prepareBackgroundFeeds(
    data: LibraryData,
    candidates: List<Video>,
    now: Long,
    limit: Int,
    infer: suspend (Route, List<Video>) -> Semantics? = { _, _ -> null },
): Map<DestinationId, List<Ranked>> {
    val profile = data.profile()
    val feeds = linkedMapOf<DestinationId, List<Ranked>>()
    for (route in listOf(Route.home(), Route.subs(), Route.music(), Route.live(), Route.podcasts())) {
        currentCoroutineContext().ensureActive()
        val policy = FeedPolicy(data, route, now)
        val eligible = policy.filter(candidates)
        if (eligible.isEmpty()) continue
        if (route.destination == DestinationId.SUBS) {
            feeds[route.destination] = eligible.take(limit).map { Ranked(it, 0.0, "Subscribed channel · latest uploads") }
            continue
        }
        val first = HybridRanker.rank(eligible, profile, route, now)
        if (first.isEmpty()) continue
        // Bound total model input across all four discovery surfaces to 60 items.
        val shortlist = if (route.destination == DestinationId.HOME) 24 else 12
        val scores = if (profile.prefs.ai) infer(route, first.take(shortlist).map { it.video }) else null
        val ranked = if (scores == null) first else HybridRanker.rank(eligible, profile, route, now, semantic = scores)
        val byUrl = ranked.associateBy { it.video.url }
        feeds[route.destination] = policy.publish(ranked.map { it.video }).take(limit).mapNotNull { byUrl[it.url] }
    }
    return feeds
}
