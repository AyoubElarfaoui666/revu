package org.rivu.app

import java.util.Locale
import kotlin.math.abs

internal val fixedTabs = listOf("Home", "Subs", "Music", "Live", "Podcasts")
enum class ModeId(val label: String) { AI("AI"), PRO("AI Pro"), SUPER("Super AI"), ULTRA("Ultra AI") }

internal fun normalizeName(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC)
    .trim().replace(Regex("[\\s\\p{Z}]+"), " ").lowercase(Locale.ROOT)

internal fun validName(name: String, others: List<UserFeed>) = name.isNotBlank() &&
    (fixedTabs + "+" + others.map { it.name }).none { normalizeName(it) == normalizeName(name) }

data class UserFeed(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val topic: String = "",
    val language: String = "",
    val under: Int = 0,
    val origin: String = "user",
    val discoveryEnabled: Boolean = false,
) {
    fun route() = Route(RouteKind.HOME, "feed/$id", name, "videos", DestinationId.CUSTOM_FEED)
    fun matches(v: Video): Boolean {
        if (language.isNotEmpty()) {
            val vLang = languageCode(v.language)
            if (vLang.isEmpty()) return false
            val langOk = when (language) {
                "ar" -> vLang == "ar" || vLang == "ary"
                "ary" -> vLang == "ary" || (vLang == "ar" && Terms.isDarija(v.title + " " + v.details))
                else -> vLang == language
            }
            if (!langOk) return false
        }
        if (under > 0 && v.duration !in 1L until under.toLong()) return false
        val words = Terms.words(topic)
        val evidence = Terms.words("${v.title} ${v.details} ${v.author}")
        val evidenceSet = evidence.toHashSet()
        return if (words.isEmpty()) v.title.contains(topic, true) && topic.isNotBlank()
        else words.all { token ->
            tokenMatchesEvidence(token, evidence, evidenceSet) || Terms.subject(listOf(token, "lesson"))?.let { subject ->
                evidence.any { candidate -> Terms.subject(listOf(candidate, "lesson")) == subject }
            } == true
        }
    }
}

private fun stemToken(token: String): String {
    if (token.length >= 5 && token.startsWith("ال")) return token.substring(2)
    if (token.length >= 5 && token.all { it in 'a'..'z' }) {
        if (token.endsWith("ies")) return token.dropLast(3) + "y"
        if (token.endsWith("es") && token.length >= 5 && (token.endsWith("ches") || token.endsWith("shes") || token.endsWith("xes") || token.endsWith("ses") || token.endsWith("zes"))) {
            return token.dropLast(2)
        }
        if (token.endsWith("s") && !token.endsWith("ss") && !token.endsWith("us") && !token.endsWith("is")) {
            return token.dropLast(1)
        }
    }
    return token
}

private fun tokenMatchesEvidence(token: String, evidence: List<String>, evidenceSet: Set<String>): Boolean {
    if (token in evidenceSet) return true
    val tokenStem = stemToken(token)
    if (tokenStem != token && tokenStem in evidenceSet) return true
    return evidence.any { candidate ->
        val candStem = stemToken(candidate)
        candStem == token || candStem == tokenStem
    }
}

internal data class FeedStructuredChoice(val label: String, val apply: (UserFeed) -> UserFeed)
internal data class ParsedFeed(
    val feed: UserFeed,
    val unsupportedNotes: List<String> = emptyList(),
    val suggestedChoices: List<FeedStructuredChoice> = emptyList(),
    val suggestedName: String = "",
)

private val durationEn = Regex("""(?i)\b(?:strictly\s+)?(?:under|less than|below|max(?:imum)?|<)\s*(\d{1,4})\s*(minutes?|mins?|min|seconds?|secs?|sec)\b""")
private val durationAr = Regex("""(?:أقل من|اقل من|تحت)\s*(\d{1,4})\s*(دقيقة|دقائق|دقايق|ثانية|ثواني)""")
private val durationFr = Regex("""(?i)\b(?:moins de|sous)\s*(\d{1,4})\s*(minutes?|mins?|min|secondes?|secs?)\b""")
private val durationDe = Regex("""(?i)\b(?:unter|weniger als)\s*(\d{1,4})\s*(minuten?|mins?|min|sekunden?|secs?)\b""")
private val speechEn = Regex("""(?i)\b(?:explained |spoken |taught |narrated |commentary )?in\s+(Moroccan\s+Darija|Arabic|French|German|English|Darija|Spanish|Turkish|Japanese|Korean|Portuguese|Hindi)\b""")
private val speechNative = Regex("""(?i)(بالعربية|بالدارجة|بالمغربية|\ben\s+fran[cç]ais\b|\bauf\s+deutsch\b|\bin\s+english\b)""")

