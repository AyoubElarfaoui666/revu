package org.rivu.app

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import java.util.Locale

private fun hasNonAsciiLetters(text: String): Boolean = text.any { it.code >= 128 && Character.isLetter(it) }

/** A few independent, personalized searches give recent, narrowly filtered feeds a rich candidate pool. */
internal fun topicDiscoveryQueries(
    route: Route,
    feed: UserFeed?,
    library: LibraryData = LibraryData(),
    slot: Long = 0L,
): List<String> = when (route.destination) {
    DestinationId.PODCASTS -> podcastDiscoveryQueries(library, slot)
    DestinationId.LIVE -> liveDiscoveryQueries(library, slot)
    DestinationId.CUSTOM_FEED -> feed?.let { customFeedDiscoveryQueries(it, library, slot) }.orEmpty()
    else -> emptyList()
}.map(String::trim).filter(String::isNotEmpty).distinct()

private fun podcastDiscoveryQueries(library: LibraryData, slot: Long): List<String> {
    val profile = library.profile()
    val prefs = profile.prefs
    val preferred = profile.discoveryCodes()
    val out = mutableListOf<String>()

    // 1. Personal subject-anchored podcast searches mined from ALL liked videos, history, subscriptions & topics.
    if (prefs.enabled && !prefs.privateMode) {
        val rawSubjects = (
            RecommendationEngine.podcastSubjects(profile) +
                prefs.topics +
                RecommendationEngine.dynamicTopics(profile)
            )
            .mapNotNull(DiscoveryTopics::sanitizeOutboundPhrase)
            .filter { it.length >= 2 && normalizeName(it) !in setOf("podcast", "podcasts", "بودكاست", "best", "popular") }
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (rawSubjects.isNotEmpty()) {
            val subjectCount = minOf(3, rawSubjects.size)
            (rawSubjects.take(1) + rawSubjects.drop(1).rotateBy(slot)).take(subjectCount).forEachIndexed { idx, topic ->
                val expanded = DiscoveryTopics.expand(topic)
                val lang = preferred.getOrNull(((slot + idx) % preferred.size.coerceAtLeast(1)).toInt().coerceAtLeast(0))
                out += when {
                    hasNonAsciiLetters(expanded) && expanded.any { it in '\u0600'..'\u06FF' } -> "بودكاست $expanded"
                    lang == "ar" && !hasNonAsciiLetters(expanded) -> "بودكاست $expanded بالعربية"
                    lang == "fr" && !hasNonAsciiLetters(expanded) -> "$expanded podcast français"
                    lang == "de" && !hasNonAsciiLetters(expanded) -> "$expanded podcast deutsch"
                    lang == "es" && !hasNonAsciiLetters(expanded) -> "$expanded podcast español"
                    lang != null -> "$expanded ${discoveryLanguages.getValue(lang).podcast}"
                    else -> "$expanded podcast episode"
                }
            }
        }
    }

    val broad = preferred.map { discoveryLanguages.getValue(it).podcast } +
        if ("en" in preferred) listOf("podcast latest episode") else emptyList()
    out.addAll(broad.rotateBy(slot))
    return out.distinct().take(4)
}

private fun liveDiscoveryQueries(library: LibraryData, slot: Long): List<String> {
    val profile = library.profile()
    val prefs = profile.prefs
    val preferred = profile.discoveryCodes()
    val out = mutableListOf<String>()

    // 1. Personalized live streams aligned with the user's interests, liked subjects & dynamic topics.
    if (prefs.enabled && !prefs.privateMode) {
        val rawTopics = (prefs.topics + RecommendationEngine.dynamicTopics(profile) + RecommendationEngine.podcastSubjects(profile).take(3) + profile.searches.take(3))
            .mapNotNull(DiscoveryTopics::sanitizeOutboundPhrase)
            .filter { it.length >= 2 && normalizeName(it) !in setOf("live", "live now", "best", "popular") }
            .distinctBy { it.lowercase(Locale.ROOT) }
        if (rawTopics.isNotEmpty()) {
            (rawTopics.take(1) + rawTopics.drop(1).rotateBy(slot)).take(2).forEachIndexed { idx, topic ->
                val expanded = DiscoveryTopics.expand(topic)
                val lang = preferred.getOrNull(((slot + idx) % preferred.size.coerceAtLeast(1)).toInt().coerceAtLeast(0))
                out += when {
                    expanded.any { it in '\u0600'..'\u06FF' } -> "$expanded بث مباشر"
                    lang == "ar" -> "$expanded بث مباشر"
                    lang == "fr" -> "$expanded en direct live"
                    lang == "de" -> "$expanded livestream deutsch"
                    lang == "es" -> "$expanded en vivo"
                    lang != null -> "$expanded ${discoveryLanguages.getValue(lang).live}"
                    else -> "$expanded live"
                }
            }
        }
    }

    val broad = preferred.map { discoveryLanguages.getValue(it).live }
    out.addAll(broad.rotateBy(slot))
    return out.distinct().take(4)
}

