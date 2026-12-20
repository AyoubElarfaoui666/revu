package org.rivu.app

import kotlin.math.ln
import kotlin.math.min
import kotlin.math.exp

/** Local signals only. A click alone is weaker than actual viewing; Shorts have their own profile. */
data class ViewSignal(
    val url: String, val watchedMs: Long = 0, val updatedAt: Long = 0, val skipped: Boolean = false,
    val title: String = "", val authorUrl: String = "", val short: Boolean? = null, val dismissed: Boolean = false, val abandoned:Boolean=false,
    val effectiveMs:Long=watchedMs, val ranges:String="", val coverageMs:Long=0, val replays:Int=0,
)

/** A brief accidental swipe is reversible; an explicit dismissal remains in effect. */
internal fun recordWatchSignal(video: Video, old: ViewSignal?, watchedMs: Long, sessionMs: Long, final: Boolean, now: Long): ViewSignal {
    val quickSkip = final && video.short && sessionMs < 1_800 && (old?.watchedMs ?: 0) < 2_000
    val skipped = when {
        old?.dismissed == true -> true
        sessionMs >= 1_800 -> false
        else -> old?.skipped == true || quickSkip
    }
    return ViewSignal(video.url, (old?.watchedMs ?: 0) + watchedMs.coerceAtLeast(0), now, skipped,
        video.title, video.authorUrl, video.short, old?.dismissed == true)
}

private fun ViewSignal.negative() = skipped || dismissed

object RecommendationEngine {
    private fun tokens(text:String) = Terms.words(text).toSet()
    private const val DAY_MS = 86_400_000.0
    private fun suppressedChannel(url: String, prefs: Preferences): Boolean {
        if (url.isBlank()) return false
        val id = channelId(url)
        return url in prefs.blocked || canonicalChannelUrl(url) in prefs.blocked ||
            (id != null && (id in prefs.muted || id in prefs.blocked || prefs.blocked.any { channelId(it) == id }))
    }
    private fun suppressedVideo(video: Video, prefs: Preferences): Boolean =
        canonicalVideoUrl(video.url) in prefs.hidden || video.creator() in prefs.blocked || suppressedChannel(video.authorUrl, prefs)
    private fun recency(updatedAt: Long, now: Long): Double =
        if (updatedAt <= 0) .35 else exp(-ln(2.0) * ((now - updatedAt).coerceAtLeast(0) / DAY_MS) / 7.0)

    // URLs from sharing, Shorts and extraction can all identify the same video.
    // Older library files may contain more than one representation of that URL.
    private fun signalsByVideo(library: LibraryData): Map<String, ViewSignal> =
        library.signals.groupBy { canonicalVideoUrl(it.url) }
            .mapValues { (_, values) -> values.maxByOrNull { it.updatedAt }!! }

    private fun watchStrength(video: Video, signal: ViewSignal?): Double {
        val watched = (signal?.effectiveMs ?: 0).coerceAtLeast(0).toDouble()
        if (watched == 0.0) return 0.0
        val covered = (signal?.coverageMs?.takeIf { it > 0 } ?: signal?.effectiveMs ?: 0).toDouble()
        val timeStrength = min(1.0, watched / if (video.short) 10_000.0 else 120_000.0)
        val durationMs = video.duration.toDouble() * 1_000.0
        val completion = if (durationMs > 0) min(1.0, covered / durationMs) else 0.0
        return maxOf(timeStrength, completion)
    }

    fun seeds(library: LibraryData, short: Boolean, now: Long = System.currentTimeMillis()): List<Video> {
        val signals = signalsByVideo(library)
        val liked = library.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val saved = library.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val recent = library.history.take(10).mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        return mergeVideos(library.liked, mergeVideos(library.saved, library.history))
            .distinctBy { canonicalVideoUrl(it.url) }
            .filter { it.kind == ItemKind.VIDEO && it.short == short && signals[canonicalVideoUrl(it.url)]?.negative() != true
                && !suppressedVideo(it, library.prefs) }
            .filter { video ->
                val key=canonicalVideoUrl(video.url)
                val signal=signals[key]
                key in liked || key in saved || (signal!=null && !signal.abandoned &&
                    signal.effectiveMs >= (if(short) 1800 else 5000))
            }
            .sortedByDescending { v ->
                val id = canonicalVideoUrl(v.url)
                val s = signals[id]
                ((if (id in liked) 6.0 else 0.0) + (if (id in saved) 3.0 else 0.0) +
                    5.0 * watchStrength(v, s) + (if (id in recent) .2 else 0.0)) * recency(s?.updatedAt ?: 0, now)
            }.take(8)
    }

