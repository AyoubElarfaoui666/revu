package org.rivu.app

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal const val HOUR = 3_600_000L

internal interface DiscoveryClock {
    fun wallMs(): Long
    fun elapsedMs(): Long
    fun zoneId(): ZoneId
}

internal object SystemDiscoveryClock : DiscoveryClock {
    override fun wallMs(): Long = System.currentTimeMillis()
    override fun elapsedMs(): Long = android.os.SystemClock.elapsedRealtime()
    override fun zoneId(): ZoneId = ZoneId.systemDefault()
}

/** Single engineering policy object with adjustable Section 8.B defaults. */
internal data class DiscoveryPolicyConfig(
    val defaultIntervalHours: Int = 1,
    val allowedIntervalsHours: List<Int> = listOf(1, 3, 6, 12, 0),
    val newChannelEvalHours: Int = 12,
    val deepMaintenanceHours: Int = 24,
    val inactivitySlowdownHours: Int = 48,
    val inactivitySuspendHours: Int = 168,
    val minBatteryPercent: Int = 20,
    val minFreeStorageBytes: Long = 100_000_000L,
    val maxTopicLookupsPerRun: Int = 3,
    val maxChannelPagesPerRun: Int = 2,
    val maxConcurrentHttpCalls: Int = 2,
    val maxRequestsPerRun: Int = 20,
    val maxRunDurationMs: Long = 90_000L,
    val maxRequestsPer24h: Int = 100,
    val maxBytesPerRun: Long = 5_000_000L,
    val maxBytesPer24h: Long = 25_000_000L,
    val maxCacheBytes: Long = 200_000_000L,
    val maxCandidates: Int = 1000,
    val maxChannels: Int = 100,
    val maxPreparedResults: Int = 100,
    val maxThumbnails: Int = 30,
    val maxImageBytes: Long = 400_000L,
    val leaseDurationMs: Long = 120_000L,
    val sourceFreshnessMs: Long = 2 * HOUR,
)

internal data class DiscoveryOptions(
    val enabled: Boolean = false,
    val wifi: Boolean = true,
    val charging: Boolean = false,
    val calls: Int = 100,
    val megabytes: Int = 25,
    val cacheMb: Int = 200,
    val excluded: Set<String> = emptySet(),
    val refreshSubscriptions: Boolean = true,
    val searchTopics: Boolean = true,
    val discoverCreators: Boolean = true,
    val intervalHours: Int = 1,
    val publicFeeds: Boolean = false,
    val quietEnabled: Boolean = false,
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val pausedUntilMs: Long = 0L,
    val approvedTopics: Set<String> = emptySet(),
    val excludedChannels: Set<String> = emptySet(),
    val enabledCustomFeeds: Set<String> = emptySet(),
)

internal fun DiscoveryOptions.allowed(data: LibraryData, nowMs: Long = System.currentTimeMillis()): Boolean =
    enabled && data.prefs.enabled && !data.prefs.privateMode && pausedUntilMs <= nowMs

internal data class DeviceEnvironment(
    val hasNetwork: Boolean = true,
    val validated: Boolean = true,
    val wifi: Boolean = true,
    val unmetered: Boolean = true,
    val captivePortal: Boolean = false,
    val vpnActive: Boolean = false,
    val vpnWifiConfirmed: Boolean = true,
    val batteryPercent: Int = 100,
    val batteryLow: Boolean = false,
    val storageLow: Boolean = false,
    val freeStorageBytes: Long = 500_000_000L,
    val powerSaveMode: Boolean = false,
    val thermalModerateOrHigher: Boolean = false,
    val charging: Boolean = false,
    val playbackActive: Boolean = false,
    val foregroundBrowsing: Boolean = false,
)

internal data class DiscoveryGateResult(
    val allowed: Boolean,
    val reason: String = "",
    val eligibleAfterMs: Long = 0L,
)