private fun customFeedDiscoveryQueries(feed: UserFeed, library: LibraryData, slot: Long): List<String> {
    val topic = feed.topic.trim()
    val effectiveLang = feed.language.takeIf { it.isNotBlank() }
        ?: library.prefs.languages.singleOrNull()?.takeIf { it !in library.prefs.excludedLanguages }
    val primary = DiscoveryTopics.query(topic, effectiveLang)
    val variants = when (effectiveLang) {
        "ary" -> listOf(primary, "$topic بالدارجة", "$topic شرح مغربي")
        "ar" -> listOf(
            primary,
            "$topic جديد بالعربية",
            "$topic شرح بالعربية",
            "$topic latest",
        )
        "fr" -> listOf(
            primary,
            "$topic en français nouveau",
            "$topic aujourd'hui français",
            "$topic latest",
        )
        "de" -> listOf(
            primary,
            "$topic auf Deutsch neu",
            "$topic aktuell deutsch",
            "$topic latest",
        )
        "es" -> listOf(
            primary,
            "$topic en español nuevo",
            "$topic hoy español",
            "$topic latest",
        )
        else -> listOf(
            primary,
            "$topic latest",
            "$topic today",
            "$topic new",
        )
    }
    val head = variants.first()
    val tail = variants.drop(1).rotateBy(slot)
    return (listOf(head) + tail).distinct().take(3)
}

/** Resolve handles when ID-based blocks need a comparable creator identity. */
internal suspend fun enrichTopicCreators(
    items: List<Video>, prefs: Preferences, now: Long = System.currentTimeMillis(),
    resolve: suspend (Video) -> Video?,
): List<Video> {
    if (!hasChannelIdExclusions(prefs)) return items
    val candidates = items.asSequence()
        .filter { it.kind == ItemKind.VIDEO && channelId(it.authorUrl) == null && providerChannelHandle(it.authorUrl) != null }
        .filter { it.liveNow || it.uploadedAt <= 0 || (it.uploadedAt <= now && now - it.uploadedAt + it.uncertainty <= prefs.hours * HOUR) }
        .distinctBy { canonicalVideoUrl(it.url) }.take(8).toList()
    val resolved = supervisorScope {
        candidates.map { video -> async { cancellableResult { resolve(video) }.getOrNull() } }
            .awaitAll().filterNotNull().associateBy { canonicalVideoUrl(it.url) }
    }
    return items.map { resolved[canonicalVideoUrl(it.url)] ?: it }
}

/** Resolve spoken language only for likely matches; prioritize title-hinted language matches first. */
internal suspend fun enrichCustomFeedLanguage(
    items: List<Video>, feed: UserFeed, prefs: Preferences, now: Long = System.currentTimeMillis(),
    resolve: suspend (Video) -> Video?,
): List<Video> {
    if (feed.language.isBlank()) return items
    val withoutLanguage = feed.copy(language = "")
    val targetLang = feed.language.trim().lowercase(Locale.ROOT)
    fun hintPriority(v: Video): Int {
        val guessed = Terms.language(v)
        return when {
            guessed == targetLang -> 0
            targetLang == "ar" && guessed == "ary" -> 0
            targetLang == "ary" && guessed == "ar" -> 0
            guessed.isEmpty() -> 1
            else -> 2
        }
    }
    val candidates = items.asSequence()
        .filter { it.kind == ItemKind.VIDEO && !it.short && !it.liveNow && it.language.isBlank() }
        .filter { withoutLanguage.matches(it) }
        .filter { it.uploadedAt <= 0 || (it.uploadedAt <= now && now - it.uploadedAt + it.uncertainty <= prefs.hours * HOUR) }
        .distinctBy { canonicalVideoUrl(it.url) }
        .sortedBy(::hintPriority)
        .take(8).toList()
    val resolved = supervisorScope {
        candidates.map { video -> async { cancellableResult { resolve(video) }.getOrNull() } }
            .awaitAll().filterNotNull().associateBy { canonicalVideoUrl(it.url) }
    }
    return items.map { resolved[canonicalVideoUrl(it.url)] ?: it }
}