    /** A topic page still starts with public results, then searches for a recent matching interest. */
    fun topicQuery(label: String, library: LibraryData): String? {
        val clues = when (label.lowercase()) {
            "music" -> setOf("music", "song", "songs", "singer", "album", "concert", "piano", "guitar", "lyrics", "musique", "موسيقى", "اغنية", "أغنية")
            "gaming" -> setOf("gaming", "game", "games", "gameplay")
            "podcasts" -> setOf("podcast", "podcasts")
            else -> tokens(label)
        }
        if (clues.isEmpty()) return null
        fun matches(value: String) = tokens(value).any(clues::contains)
        library.searches.firstOrNull(::matches)?.let { return it }
        val seed = seeds(library, false).firstOrNull { matches("${it.title} ${it.author}") && it.author.isNotBlank() }
        return seed?.let { "${it.author} $label" }
    }

    /** Prioritize subscriptions by recent engagement and freshness so the initial Subs batch feels alive immediately. */
    fun prioritizedSubscriptions(library: LibraryData, now: Long = System.currentTimeMillis()): List<Subscription> {
        val subs = library.subscriptions
            .filterNot { suppressedChannel(it.url, library.prefs) }
            .distinctBy { channelId(it.url) ?: canonicalChannelUrl(it.url) }
        if (subs.size <= 16) return subs
        val affinity = HashMap<String, Double>()
        for (signal in library.signals.take(150)) {
            if (signal.negative() || signal.abandoned || signal.authorUrl.isBlank()) continue
            val key = channelId(signal.authorUrl) ?: canonicalChannelUrl(signal.authorUrl)
            val w = min(2.0, signal.effectiveMs / 60_000.0) * recency(signal.updatedAt, now)
            affinity[key] = (affinity[key] ?: 0.0) + w
        }
        return subs.mapIndexed { index, sub ->
            val key = channelId(sub.url) ?: canonicalChannelUrl(sub.url)
            // Blend watch engagement with recency of subscription (newer subscriptions sit at the end of the list).
            val recencyTie = index.toDouble() / subs.size.coerceAtLeast(1) * 0.25
            sub to ((affinity[key] ?: 0.0) + recencyTie)
        }.sortedByDescending { it.second }.map { it.first }
    }

    /** Pick a bounded rotating slice of followed channels to check for active live broadcasts. */
    fun liveSubscriptionChannels(library: LibraryData, slot: Long = 0L, now: Long = System.currentTimeMillis()): List<String> {
        val prioritized = prioritizedSubscriptions(library, now)
            .map { canonicalChannelUrl(it.url) }
            .filter { it.startsWith("https://") }
        return prioritized.rotateBy(slot * 2).take(4)
    }

    /** Reserve discovery slots for followed channels even with a long watch history. */
    fun discoveryChannelUrls(library: LibraryData, now: Long = System.currentTimeMillis()): List<String> {
        val followed = library.subscriptions.map { it.url }.filter { it.isNotBlank() && !suppressedChannel(it, library.prefs) }.distinct()
        val offset = if (followed.isEmpty()) 0 else ((now / 86_400_000L) % followed.size).toInt()
        val rotated = followed.drop(offset) + followed.take(offset)
        val recent = seeds(library, false, now).map { it.authorUrl }.filter { it.isNotBlank() }
        return (recent.take(2) + rotated + recent.drop(2)).distinct().take(6)
    }

