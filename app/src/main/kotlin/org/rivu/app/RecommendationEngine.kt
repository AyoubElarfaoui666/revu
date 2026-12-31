package org.rivu.app

import kotlin.math.ln
import kotlin.math.min
import kotlin.math.exp

/** Local signals only. A click alone is weaker than actual viewing; Shorts have their own profile. */
data class ViewSignal(
    val url: String, val watchedMs: Long = 0, val updatedAt: Long = 0, val skipped: Boolean = false,
    val title: String = "", val authorUrl: String = "", val short: Boolean? = null, val dismissed: Boolean = false, val abandoned:Boolean=false,
    val effectiveMs:Long=watchedMs, val ranges:String="", val coverageMs:Long=0, val replays:Int=0, val playCount:Int=0,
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
    internal fun suppressedChannel(url: String, prefs: Preferences): Boolean {
        if (url.isBlank() || (prefs.blocked.isEmpty() && prefs.muted.isEmpty())) return false
        val id = channelId(url)
        val key = id ?: providerChannelHandle(url) ?: canonicalChannelUrl(url)
        return url in prefs.blocked || key in prefs.blocked || key in prefs.muted ||
            (id != null && "https://www.youtube.com/channel/$id" in prefs.blocked)
    }
    internal fun suppressedVideo(video: Video, prefs: Preferences): Boolean =
        canonicalVideoUrl(video.url) in prefs.hidden || canonicalVideoUrl(video.url) in prefs.blocked || video.creator() in prefs.blocked || suppressedChannel(video.authorUrl, prefs)
    private fun recency(updatedAt: Long, now: Long): Double =
        if (updatedAt <= 0) .35 else exp(-ln(2.0) * ((now - updatedAt).coerceAtLeast(0) / DAY_MS) / 7.0)

    // URLs from sharing, Shorts and extraction can all identify the same video.
    // Older library files may contain more than one representation of that URL.
    internal fun signalsByVideo(library: LibraryData): Map<String, ViewSignal> =
        buildMap {
            for (signal in library.signals) {
                val id = canonicalVideoUrl(signal.url)
                val old = get(id)
                if (old == null || old.updatedAt < signal.updatedAt) put(id, signal)
            }
        }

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
        val candidates = mergeVideos(library.liked, mergeVideos(library.saved, library.history))
            .distinctBy { canonicalVideoUrl(it.url) }
            .filter { it.kind == ItemKind.VIDEO && it.short == short && signals[canonicalVideoUrl(it.url)]?.negative() != true
                && !suppressedVideo(it, library.prefs) }
            .filter { video ->
                val key=canonicalVideoUrl(video.url)
                val signal=signals[key]
                key in liked || key in saved || (signal!=null && !signal.abandoned &&
                    signal.effectiveMs >= (if(short) 1800 else 5000))
            }
            .map { v ->
                val id = canonicalVideoUrl(v.url)
                val s = signals[id]
                val score = (if (id in liked) 6.0 else 0.0) + (if (id in saved) 3.0 else 0.0) +
                    5.0 * watchStrength(v, s) + (if (id in recent) .2 else 0.0)
                v to score * recency(s?.updatedAt ?: 0, now)
            }.sortedByDescending { it.second }.map { it.first }
        // Let multiple creators seed retrieval, then fill spare slots by strength.
        val first = candidates.asSequence().distinctBy { it.creator() }.take(8).toList()
        if (first.size == 8) return first
        return first + candidates.asSequence().filterNot { it in first }.take(8 - first.size).toList()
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

    /** Keep the strongest follows in the first batch, and give older follows
     * a turn on refresh. Muting recommendations does not unsubscribe a channel. */
    internal fun subscriptionOrder(library: LibraryData, slot: Long, now: Long = System.currentTimeMillis()): List<Subscription> {
        val data = library.copy(
            prefs = library.prefs.copy(muted = emptySet()),
            signals = if (library.prefs.enabled && !library.prefs.privateMode) library.signals else emptyList(),
        )
        val ordered = prioritizedSubscriptions(data, now)
        if (ordered.size <= 16) return ordered
        return ordered.take(12) + ordered.drop(12).rotateBy(slot * 4)
    }

    /** Pick a bounded rotating slice of followed channels to check for active live broadcasts. */
    fun liveSubscriptionChannels(library: LibraryData, slot: Long = 0L, now: Long = System.currentTimeMillis(), limit: Int = 12): List<String> {
        val prioritized = prioritizedSubscriptions(library, now)
            .map { canonicalChannelUrl(it.url) }
            .filter { it.startsWith("https://") }
        return if (prioritized.size <= limit) prioritized else prioritized.rotateBy(slot * 3).take(limit)
    }

    /** Reserve discovery slots for followed channels even with a long watch history. */
    fun discoveryChannelUrls(library: LibraryData, now: Long = System.currentTimeMillis()): List<String> {
        return discoveryChannels(library, now, seeds(library, false, now))
    }

    private fun discoveryChannels(library: LibraryData, now: Long, seeds: List<Video>): List<String> {
        val followed = library.subscriptions.map { it.url }.filter { it.isNotBlank() && !suppressedChannel(it, library.prefs) }.distinct()
        val offset = if (followed.isEmpty()) 0 else ((now / 86_400_000L) % followed.size).toInt()
        val rotated = followed.drop(offset) + followed.take(offset)
        val recent = seeds.map { canonicalChannelUrl(it.authorUrl) }.filter { it.isNotBlank() }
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
        val genericStop = topics.values.flatten().toHashSet() + setOf(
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

    /**
     * Extract preferred podcast subjects from ALL user activity across Home, Subs, Search, Channels,
     * Shorts, Watch later, and playlists — giving highest priority to ALL liked videos.
     */
    fun podcastSubjects(library: LibraryData, now: Long = System.currentTimeMillis()): List<String> {
        if (!library.prefs.enabled || library.prefs.privateMode) return emptyList()
        val subjectLexicon = linkedMapOf(
            "AI" to setOf("ai", "llm", "chatgpt", "openai", "claude", "gemini", "anthropic", "deepseek", "machine", "neural", "automation", "ذكاء", "الذكاء", "اصطناعي"),
            "Technology" to setOf("tech", "technology", "software", "hardware", "smartphone", "android", "apple", "linux", "cybersecurity", "تقنية", "تكنولوجيا"),
            "Programming" to setOf("programming", "coding", "developer", "kotlin", "python", "javascript", "rust", "java", "code", "برمجة", "البرمجة"),
            "Science" to setOf("science", "physics", "biology", "chemistry", "quantum", "neuroscience", "علوم", "علم", "فيزياء"),
            "Space" to setOf("space", "astronomy", "nasa", "universe", "cosmos", "planet", "فضاء", "فلك"),
            "History" to setOf("history", "historical", "civilization", "empire", "ancient", "war", "تاريخ", "حضارة"),
            "Business" to setOf("business", "startup", "startups", "entrepreneur", "finance", "economy", "investing", "money", "marketing", "أعمال", "اقتصاد", "استثمار", "تجارة"),
            "Psychology" to setOf("psychology", "philosophy", "mindset", "mental", "stoicism", "habits", "نفس", "فلسفة", "تطوير"),
            "News" to setOf("news", "geopolitics", "politics", "world", "journalism", "أخبار", "اخبار", "سياسة"),
            "Sports" to setOf("football", "soccer", "basketball", "tennis", "mma", "ufc", "boxing", "رياضة", "كرة", "مباراة"),
            "Anime" to setOf("anime", "manga", "manhua", "manhwa", "webtoon", "انمي", "أنمي", "مانجا", "مانهوا"),
            "Movies" to setOf("movie", "movies", "cinema", "film", "films", "director", "فيلم", "أفلام", "افلام", "سينما"),
            "Gaming" to setOf("gaming", "game", "games", "esports", "playstation", "xbox", "nintendo", "ألعاب", "العاب", "جيمنج"),
            "Health" to setOf("fitness", "workout", "health", "nutrition", "medicine", "doctor", "صحة", "طب", "تغذية", "تمارين"),
            "Cooking" to setOf("cooking", "recipe", "recipes", "chef", "food", "baking", "طبخ", "وصفات", "طعام"),
            "Travel" to setOf("travel", "culture", "country", "adventure", "سفر", "سياحة", "ثقافة"),
            "Cars" to setOf("cars", "automotive", "motorsport", "f1", "formula", "سيارات"),
        )
        val genericStop = subjectLexicon.values.flatten().toHashSet() + setOf(
            "podcast", "podcasts", "بودكاست", "episode", "episodes", "video", "videos", "shorts", "short",
            "music", "song", "songs", "official", "audio", "live", "best", "latest", "new", "full",
            "watch", "review", "trailer", "clip", "clips", "part", "season", "chapter", "recap",
            "explained", "story", "things", "people", "world", "most", "important", "ever", "this",
            "الفصل", "الحلقة", "ملخص", "كامل", "جديد", "مترجم", "شرح", "الجزء", "فيديو", "مباشر",
        )
        val signals = signalsByVideo(library)
        val knownScores = HashMap<String, Double>()
        data class PhraseAcc(var score: Double = 0.0, var count: Int = 0, var fromLiked: Boolean = false)
        val phraseScores = HashMap<String, PhraseAcc>()

        fun accumulateText(title: String, author: String, details: String, weight: Double, isLiked: Boolean) {
            if (weight <= 0.0) return
            val allWords = Terms.words("$title $details")
            val wordSet = allWords.toHashSet()
            subjectLexicon.forEach { (subject, lexicon) ->
                if (wordSet.any(lexicon::contains)) {
                    knownScores.merge(subject, weight, Double::plus)
                }
            }
            val authorWords = tokens(author)
            val titleWords = Terms.words(title).take(16)
            fun ok(w: String) = w.length >= 4 && w !in genericStop && w !in authorWords && w.none(Char::isDigit)
            val singles = titleWords.filter(::ok)
            val bigrams = titleWords.zipWithNext().filter { ok(it.first) && ok(it.second) }.map { "${it.first} ${it.second}" }
            (singles + bigrams).toSet().forEach { term ->
                val acc = phraseScores.getOrPut(term) { PhraseAcc() }
                acc.score += weight
                acc.count++
                if (isLiked) acc.fromLiked = true
            }
        }

        // 1. ALL liked videos across every section (Home, Subs, Channels, Search, Shorts, etc.)
        val likedIds = HashSet<String>()
        for (video in library.liked.take(120)) {
            val id = canonicalVideoUrl(video.url)
            if (!likedIds.add(id)) continue
            if (suppressedVideo(video, library.prefs) || signals[id]?.negative() == true) continue
            if (MusicPolicy.isCredibleMusic(video) && !video.hasPodcastEvidence()) continue
            val s = signals[id]
            val decayFactor = if (s != null && s.updatedAt > 0L) maxOf(0.45, recency(s.updatedAt, now)) else 0.85
            accumulateText(video.title, video.author, video.details, 4.5 * decayFactor, isLiked = true)
        }

        // 2. Saved (Watch later) & playlist videos
        val savedPool = (library.saved.take(80) + library.playlists.flatMap { it.videos.take(25) })
            .distinctBy { canonicalVideoUrl(it.url) }
        for (video in savedPool) {
            val id = canonicalVideoUrl(video.url)
            if (id in likedIds || suppressedVideo(video, library.prefs) || signals[id]?.negative() == true) continue
            if (MusicPolicy.isCredibleMusic(video) && !video.hasPodcastEvidence()) continue
            accumulateText(video.title, video.author, video.details, 2.5, isLiked = false)
        }

        // 3. Watch history across all sections (extended 90-day horizon for stable subject modeling)
        for (video in library.history.take(200).distinctBy { canonicalVideoUrl(it.url) }) {
            val id = canonicalVideoUrl(video.url)
            if (id in likedIds || suppressedVideo(video, library.prefs)) continue
            val signal = signals[id] ?: continue
            if (signal.negative() || signal.abandoned) continue
            if (signal.watchedMs < (if (video.short) 2_500L else 15_000L)) continue
            if (MusicPolicy.isCredibleMusic(video) && !video.hasPodcastEvidence()) continue
            val age = (now - signal.updatedAt).coerceAtLeast(0L)
            if (signal.updatedAt > 0L && age > 90 * DAY_MS) continue
            val strength = (0.8 + 2.4 * watchStrength(video, signal)) * maxOf(0.30, recency(signal.updatedAt, now))
            accumulateText(video.title, video.author, video.details, strength, isLiked = false)
        }

        // 4. Explicit user topics
        for (topic in library.prefs.topics) {
            val clean = topic.trim()
            if (clean.length >= 2) knownScores.merge(clean, 3.5, Double::plus)
        }

        val rankedKnown = knownScores.entries
            .filter { it.value >= 1.5 }
            .map { it.key to it.value }
        val rankedPhrases = phraseScores.entries
            .filter { (it.value.count >= 2 && it.value.score >= 3.0) || (it.value.fromLiked && it.value.score >= 4.0 && ' ' in it.key) }
            .map { it.key.replaceFirstChar(Char::uppercase) to (it.value.score + if (' ' in it.key) 0.25 else 0.0) }

        val chosen = mutableListOf<String>()
        (rankedKnown + rankedPhrases)
            .sortedByDescending { it.second }
            .forEach { (label, _) ->
                val norm = normalizeName(label)
                if (norm in setOf("podcast", "podcasts", "بودكاست", "best", "popular")) return@forEach
                val words = norm.split(' ').toSet()
                if (chosen.size < 8 && chosen.none { normalizeName(it).split(' ').any(words::contains) }) {
                    chosen.add(label)
                }
            }
        return chosen
    }

    /** Preferred languages or top languages inferred from liked & watched videos (respecting exclusions). */
    fun inferredUserLanguages(library: LibraryData): List<String> {
        val prefs = library.prefs
        val excluded = prefs.excludedLanguages.map(::languageCode).toSet()
        fun eligible(code: String) = code in discoveryLanguages && code !in excluded &&
            !(code == "ary" && "ar" in excluded)
        val explicit = prefs.languages.map(::languageCode).distinct().filter(::eligible)
        if (explicit.isNotEmpty()) return explicit
        if (!prefs.enabled || prefs.privateMode) return emptyList()
        val signals = signalsByVideo(library)
        val counts = linkedMapOf<String, Double>()
        val seen = hashSetOf<String>()
        fun consider(video: Video, liked: Boolean) {
            val id = canonicalVideoUrl(video.url)
            if (!seen.add(id) || suppressedVideo(video, prefs)) return
            val signal = signals[id]
            if (signal?.negative() == true || signal?.abandoned == true) return
            if (!liked && (signal == null || signal.effectiveMs < (if (video.short) 1800 else 5000))) return
            val code = Terms.language(video)
            if (!eligible(code)) return
            // Actual audio is stronger evidence than the script in a title.
            val weight = if (liked) 2.0 else watchStrength(video, signal)
            counts.merge(code, weight * if (video.language.isBlank()) .25 else 1.0, Double::plus)
        }
        library.liked.take(60).forEach { consider(it, true) }
        library.history.take(80).forEach { consider(it, false) }
        return counts.entries.sortedByDescending { it.value }.map { it.key }.take(2)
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
        // The compact Up Next list ends when no other creator can alternate.
        // Scrollable feeds use the full ranking and keep the remaining cards.
        return HybridRanker.rank(candidates, library, Route(if (short) RouteKind.SHORTS else RouteKind.HOME),
            now, context, keepCreatorTail = false).map { it.video }
    }

    /** Multi-source candidate retrieval plan for Home (topics, channels, related seeds, and regional exploration). */
    internal sealed interface HomeSource {
        data class Search(val query: String, val label: String) : HomeSource
        data class Channel(val url: String) : HomeSource
        data class Related(val seed: Video) : HomeSource
    }

    internal fun homeColdStartPlan(library: LibraryData, page: Int, now: Long = System.currentTimeMillis()): List<HomeSource> {
        val languages = library.discoveryCodes()
        if (languages.isEmpty()) return emptyList()
        val slot = now / (3 * HOUR) + page.toLong()
        // Shift the language assignment after a full subject cycle so that
        // e.g. three languages do not each get stuck with four subjects.
        val cycle = discoveryLanguages.getValue(languages.first()).topics.size / 3
        val order = languages.rotateBy(slot % cycle + slot / cycle)
        // Keep adjacent pages disjoint and rotate languages independently of subject.
        return List(3) { index ->
            val topics = discoveryLanguages.getValue(order[index % order.size]).topics
            val query = topics[Math.floorMod(slot * 3 + index, topics.size.toLong()).toInt()]
            HomeSource.Search(query, query)
        }
    }

    internal fun homeDiscoveryPlan(library: LibraryData, page: Int, now: Long = System.currentTimeMillis()): List<HomeSource> {
        val profile = library.profile()
        if (!profile.prefs.enabled || profile.prefs.privateMode) return emptyList()
        val langs = profile.discoveryCodes()
        val likedSubjects = if (profile.prefs.topics.size < 2 && profile.liked.isNotEmpty()) podcastSubjects(profile, now).take(4) else emptyList()
        val rawTopics = (profile.prefs.topics + dynamicTopics(profile, now) + likedSubjects + profile.searches.take(6))
            .mapNotNull(DiscoveryTopics::sanitizeOutboundPhrase)
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
        val seedVideos = seeds(profile, short = false, now = now)
        val channels = discoveryChannels(profile, now, seedVideos)
            .filter { it.startsWith("https://") && it !in profile.prefs.blocked && canonicalChannelUrl(it) !in profile.prefs.blocked }
        if (rawTopics.isEmpty() && channels.isEmpty() && seedVideos.isEmpty()) return emptyList()

        val slot = (now / (3 * HOUR)) + page.toLong()
        val sources = mutableListOf<HomeSource>()

        // 1. Rotating user interests / topics / recent searches (up to 3 per page so new creators always get room)
        if (rawTopics.isNotEmpty()) {
            val count = minOf(if (channels.isEmpty()) 3 else 2, rawTopics.size)
            // Preserve one strong stated or recurring interest alongside rotating discovery.
            val rotated = if (count > 1 && (profile.prefs.topics.isNotEmpty() || likedSubjects.isNotEmpty())) {
                rawTopics.take(1) + rawTopics.drop(1).rotateBy(slot * (count - 1))
            } else rawTopics.rotateBy(slot * count)
            for (i in 0 until count) {
                val topic = rotated[i]
                val expanded = DiscoveryTopics.expand(topic)
                val hasNativeScript = expanded.any { it.code >= 128 && Character.isLetter(it) }
                val lang = if (!hasNativeScript && langs.isNotEmpty()) langs[((slot + i) % langs.size).toInt().let { if (it < 0) it + langs.size else it }] else null
                val freshBias = ((slot + i) % 2L == 1L)
                val query = when {
                    hasNativeScript -> expanded
                    lang == "ar" && !hasNativeScript -> if (freshBias) "$expanded جديد بالعربية" else "$expanded بالعربية"
                    lang == "fr" && !hasNativeScript -> if (freshBias) "$expanded nouveau en français" else "$expanded en français"
                    lang == "de" && !hasNativeScript -> if (freshBias) "$expanded neu auf Deutsch" else "$expanded auf Deutsch"
                    lang == "es" && !hasNativeScript -> if (freshBias) "$expanded nuevo en español" else "$expanded en español"
                    lang != null && lang != "en" -> DiscoveryTopics.query(topic, lang)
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
