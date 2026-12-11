package org.rivu.app

import kotlin.math.ln
import kotlin.math.min
import kotlin.math.exp

/** Local signals only. A click alone is weaker than actual viewing; Shorts have their own profile. */
data class ViewSignal(
    val url: String, val watchedMs: Long = 0, val updatedAt: Long = 0, val skipped: Boolean = false,
    val title: String = "", val authorUrl: String = "", val short: Boolean? = null, val dismissed: Boolean = false,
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
    private val words = Regex("[\\p{L}\\p{N}]{3,}")
    private val stop = setOf("the", "and", "for", "with", "this", "that", "from", "video", "videos", "shorts", "official", "full", "you", "your", "are", "how")
    private fun tokens(text: String) = words.findAll(text.lowercase()).map { it.value }.filter { it !in stop }.take(16).toSet()
    private fun creator(video: Video): String = video.authorUrl.ifBlank {
        video.author.trim().lowercase().ifBlank { video.url }
    }
    private const val DAY_MS = 86_400_000.0
    private fun recency(updatedAt: Long, now: Long): Double =
        if (updatedAt <= 0) .35 else exp(-ln(2.0) * ((now - updatedAt).coerceAtLeast(0) / DAY_MS) / 7.0)

    // URLs from sharing, Shorts and extraction can all identify the same video.
    // Older library files may contain more than one representation of that URL.
    private fun signalsByVideo(library: LibraryData): Map<String, ViewSignal> =
        library.signals.groupBy { canonicalVideoUrl(it.url) }
            .mapValues { (_, values) -> values.maxByOrNull { it.updatedAt }!! }

    private fun watchStrength(video: Video, signal: ViewSignal?): Double {
        val watched = (signal?.watchedMs ?: 0).coerceAtLeast(0).toDouble()
        if (watched == 0.0) return 0.0
        val timeStrength = min(1.0, watched / if (video.short) 10_000.0 else 120_000.0)
        val durationMs = video.duration.toDouble() * 1_000.0
        val completion = if (durationMs > 0) min(1.0, watched / durationMs) else 0.0
        return maxOf(timeStrength, completion)
    }

    private data class LearnedPreferences(val topics: Map<String, Double>, val creators: Map<String, Double>)

    /** Rebuild a small, regularized content model from local feedback; old libraries still work. */
    private fun learn(library: LibraryData, short: Boolean, signals: Map<String, ViewSignal>, now: Long): LearnedPreferences {
        val known = (library.history + library.liked + library.saved).associateBy { canonicalVideoUrl(it.url) }
        val liked = library.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val saved = library.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val topicWeights = mutableMapOf<String, Double>()
        val creatorWeights = mutableMapOf<String, Double>()
        signals.forEach { (id, signal) ->
            val video = known[id] ?: signal.title.takeIf(String::isNotBlank)?.let {
                Video(id, it, authorUrl = signal.authorUrl, short = signal.short ?: false)
            } ?: return@forEach
            if (video.short != short) return@forEach
            val meaningful = signal.watchedMs >= if (short) 2_000 else 10_000
            val outcome = when {
                signal.negative() -> -1.5
                id in liked -> 1.5
                id in saved -> 1.0
                meaningful -> watchStrength(video, signal).coerceAtLeast(.25)
                else -> 0.0
            } * recency(signal.updatedAt, now)
            if (outcome == 0.0) return@forEach
            tokens(video.title).forEach { topicWeights.merge(it, outcome * .6, Double::plus) }
            if (video.authorUrl.isNotBlank()) creatorWeights.merge(video.authorUrl, outcome, Double::plus)
        }
        return LearnedPreferences(topicWeights.mapValues { it.value.coerceIn(-3.0, 3.0) },
            creatorWeights.mapValues { it.value.coerceIn(-3.0, 3.0) })
    }

    fun seeds(library: LibraryData, short: Boolean, now: Long = System.currentTimeMillis()): List<Video> {
        val signals = signalsByVideo(library)
        val liked = library.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val saved = library.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val recent = library.history.take(10).mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        return mergeVideos(library.liked, mergeVideos(library.saved, library.history))
            .distinctBy { canonicalVideoUrl(it.url) }
            .filter { it.kind == ItemKind.VIDEO && it.short == short && signals[canonicalVideoUrl(it.url)]?.negative() != true }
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

    /** Reserve discovery slots for followed channels even with a long watch history. */
    fun discoveryChannelUrls(library: LibraryData, now: Long = System.currentTimeMillis()): List<String> {
        val followed = library.subscriptions.map { it.url }.filter { it.isNotBlank() }.distinct()
        val offset = if (followed.isEmpty()) 0 else ((now / 86_400_000L) % followed.size).toInt()
        val rotated = followed.drop(offset) + followed.take(offset)
        val recent = seeds(library, false, now).map { it.authorUrl }.filter { it.isNotBlank() }
        return (recent.take(2) + rotated + recent.drop(2)).distinct().take(6)
    }

    /** Topic chips reflect recent viewing, so an abandoned interest naturally disappears. */
    fun dynamicTopics(library: LibraryData, now: Long = System.currentTimeMillis()): List<String> {
        val topics = linkedMapOf(
            "Manhua" to setOf("manhua", "manhwa", "webtoon", "webtoons", "مانهوا", "مانهوا", "مانهواك"),
            "Anime" to setOf("anime", "manga", "انمي", "أنمي"),
            "Sports" to setOf("football", "soccer", "basketball", "tennis", "رياضة", "كرة"),
            "Cooking" to setOf("cooking", "recipe", "recipes", "baking", "طبخ", "وصفة"),
            "Travel" to setOf("travel", "traveling", "travelling", "سفر", "سياحة"),
            "Fitness" to setOf("fitness", "workout", "workouts", "تمارين"),
            "Movies" to setOf("movie", "movies", "cinema", "film", "films", "فيلم", "افلام", "أفلام"),
            "Science" to setOf("science", "physics", "astronomy", "sciencefiction", "علوم", "فضاء"),
            "Cars" to setOf("cars", "automotive", "carreview", "سيارات"),
        )
        val genericStop = stop + topics.values.flatten() + setOf(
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
            val age = now - signal.updatedAt
            if (signal.negative() || signal.updatedAt <= 0 || age < 0 || age > 21 * DAY_MS || signal.watchedMs < if (video.short) 2_000 else 10_000) return@forEach
            val strength = min(3.0, signal.watchedMs / if (video.short) 5_000.0 else 30_000.0) * recency(signal.updatedAt, now)
            val titleWords = tokens(video.title)
            topics.forEach { (name, words) -> if (titleWords.any(words::contains)) scores.merge(name, strength, Double::plus) }
            val authorWords = tokens(video.author)
            val eligibleWords = words.findAll(video.title.lowercase()).map { it.value }.take(20).toList()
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
        val seeds = seeds(library, short, now)
        val signalByUrl = signalsByVideo(library)
        val learned = learn(library, short, signalByUrl, now)
        val explicit = (library.liked + library.saved).mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val channels = mutableMapOf<String, Double>()
        val interests = mutableMapOf<String, Double>()
        seeds.forEachIndexed { index, v ->
            val id = canonicalVideoUrl(v.url)
            val signal = signalByUrl[id]
            val freshness = recency(signal?.updatedAt ?: 0, now)
            val strength = maxOf(if (id in explicit) .8 else .05, watchStrength(v, signal))
            val weight = freshness * strength / (1 + index * .3)
            if (v.authorUrl.isNotBlank()) channels.merge(v.authorUrl, weight * 3, Double::plus)
            tokens(v.title).forEach { interests.merge(it, weight, Double::plus) }
        }
        // Search is a weaker, recent-interest signal: a query alone does not imply satisfaction.
        library.searches.take(10).forEachIndexed { index, query ->
            tokens(query).forEach { interests.merge(it, .35 / (1 + index * .25), Double::plus) }
        }
        context?.let { current ->
            tokens(current.title).forEach { interests.merge(it, 2.0, Double::plus) }
            if (current.authorUrl.isNotBlank()) channels.merge(current.authorUrl, 1.0, Double::plus)
        }
        val followed = library.subscriptions.mapTo(hashSetOf()) { it.url }
        followed.forEach { channels.merge(it, 2.0, Double::plus) }
        val history = library.history.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val ranked = candidates.distinctBy { canonicalVideoUrl(it.url) }.filter { it.kind == ItemKind.VIDEO && it.short == short && signalByUrl[canonicalVideoUrl(it.url)]?.negative() != true }
            .mapIndexed { index, v ->
                val age = (now - v.uploadedAt).coerceAtLeast(0) / 86_400_000.0
                val id = canonicalVideoUrl(v.url)
                val seen = id in history
                val score = (channels[v.authorUrl] ?: 0.0) + tokens(v.title).sumOf { interests[it] ?: 0.0 } * .6 +
                    (learned.creators[v.authorUrl] ?: 0.0) + tokens(v.title).sumOf { learned.topics[it] ?: 0.0 } * .5 +
                    (if (v.uploadedAt > 0) 1.0 / (1 + age / 14) else 0.0) +
                    ln(1.0 + v.views.coerceAtLeast(0)) * .025 +
                    (if (v.authorUrl in followed && !seen) 2.0 else 0.0) -
                    (if (seen) 4.0 + 2.0 * watchStrength(v, signalByUrl[id]) else 0.0) - index * .005
                v to score
            }.sortedByDescending { it.second }.map { it.first }
        // Limit runs by one creator while retaining all candidates for infinite scrolling.
        val queues = ranked.withIndex().groupBy { creator(it.value) }.values
            .map { java.util.ArrayDeque(it) }
        val heap = java.util.PriorityQueue<java.util.ArrayDeque<IndexedValue<Video>>>(compareBy { it.first.index })
        heap.addAll(queues)
        return buildList {
            var previous = ""; var run = 0
            while (heap.isNotEmpty()) {
                var queue = heap.remove()
                if (run >= 2 && creator(queue.first.value) == previous && heap.isNotEmpty()) {
                    val alternative = heap.remove(); heap.add(queue); queue = alternative
                }
                val v = queue.removeFirst().value
                val author = creator(v)
                run = if (author == previous) run + 1 else 1
                previous = author; add(v)
                if (queue.isNotEmpty()) heap.add(queue)
            }
        }
    }
}