private val unsupportedMinDuration = Regex("""(?i)\b(?:over|more than|at least|longer than|>)\s*\d{1,4}\s*(?:minutes?|mins?|hours?|hrs?|seconds?)\b""")
private val unsupportedYearOrDate = Regex("""(?i)\b(?:from\s+20\d{2}|before\s+20\d{2}|since\s+20\d{2}|last\s+(?:month|year)|this\s+month|20\d{2}\s+only)\b""")
private val unsupportedNegation = Regex("""(?i)\b(?:without|exclude|excluding|except|no\s+spoilers|no\s+clickbait|no\s+ads|no\s+shorts)\b""")
private val unsupportedQualityOrCaptions = Regex("""(?i)\b(?:4k|8k|1080p|hd\s+only|with\s+subtitles|with\s+captions|closed\s+captions|verified\s+creators?\s+only)\b""")
private val unsupportedMoodHints = Regex("""(?i)\b(?:afternoon\s+break|morning\s+mood|chill\s+vibes|funny\s+mood|relaxing\s+mood|epic\s+mood)\b""")

internal fun parseFeedDetailed(description: String): ParsedFeed {
    val raw = description.trim()
    var working = raw

    var underSeconds = 0
    fun extractDuration(regex: Regex, isSecondUnit: (String) -> Boolean) {
        if (underSeconds > 0) return
        val m = regex.find(working) ?: return
        val amount = m.groupValues[1].toIntOrNull() ?: return
        val unit = m.groupValues[2]
        underSeconds = (amount * if (isSecondUnit(unit)) 1 else 60).coerceIn(1, 604_800)
        working = working.replace(m.value, " ")
    }
    extractDuration(durationEn) { it.startsWith("s", true) }
    extractDuration(durationAr) { it.startsWith("ث") }
    extractDuration(durationFr) { it.startsWith("s", true) }
    extractDuration(durationDe) { it.startsWith("s", true) }

    var langCode = ""
    speechEn.find(working)?.let { m ->
        val token = m.groupValues[1].lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        langCode = when (token) {
            "arabic" -> "ar"
            "moroccan darija", "darija" -> "ary"
            "french" -> "fr"
            "german" -> "de"
            "english" -> "en"
            "spanish" -> "es"
            "turkish" -> "tr"
            "japanese" -> "ja"
            "korean" -> "ko"
            "portuguese" -> "pt"
            "hindi" -> "hi"
            else -> ""
        }
        working = working.replace(m.value, " ")
    }
    if (langCode.isEmpty()) {
        speechNative.find(working)?.let { m ->
            val v = m.value.lowercase(Locale.ROOT)
            langCode = when {
                v.contains("دارجة") || v.contains("مغربية") -> "ary"
                v.contains("عربية") -> "ar"
                v.contains("fran") -> "fr"
                v.contains("deutsch") -> "de"
                v.contains("english") -> "en"
                else -> ""
            }
            working = working.replace(m.value, " ")
        }
    }

    val notes = mutableListOf<String>()
    val choices = mutableListOf<FeedStructuredChoice>()
    if (unsupportedMinDuration.containsMatchIn(raw)) {
        notes += "Minimum duration isn’t supported as a strict filter; only an upper duration limit can be strictly enforced."
        choices += FeedStructuredChoice("Use strictly under 30 min") { it.copy(under = 1800) }
        choices += FeedStructuredChoice("Keep any duration") { it.copy(under = 0) }
    }
    if (unsupportedYearOrDate.containsMatchIn(raw)) {
        notes += "Custom date ranges aren’t supported per feed; the global Fresh uploads window applies."
    }
    if (unsupportedNegation.containsMatchIn(raw)) {
        notes += "Exclusion phrases (like “without” or “no …”) aren’t enforced as strict filters."
        choices += FeedStructuredChoice("Remove unsupported exclusions from topic") { current ->
            current.copy(topic = current.topic.replace(unsupportedNegation, " ").replace(Regex("\\s+"), " ").trim(' ', ',', ';', ':', '-', '—'))
        }
    }
    if (unsupportedQualityOrCaptions.containsMatchIn(raw)) {
        notes += "Resolution, caption, or creator-verification constraints aren’t available as strict feed filters."
        choices += FeedStructuredChoice("Strip unsupported technical terms from topic") { current ->
            current.copy(topic = current.topic.replace(unsupportedQualityOrCaptions, " ").replace(Regex("\\s+"), " ").trim(' ', ',', ';', ':', '-', '—'))
        }
    }
    if (unsupportedMoodHints.containsMatchIn(raw)) {
        notes += "Mood wording is used only as a search topic hint, not a verified strict filter."
    }

    val cleanedTopic = working
        .replace(Regex("""(?i)\b(?:help me take an?|i want an?|show me|give me|feed for|strictly)\b"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim(' ', ',', ';', ':', '-', '—', '.', '!', '?')
        .replace(Regex("""(?i)\s+(?:lessons?|videos?)$"""), "")
        .trim(' ', ',', ';', ':', '-', '—', '.', '!', '?')

    val suggestedName = cleanedTopic
        .split(' ')
        .filter { it.isNotBlank() }
        .take(3)
        .joinToString(" ")
        .take(28)
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        .takeIf { validName(it, emptyList()) }
        .orEmpty()

    return ParsedFeed(
        feed = UserFeed(description = raw, topic = cleanedTopic, language = langCode, under = underSeconds),
        unsupportedNotes = notes,
        suggestedChoices = choices,
        suggestedName = suggestedName,
    )
}

internal fun parseFeed(description: String): UserFeed = parseFeedDetailed(description).feed

internal fun channelId(url: String): String? {
    val clean = url.trim().substringBefore('?').substringBefore('#').trimEnd('/')
    if (!clean.contains("/channel/")) return null
    val id = clean.substringAfter("/channel/").substringBefore('/')
    return id.takeIf { channelPattern.matches(it) }
}

private val channelPattern = Regex("UC[a-zA-Z0-9_-]{22}")
internal fun hasChannelIdExclusions(prefs: Preferences): Boolean = (prefs.blocked + prefs.muted).any {
    channelId(it) != null || channelPattern.matches(it)
}
private val videoPattern = Regex("https://www.youtube.com/watch\\?v=[\\w-]{11}")
internal val scheduledLabel = Regex("""(?i)\b(premieres?|scheduled|upcoming|starts\s+in|waiting)\b|(عرض\s+أول|مجدول)""")

/** Strict check for broadcasts actively streaming in real time right now (excludes scheduled/upcoming/ended). */
internal fun Video.isActiveRealTimeLive(now: Long = System.currentTimeMillis()): Boolean =
    kind == ItemKind.VIDEO &&
        liveNow &&
        !scheduledLabel.containsMatchIn(uploaded) &&
        (uploadedAt <= 0L || uploadedAt <= now)

/** Channel IDs are case sensitive. Never assign a live badge by shared display name. */
private fun channelIdentity(url: String, name: String): String? {
    channelId(url)?.let { return "id:$it" }
    providerChannelHandle(url)?.let { return "h:" + it.lowercase(Locale.ROOT) }
    if (url.isNotBlank()) return "u:" + canonicalChannelUrl(url)
    return normalizeName(name).takeIf { it.length >= 2 }?.let { "n:$it" }
}

internal fun channelIdentityKeys(url: String, name: String = ""): List<String> =
    listOfNotNull(channelIdentity(url, name))

internal fun isChannelInKeySet(keys: Set<String>, url: String, name: String = ""): Boolean =
    keys.isNotEmpty() && channelIdentity(url, name) in keys

internal const val LIVE_TTL_MS = 5 * 60_000L
internal fun Video.isFreshBroadcast(now: Long) =
    isActiveRealTimeLive(now) && observed > 0 && now - observed in 0 until LIVE_TTL_MS

internal val Route.suggested get() = destination.agePolicy() != AgePolicy.UNRESTRICTED

internal val LibraryData.tabs
    get() = custom.filter {
        it.origin == "user" && it.id.isNotBlank() && it.topic.isNotBlank() && validName(it.name, emptyList())
    }.distinctBy { normalizeName(it.name) }.distinctBy { it.id }

internal val LibraryData.recoverableFeeds
    get() = custom.filter { it.origin != "user" && (it.name.isNotBlank() || it.topic.isNotBlank()) }

internal fun LibraryData.cacheKey(destination: DestinationId = DestinationId.HOME) = listOf(
    "feed-v6",
    destination.name,
    country,
    Locale.getDefault().toLanguageTag(),
    prefs.mode,
    prefs.discovery,
    if (destination.agePolicy() == AgePolicy.ALL_ERAS) "all-eras" else prefs.hours.toString(),
    prefs.profileVersion,
    prefs.topics,
    if (destination == DestinationId.MUSIC) prefs.musicSeeds else emptyList(),
    prefs.languages,
    prefs.excludedLanguages,
    prefs.blocked.sorted(),
    prefs.muted.sorted(),
    prefs.hidden.sorted(),
    prefs.boosts,
    subscriptions.map { channelId(it.url) ?: it.url }.sorted(),
    tabs.map { "${it.id}:${it.topic}:${it.language}:${it.under}" },
    prefs.enabled,
    prefs.privateMode,
).joinToString("|").let {
    java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex()
}

// A previously ranked preview remains useful after a viewing signal changes.
// Preference, privacy, region and filtering changes still invalidate it.
internal fun LibraryData.previewKey(destination: DestinationId = DestinationId.HOME): String =
    copy(prefs = prefs.copy(profileVersion = 0L)).cacheKey(destination)

// Explicit format evidence in every script used by our built-in podcast searches.
private val podcastRegex = Regex(
    """(?iu)(?:\b\p{L}*p[oó]dcasts?\b|بودكاست|إذاعة\s+ثمانية|فنجان|播客|पॉडकास्ट|পডকাস্ট|подкаст[а-я]*|پوڈکاسٹ|ポッドキャスト|팟캐스트|பாட்காஸ்ட்|పాడ్‌?కాస్ట్)"""
)
internal fun Video.hasPodcastEvidence() = podcastRegex.containsMatchIn("$title $author ${details.take(300)}")

internal fun providerChannelHandle(url: String): String? {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.host?.lowercase(Locale.ROOT) !in setOf("youtube.com", "www.youtube.com", "m.youtube.com")) return null
    val path = uri.path.orEmpty().trimEnd('/')
    if (!path.startsWith("/@") || path.length <= 2 || '/' in path.drop(2)) return null
    return "https://www.youtube.com$path"
}

internal class FeedPolicy(
    private val data: LibraryData,
    private val route: Route,
    private val now: Long = System.currentTimeMillis(),
    private val liveTtlMs: Long = LIVE_TTL_MS,
) {
    private val p = data.prefs
    private val destination = route.destination
    private val agePolicy = destination.agePolicy()
    private val custom = if (destination == DestinationId.CUSTOM_FEED) data.tabs.find { it.route() == route } else null
    private val subs = destination == DestinationId.SUBS
    private val isMusic = destination == DestinationId.MUSIC
    private val followed = if (subs) data.subscriptions.mapNotNull { channelId(it.url) }.toSet() else emptySet()
    private val followedHandles = if (subs) data.subscriptions.mapNotNull { providerChannelHandle(it.url) }.toSet() else emptySet()
    private val blockedIds = p.blocked.mapNotNull { channelId(it) ?: it.takeIf(channelPattern::matches) }.toSet()
    private val blockedHandles = p.blocked.mapNotNull(::providerChannelHandle).toSet()
    private val blockedRaw = p.blocked
    private val mutedIds = p.muted.mapNotNull { channelId(it) ?: it.takeIf(channelPattern::matches) ?: providerChannelHandle(it) }.toSet()
    private val topicFeed = destination in setOf(DestinationId.PODCASTS, DestinationId.CUSTOM_FEED, DestinationId.LIVE)
    private val unresolvedIdExclusions = topicFeed && hasChannelIdExclusions(p)
    private val signals = RecommendationEngine.signalsByVideo(data)
    private val excluded = p.excludedLanguages.mapTo(hashSetOf(), ::languageCode)
    private val knownTracks by lazy { MusicPolicy.localLibraryTracks(data.profile()) }
    private val knownMusicIds by lazy {
        if (!isMusic) emptySet() else knownTracks.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
    }
    private val knownMusicCreators by lazy {
        if (!isMusic) emptySet() else knownTracks.mapNotNullTo(hashSetOf()) { channelId(it.authorUrl) ?: it.creator() }
    }

    fun rejection(v: Video): String? {
        if (agePolicy == AgePolicy.UNRESTRICTED) return null
        val id = canonicalVideoUrl(v.url)
        // A handle cannot be reliably compared to a blocked channel ID. Keep
        // those exclusions strict until the provider supplies a verified ID.
        val creator = channelId(v.authorUrl)
            ?: (if (!unresolvedIdExclusions && (topicFeed || destination == DestinationId.UP_NEXT || destination == DestinationId.SHORTS)) providerChannelHandle(v.authorUrl) else null)
            ?: (if (subs) providerChannelHandle(v.authorUrl)?.takeIf { it in followedHandles } else null)
            ?: return "unverified creator"
        val s = signals[id]
        val vLang = languageCode(v.language)
        val instrumental = isMusic && MusicPolicy.isInstrumental(v)
        return when {
            !videoPattern.matches(id) || v.kind != ItemKind.VIDEO || v.short != (destination == DestinationId.SHORTS) -> "format or ID"
            creator in blockedIds || creator in blockedHandles || creator in blockedRaw || v.creator() in blockedRaw || id in blockedRaw || id in p.hidden || s?.dismissed == true -> "blocked"
            subs && creator !in followed && creator !in followedHandles -> "unsubscribed"
            !subs && (creator in mutedIds || (!isMusic && s?.skipped == true)) -> "feedback"
            !subs && !instrumental && vLang.isNotEmpty() && (vLang in excluded || vLang == "ary" && "ar" in excluded) -> "excluded language"
            scheduledLabel.containsMatchIn(v.uploaded) -> "scheduled premiere"
            v.uploadedAt > now -> "future upload"
            agePolicy == AgePolicy.LIVE_ONLY -> if (v.liveNow && v.observed > 0 && now - v.observed in 0L until liveTtlMs) null else "unverified live"
            v.liveNow -> "live stream"
            agePolicy == AgePolicy.RECENT_ONLY && (v.uploadedAt <= 0 || now - v.uploadedAt + v.uncertainty > p.hours * HOUR) -> "outside verified window"
            (destination == DestinationId.HOME || destination == DestinationId.PODCASTS) && v.duration > 0 && (s?.coverageMs ?: 0L) >= v.duration * 950L -> "completed"
            destination == DestinationId.CUSTOM_FEED && custom?.matches(v) != true -> "custom criteria"
            isMusic && !MusicPolicy.isCredibleMusic(v, knownMusicIds, knownMusicCreators) -> "music evidence"
            destination == DestinationId.PODCASTS && !(v.duration >= 600 && v.hasPodcastEvidence()) -> "podcast evidence"
            else -> null
        }
    }

    fun filter(items: List<Video>): List<Video> {
        if (agePolicy == AgePolicy.UNRESTRICTED) return items
        val pool = if (destination == DestinationId.LIVE) currentBroadcasts(items, now, liveTtlMs) else items
        val eligible = pool.filter { rejection(it) == null }.distinctBy { canonicalVideoUrl(it.url) }
        return if (subs) eligible.sortedWith(compareByDescending<Video> { it.uploadedAt }.thenBy { canonicalVideoUrl(it.url) }) else eligible
    }

    fun publish(items: List<Video>): List<Video> {
        val list = filter(items)
        if (agePolicy == AgePolicy.UNRESTRICTED || subs) return list
        if (isMusic) {
            val likedIds = data.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
            val savedIds = data.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
            val deduped = MusicPolicy.dedupeRecordings(
                list.mapIndexed { i, v -> Ranked(v, -i.toDouble(), "") },
                likedIds,
                savedIds,
            )
            if (deduped.zipWithNext().none { channelId(it.first.video.authorUrl) == channelId(it.second.video.authorUrl) }) {
                return deduped.map { it.video }
            }
            val exposure = p.impressions.mapValues { it.value.toDouble() }
            return MusicPolicy.mixMusic(deduped, exposure).map { it.video }
        }
        if (destination == DestinationId.LIVE) {
            val subKeys = data.subscriptions.flatMapTo(hashSetOf()) { channelIdentityKeys(it.url, it.name) }
            val (subLives, otherLives) = list.partition { isChannelInKeySet(subKeys, it.authorUrl, it.author) }
            fun arrange(itemsPart: List<Video>): List<Video> {
                if (itemsPart.zipWithNext().none { channelId(it.first.authorUrl) == channelId(it.second.authorUrl) }) return itemsPart
                return mix(itemsPart.mapIndexed { i, v -> Ranked(v, -i.toDouble(), "") }).map { it.video }
            }
            return arrange(subLives) + arrange(otherLives)
        }
        if (list.zipWithNext().none { channelId(it.first.authorUrl) == channelId(it.second.authorUrl) }) return list
        return mix(list.mapIndexed { i, v -> Ranked(v, -i.toDouble(), "") }).map { it.video }
    }
}

internal fun groups(items: List<Video>): List<List<Video>> {
    val result = mutableListOf<MutableList<Video>>()
    for (v in items) {
        val cId = channelId(v.authorUrl) ?: v.creator()
        val prevId = result.lastOrNull()?.firstOrNull()?.let { channelId(it.authorUrl) ?: it.creator() }
        if (result.isEmpty() || prevId != cId) result.add(mutableListOf())
        result.last().add(v)
    }
    return result
}

internal fun mix(pool: List<Ranked>, prior: List<Video> = emptyList()): List<Ranked> {
    val ids = prior.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) }
    val left = pool.sortedWith(
        compareByDescending<Ranked> { it.score }
            .thenByDescending { it.video.uploadedAt }
            .thenBy { canonicalVideoUrl(it.video.url) }
    ).filter { ids.add(canonicalVideoUrl(it.video.url)) }.toMutableList()
    fun creator(v: Video) = channelId(v.authorUrl) ?: v.creator()
    val out = mutableListOf<Ranked>()
    var last = prior.lastOrNull()?.let(::creator)
    while (left.isNotEmpty()) {
        // Prefer a different creator, but don't discard useful results when
        // all remaining candidates happen to be from the same channel.
        val i = left.indexOfFirst { creator(it.video) != last }
        if (i < 0) {
            out.addAll(left)
            break
        }
        val row = left.removeAt(i)
        last = creator(row.video)
        out.add(row)
    }
    return out
}

// Half-open intervals [startMs, endMs). A discontinuity (seek) never earns the skipped section.
// Coverage is capped at 100% of duration when durationMs > 0.
internal class Coverage(initial: String = "", private val maxDurationMs: Long = 0L) {
    private var ranges = initial.split(',').mapNotNull { span ->
        val a = span.substringBefore(':').toLongOrNull()
        val b = span.substringAfter(':').toLongOrNull()
        if (a != null && b != null && a >= 0 && b > a) a to b else null
    }
    val total: Long
        get() {
            val raw = ranges.sumOf { it.second - it.first }
            return if (maxDurationMs > 0L) raw.coerceAtMost(maxDurationMs) else raw
        }
    fun fraction(durationSeconds: Long): Double =
        if (durationSeconds <= 0L) 0.0 else (total / (durationSeconds * 1000.0)).coerceIn(0.0, 1.0)
    fun encode(): String = ranges.joinToString(",") { "${it.first}:${it.second}" }
    fun sample(start: Long, end: Long, elapsed: Long, speed: Float): Long {
        if (start < 0 || end <= start || elapsed !in 1..6000 || speed <= 0f || !speed.isFinite()) return 0L
        val expectedAdvance = elapsed * speed
        val tolerance = maxOf(450f, expectedAdvance * 0.35f)
        if (abs((end - start) - expectedAdvance) > tolerance) return 0L
        val clampedEnd = if (maxDurationMs > 0L) minOf(end, maxDurationMs) else end
        if (clampedEnd <= start) return 0L
        val merged = mutableListOf<Pair<Long, Long>>()
        for (span in (ranges + (start to clampedEnd)).sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last == null || last.second < span.first) merged.add(span)
            else merged[merged.lastIndex] = last.first to maxOf(last.second, span.second)
        }
        ranges = merged.take(128)
        return minOf(elapsed, ((clampedEnd - start) / speed).toLong().coerceAtLeast(1L))
    }
}
