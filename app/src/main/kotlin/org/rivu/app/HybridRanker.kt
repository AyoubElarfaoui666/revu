package org.rivu.app

import java.text.Normalizer
import java.util.Locale
import kotlin.math.*

internal object Terms {
    private val stop = "the and for with this that from video videos shorts official full you your are how to of on in is le les la des une un de du pour et aux der die das und ein eine mit von für في من علي الي عن مع هذا كيف ديال واش".split(" ").toSet()
    private const val MASK_AR = 1
    private const val MASK_DE = 2
    private const val MASK_FR = 4
    private const val MASK_ES = 8
    private const val MASK_EN = 16
    private val langWordMask: Map<String, Int> = buildMap {
        listOf("dyal", "kifach", "bdarija", "nt3lem", "ta3lim").forEach { put(it, MASK_AR) }
        listOf("deutsch", "lernen", "für", "der", "die", "und", "mit").forEach { put(it, MASK_DE) }
        listOf("le", "la", "les", "pour", "avec", "apprendre", "des", "une").forEach { put(it, MASK_FR) }
        listOf("el", "los", "las", "para", "aprender", "español", "espanol", "con").forEach { put(it, MASK_ES) }
        listOf("the", "for", "how", "with", "learn", "and", "to", "of").forEach { put(it, MASK_EN) }
    }

    private fun isAsciiOnly(s: String, len: Int): Boolean {
        for (i in 0 until len) if (s[i].code >= 128) return false
        return true
    }

    private fun isArabicAccent(c: Char): Boolean = c == '\u0640' || c == '\u0670' || c in '\u064B'..'\u065F'

    private fun isWordStart(c: Char): Boolean =
        (c in 'a'..'z') || (c in '0'..'9') || (c.code >= 128 && Character.isLetterOrDigit(c))

