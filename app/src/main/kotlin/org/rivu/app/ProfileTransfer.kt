package org.rivu.app

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URI

internal data class ProfileTransfer(
    val data: LibraryData,
    val positions: Map<String, Long>,
    val discovery: DiscoveryOptions?,
    val notifications: Boolean?,
) {
    // Never trust a file URI, DownloadManager ID or worker state from another device.
    fun withLocalDownloads(local: List<DownloadEntry>): LibraryData {
        val existing = local.filterNot { it.state == DownloadState.TRANSFERRED }
        val known = existing.mapTo(hashSetOf()) { canonicalVideoUrl(it.video.url) to it.isAudioOnly }
        val ids = existing.mapTo(hashSetOf()) { it.id }
        var next = -1L
        val references = data.downloads.filter { known.add(it.video.url to it.isAudioOnly) }.map {
            while (next in ids) next--
            it.copy(id = next--, fileUri = "", state = DownloadState.TRANSFERRED)
        }
        return data.copy(downloads = existing + references)
    }
}

private const val FORMAT = "org.rivu.profile"
private const val MAX_BYTES = 16 * 1024 * 1024

internal fun LibraryStore.exportProfile(data: LibraryData, options: DiscoveryOptions, notifications: Boolean): ByteArray {
    val portable = data.copy(downloads = data.downloads.mapIndexed { index, item ->
        item.copy(id = -1L - index, fileUri = "", state = DownloadState.TRANSFERRED)
    })
    val profile = data.profile()
    val summary = JSONObject()
        .put("recentTopics", JSONArray(RecommendationEngine.dynamicTopics(profile)))
        .put("podcastSubjects", JSONArray(RecommendationEngine.podcastSubjects(profile)))
        .put("languages", JSONArray(RecommendationEngine.inferredUserLanguages(profile)))
    val bytes = encode(portable)
        .put("format", FORMAT).put("transferVersion", 1)
        .put("exportedAt", System.currentTimeMillis())
        .put("positions", JSONObject(positions()))
        .put("smartDiscovery", options.toJson())
        .put("uploadNotifications", notifications)
        .put("insights", summary)
        .toString().toByteArray()
    require(bytes.size <= MAX_BYTES)
    return bytes
}

private fun DiscoveryOptions.toJson() = JSONObject()
    .put("enabled", enabled).put("wifi", wifi).put("charging", charging)
    .put("calls", calls).put("megabytes", megabytes).put("cacheMb", cacheMb)
    .put("excluded", JSONArray(excluded)).put("refreshSubscriptions", refreshSubscriptions)
    .put("searchTopics", searchTopics).put("discoverCreators", discoverCreators)
    .put("publicFeeds", publicFeeds).put("intervalHours", intervalHours).put("quietEnabled", quietEnabled)
    .put("quietStartMinutes", quietStartMinutes).put("quietEndMinutes", quietEndMinutes)
    .put("pausedUntilMs", pausedUntilMs).put("approvedTopics", JSONArray(approvedTopics))
    .put("excludedChannels", JSONArray(excludedChannels)).put("enabledCustomFeeds", JSONArray(enabledCustomFeeds))

private fun JSONObject.discoveryOptions(): DiscoveryOptions {
    fun strings(name: String) = getJSONArray(name).let { a -> List(a.length()) { a.get(it) as String }.toSet() }
    return DiscoveryOptions(
        enabled = get("enabled") as Boolean, wifi = get("wifi") as Boolean, charging = get("charging") as Boolean,
        calls = getInt("calls").also { require(it in 1..100) },
        megabytes = getInt("megabytes").also { require(it in 1..25) },
        cacheMb = getInt("cacheMb").also { require(it in 1..200) },
        excluded = strings("excluded"), refreshSubscriptions = get("refreshSubscriptions") as Boolean,
        searchTopics = get("searchTopics") as Boolean, discoverCreators = get("discoverCreators") as Boolean,
        publicFeeds = optBoolean("publicFeeds", false),
        intervalHours = getInt("intervalHours").also { require(it in DiscoveryPolicyConfig().allowedIntervalsHours) },
        quietEnabled = get("quietEnabled") as Boolean,
        quietStartMinutes = getInt("quietStartMinutes").also { require(it in 0..1439) },
        quietEndMinutes = getInt("quietEndMinutes").also { require(it in 0..1439) },
        pausedUntilMs = getLong("pausedUntilMs"), approvedTopics = strings("approvedTopics"),
        excludedChannels = strings("excludedChannels"), enabledCustomFeeds = strings("enabledCustomFeeds"),
    )
}

// Strict parsing for external files. The local store's forgiving recovery path must
// never turn a malformed backup into an apparently successful empty replacement.
private fun readDocument(input: InputStream): JSONObject {
    val bounded = object : java.io.FilterInputStream(input) {
        var remaining = MAX_BYTES
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, minOf(len, remaining + 1))
            if (n > 0) {
                remaining -= n
                require(remaining >= 0)
            }
            return n
        }
    }
    return JsonReader(java.io.InputStreamReader(bounded, Charsets.UTF_8.newDecoder())).use { reader ->
        var budget = 400_000
        fun value(depth: Int): Any {
            require(depth <= 10 && --budget >= 0)
            return when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> JSONObject().apply {
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val name = reader.nextName()
                        require(!has(name))
                        put(name, value(depth + 1))
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> JSONArray().apply {
                    reader.beginArray()
                    while (reader.hasNext()) put(value(depth + 1))
                    reader.endArray()
                }
                JsonToken.BOOLEAN -> reader.nextBoolean()
                JsonToken.STRING -> reader.nextString()
                JsonToken.NUMBER -> reader.nextString().toLong()
                else -> error("Unexpected profile field")
            }
        }
        val root = value(0) as JSONObject
        require(reader.peek() == JsonToken.END_DOCUMENT)
        root
    }
}

