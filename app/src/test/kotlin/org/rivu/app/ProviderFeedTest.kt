package org.rivu.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Diagnostic for public provider drift. Uses a synthetic profile and list metadata only.
 * RIVU_FEED_PROBE=1 ./gradlew :app:testDebugUnitTest --tests '*ProviderFeedTest'
 * Check counts in the XML report. This does not play, download or retain media.
 */
class ProviderFeedTest {
    @Test fun inspectCandidateCoverage() = runBlocking {
        assumeTrue(System.getenv("RIVU_FEED_PROBE") == "1")
        val region = System.getenv("RIVU_PROBE_REGION") ?: "MA"
        val repo = ExtractorRepository(region)
        try {
            val data = LibraryData(country = region, prefs = Preferences(
                languages = listOf("en", "fr", "ar"), topics = listOf("Science", "Technology", "Space"),
            ))
            suspend fun report(target: Route, sources: List<Route>, profile: LibraryData = data) {
                val batches = sources.map { source -> cancellableResult { repo.first(source).state.items } }
                val items = batches.mapNotNull { it.getOrNull() }.flatten().distinctBy { canonicalVideoUrl(it.url) }
                val policy = FeedPolicy(profile, target)
                val eligible = policy.filter(items)
                val ranked = if (target.destination == DestinationId.SUBS) eligible else
                    HybridRanker.rank(eligible, profile.profile(), target).map { it.video }
                val published = policy.publish(ranked)
                val rejected = items.mapNotNull { policy.rejection(it) }.groupingBy { it }.eachCount()
                val creators = published.take(10).map { it.creator() }.distinct().size
                println("RIVU_FEED $region ${target.destination} sources=${sources.size} failures=${batches.count { it.isFailure }} unique=${items.size} eligible=${eligible.size} published=${published.size} creatorsInTop10=$creators rejected=$rejected")
                assertTrue("No responding sources for ${target.destination}", batches.any { it.isSuccess })
                assertTrue(published.all { policy.rejection(it) == null })
                assertTrue(published.distinctBy { canonicalVideoUrl(it.url) }.size == published.size)
            }

            fun search(query: String) = Route(RouteKind.SEARCH, query)
            report(Route.home(), RecommendationEngine.homeDiscoveryPlan(data, 0)
                .filterIsInstance<RecommendationEngine.HomeSource.Search>().map { discoverySearch(Route.home(), it.query, data.prefs) })
            report(Route.music(), MusicPolicy.discoveryQueries(data, 0).map(::search))
            report(Route.live(), topicDiscoveryQueries(Route.live(), null, data).map { Route.live().copy(value = it) })
            report(Route.podcasts(), topicDiscoveryQueries(Route.podcasts(), null, data).map { discoverySearch(Route.podcasts(), it, data.prefs) })
            val channels = listOf("NASA", "BBC News").mapNotNull { name ->
                repo.first(Route(RouteKind.SEARCH, name, filter = "channels")).state.items
                    .firstOrNull { it.kind == ItemKind.CHANNEL }?.let { Subscription(it.url, it.title, "") }
            }
            report(Route.subs(), channels.map { Route(RouteKind.CHANNEL, it.url) }, data.copy(subscriptions = channels))
        } finally {
            repo.close()
        }
    }
}