internal fun canPrepareAi(data: LibraryData, env: DeviceEnvironment): Boolean =
    data.prefs.ai && data.prefs.enabled && !data.prefs.privateMode &&
        env.hasNetwork && env.validated && env.wifi && env.unmetered && !env.captivePortal &&
        (!env.vpnActive || env.vpnWifiConfirmed) && env.batteryPercent > 20 && !env.batteryLow &&
        !env.powerSaveMode && !env.thermalModerateOrHigher && !env.storageLow &&
        !env.playbackActive && !env.foregroundBrowsing

internal fun isQuietHours(nowMs: Long, zone: ZoneId, startMinutes: Int, endMinutes: Int): Boolean {
    val start = startMinutes.coerceIn(0, 1439)
    val end = endMinutes.coerceIn(0, 1439)
    if (start == end) return false
    val local = Instant.ofEpochMilli(nowMs).atZone(zone)
    val minute = local.hour * 60 + local.minute
    return if (start < end) minute in start until end else (minute >= start || minute < end)
}

internal fun nextQuietHoursEndMs(nowMs: Long, zone: ZoneId, startMinutes: Int, endMinutes: Int): Long {
    if (!isQuietHours(nowMs, zone, startMinutes, endMinutes)) return nowMs
    val local = Instant.ofEpochMilli(nowMs).atZone(zone)
    val endHour = (endMinutes.coerceIn(0, 1439)) / 60
    val endMin = (endMinutes.coerceIn(0, 1439)) % 60
    var candidate = local.withHour(endHour).withMinute(endMin).withSecond(0).withNano(0)
    if (!candidate.isAfter(local)) candidate = candidate.plusDays(1)
    return candidate.toInstant().toEpochMilli()
}

internal fun eligible(
    wifiOnly: Boolean,
    validated: Boolean,
    wifi: Boolean,
    unmetered: Boolean,
    battery: Int,
    hot: Boolean,
    busy: Boolean,
    chargingRequired: Boolean,
    charging: Boolean,
    powerSave: Boolean = false,
    captivePortal: Boolean = false,
    storageLow: Boolean = false,
    vpnActive: Boolean = false,
    vpnWifiConfirmed: Boolean = true,
): Boolean =
    validated &&
        !captivePortal &&
        (!vpnActive || vpnWifiConfirmed) &&
        (!wifiOnly || (wifi && unmetered)) &&
        battery >= 20 &&
        !powerSave &&
        !storageLow &&
        !hot &&
        !busy &&
        (!chargingRequired || charging)