    private fun isWordContinue(c: Char): Boolean {
        if ((c in 'a'..'z') || (c in '0'..'9')) return true
        if (c.code < 128) return false
        if (Character.isLetterOrDigit(c)) return true
        val type = Character.getType(c)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    fun words(s: String): List<String> {
        if (s.isEmpty()) return emptyList()
        val limit = min(s.length, 700)
        val ascii = isAsciiOnly(s, limit)
        val source = if (ascii) s else Normalizer.normalize(if (s.length > limit) s.substring(0, limit) else s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val srcLen = if (ascii) limit else source.length
        val sb = StringBuilder(srcLen)
        var runChar = '\u0000'
        var runCount = 0
        fun flushRun() {
            if (runCount > 0) {
                sb.append(runChar)
                if (runCount == 2) sb.append(runChar)
                runCount = 0
            }
        }
        for (i in 0 until srcLen) {
            var c = source[i]
            if (ascii) {
                if (c in 'A'..'Z') c = (c.code + 32).toChar()
                if (c in 'a'..'z') {
                    if (c == runChar) runCount++ else { flushRun(); runChar = c; runCount = 1 }
                } else {
                    flushRun()
                    sb.append(c)
                }
            } else {
                if (isArabicAccent(c)) continue
                c = when (c) {
                    'أ', 'إ', 'آ' -> 'ا'
                    'ى' -> 'ي'
                    else -> c
                }
                if (Character.isLetter(c)) {
                    if (c == runChar) runCount++ else { flushRun(); runChar = c; runCount = 1 }
                } else {
                    flushRun()
                    sb.append(c)
                }
            }
        }
        flushRun()
        val out = ArrayList<String>(16)
        val n = sb.length
        var i = 0
        while (i < n && out.size < 32) {
            val c = sb[i]
            if (c == 'c' && i + 1 < n) {
                val next = sb[i + 1]
                if (next == '#') {
                    out.add("c#")
                    i += 2
                    continue
                }
                if (next == '+' && i + 2 < n && sb[i + 2] == '+') {
                    out.add("c++")
                    i += 3
                    continue
                }
            }
            if (isWordStart(c)) {
                val start = i
                i++
                while (i < n && isWordContinue(sb[i])) i++
                val len = i - start
                if (len >= 2) {
                    val token = sb.substring(start, start + min(len, 42))
                    if (token !in stop) out.add(token)
                }
            } else {
                i++
            }
        }
        return out
    }

    // Subject hints describe what a lesson teaches, independently of its spoken language.
    private val subjects = listOf(
        "deutsch german allemand المانية الالمانية",
        "english anglais englisch انجليزية الانجليزية",
        "french francais français französisch فرنسية الفرنسية",
        "spanish español espagnol spanisch اسبانية الاسبانية",
        "italian italiano italien italienisch ايطالية الايطالية",
        "arabic arabe arabisch عربية العربية",
        "japanese japonais japanisch يابانية اليابانية",
        "korean coréen koreanisch كورية الكورية"
    ).flatMap { row -> val keys = row.split(" "); keys.map { it to keys.first() } }.toMap()
    private val lesson = setOf(
        "learn", "learning", "lernen", "apprendre", "aprender", "تعلم", "تعليم", "نتعلم", "دروس", "درس", "nt3lem", "ta3lim", "dorous",
        "lessons", "lesson", "cours", "kurs", "curso", "beginner", "beginners", "a1", "a2", "b1", "b2", "c1", "c2"
    )
    fun subject(words: List<String>): String? {
        var isLesson = false
        for (i in words.indices) {
            if (words[i] in lesson) { isLesson = true; break }
        }
        if (!isLesson) return null
        var found: String? = null
        for (i in words.indices) {
            val s = subjects[words[i]] ?: continue
            if (found == null) found = s else if (found != s) return null
        }
        return found
    }

    private val darijaMarkers = setOf(
        "dyal", "kifach", "bdarija", "nt3lem", "ta3lim", "wach", "bghit", "bzzaf", "chwiya", "mzyan",
        "كيفاش", "ديال", "واش", "بالدارجة", "الدارجة", "بغيت", "بزاف", "شوية", "مزيان", "المغربية", "بسهولة"
    )
    fun isDarija(text: String): Boolean = words(text).any { it in darijaMarkers }

    fun language(v: Video): String {
        if (v.language.isNotBlank()) return languageCode(v.language)
        val title = v.title
        val n = title.length
        // Script hints only affect soft ranking. Strict filters require audio metadata.
        var han = 0
        var arabicChars = 0
        var mask = 0
        var start = -1
        for (i in 0..n) {
            val c = if (i < n) title[i] else ' '
            when (c) {
                in 'ぁ'..'ヿ' -> return "ja"
                in '가'..'힣' -> return "ko"
                in '一'..'鿿' -> han++
                in 'அ'..'ஹ' -> return "ta"
                in 'అ'..'హ' -> return "te"
                in 'অ'..'হ' -> return "bn"
                'ٹ', 'ڈ', 'ڑ', 'ں', 'ے' -> return "ur"
                in 'ء'..'ي' -> arabicChars++
            }
            if (c == ' ') {
                if (start >= 0) {
                    val wordLen = i - start
                    if (wordLen in 2..9) {
                        val token = title.substring(start, i).lowercase(Locale.ROOT)
                        langWordMask[token]?.let { mask = mask or it }
                    }
                    start = -1
                }
            } else if (start < 0) {
                start = i
            }
        }
        return when {
            arabicChars >= 3 -> if (isDarija(title)) "ary" else "ar"
            han >= 3 -> "zh"
            (mask and MASK_AR) != 0 -> if (isDarija(title)) "ary" else "ar"
            (mask and MASK_DE) != 0 -> "de"
            (mask and MASK_FR) != 0 -> "fr"
            (mask and MASK_ES) != 0 -> "es"
            (mask and MASK_EN) != 0 -> "en"
            else -> ""
        }
    }
}

internal typealias Sparse = Map<String, Double>
internal class TfIdf(docs: List<List<String>>) {
    private val freq = docs.flatMap { it.distinct() }.groupingBy { it }.eachCount()
    private val n = docs.size
    fun vector(words: List<String>): Sparse {
        if (words.isEmpty()) return emptyMap()
        val weights = words.groupingBy { it }.eachCount().mapValues { (t, f) ->
            (1 + ln(f.toDouble())) * (1 + ln((n + 1.0) / (1 + (freq[t] ?: 0))))
        }
        val norm = sqrt(weights.values.sumOf { it * it })
        if (norm == 0.0) return emptyMap()
        return weights.mapValues { it.value / norm }
    }
}
internal fun cosine(a: Sparse, b: Sparse): Double = if (a.size > b.size) cosine(b, a) else a.entries.sumOf { (k, x) -> x * (b[k] ?: 0.0) }.coerceIn(0.0, 1.0)
internal fun decay(age: Long, days: Double) = 2.0.pow(-age.coerceAtLeast(0) / 86400000.0 / days)
internal fun Video.creator() = channelId(authorUrl)?.let{"https://www.youtube.com/channel/$it"} ?: authorUrl.ifBlank { author.trim().lowercase().ifBlank { url } }
internal fun Video.document() = "$title $author $details".trim()
internal fun watchValue(ms: Long, v: Video, coverageMs: Long = 0L, replays: Int = 0): Double {
    val active = ms.coerceAtLeast(0L)
    val covered = if (coverageMs > 0L) coverageMs else active
    val durationMs = if (v.duration > 0) v.duration * 1000.0 else 0.0
    val ratio = if (durationMs > 0.0) (covered / durationMs).coerceIn(0.0, 1.0) else 0.0
    val formatTarget = when {
        v.short -> 12_000.0
        v.liveNow -> 240_000.0
        v.details.startsWith("Music ") -> 120_000.0
        v.duration in 1..180 -> v.duration * 700.0
        else -> 180_000.0
    }.coerceAtLeast(5_000.0)
    val time = (active / formatTarget).coerceIn(0.0, 1.0)
    val replayBoost = (replays.coerceIn(0, 3) * 0.12)
    return (.55 * ratio + .45 * time + replayBoost).coerceIn(0.0, 1.0)
}

internal class Clusters {
    private class Topic(var center: Sparse, var mass: Double)
    private val topics = mutableListOf<Topic>()
    val size get() = topics.size
    fun add(x: Sparse, w: Double) {
        if (x.isEmpty() || w <= 0) return
        val nearest = topics.maxByOrNull { cosine(x, it.center) }
        if (nearest == null || cosine(x, nearest.center) < .20) {
            if (size < 12) topics.add(Topic(x, w))
            else {
                val last = topics.minBy { it.mass }
                if (w > last.mass) { topics.remove(last); topics.add(Topic(x, w)) }
            }
        } else {
            val combined = nearest.center.mapValues { it.value * nearest.mass }.toMutableMap()
            x.forEach { (k, v) -> combined.merge(k, v * w, Double::plus) }
            val top = combined.entries.sortedByDescending { it.value }.take(48)
            val norm = sqrt(top.sumOf { it.value * it.value })
            if (norm > 0.0) {
                nearest.center = top.associate { it.key to it.value / norm }
                nearest.mass += w
            }
        }
    }
    fun match(x: Sparse) = topics.maxOfOrNull { cosine(x, it.center) * min(1.0, it.mass) }
}

/** Sorted primitive sparse vector for zero-boxing dot products in hot ranking loops. */
private class FastVec(val ids: IntArray, val vals: DoubleArray) {
    val isEmpty: Boolean get() = ids.isEmpty()
    companion object {
        val EMPTY = FastVec(IntArray(0), DoubleArray(0))
        fun single(id: Int) = FastVec(intArrayOf(id), doubleArrayOf(1.0))
    }
}

private fun fastCosine(a: FastVec, b: FastVec): Double {
    val aIds = a.ids
    val bIds = b.ids
    val aLen = aIds.size
    val bLen = bIds.size
    if (aLen == 0 || bLen == 0) return 0.0
    val aVals = a.vals
    val bVals = b.vals
    var i = 0
    var j = 0
    var sum = 0.0
    while (i < aLen && j < bLen) {
        val ai = aIds[i]
        val bj = bIds[j]
        when {
            ai == bj -> { sum += aVals[i] * bVals[j]; i++; j++ }
            ai < bj -> i++
            else -> j++
        }
    }
    return sum.coerceIn(0.0, 1.0)
}

private class FastTfIdf(docs: List<List<String>>) {
    private val vocab = HashMap<String, Int>(docs.size * 6)
    private var df = IntArray(max(64, docs.size * 6))
    private val n = docs.size
    private val unknownIdf = 1.0 + ln(n + 1.0)
    private var idfCache: DoubleArray

    init {
        val docSeen = IntArray(32)
        for (doc in docs) {
            var seenCount = 0
            for (i in doc.indices) {
                val term = doc[i]
                var id = vocab[term]
                if (id == null) {
                    id = vocab.size
                    vocab[term] = id
                    if (id >= df.size) df = df.copyOf(df.size * 2)
                }
                var duplicate = false
                for (k in 0 until seenCount) if (docSeen[k] == id) { duplicate = true; break }
                if (!duplicate) {
                    if (seenCount < docSeen.size) docSeen[seenCount++] = id
                    df[id]++
                }
            }
        }
        val size = vocab.size
        idfCache = DoubleArray(size) { id -> 1.0 + ln((n + 1.0) / (1.0 + df[id])) }
    }

    private fun termId(term: String): Int {
        vocab[term]?.let { return it }
        val id = vocab.size
        vocab[term] = id
        return id
    }

    private fun idf(id: Int): Double = if (id < idfCache.size) idfCache[id] else unknownIdf

    fun vector(words: List<String>): FastVec {
        val len = words.size
        if (len == 0) return FastVec.EMPTY
        val rawIds = IntArray(len)
        for (i in 0 until len) rawIds[i] = termId(words[i])
        java.util.Arrays.sort(rawIds)
        var unique = 0
        val ids = IntArray(len)
        val vals = DoubleArray(len)
        var normSq = 0.0
        var i = 0
        while (i < len) {
            val id = rawIds[i]
            var count = 1
            while (i + count < len && rawIds[i + count] == id) count++
            val w = (1.0 + ln(count.toDouble())) * idf(id)
            ids[unique] = id
            vals[unique] = w
            normSq += w * w
            unique++
            i += count
        }
        val norm = sqrt(normSq)
        if (norm == 0.0) return FastVec.EMPTY
        val finalIds = if (unique == len) ids else ids.copyOf(unique)
        val finalVals = if (unique == len) vals else vals.copyOf(unique)
        val invNorm = 1.0 / norm
        for (k in 0 until unique) finalVals[k] *= invNorm
        return FastVec(finalIds, finalVals)
    }
}

private class FastClusters {
    private class Topic(var center: FastVec, var mass: Double)
    private val topics = ArrayList<Topic>(12)

    fun add(x: FastVec, w: Double) {
        if (x.isEmpty || w <= 0.0) return
        var nearest: Topic? = null
        var bestSim = -1.0
        for (i in topics.indices) {
            val t = topics[i]
            val sim = fastCosine(x, t.center)
            if (sim > bestSim) { bestSim = sim; nearest = t }
        }
        if (nearest == null || bestSim < .20) {
            if (topics.size < 12) topics.add(Topic(x, w))
            else {
                var minIdx = 0
                var minMass = topics[0].mass
                for (i in 1 until topics.size) {
                    if (topics[i].mass < minMass) { minMass = topics[i].mass; minIdx = i }
                }
                if (w > minMass) topics[minIdx] = Topic(x, w)
            }
        } else {
            val c = nearest.center
            val mass = nearest.mass
            val cIds = c.ids; val cVals = c.vals
            val xIds = x.ids; val xVals = x.vals
            val maxLen = cIds.size + xIds.size
            val mIds = IntArray(maxLen)
            val mVals = DoubleArray(maxLen)
            var i = 0; var j = 0; var k = 0
            while (i < cIds.size && j < xIds.size) {
                val ci = cIds[i]; val xj = xIds[j]
                when {
                    ci == xj -> { mIds[k] = ci; mVals[k] = cVals[i] * mass + xVals[j] * w; i++; j++; k++ }
                    ci < xj -> { mIds[k] = ci; mVals[k] = cVals[i] * mass; i++; k++ }
                    else -> { mIds[k] = xj; mVals[k] = xVals[j] * w; j++; k++ }
                }
            }
            while (i < cIds.size) { mIds[k] = cIds[i]; mVals[k] = cVals[i] * mass; i++; k++ }
            while (j < xIds.size) { mIds[k] = xIds[j]; mVals[k] = xVals[j] * w; j++; k++ }
            val finalIds: IntArray
            val finalVals: DoubleArray
            if (k <= 48) {
                finalIds = mIds.copyOf(k)
                finalVals = mVals.copyOf(k)
            } else {
                val order = Array(k) { it }
                order.sortWith { a, b -> mVals[b].compareTo(mVals[a]) }
                val keep = IntArray(48) { order[it] }
                keep.sort()
                finalIds = IntArray(48) { mIds[keep[it]] }
                finalVals = DoubleArray(48) { mVals[keep[it]] }
            }
            var normSq = 0.0
            for (idx in finalVals.indices) normSq += finalVals[idx] * finalVals[idx]
            val norm = sqrt(normSq)
            if (norm > 0.0) {
                val invNorm = 1.0 / norm
                for (idx in finalVals.indices) finalVals[idx] *= invNorm
                nearest.center = FastVec(finalIds, finalVals)
                nearest.mass += w
            }
        }
    }

    fun match(x: FastVec): Double? {
        if (topics.isEmpty()) return null
        var best = -1.0
        for (i in topics.indices) {
            val t = topics[i]
            val score = fastCosine(x, t.center) * min(1.0, t.mass)
            if (score > best) best = score
        }
        return best
    }
}

internal data class Tuning(val weights: List<Int> = listOf(30, 20, 0, 10, 10, 0, 10, 20, 0),
    val longDays: Double = 45.0, val sessionDays: Double = .125, val emerging: Int = 20, val fresh: Int = 5)
internal data class Ranked(
    val video: Video,
    val score: Double,
    val reason: String,
    val vector: Sparse = emptyMap(),
    val bucket: Int = 0,
    val breakdown: String = "",
)
internal fun interface Semantics { fun similarity(video: Video): Double? }

private class ScoredRow(
    val video: Video,
    val creator: String,
    val score: Double,
    val reason: String,
    val vec: FastVec,
    val bucket: Int,
    val breakdown: String,
)

internal object HybridRanker {
    fun rank(input: List<Video>, data: LibraryData, route: Route, now: Long = System.currentTimeMillis(),
             context: Video? = null, semantic: Semantics? = null, t: Tuning = Tuning(),
             priorTail: List<Video> = emptyList(), mixCreators:Boolean=true,
             keepCreatorTail: Boolean = true): List<Ranked> {
        if (route.destination == DestinationId.MUSIC) {
            return rankMusic(input, data, route, now, semantic, priorTail, mixCreators)
        }
        val p = data.prefs
        val search = route.kind == RouteKind.SEARCH
        val short = route.kind == RouteKind.SHORTS
        val subs = route.kind == RouteKind.SUBSCRIPTIONS
        val explore = route.title == "Explore"
        val sig = RecommendationEngine.signalsByVideo(data)
        val contextId = context?.let { canonicalVideoUrl(it.url) }
        val seenInput = HashSet<String>(input.size * 2)
        val videos = ArrayList<Video>(input.size)
        val videoIds = ArrayList<String>(input.size)
        val videoCreators = ArrayList<String>(input.size)
        for (i in input.indices) {
            val v = input[i]
            val id = canonicalVideoUrl(v.url)
            if (!seenInput.add(id)) continue
            if (!search && (v.kind != ItemKind.VIDEO || v.short != short)) continue
            if (id in p.hidden || v.url in p.blocked) continue
            val creator = v.creator()
            if (creator in p.blocked) continue
            val s = sig[id]
            if (s != null && (s.dismissed || s.skipped)) continue
            if (contextId != null && id == contextId) continue
            videos.add(v)
            videoIds.add(id)
            videoCreators.add(creator)
        }
        if (videos.isEmpty()) return emptyList()
        val docs = List(videos.size) { Terms.words(videos[it].document()) }
        val model = FastTfIdf(docs)
        fun vec(s: String) = model.vector(Terms.words(s))
        val session = FastClusters()
        val long = FastClusters()
        val bad = FastClusters()
        val channels = HashMap<String, Double>()
        val langs = HashMap<String, Double>()
        val lengths = HashMap<Int, Double>()
        fun lengthBucket(v: Video) = when { v.liveNow -> 4; v.details.startsWith("Music ") -> 5; v.duration <= 0 -> -1; v.duration < 60 -> 0; v.duration < 600 -> 1; v.duration < 1800 -> 2; else -> 3 }
        val seen = HashSet<String>(data.history.size * 2)
        val known = HashMap<String, Video>((data.history.size + data.liked.size + data.saved.size) * 2)
        for (v in data.history) { val id = canonicalVideoUrl(v.url); seen.add(id); known[id] = v }
        val liked = LinkedHashSet<String>(data.liked.size * 2)
        for (v in data.liked) { val id = canonicalVideoUrl(v.url); liked.add(id); known[id] = v }
        val saved = LinkedHashSet<String>(data.saved.size * 2)
        for (v in data.saved) { val id = canonicalVideoUrl(v.url); saved.add(id); known[id] = v }
        val isPodcastDest = route.destination == DestinationId.PODCASTS
        for (sub in data.subscriptions) channels[canonicalChannelUrl(sub.url)] = 1.0
        for (topic in p.topics) long.add(vec(DiscoveryTopics.expand(topic)), 1.2)
        if (isPodcastDest) {
            for (subject in RecommendationEngine.podcastSubjects(data, now)) {
                long.add(vec(DiscoveryTopics.expand(subject)), 1.5)
            }
        }
        val boostPrefix = "$short:"
        for ((k, title) in p.boosts) if (k.startsWith(boostPrefix)) long.add(vec(title), 1.6)
        val eventSet = LinkedHashSet<String>(260)
        var taken = 0
        for (k in sig.keys) { if (taken++ >= 160) break; eventSet.add(k) }
        taken = 0
        for (k in liked) { if (taken++ >= (if (isPodcastDest) 100 else 60)) break; eventSet.add(k) }
        taken = 0
        for (k in saved) { if (taken++ >= 40) break; eventSet.add(k) }
        val skips = HashMap<Int, Int>()
        for (id in eventSet) {
            val s = sig[id]
            val v = known[id] ?: s?.let { Video(id, it.title, authorUrl = it.authorUrl, short = it.short ?: false) } ?: continue
            // For Podcasts, incorporate subjects from ALL liked & saved videos (including Shorts and every section).
            if (!isPodcastDest && v.short != short) continue
            if (isPodcastDest && v.short && id !in liked && id !in saved) continue
            val age = if (s == null || s.updatedAt <= 0) 0L else now - s.updatedAt
            val x = vec(v.document())
            if (s?.dismissed == true || (s?.skipped == true && !short)) { bad.add(x, 1.0); continue }
            if (s?.skipped == true || s?.abandoned == true) {
                val penalty = .22 * decay(age, 5.0)
                for (termId in x.ids) {
                    val count = (skips[termId] ?: 0) + 1
                    skips[termId] = count
                    if (count >= 2) bad.add(FastVec.single(termId), penalty)
                }
                continue
            }
            val w = when {
                id in liked -> if (isPodcastDest) 1.7 else 1.3
                id in saved -> if (isPodcastDest) 1.0 else .9
                s != null && s.watchedMs >= (if (short) 1800 else 5000) -> watchValue(s.effectiveMs, v, s.coverageMs, s.replays)
                else -> continue
            }
            val weight = w * decay(age, t.longDays)
            long.add(x, weight)
            if (s != null && s.updatedAt > 0) session.add(x, w * decay(age, t.sessionDays))
            channels.merge(v.creator(), weight, Double::plus)
            if (v.duration > 0) lengths.merge(lengthBucket(v), weight, Double::plus)
            val l = Terms.language(v)
            if (l.isNotBlank()) langs.merge(l, if (v.language.isBlank()) weight * .12 else weight, Double::plus)
        }
        // Repeatedly shown visible suggestions that were never watched or liked gently decay.
        if (p.impressions.isNotEmpty()) {
            val indexById = HashMap<String, Int>(videoIds.size * 2)
            for (i in videoIds.indices) indexById[videoIds[i]] = i
            for ((impId, count) in p.impressions) {
                if (count >= 3 && impId !in seen && impId !in liked && impId !in saved) {
                    val idx = indexById[impId]
                    if (idx != null) bad.add(model.vector(docs[idx]), 0.16)
                }
            }
        }
        val customFeed = if (route.destination == DestinationId.CUSTOM_FEED) data.tabs.find { it.route() == route } else null
        val isLiveDest = route.destination == DestinationId.LIVE
        val subscribedLiveKeys = if (isLiveDest) data.subscriptions.flatMapTo(hashSetOf()) { channelIdentityKeys(it.url, it.name) } else emptySet()
        val queryText = when {
            search -> route.value
            context != null -> context.title
            customFeed != null -> DiscoveryTopics.expand(customFeed.topic)
            isLiveDest || isPodcastDest -> ""
            else -> route.title
        }
        val query = vec(queryText)
        val searches = data.searches.take(8).map(::vec)
        val lessons = HashSet<String>()
        for (topic in p.topics) Terms.subject(Terms.words(topic))?.let(lessons::add)
        for (seed in RecommendationEngine.seeds(data, short, now)) Terms.subject(Terms.words(seed.title))?.let(lessons::add)
        val maxLang = langs.values.maxOrNull() ?: 0.0
        val maxLength = lengths.values.maxOrNull() ?: 0.0
        val hasChannels = channels.isNotEmpty()
        val defaultLang = deviceLanguage()
        val contextCreator = context?.creator()
        val prefLanguages = p.languages
        val weights = t.weights
        val scored = ArrayList<ScoredRow>(videos.size)
        for (i in videos.indices) {
            val v = videos[i]
            val x = model.vector(docs[i])
            val id = videoIds[i]
            val creator = videoCreators[i]
            val channel = (channels[creator] ?: 0.0).coerceAtMost(1.0)
            val a = long.match(x)
            val b = session.match(x)
            val q = fastCosine(query, x)
            var recent: Double? = null
            for (j in searches.indices) {
                val r = fastCosine(searches[j], x) / (1.0 + j * .4)
                if (recent == null || r > recent) recent = r
            }
            val lang = Terms.language(v)
            val langMatchesPref = prefLanguages.any { pref ->
                lang == pref || (pref == "ar" && lang == "ary") || (pref == "ary" && lang == "ar" && Terms.isDarija(v.title))
            }
            val excludedLang = lang.isNotEmpty() && lang in p.excludedLanguages
            val mismatch = excludedLang || (prefLanguages.isNotEmpty() && lang.isNotEmpty() && !langMatchesPref)
            val language = when {
                lang.isEmpty() -> null
                excludedLang -> 0.0
                langMatchesPref -> 1.0
                mismatch -> 0.0
                maxLang > 0.0 -> (langs[lang] ?: 0.0) / maxLang
                else -> if (lang == defaultLang) 1.0 else 0.0
            }
            val fresh = when {
                isLiveDest && v.views >= 0 -> (ln(1.0 + v.views.toDouble()) / 12.0).coerceIn(0.0, 1.0)
                v.uploadedAt > 0 -> decay(now - v.uploadedAt, 1.8)
                else -> null
            }
            val duration = if (maxLength > 0.0) (lengths[lengthBucket(v)] ?: 0.0) / maxLength else 0.0
            val satisfaction = if (a != null || hasChannels) 1.0 / (1.0 + exp(1.6 - 2.0 * (a ?: 0.0) - channel - .6 * duration)) else null
            val lexical = maxOf(a ?: 0.0, b ?: 0.0, (recent ?: 0.0) * .45, q)
            val sim = semantic?.similarity(v)?.takeIf { it.isFinite() }
            val novelty = (1.0 - maxOf(a ?: 0.0, channel)) * (if (explore) 1.0 else p.discovery / 40.0)
            val popularity = if (v.views > 0 && v.uploadedAt > 0) (ln(1.0 + v.views / (1.0 + (now - v.uploadedAt).coerceAtLeast(0) / 86400000.0)) / 16.0).coerceIn(0.0, 1.0) else null

            var sum = 0.0
            var total = 0
            fun acc(idx: Int, f: Double?) {
                if (f != null) {
                    val w = weights[idx]
                    sum += f.coerceIn(0.0, 1.0) * w
                    total += w
                }
            }
            val topicSignal = if (sim != null) .65 * sim + .35 * lexical else lexical.takeIf { a != null || b != null || q > 0 }
            val sessionSignal = listOfNotNull(b, recent).maxOrNull()
            acc(0, topicSignal)
            acc(1, satisfaction)
            acc(2, a)
            acc(3, sessionSignal)
            acc(4, if (hasChannels) channel else null)
            acc(5, popularity)
            acc(6, if (v.language.isBlank()) language?.let { .45 + .1 * it } else language)
            acc(7, fresh)
            acc(8, novelty)
            var score = sum / total.coerceAtLeast(1)

            // Prefer an unfamiliar creator with evidence of a subject match.
            // The default tuning gives novelty zero weight, so apply the user's
            // discovery level explicitly without rewarding unrelated results.
            if (route.destination == DestinationId.HOME && context == null && !explore &&
                channel == 0.0 && id !in seen && !mismatch && (p.impressions[id] ?: 0) < 2) {
                val relevance = (topicSignal ?: 0.0).coerceIn(0.0, 1.0)
                score += p.discovery.coerceIn(0, 40) / 100.0 * relevance * .5
            }
            if (explore) score = .55 * score + .45 * novelty
            if (context != null) score = .45 * score + .4 * q + .15 * (sim ?: q) + if (contextCreator == creator) .1 else 0.0
            val isSubscribedLive = isLiveDest && isChannelInKeySet(subscribedLiveKeys, v.authorUrl, v.author)
            if (isSubscribedLive) score += 2.0
            if (isPodcastDest && v.duration in 1200L..10800L) score += .04
            if (isPodcastDest && (a ?: 0.0) > .08) score += (.14 * (a ?: 0.0)).coerceAtMost(.12)

            // A partially listened episode is a useful next suggestion. Fully
            // covered episodes have already been removed by FeedPolicy.
            val resumeEpisode = isPodcastDest && id in seen && (sig[id]?.coverageMs ?: 0) >= 60_000
            if (!search && id in seen && !resumeEpisode && !isLiveDest) score -= .65
            if (resumeEpisode) score += .08
            bad.match(x)?.let { score -= it * .8 }
            score -= ((p.impressions[id] ?: 0) - 1).coerceIn(0, 6) * .025
            if (mismatch) score -= if (search || v.language.isBlank()) .08 else .85
            if (search) score = .08 * score + .32 * q + .60 / (1.0 + i * .12)
            val subject = if (lessons.isNotEmpty() && !search) Terms.subject(docs[i]) else null
            if (subject != null) score += if (subject in lessons) .26 else -.25
            val reason = when {
                isSubscribedLive -> "Subscribed channel · Live now"
                resumeEpisode -> "Continue an episode you started"
                subject != null && subject in lessons -> "Matches a language you study"
                search -> "Search · ${route.value}"
                context != null && q > 0 -> "Similar title · ${context.title}"
                channel > 0 -> "Channel affinity · ${v.author}"
                sim != null && sim > .5 -> "Related meaning · ${p.mode.label}"
                isPodcastDest && ((a ?: 0.0) > .08 || (sim ?: 0.0) > .5) -> "Podcast matching your liked topics"
                (a ?: 0.0) > .04 -> "Matches a local interest"
                (recent ?: 0.0) > 0 -> "Matches a recent search"
                isLiveDest -> "Live broadcast · available now"
                (fresh ?: 0.0) > .7 -> "Recent upload"
                else -> "Fresh match · available feed results"
            }
            val breakdown = if (!BuildConfig.DEBUG) "" else "topic=${"%.2f".format(topicSignal ?: 0.0)} sat=${"%.2f".format(satisfaction ?: 0.0)} fresh=${"%.2f".format(fresh ?: 0.0)} lang=${"%.2f".format(language ?: 0.0)} ch=${"%.2f".format(channel)} sess=${"%.2f".format(sessionSignal ?: 0.0)}" +
                (sim?.let { " ai=${"%.2f".format(it)}" } ?: "")
            val bucket = when {
                (fresh ?: 0.0) > .8 && lexical > .05 -> 3
                channel > .4 || (a ?: 0.0) > .15 -> 0
                lexical > .02 || (sim ?: 0.0) > .45 -> 1
                else -> 2
            }
            val finalScore = score
            scored.add(ScoredRow(v, creator, finalScore, reason, x, bucket, breakdown))
        }
        scored.sortWith(compareByDescending<ScoredRow> { it.score }.thenByDescending { it.video.uploadedAt }.thenBy { canonicalVideoUrl(it.video.url) })
        if (subs) {
            scored.sortWith(compareByDescending<ScoredRow> { it.video.uploadedAt }.thenBy { canonicalVideoUrl(it.video.url) })
            return scored.map { Ranked(it.video, it.score, it.reason, bucket = it.bucket, breakdown = it.breakdown) }
        }
        if (search) return scored.map { Ranked(it.video, it.score, it.reason, bucket = it.bucket, breakdown = it.breakdown) }
        if (!mixCreators) return scored.map { Ranked(it.video, it.score, it.reason, bucket = it.bucket, breakdown = it.breakdown) }

        // Pin the highest-scoring eligible video in slot 1 (when no prior page exists),
        // avoid adjacent same-creator repeats across pages, and gently reduce near-duplicate
        // topics within the first ten when relevance is close (never forcing unrelated items).
        val seenIds = priorTail.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val remaining = scored.filter { seenIds.add(canonicalVideoUrl(it.video.url)) }.toMutableList()
        val chosen = ArrayList<ScoredRow>(remaining.size)
        var lastCreator = priorTail.lastOrNull()?.let { channelId(it.authorUrl) ?: it.creator() }
        while (remaining.isNotEmpty()) {
            val pickIdx = if (chosen.isEmpty() && lastCreator == null) {
                0
            } else {
                var bestIdx = -1
                var bestAdjusted = Double.NEGATIVE_INFINITY
                val baseFirst = remaining.firstOrNull { (channelId(it.video.authorUrl) ?: it.creator) != lastCreator }
                if (baseFirst == null) {
                    if (keepCreatorTail) chosen.addAll(remaining)
                    break
                }
                val limit = if (chosen.size < 10) minOf(remaining.size, 24) else remaining.size
                for (idx in 0 until limit) {
                    val row = remaining[idx]
                    val rowCreator = channelId(row.video.authorUrl) ?: row.creator
                    if (rowCreator == lastCreator) continue
                    var adjusted = row.score
                    if (chosen.size in 1 until 10 && baseFirst.score - row.score <= 0.06) {
                        var maxDup = 0.0
                        for (prev in chosen) {
                            val simDup = fastCosine(row.vec, prev.vec)
                            if (simDup > maxDup) maxDup = simDup
                        }
                        if (maxDup > 0.78) adjusted -= (maxDup - 0.78) * 0.18
                    }
                    if (adjusted > bestAdjusted) {
                        bestAdjusted = adjusted
                        bestIdx = idx
                    }
                    if (chosen.size >= 10) break
                }
                if (bestIdx < 0) remaining.indexOfFirst { (channelId(it.video.authorUrl) ?: it.creator) != lastCreator } else bestIdx
            }
            // Creator spacing is a preference, never a reason to lose the tail.
            val row = remaining.removeAt(pickIdx.coerceAtLeast(0))
            lastCreator = channelId(row.video.authorUrl) ?: row.creator
            chosen.add(row)
        }
        return chosen.map { Ranked(it.video, it.score, it.reason, bucket = it.bucket, breakdown = it.breakdown) }
    }

    /**
     * Dedicated taste-first, age-neutral ranker for DestinationId.MUSIC (Section 4):
     *   35% positive listening & replay behavior
     *   25% explicit likes, saves & playlist membership
     *   20% semantic & reranker match (or lexical fallback)
     *   15% artist or genre affinity
     *    5% language preference where applicable (normalized out for instrumentals or unknown speech language)
     *
     * Never boosts, penalizes, or breaks ties by uploadedAt / release year.
     */
    private fun rankMusic(
        input: List<Video>,
        data: LibraryData,
        route: Route,
        now: Long,
        semantic: Semantics?,
        priorTail: List<Video>,
        mixCreators: Boolean,
    ): List<Ranked> {
        val p = data.prefs
        val sig = RecommendationEngine.signalsByVideo(data)

        val seenInput = HashSet<String>(input.size * 2)
        val videos = ArrayList<Video>(input.size)
        val videoIds = ArrayList<String>(input.size)
        val videoArtists = ArrayList<String>(input.size)
        for (v in input) {
            val id = canonicalVideoUrl(v.url)
            if (!seenInput.add(id)) continue
            if (v.kind != ItemKind.VIDEO || v.short || v.liveNow) continue
            if (id in p.hidden || v.url in p.blocked) continue
            val artist = v.creator()
            if (artist in p.blocked) continue
            val s = sig[id]
            if (s?.dismissed == true) continue
            videos.add(v)
            videoIds.add(id)
            videoArtists.add(artist)
        }
        if (videos.isEmpty()) return emptyList()

        val docs = List(videos.size) { Terms.words(videos[it].document()) }
        val model = FastTfIdf(docs)
        fun vec(s: String) = model.vector(Terms.words(s))

        val likedIds = data.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val savedIds = data.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val playlistIds = data.playlists.flatMap { it.videos }.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
        val knownMusic = MusicPolicy.localLibraryTracks(data)

        val musicClusters = FastClusters()
        val artistListenAffinity = HashMap<String, Double>()
        val artistExplicitAffinity = HashMap<String, Double>()
        val artistSubAffinity = HashMap<String, Double>()
        val musicLangs = HashMap<String, Double>()

        for (sub in data.subscriptions) artistSubAffinity[canonicalChannelUrl(sub.url)] = 0.65
        for (seed in p.musicSeeds) musicClusters.add(vec(seed), 1.0)
        for ((k, title) in p.boosts) if (k.startsWith("music:")) musicClusters.add(vec(title), 1.4)

        for (track in knownMusic) {
            val id = canonicalVideoUrl(track.url)
            val s = sig[id]
            if (s?.dismissed == true) continue
            val artist = track.creator()
            val x = vec(track.document())
            val isExplicit = id in likedIds || id in savedIds || id in playlistIds
            val listenVal = if (s != null && s.effectiveMs >= 5_000L) {
                val base = watchValue(s.effectiveMs, track, s.coverageMs, s.replays)
                val completionBonus = if (track.duration > 0L && s.coverageMs >= track.duration * 850L) 0.15 else 0.0
                (base + completionBonus).coerceIn(0.0, 1.0)
            } else 0.0
            if (listenVal > 0.0) {
                artistListenAffinity.merge(artist, listenVal, Double::plus)
                musicClusters.add(x, listenVal * 1.1)
            }
            if (isExplicit) {
                val ew = (if (id in likedIds) 1.0 else 0.0) +
                    (if (id in savedIds) 0.7 else 0.0) +
                    (if (id in playlistIds) 0.7 else 0.0)
                artistExplicitAffinity.merge(artist, ew.coerceAtMost(1.5), Double::plus)
                musicClusters.add(x, ew.coerceAtMost(1.5))
            }
            val verifiedLang = languageCode(track.language)
            if (verifiedLang.isNotEmpty() && !MusicPolicy.isInstrumental(track)) {
                val lw = maxOf(listenVal, if (isExplicit) 1.0 else 0.0)
                if (lw > 0.0) musicLangs.merge(verifiedLang, lw, Double::plus)
            }
        }
        val maxArtistListen = artistListenAffinity.values.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val maxArtistExplicit = artistExplicitAffinity.values.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val maxMusicLang = musicLangs.values.maxOrNull() ?: 0.0
        val prefLanguages = p.languages

        val exposureById = HashMap<String, Double>(videos.size * 2)
        val rawScored = ArrayList<Ranked>(videos.size)
        for (i in videos.indices) {
            val v = videos[i]
            val id = videoIds[i]
            val artist = videoArtists[i]
            val x = model.vector(docs[i])
            val s = sig[id]

            // 1. Positive listening & replay behavior (35%) — completion & replays are POSITIVE in Music!
            val directListen = if (s != null && s.effectiveMs >= 5_000L) {
                val base = watchValue(s.effectiveMs, v, s.coverageMs, s.replays)
                val completionBonus = if (v.duration > 0L && s.coverageMs >= v.duration * 850L) 0.15 else 0.0
                val replayExtra = (s.replays.coerceIn(0, 5) * 0.08)
                (base + completionBonus + replayExtra).coerceIn(0.0, 1.0)
            } else null
            val artistListen = (artistListenAffinity[artist] ?: 0.0) / maxArtistListen
            val listenSignal: Double? = when {
                directListen != null -> directListen
                artistListen > 0.0 -> (artistListen * 0.55).coerceIn(0.0, 1.0)
                else -> null
            }

            // 2. Explicit likes, saves & playlist membership (25%)
            val directExplicit = (if (id in likedIds) 1.0 else 0.0) +
                (if (id in savedIds) 0.80 else 0.0) +
                (if (id in playlistIds) 0.75 else 0.0)
            val artistExp = (artistExplicitAffinity[artist] ?: 0.0) / maxArtistExplicit
            val explicitSignal: Double? = when {
                directExplicit > 0.0 -> directExplicit.coerceAtMost(1.0)
                artistExp > 0.0 -> (artistExp * 0.45).coerceIn(0.0, 1.0)
                else -> null
            }

            // 3. Semantic & reranker match (20%) — uses active two-stage AI mode or music-scoped lexical fallback
            val lexicalMatch = musicClusters.match(x)
            val sim = semantic?.similarity(v)?.takeIf { it.isFinite() }
            val semanticSignal: Double? = when {
                sim != null && lexicalMatch != null -> (.70 * sim + .30 * lexicalMatch).coerceIn(0.0, 1.0)
                sim != null -> sim.coerceIn(0.0, 1.0)
                lexicalMatch != null -> lexicalMatch.coerceIn(0.0, 1.0)
                else -> null
            }

            // 4. Artist or genre affinity (15%)
            val artistAff = maxOf(
                artistSubAffinity[artist] ?: 0.0,
                (artistListenAffinity[artist] ?: 0.0) / maxArtistListen,
                (artistExplicitAffinity[artist] ?: 0.0) / maxArtistExplicit,
            ).coerceIn(0.0, 1.0)
            val artistGenreSignal: Double? = when {
                artistAff > 0.0 && lexicalMatch != null -> (.65 * artistAff + .35 * lexicalMatch).coerceIn(0.0, 1.0)
                artistAff > 0.0 -> artistAff
                lexicalMatch != null -> lexicalMatch
                else -> null
            }

            // 5. Language preference where applicable (5%) — NEVER guess from song title; never penalize instrumentals!
            val instrumental = MusicPolicy.isInstrumental(v)
            val verifiedLang = languageCode(v.language)
            val langSignal: Double? = if (instrumental || verifiedLang.isEmpty()) {
                null
            } else {
                val excluded = verifiedLang in p.excludedLanguages
                val matchesPref = prefLanguages.any { pref ->
                    verifiedLang == pref || (pref == "ar" && verifiedLang == "ary")
                }
                when {
                    excluded -> 0.0
                    matchesPref -> 1.0
                    prefLanguages.isNotEmpty() -> 0.25
                    maxMusicLang > 0.0 -> ((musicLangs[verifiedLang] ?: 0.0) / maxMusicLang).coerceIn(0.0, 1.0)
                    else -> null
                }
            }

            // Reweight across available evidence using exact 35 / 25 / 20 / 15 / 5 weights.
            var weightedSum = 0.0
            var weightTotal = 0.0
            fun acc(w: Double, value: Double?) {
                if (value != null) {
                    weightedSum += value.coerceIn(0.0, 1.0) * w
                    weightTotal += w
                }
            }
            acc(35.0, listenSignal)
            acc(25.0, explicitSignal)
            acc(20.0, semanticSignal)
            acc(15.0, artistGenreSignal)
            acc(5.0, langSignal)
            var score = if (weightTotal > 0.0) weightedSum / weightTotal else 0.50

            // Short-term repetition fatigue using last playback and exposure times (independent of release date!).
            val impressions = (p.impressions[id] ?: 0).coerceAtLeast(0)
            val lastPlayAgeMs = if (s != null && s.updatedAt in 1L..now) now - s.updatedAt else Long.MAX_VALUE
            val playFatigue = if (lastPlayAgeMs < 6 * HOUR) {
                0.18 * (1.0 - lastPlayAgeMs.toDouble() / (6 * HOUR))
            } else 0.0
            val exposureFatigue = (impressions - 1).coerceIn(0, 6) * 0.02
            score -= (playFatigue + exposureFatigue)
            // Give unheard tracks by trusted artists a chance alongside favorites.
            // Keep this independent of release year and out of the Top Songs chart.
            if (s == null && id !in likedIds && id !in savedIds && id !in playlistIds && impressions < 2) {
                score += p.discovery.coerceIn(0, 40) / 100.0 * artistAff * .35
            }

            exposureById[id] = impressions.toDouble() + if (lastPlayAgeMs < 24 * HOUR) (1.0 - lastPlayAgeMs.toDouble() / (24 * HOUR)) * 2.0 else 0.0

            val reason = when {
                id in likedIds && (s?.replays ?: 0) > 0 -> "Favorite track · replayed"
                id in likedIds -> "From your liked music"
                id in playlistIds -> "From your music playlists"
                id in savedIds -> "From your saved tracks"
                (directListen ?: 0.0) > 0.5 -> "Matches your listening history"
                sim != null && sim > 0.5 -> "Music taste match · ${p.mode.label}"
                artistAff > 0.4 -> "Favorite artist · ${v.author}"
                else -> "Music discovery"
            }
            val breakdown = if (!BuildConfig.DEBUG) "" else "listen=${"%.2f".format(listenSignal ?: -1.0)} exp=${"%.2f".format(explicitSignal ?: -1.0)} " +
                "sem=${"%.2f".format(semanticSignal ?: -1.0)} art=${"%.2f".format(artistGenreSignal ?: -1.0)} " +
                "lang=${if (langSignal == null) "na" else "%.2f".format(langSignal)} fatigue=${"%.2f".format(playFatigue + exposureFatigue)}"
            rawScored.add(Ranked(v, score, reason, bucket = if (id in likedIds || id in savedIds) 0 else 1, breakdown = breakdown))
        }

        // Deduplicate near-identical studio reuploads while preserving live, cover, remix, and instrumental variants.
        val deduped = MusicPolicy.dedupeRecordings(rawScored, likedIds, savedIds)
        if (!mixCreators) {
            return deduped.sortedWith(
                compareByDescending<Ranked> { it.score }
                    .thenBy { exposureById[canonicalVideoUrl(it.video.url)] ?: 0.0 }
                    .thenBy { canonicalVideoUrl(it.video.url) }
            )
        }
        return MusicPolicy.mixMusic(deduped, exposureById, priorTail)
    }
}