    /** Topic chips reflect recent viewing, so an abandoned interest naturally disappears. */
    fun dynamicTopics(library: LibraryData, now: Long = System.currentTimeMillis()): List<String> {
        val topics = linkedMapOf(
            "Manhua" to setOf("manhua", "manhwa", "webtoon", "webtoons", "مانهوا", "مانهواك"),
            "Anime" to setOf("anime", "manga", "انمي", "أنمي"),
            "Sports" to setOf("football", "soccer", "basketball", "tennis", "رياضة", "كرة"),
            "Cooking" to setOf("cooking", "recipe", "recipes", "baking", "طبخ", "وصفة"),
            "Travel" to setOf("travel", "traveling", "travelling", "سفر", "سياحة"),
            "Fitness" to setOf("fitness", "workout", "workouts", "تمارين"),
            "Movies" to setOf("movie", "movies", "cinema", "film", "films", "فيلم", "افلام", "أفلام"),
            "Science" to setOf("science", "physics", "astronomy", "sciencefiction", "علوم", "فضاء"),
            "Cars" to setOf("cars", "automotive", "carreview", "سيارات"),
        )
        val genericStop = topics.values.flatten() + setOf(
            "music", "gaming", "technology", "nature", "learning", "live", "podcast", "podcasts",
            "episode", "episodes", "chapter", "chapters", "part", "season", "recap", "explained",
            "new", "best", "latest", "watch", "review", "trailer", "english", "arabic", "sub", "dub",
            "الفصل", "الحلقة", "ملخص", "كامل", "جديد", "مترجم", "شرح", "الجزء",
        )
        data class GenericInterest(var score: Double = 0.0, var videos: Int = 0)
        val generic = mutableMapOf<String, GenericInterest>()
        val signals = signalsByVideo(library)
        val scores = mutableMapOf<String, Double>()
        library.history.distinctBy { canonicalVideoUrl(it.url) }.forEach { video ->
            val signal = signals[canonicalVideoUrl(video.url)] ?: return@forEach
            if (signal.abandoned || suppressedVideo(video, library.prefs)) return@forEach
            val age = now - signal.updatedAt
            if (signal.negative() || signal.updatedAt <= 0 || age < 0 || age > 21 * DAY_MS || signal.watchedMs < if (video.short) 2_000 else 10_000) return@forEach
            val strength = min(3.0, signal.watchedMs / if (video.short) 5_000.0 else 30_000.0) * recency(signal.updatedAt, now)
            val titleWords = tokens(video.title)
            topics.forEach { (name, words) -> if (titleWords.any(words::contains)) scores.merge(name, strength, Double::plus) }
            val authorWords = tokens(video.author)
            val eligibleWords = Terms.words(video.title).take(20)
            fun eligible(word: String) = word.length >= 4 && word !in genericStop && word !in authorWords && word.none(Char::isDigit)
            val single = eligibleWords.filter(::eligible)
            val phrases = eligibleWords.zipWithNext().filter { eligible(it.first) && eligible(it.second) }.map { "${it.first} ${it.second}" }
            (single + phrases).toSet().forEach { term ->
                val interest = generic.getOrPut(term) { GenericInterest() }
                interest.score += strength
                interest.videos++
            }
        }
        val known = scores.entries.filter { it.value >= 1.5 }.map { it.key to it.value }
        val discovered = generic.entries.filter { it.value.videos >= 2 && it.value.score >= 2.5 }
            .map { it.key.replaceFirstChar(Char::uppercase) to (it.value.score + if (' ' in it.key) .1 else 0.0) }
        val chosen = mutableListOf<String>()
        var genericCount = 0
        (known + discovered).sortedByDescending { it.second }.forEach { (label, _) ->
            val isGeneric = known.none { it.first == label }
            val labelWords = label.lowercase().split(' ').toSet()
            if (chosen.size < 4 && (!isGeneric || genericCount < 2) && chosen.none { existing -> existing.lowercase().split(' ').any(labelWords::contains) }) {
                chosen.add(label)
                if (isGeneric) genericCount++
            }
        }
        return chosen
    }
    fun upNext(current: Video, candidates: List<Video>, library: LibraryData, fallback: List<Video> = emptyList()): List<Video> {
        val currentUrl = canonicalVideoUrl(current.url)
        val eligible = candidates.filter { canonicalVideoUrl(it.url) != currentUrl }
            .distinctBy { canonicalVideoUrl(it.url) }
        val ranked = rank(eligible, library, current.short, context = current)
        if (ranked.isNotEmpty()) return ranked
        val topic = tokens(current.title)
        val matches = fallback.filter {
            canonicalVideoUrl(it.url) != currentUrl && (
                (current.authorUrl.isNotBlank() && it.authorUrl == current.authorUrl) ||
                    tokens(it.title).any(topic::contains))
        }.distinctBy { canonicalVideoUrl(it.url) }
        return rank(matches, library, current.short, context = current)
    }
    fun rank(candidates: List<Video>, library: LibraryData, short: Boolean, now: Long = System.currentTimeMillis(), context: Video? = null): List<Video> {
        return HybridRanker.rank(candidates,library,Route(if(short) RouteKind.SHORTS else RouteKind.HOME),now,context).map{it.video}
    }