internal fun evaluateDiscoveryGate(
    options: DiscoveryOptions,
    data: LibraryData,
    env: DeviceEnvironment,
    nowMs: Long,
    zone: ZoneId,
    lastSuccessMs: Long,
    lastUserActiveMs: Long,
    backoffUntilMs: Long,
    manual: Boolean,
    config: DiscoveryPolicyConfig = DiscoveryPolicyConfig(),
): DiscoveryGateResult {
    if (!options.enabled) return DiscoveryGateResult(false, "Smart Discovery is off")
    if (data.prefs.privateMode) return DiscoveryGateResult(false, "Paused by private browsing")
    if (!data.prefs.enabled) return DiscoveryGateResult(false, "Paused · personalization is off")
    if (options.pausedUntilMs > nowMs) {
        return DiscoveryGateResult(false, "Paused for 24 hours", options.pausedUntilMs)
    }
    if (!manual && options.intervalHours <= 0) {
        return DiscoveryGateResult(false, "Manual refresh only")
    }
    // Explicit public feed refresh continues at the reduced daily rate even
    // after a week away. Preserve the previous stop for existing setups.
    if (!manual && !options.publicFeeds && lastUserActiveMs > 0L && nowMs - lastUserActiveMs >= config.inactivitySuspendHours * HOUR) {
        return DiscoveryGateResult(false, "Suspended after 7 days of inactivity")
    }
    if (nowMs < backoffUntilMs) {
        return DiscoveryGateResult(false, "Provider backoff", backoffUntilMs)
    }
    if (!manual && options.quietEnabled && isQuietHours(nowMs, zone, options.quietStartMinutes, options.quietEndMinutes)) {
        return DiscoveryGateResult(
            false,
            "Deferred · quiet hours",
            nextQuietHoursEndMs(nowMs, zone, options.quietStartMinutes, options.quietEndMinutes),
        )
    }
    val baseHours = options.intervalHours.takeIf { it > 0 } ?: config.defaultIntervalHours
    val effectiveHours = if (!manual && lastUserActiveMs > 0L && nowMs - lastUserActiveMs >= config.inactivitySlowdownHours * HOUR) {
        maxOf(baseHours, 24)
    } else baseHours
    if (!manual && lastSuccessMs > 0L && nowMs - lastSuccessMs < effectiveHours * HOUR - 60_000L) {
        return DiscoveryGateResult(false, "Already refreshed", lastSuccessMs + effectiveHours * HOUR)
    }
    if (env.playbackActive) return DiscoveryGateResult(false, "Deferred · playback active")
    if (!manual && env.foregroundBrowsing) return DiscoveryGateResult(false, "Deferred · foreground browsing active")
    if (!env.hasNetwork || !env.validated) return DiscoveryGateResult(false, "Deferred · waiting for validated network")
    if (env.captivePortal) return DiscoveryGateResult(false, "Deferred · captive portal detected")
    if (env.vpnActive && !env.vpnWifiConfirmed) return DiscoveryGateResult(false, "Deferred · unverified VPN Wi-Fi route")
    if (options.wifi && (!env.wifi || !env.unmetered)) return DiscoveryGateResult(false, "Deferred · waiting for unmetered Wi-Fi")
    if (env.powerSaveMode) return DiscoveryGateResult(false, "Deferred · Battery Saver is on")
    if (env.batteryLow || env.batteryPercent < config.minBatteryPercent) {
        return DiscoveryGateResult(false, "Deferred · battery below ${config.minBatteryPercent}%")
    }
    if (env.storageLow || env.freeStorageBytes < config.minFreeStorageBytes) {
        return DiscoveryGateResult(false, "Deferred · low device storage")
    }
    if (env.thermalModerateOrHigher) return DiscoveryGateResult(false, "Deferred · device thermal limit")
    if (options.charging && !env.charging) return DiscoveryGateResult(false, "Deferred · waiting for charging")
    return DiscoveryGateResult(true)
}

/** Rolling 24-hour + per-run HTTP request and received decimal-byte ledger. Thread-safe and persistable. */
internal class RollingBudgetLedger(initialEncoded: String = "") {
    data class Entry(val timestampMs: Long, var bytes: Long)
    private val entries = mutableListOf<Entry>()

