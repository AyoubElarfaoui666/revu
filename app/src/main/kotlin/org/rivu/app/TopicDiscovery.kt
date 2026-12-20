package org.rivu.app

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope

/** A few independent searches give recent, narrowly filtered feeds a useful candidate pool. */
internal fun topicDiscoveryQueries(route: Route, feed: UserFeed?): List<String> = when (route.destination) {
    DestinationId.PODCASTS -> listOf("podcast full episode", "podcast latest episode", "بودكاست حلقة كاملة")
    DestinationId.CUSTOM_FEED -> feed?.let {
        listOf(DiscoveryTopics.query(it.topic, it.language), "${it.topic} latest", "${it.topic} today")
    }.orEmpty()
    else -> emptyList()
}.map(String::trim).filter(String::isNotEmpty).distinct()

/** Resolve handles when ID-based blocks need a comparable creator identity. */
internal suspend fun enrichTopicCreators(
    items: List<Video>, prefs: Preferences, now: Long = System.currentTimeMillis(),
    resolve: suspend (Video) -> Video?,
): List<Video> {
    if (!hasChannelIdExclusions(prefs)) return items
    val candidates = items.asSequence()
        .filter { it.kind == ItemKind.VIDEO && channelId(it.authorUrl) == null && providerChannelHandle(it.authorUrl) != null }
        .filter { it.uploadedAt <= 0 || (it.uploadedAt <= now && now - it.uploadedAt + it.uncertainty <= prefs.hours * HOUR) }
        .distinctBy { canonicalVideoUrl(it.url) }.take(8).toList()
    val resolved = supervisorScope {
        candidates.map { video -> async { cancellableResult { resolve(video) }.getOrNull() } }
            .awaitAll().filterNotNull().associateBy { canonicalVideoUrl(it.url) }
    }
    return items.map { resolved[canonicalVideoUrl(it.url)] ?: it }
}

/** Resolve spoken language only for likely matches; unknown language never passes a strict filter. */
internal suspend fun enrichCustomFeedLanguage(
    items: List<Video>, feed: UserFeed, prefs: Preferences, now: Long = System.currentTimeMillis(),
    resolve: suspend (Video) -> Video?,
): List<Video> {
    if (feed.language.isBlank()) return items
    val withoutLanguage = feed.copy(language = "")
    val candidates = items.asSequence()
        .filter { it.kind == ItemKind.VIDEO && !it.short && !it.liveNow && it.language.isBlank() }
        .filter { withoutLanguage.matches(it) }
        .filter { it.uploadedAt <= 0 || (it.uploadedAt <= now && now - it.uploadedAt + it.uncertainty <= prefs.hours * HOUR) }
        .distinctBy { canonicalVideoUrl(it.url) }
        .take(8).toList()
    val resolved = supervisorScope {
        candidates.map { video -> async { cancellableResult { resolve(video) }.getOrNull() } }
            .awaitAll().filterNotNull().associateBy { canonicalVideoUrl(it.url) }
    }
    return items.map { resolved[canonicalVideoUrl(it.url)] ?: it }
}