    /** Multi-source candidate retrieval plan for Home (topics, channels, related seeds, and regional exploration). */
    internal sealed interface HomeSource {
        data class Search(val query: String, val label: String) : HomeSource
        data class Channel(val url: String) : HomeSource
        data class Related(val seed: Video) : HomeSource
    }

    private val coldStartTopics = listOf(
        "science documentary",
        "technology explained",
        "history documentary",
        "cooking recipe",
        "programming tutorial",
        "space exploration",
    )

    internal fun homeColdStartPlan(library: LibraryData, page: Int, now: Long = System.currentTimeMillis()): List<HomeSource> {
        val langs = library.prefs.languages
        val slot = (now / (3 * HOUR)) + page.toLong()
        val rotated = coldStartTopics.rotateBy(slot * 2).take(3)
        return rotated.mapIndexed { i, topic ->
            val lang = langs.getOrNull(((slot + i) % langs.size.coerceAtLeast(1)).toInt().let { if (it < 0) it + langs.size else it })
            val query = when (lang) {
                "ar", "ary" -> "$topic بالعربية"
                "fr" -> "$topic en français"
                "de" -> "$topic auf Deutsch"
                else -> topic
            }
            HomeSource.Search(query, topic)
        }
    }

    internal fun homeDiscoveryPlan(library: LibraryData, page: Int, now: Long = System.currentTimeMillis()): List<HomeSource> {
        val profile = library.profile()
        if (!profile.prefs.enabled || profile.prefs.privateMode) return emptyList()
        val langs = profile.prefs.languages
        val rawTopics = (profile.prefs.topics + dynamicTopics(profile, now) + profile.searches.take(6))
            .map { it.trim() }
            .filter { it.length >= 2 && normalizeName(it) !in setOf("best","popular videos","popular","funniest ever") }
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
        val channels = discoveryChannelUrls(profile, now)
            .filter { it.startsWith("https://") && it !in profile.prefs.blocked && canonicalChannelUrl(it) !in profile.prefs.blocked }
        val seedVideos = seeds(profile, short = false, now = now)
        if (rawTopics.isEmpty() && channels.isEmpty() && seedVideos.isEmpty()) return emptyList()

        val slot = (now / (3 * HOUR)) + page.toLong()
        val sources = mutableListOf<HomeSource>()

        // 1. Rotating user interests / topics / recent searches (up to 3 per page so new creators always get room)
        if (rawTopics.isNotEmpty()) {
            val rotated = rawTopics.rotateBy(slot * 2)
            val count = minOf(if (channels.isEmpty()) 3 else 2, rotated.size)
            for (i in 0 until count) {
                val topic = rotated[i]
                val expanded = DiscoveryTopics.expand(topic)
                val hasNativeScript = expanded.any { it.code >= 128 && Character.isLetter(it) }
                val lang = if (!hasNativeScript && langs.isNotEmpty()) langs[((slot + i) % langs.size).toInt().let { if (it < 0) it + langs.size else it }] else null
                val freshBias = ((slot + i) % 2L == 1L)
                val query = when {
                    (lang == "ar" || lang == "ary") && !hasNativeScript -> if (freshBias) "$expanded جديد بالعربية" else "$expanded بالعربية"
                    lang == "fr" && !hasNativeScript -> if (freshBias) "$expanded nouveau en français" else "$expanded en français"
                    lang == "de" && !hasNativeScript -> if (freshBias) "$expanded neu auf Deutsch" else "$expanded auf Deutsch"
                    lang == "es" && !hasNativeScript -> if (freshBias) "$expanded nuevo en español" else "$expanded en español"
                    expanded.contains(' ') -> if (freshBias && !hasNativeScript) "$expanded latest" else expanded
                    else -> if (freshBias && !hasNativeScript) "$expanded latest" else "$expanded videos"
                }
                sources.add(HomeSource.Search(query, topic))
            }
        }

        // 2. Rotating followed or deeply watched channels (up to 2 per page to avoid single-creator domination)
        if (channels.isNotEmpty()) {
            channels.rotateBy(slot * 2).take(2).forEach { sources.add(HomeSource.Channel(it)) }
        }

        // 3. Collaborative-filtering related videos from a recent high-watch seed (1 per page)
        if (seedVideos.isNotEmpty()) {
            val picked = seedVideos.rotateBy(slot).first()
            sources.add(HomeSource.Related(picked))
        }

        return sources.take(6)
    }
}