    init {
        if (initialEncoded.isNotBlank() && initialEncoded != "[]") {
            initialEncoded.split(',').forEach { token ->
                val parts = token.split(':')
                if (parts.size == 2) {
                    val ts = parts[0].toLongOrNull() ?: 0L
                    val b = (parts[1].toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    if (ts > 0L) entries.add(Entry(ts, b))
                }
            }
        }
    }

    @Synchronized fun prune(nowMs: Long) {
        val cutoff = nowMs - 24 * HOUR
        entries.removeAll { it.timestampMs < cutoff || it.timestampMs > nowMs + 60_000L }
    }

    @Synchronized fun rollingRequests(nowMs: Long): Int {
        prune(nowMs)
        return entries.size
    }

    @Synchronized fun rollingBytes(nowMs: Long): Long {
        prune(nowMs)
        return entries.sumOf { it.bytes }
    }

    /** Atomically reserve a single HTTP request slot if both per-run and rolling 24h limits allow it. */
    @Synchronized fun reserveRequest(
        nowMs: Long,
        runRequestsUsed: Int,
        runBytesUsed: Long,
        maxRunRequests: Int,
        maxRunBytes: Long,
        max24hRequests: Int,
        max24hBytes: Long,
    ): Entry? {
        prune(nowMs)
        if (runRequestsUsed >= maxRunRequests || runBytesUsed >= maxRunBytes) return null
        if (entries.size >= max24hRequests || entries.sumOf { it.bytes } >= max24hBytes) return null
        val entry = Entry(nowMs, 0L)
        entries.add(entry)
        return entry
    }

    @Synchronized fun remainingBytes(
        nowMs: Long,
        runBytesUsed: Long,
        maxRunBytes: Long,
        max24hBytes: Long,
    ): Long {
        prune(nowMs)
        val runLeft = (maxRunBytes - runBytesUsed).coerceAtLeast(0L)
        val dayLeft = (max24hBytes - entries.sumOf { it.bytes }).coerceAtLeast(0L)
        return minOf(runLeft, dayLeft)
    }

    @Synchronized fun recordBytes(entry: Entry, delta: Long) {
        if (delta > 0L) entry.bytes += delta
    }

    @Synchronized fun encode(nowMs: Long): String {
        prune(nowMs)
        return entries.joinToString(",") { "${it.timestampMs}:${it.bytes}" }
    }
}

internal fun <T> List<T>.rotateBy(index: Long): List<T> {
    if (isEmpty()) return this
    val start = Math.floorMod(index, size.toLong()).toInt()
    return drop(start) + take(start)
}

internal fun computeBackoffMs(attempt: Int, retryAfterHeader: String?, nowMs: Long, jitterSeed: Long = nowMs): Long {
    val headerMs = retryAfterHeader?.trim()?.let { raw ->
        raw.toLongOrNull()?.let { it.coerceIn(0, 86_400) * 1000L }
            ?: runCatching {
                val target = java.time.ZonedDateTime.parse(raw, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                (target - nowMs).coerceIn(0L, 24 * HOUR)
            }.getOrNull()
    }
    if (headerMs != null && headerMs > 0L) return headerMs.coerceAtLeast(60_000L)
    val base = (15 * 60_000L) * (1L shl attempt.coerceIn(0, 4)) // 15m, 30m, 1h, 2h, 4h capped at 6h
    val capped = base.coerceAtMost(6 * HOUR)
    val jitter = (Math.floorMod(jitterSeed * 6364136223846793005L + 1442695040888963407L, 120_000L))
    return capped + jitter
}

// Never submit arbitrary query fragments, names or identifiers. Only generic public categories
// or user-approved broad phrases may be proposed for background outbound discovery.
internal object DiscoveryTopics {
    private val categories = listOf(
        "music", "programming", "football", "german", "cooking", "gaming", "science",
        "mathematics", "astronomy", "history", "animation", "art", "photography", "travel", "piano", "guitar",
        "kotlin", "python", "english", "french", "arabic", "deutsch", "allemand", "français", "cuisine", "musique",
        "it", "ai", "tech", "technology", "manhua", "manhwa", "anime", "manga", "entertainment", "reaction",
        "news", "documentary", "cinema", "movies", "podcast", "podcasts", "fitness", "sports", "cars", "nature",
        "design", "finance", "physics", "space", "chess", "comedy", "vlog", "android",
        "برمجة", "البرمجة", "الالمانية", "الانجليزية", "الطبخ", "موسيقي", "رياضيات", "علوم", "تعليم", "darija",
        "مانهوا", "انمي", "تقنية", "ذكاء", "افلام", "اخبار", "وثائقي",
    )

    private val emailOrUrl = Regex("""(?i)@|https?://|\b\d{5,}\b""")

    fun sanitizeOutboundPhrase(raw: String): String? {
        if (emailOrUrl.containsMatchIn(raw)) return null
        val clean = raw.trim().replace(Regex("\\s+"), " ").take(64)
        if (clean.length < 2) return null
        if (normalizeName(clean) in setOf("best", "popular", "popular videos", "funniest ever")) return null
        return clean
    }

    /** Public reusable topic candidates proposed locally from explicit topics and recurring activity. */
    fun queue(data: LibraryData, excluded: Set<String>): List<String> {
        val profile = data.profile()
        val explicit = profile.prefs.topics.flatMap(Terms::words)
        val counts = (profile.searches.take(12) + RecommendationEngine.seeds(profile, false).map { it.title })
            .distinct().flatMap { Terms.words(it).distinct() }.groupingBy { it }.eachCount()
        return (explicit + categories.filter { (counts[it] ?: 0) >= 2 }).distinct()
            .filter { it in categories && it !in excluded }.take(20)
    }

    /** Proposed broad outbound phrases (including sanitized multi-word explicit topics like "German A1"). */
    fun proposedPhrases(data: LibraryData, excluded: Set<String>): List<String> {
        val profile = data.profile()
        if (!profile.prefs.enabled || profile.prefs.privateMode) return emptyList()
        val explicitPhrases = profile.prefs.topics.mapNotNull { topic ->
            val words = Terms.words(topic)
            if (words.any { it in categories }) sanitizeOutboundPhrase(topic) else null
        }
        val base = queue(data, excluded)
        return (explicitPhrases + base)
            .distinctBy { normalizeName(it) }
            .filter { normalizeName(it) !in excluded.mapTo(hashSetOf(), ::normalizeName) }
            .take(20)
    }

    private val disambiguations = mapOf(
        "it" to "IT information technology",
        "ai" to "AI artificial intelligence",
        "vr" to "VR virtual reality",
        "ar" to "AR augmented reality",
        "ml" to "machine learning",
        "ux" to "UX UI design",
        "ui" to "UI UX design",
        "cs" to "computer science",
        "os" to "operating systems",
        "db" to "databases",
        "qa" to "software testing QA",
        "js" to "JavaScript programming",
        "go" to "Golang programming",
        "c" to "C programming",
        "r" to "R programming",
    )

    fun expand(topic: String): String {
        val clean = topic.trim()
        return disambiguations[clean.lowercase(Locale.ROOT)] ?: clean
    }

    fun query(topic: String, language: String?): String {
        val expanded = expand(topic)
        val hasNative = expanded.any { it in '\u0600'..'\u06FF' }
        return expanded + when (language) {
            "ar" -> if (hasNative) "" else " بالعربية"
            "de" -> " auf Deutsch"
            "fr" -> " en français"
            "en" -> " in English"
            else -> discoveryLanguages[language]?.let { " " + it.hint } ?: if (expanded.contains(' ')) "" else " videos"
        }
    }

    data class PlannedSource(val route: Route, val sourceId: String, val label: String, val isChannel: Boolean = false, val isCustomFeed: Boolean = false)

    /** Build bounded approved outbound sources for one background discovery run. Returns empty when nothing is approved. */
    fun planBackgroundSources(
        data: LibraryData,
        options: DiscoveryOptions,
        slot: Long,
        channelDue: Boolean,
        config: DiscoveryPolicyConfig = DiscoveryPolicyConfig(),
    ): List<PlannedSource> {
        val profile = data.profile()
        if (!options.enabled || !profile.prefs.enabled || profile.prefs.privateMode) return emptyList()
        val excludedLower = options.excluded.mapTo(hashSetOf(), ::normalizeName)
        val excludedChIds = (options.excludedChannels + profile.prefs.blocked).mapNotNull { channelId(it) ?: it.takeIf(String::isNotBlank) }.toSet()
        val langs = profile.discoveryCodes().rotateBy(slot)
        val sources = mutableListOf<PlannedSource>()

        // 1. Approved outbound topic searches (only if topic search is enabled and terms were explicitly approved)
        if (options.searchTopics) {
            val approved = options.approvedTopics
                .mapNotNull(::sanitizeOutboundPhrase)
                .filter { normalizeName(it) !in excludedLower }
                .sorted()
            if (approved.isNotEmpty()) {
                approved.rotateBy(slot).take(config.maxTopicLookupsPerRun).forEachIndexed { idx, phrase ->
                    val lang = langs.getOrNull(idx % langs.size.coerceAtLeast(1))
                    val q = query(phrase, lang)
                    sources.add(PlannedSource(Route(RouteKind.SEARCH, q, phrase, "videos"), "topic:${normalizeName(q)}", phrase))
                }
            }
        }

        // 2. Explicitly enabled custom feeds (never automatically included!)
        val enabledFeeds = data.tabs.filter { it.discoveryEnabled || it.id in options.enabledCustomFeeds }
        if (enabledFeeds.isNotEmpty() && sources.size < config.maxTopicLookupsPerRun) {
            enabledFeeds.rotateBy(slot).take(config.maxTopicLookupsPerRun - sources.size).forEach { feed ->
                val q = query(feed.topic, feed.language.takeIf { it.isNotBlank() })
                sources.add(PlannedSource(Route(RouteKind.SEARCH, q, feed.name, "videos"), "custom:${feed.id}", "Feed · ${feed.name}", isCustomFeed = true))
            }
        }

        // 3. Enabled subscribed channel sources (and unfamiliar/watched channels only if discoverCreators is on)
        if (options.refreshSubscriptions) {
            val subUrls = RecommendationEngine.subscriptionOrder(data, slot)
                .map { canonicalChannelUrl(it.url) }
                .filter { it.startsWith("https://www.youtube.com/") }
                .filter { url -> val cid = channelId(url); url !in excludedChIds && (cid == null || cid !in excludedChIds) }
                .distinct()
            val channelPool = if (channelDue && options.discoverCreators) {
                (subUrls + RecommendationEngine.discoveryChannelUrls(profile).map(::canonicalChannelUrl))
                    .filter { it.startsWith("https://www.youtube.com/") }
                    .filter { url -> val cid = channelId(url); url !in excludedChIds && (cid == null || cid !in excludedChIds) }
                    .distinct()
            } else subUrls
            channelPool.rotateBy(slot).take(config.maxChannelPagesPerRun).forEach { chUrl ->
                sources.add(PlannedSource(Route(RouteKind.CHANNEL, chUrl), "ch:$chUrl", "Channel uploads", isChannel = true))
            }
        }

        // No free-form history, track names or inferred topics leave the device here.
        // Rotate through localized public searches within the same network budget.
        val language = langs.firstOrNull()?.let(discoveryLanguages::getValue)
        if (options.publicFeeds && language != null) {
            val approved = sources.firstOrNull { !it.isChannel && !it.isCustomFeed }?.label
            // Alternate broad search with an approved subject, so narrower searches
            // always have a broad fallback on the next refresh.
            val prefix = if (approved != null && slot % 2L == 1L) expand(approved) + " " else ""
            val public = buildList {
                if (sources.none { !it.isChannel }) add(language.topics.rotateBy(slot).first() to Route.home())
                add(language.songs to Route.music())
                add(language.podcast to Route.podcasts())
                add(language.live to Route.live())
            }.filterNot { (term, _) -> normalizeName(term) in excludedLower }
            // Keep the first approved query ahead of public exploration, then share remaining slots.
            val searches = sources.filterNot { it.isChannel }
            val budget = config.maxTopicLookupsPerRun + 1
            val general = public.rotateBy(slot).mapNotNull { (base, route) ->
                val term = if (route.isPodcastsDestination() || route.isLiveDiscovery()) prefix + base else base
                if (normalizeName(term) in excludedLower) return@mapNotNull null
                val search = if (route.isLiveDiscovery()) route.copy(value = term)
                    else Route(RouteKind.SEARCH, term, filter = "videos")
                PlannedSource(search, "public:${route.destination}:${normalizeName(term)}", term)
            }
            return ((searches.take(1) + general + searches.drop(1)).distinctBy { it.route.value }
                .take(budget) + sources.filter { it.isChannel })
        }
        return sources
    }
}