private fun checkUrl(url: String, image: Boolean = false) {
    if (url.isEmpty()) return
    val uri = URI(url)
    val host = requireNotNull(uri.host).lowercase()
    require(uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443))
    require(host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" ||
        (image && (host.endsWith(".ytimg.com") || host.endsWith(".ggpht.com") || host.endsWith(".googleusercontent.com"))))
}

private fun checkVideo(video: Video) {
    require(video.url.isNotBlank())
    checkUrl(video.url)
    checkUrl(video.authorUrl)
    checkUrl(video.thumbnail, image = true)
    checkUrl(video.avatar, image = true)
}

private fun checkVideos(videos: List<Video>, source: JSONArray) {
    require(videos.size == source.length())
    val seen = hashSetOf<String>()
    videos.forEachIndexed { index, video ->
        val row = source.getJSONObject(index)
        require(row.get("title") is String && row.get("url") is String)
        require(seen.add(video.url))
        checkVideo(video)
    }
}

internal fun LibraryStore.readProfile(input: InputStream): ProfileTransfer {
    val root = readDocument(input)
    require(root.get("schemaVersion") == 6L)
    val legacy = !root.has("format") && !root.has("transferVersion") && !root.has("positions") && !root.has("smartDiscovery")
    if (!legacy) require(root.get("format") == FORMAT && root.get("transferVersion") == 1L)
    require(root.get("theme") in listOf("system", "light", "dark") && root.get("country") in countryCodes)
    require(root.get("autoplay") is Boolean && FeedPreviewMode.entries.any { it.name == root.get("feedPreview") })
    val prefs = root.getJSONObject("recommendations")
    // Check type and presence before Preferences.read can fall back to defaults.
    val defaults = Preferences().encode()
    for (key in defaults.keys()) {
        val expected = defaults.get(key)
        val actual = prefs.get(key)
        when (expected) {
            is Boolean -> require(actual is Boolean)
            is Number -> require(actual is Long)
            is String -> require(actual is String)
            is JSONObject -> require(actual is JSONObject)
            is JSONArray -> require(actual is JSONArray)
        }
    }
    for (key in listOf("topics", "musicSeeds", "languages", "excludedLanguages", "blocked", "hidden", "muted", "actions", "queries")) {
        if (prefs.has(key)) prefs.getJSONArray(key).also { a -> repeat(a.length()) { require(a.get(it) is String) } }
    }
    val impressions = prefs.getJSONObject("impressions")
    for (key in impressions.keys()) require((impressions.get(key) as Long) in 0..Int.MAX_VALUE.toLong())
    val boosts = prefs.getJSONObject("boosts")
    for (key in boosts.keys()) require(boosts.get(key) is String)
    val data = decode(root, portable = true)
    require(data.prefs.discovery.toLong() == prefs.get("discovery"))
    require(data.prefs.mode.name == prefs.get("mode") && data.prefs.hours.toLong() == prefs.get("hours"))
    checkVideos(data.history, root.getJSONArray("history"))
    checkVideos(data.liked, root.getJSONArray("liked"))
    checkVideos(data.saved, root.getJSONArray("saved"))
    require(data.searches.size == root.getJSONArray("searches").length())
    val signals = root.getJSONArray("signals")
    require(data.signals.size == signals.length())
    data.signals.forEachIndexed { i, signal ->
        val row = signals.getJSONObject(i)
        require(row.get("watchedMs") is Long && row.get("updatedAt") is Long && row.get("skipped") is Boolean)
        require(signal.url.isNotBlank() && signal.watchedMs >= 0 && signal.effectiveMs >= 0 && signal.coverageMs >= 0)
        require(signal.replays >= 0 && signal.playCount >= 0)
        checkUrl(signal.url)
        checkUrl(signal.authorUrl)
    }
    require(data.subscriptions.size == root.getJSONArray("subscriptions").length())
    data.subscriptions.forEach {
        require(it.url.isNotBlank())
        checkUrl(it.url)
        checkUrl(it.avatar, image = true)
    }
    val customFeeds = root.getJSONArray("customFeeds")
    require(data.custom.size == customFeeds.length())
    repeat(customFeeds.length()) { index ->
        val row = customFeeds.getJSONObject(index)
        require(row.get("id") is String && row.get("name") is String && row.get("topic") is String)
    }
    require(data.downloads.size == root.getJSONArray("downloads").length())
    data.downloads.forEach { checkVideo(it.video) }
    val playlists = root.getJSONArray("playlists")
    require(data.playlists.size == playlists.length())
    data.playlists.forEachIndexed { i, list -> checkVideos(list.videos, playlists.getJSONObject(i).getJSONArray("videos")) }
    fun unique(keys: List<String>) = require(keys.none(String::isBlank) && keys.distinct().size == keys.size)
    unique(data.playlists.map { it.id })
    unique(data.subscriptions.map { it.url })
    unique(data.searches)
    val positions = if (legacy) emptyMap() else root.getJSONObject("positions").let { obj ->
        obj.keys().asSequence().associate { key ->
            require(key.isNotBlank())
            checkUrl(key)
            canonicalVideoUrl(key) to (obj.get(key) as Long).also { require(it >= 0) }
        }
    }
    return ProfileTransfer(data, positions,
        if (legacy) null else root.getJSONObject("smartDiscovery").discoveryOptions(),
        if (legacy) null else root.get("uploadNotifications") as Boolean)
}
