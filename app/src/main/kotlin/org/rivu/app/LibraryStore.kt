package org.rivu.app

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject

/** Local-only library. No Google account, telemetry, or remote synchronization. */
class LibraryStore(context: Context) {
    private val prefs = context.getSharedPreferences("rivu_library", Context.MODE_PRIVATE)
    // One process-wide writer keeps snapshots ordered across Activity/ViewModel recreation.
    // Encoding and disk writes never run on the UI thread; a burst keeps only its latest snapshot.
    fun writeAsync(data: LibraryData) = synchronized(writes) {
        val generation = requested.incrementAndGet()
        writes.trySend(Save(this, data, generation))
        Unit
    }
    suspend fun awaitWrites() {
        val generation = requested.get()
        while (completed.get() < generation) delay(10)
    }
    fun read(): LibraryData = runCatching {
        decode(JSONObject(prefs.getString("library", "{}")!!))
    }.getOrElse { LibraryData() }

    internal fun decode(o: JSONObject, portable: Boolean = false) =
        LibraryData(
            history = videos(o.optJSONArray("history")), saved = videos(o.optJSONArray("saved")), liked = videos(o.optJSONArray("liked")),
            subscriptions = records(o.optJSONArray("subscriptions")) { Subscription(canonicalChannelUrl(it.getString("url")), it.getString("name"), it.optString("avatar")) },
            playlists = records(o.optJSONArray("playlists")) { SavedPlaylist(it.getString("id"), it.getString("name"), videos(it.optJSONArray("videos"))) },
            downloads = records(o.optJSONArray("downloads")) {
                DownloadEntry(
                    id = it.getLong("id"),
                    video = video(it.getJSONObject("video")),
                    label = it.optString("label"),
                    mime = it.optString("mime"),
                    fileUri = it.optString("fileUri"),
                    isAudioOnly = it.optBoolean("isAudioOnly"),
                    state = runCatching { DownloadState.valueOf(it.optString("state", DownloadState.LEGACY.name)) }.getOrDefault(DownloadState.LEGACY),
                )
            }.map { if (portable) it else withDownloadState(it) },
            searches = o.optJSONArray("searches")?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }.orEmpty(),
            theme = o.optString("theme", "system"), country = validRegion(o.optString("country")), autoplay = o.optBoolean("autoplay", false),
            signals = records(o.optJSONArray("signals")) { ViewSignal(canonicalVideoUrl(it.getString("url")), it.optLong("watchedMs"), it.optLong("updatedAt"), it.optBoolean("skipped"),
                it.optString("title"), it.optString("authorUrl"), if (it.has("short")) it.optBoolean("short") else null, it.optBoolean("dismissed"), it.optBoolean("abandoned"), it.optLong("effectiveMs",it.optLong("watchedMs")),it.optString("ranges"),it.optLong("coverage"),it.optInt("replays"),it.optInt("playCount")) },
            custom=records(o.optJSONArray("customFeeds")){UserFeed(it.optString("id"),it.optString("name"),it.optString("description"),it.optString("topic"),it.optString("language"),it.optInt("under"),it.optString("origin","unknown"),it.optBoolean("discoveryEnabled",false))},
            prefs = o.optJSONObject("recommendations")?.let { Preferences.read(it) } ?: Preferences(),
            feedPreview = runCatching { FeedPreviewMode.valueOf(o.optString("feedPreview", FeedPreviewMode.UNMETERED.name)) }.getOrDefault(FeedPreviewMode.UNMETERED),
        )
    fun write(data: LibraryData) {
        prefs.edit(commit = true) { putString("library", encode(data).toString()) }
    }
    // Background workers write terminal download state independently of the
    // UI's whole-library snapshots, so an older snapshot cannot erase it.
    internal fun recordDownloadState(id: Long, videoUrl: String, state: DownloadState, fileUri: String) {
        require(state == DownloadState.COMPLETED || state == DownloadState.FAILED)
        val value = JSONObject().put("videoUrl", canonicalVideoUrl(videoUrl)).put("state", state.name).put("fileUri", fileUri)
        prefs.edit(commit = true) { putString("download_state:$id", value.toString()) }
    }

    internal fun clearDownloadState(id: Long) {
        prefs.edit(commit = true) { remove("download_state:$id") }
    }

    private fun withDownloadState(entry: DownloadEntry): DownloadEntry {
        if (entry.state == DownloadState.LEGACY || entry.state == DownloadState.TRANSFERRED) return entry
        return runCatching {
            val value = prefs.getString("download_state:${entry.id}", null) ?: return@runCatching entry
            val record = JSONObject(value)
            val videoUrl = record.optString("videoUrl")
            if (videoUrl.isBlank() || canonicalVideoUrl(videoUrl) != canonicalVideoUrl(entry.video.url)) return@runCatching entry
            val state = DownloadState.valueOf(record.getString("state"))
            if (state != DownloadState.COMPLETED && state != DownloadState.FAILED) return@runCatching entry
            val fileUri = record.optString("fileUri").ifBlank { entry.fileUri }
            if (state == DownloadState.COMPLETED && fileUri.isBlank()) return@runCatching entry
            entry.copy(state = state, fileUri = fileUri)
        }.getOrDefault(entry)
    }
    fun homePreview(country: String): List<Video> = feedPreview(DestinationId.HOME, country)
    fun homePreview(country: String, items: List<Video>) = feedPreview(DestinationId.HOME, country, items)
    fun feedPreview(destination: DestinationId, key: String, maxAgeMs: Long = 7 * 24 * 60 * 60_000L, subKey: String = ""): List<Video> = runCatching {
        val prefKey = previewPrefKey(destination, subKey)
        val o = JSONObject(prefs.getString(prefKey, "{}")!!)
        val age = System.currentTimeMillis() - o.optLong("savedAt")
        if (o.optString("country") == key && age in 0 until maxAgeMs) videos(o.optJSONArray("items")) else emptyList()
    }.getOrDefault(emptyList())
    fun feedPreview(destination: DestinationId, key: String, items: List<Video>, subKey: String = "") {
        val prefKey = previewPrefKey(destination, subKey)
        val o = JSONObject().put("country", key).put("savedAt", System.currentTimeMillis()).put("items", array(items.take(120)))
        prefs.edit { putString(prefKey, o.toString()) }
    }
    private fun previewPrefKey(destination: DestinationId, subKey: String): String = when {
        destination == DestinationId.HOME && subKey.isEmpty() -> "home_preview"
        subKey.isEmpty() -> "feed_preview_${destination.name.lowercase()}"
        else -> "feed_preview_${destination.name.lowercase()}_${subKey.hashCode()}"
    }
    fun clearPreview(destination: DestinationId? = null) {
        prefs.edit {
            if (destination == null) {
                remove("home_preview")
                prefs.all.keys.filter { it.startsWith("feed_preview_") }.forEach(::remove)
            } else {
                remove(if (destination == DestinationId.HOME) "home_preview" else "feed_preview_${destination.name.lowercase()}")
            }
        }
    }
    fun forgetPositions(url:String?=null) {
        val keys = prefs.all.keys.filter { it.startsWith("position:") && (url == null || it == "position:$url") }
        if (keys.isEmpty()) return
        prefs.edit { keys.forEach(::remove) }
    }
    fun position(url: String): Long = prefs.getLong("position:$url", 0)
    fun position(url: String, ms: Long) { prefs.edit { putLong("position:$url", ms.coerceAtLeast(0)) } }
    fun export(data: LibraryData): String = encode(data).toString(2)
    internal fun positions(): Map<String, Long> = buildMap {
        for ((key, value) in prefs.all) {
            if (key.startsWith("position:") && value is Long) put(key.removePrefix("position:"), value)
        }
    }

    /** Serialize behind earlier writes and commit library, resume points and cache removal together. */
    internal suspend fun replaceProfile(data: LibraryData, positions: Map<String, Long>) {
        awaitWrites()
        val previous = prefs.all
        fun editProfile(json: String?, points: Map<String, Long>): Boolean {
            val editor = prefs.edit().putString("library", json)
            prefs.all.keys.filter { it.startsWith("position:") || it.startsWith("feed_preview_") || it == "home_preview" }
                .forEach(editor::remove)
            points.forEach { (url, ms) -> editor.putLong("position:$url", ms) }
            return editor.commit()
        }
        val oldPositions = positions()
        if (!editProfile(encode(data).toString(), positions)) {
            // SharedPreferences updates its memory copy even if disk persistence fails.
            editProfile(previous["library"] as? String, oldPositions)
            throw java.io.IOException("Unable to store profile")
        }
    }

    internal fun encode(d: LibraryData) = JSONObject().apply {
        put("schemaVersion", 6)
        put("recommendations", d.prefs.encode())
        put("customFeeds",JSONArray(d.custom.map { f -> JSONObject().put("id",f.id).put("name",f.name).put("description",f.description)
            .put("topic",f.topic).put("language",f.language).put("under",f.under).put("origin",f.origin).put("discoveryEnabled",f.discoveryEnabled) }))
        put("signals", JSONArray(d.signals.map { signal -> JSONObject().put("url", signal.url).put("watchedMs", signal.watchedMs)
            .put("updatedAt", signal.updatedAt).put("skipped", signal.skipped).put("dismissed", signal.dismissed).put("abandoned",signal.abandoned).put("effectiveMs",signal.effectiveMs).put("ranges",signal.ranges).put("coverage",signal.coverageMs).put("replays",signal.replays).put("title", signal.title).put("authorUrl", signal.authorUrl)
            .apply {
                if (signal.playCount > 0) put("playCount", signal.playCount)
                signal.short?.let { put("short", it) }
            } }))
        put("history", array(d.history)); put("saved", array(d.saved)); put("liked", array(d.liked))
        put("subscriptions", JSONArray(d.subscriptions.map { JSONObject().put("url", it.url).put("name", it.name).put("avatar", it.avatar) }))
        put("playlists", JSONArray(d.playlists.map { JSONObject().put("id", it.id).put("name", it.name).put("videos", array(it.videos)) }))
        put("downloads", JSONArray(d.downloads.map { entry ->
            JSONObject().put("id", entry.id).put("video", json(entry.video)).apply {
                if (entry.label.isNotEmpty()) put("label", entry.label)
                if (entry.mime.isNotEmpty()) put("mime", entry.mime)
                if (entry.fileUri.isNotEmpty()) put("fileUri", entry.fileUri)
                if (entry.isAudioOnly) put("isAudioOnly", true)
                if (entry.state != DownloadState.LEGACY) put("state", entry.state.name)
            }
        }))
        put("searches", JSONArray(d.searches)); put("theme", d.theme); put("country", d.country); put("autoplay", d.autoplay)
        put("feedPreview", d.feedPreview.name)
    }
    companion object {
        private data class Save(val store: LibraryStore, val data: LibraryData, val generation: Long)
        private val requested = java.util.concurrent.atomic.AtomicLong()
        private val completed = java.util.concurrent.atomic.AtomicLong()
        private val writes = Channel<Save>(Channel.CONFLATED)
        private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (save in writes) {
                try { save.store.write(save.data) }
                catch (e: Exception) { android.util.Log.e("RivuLibrary", "Unable to persist library", e) }
                finally { completed.set(save.generation) }
            }
        }
    }
    // A damaged or older individual entry must not hide every other saved item.
    private inline fun <T> records(a: JSONArray?, parse: (JSONObject) -> T): List<T> =
        a?.let { array -> (0 until array.length()).mapNotNull { index ->
            array.optJSONObject(index)?.let { obj -> runCatching { parse(obj) }.getOrNull() }
        } }.orEmpty()
    private fun videos(a: JSONArray?) = records(a, ::video)
    private fun array(v: List<Video>) = JSONArray(v.map(::json))
    internal fun json(v: Video) = JSONObject().apply {
        put("url", v.url); put("title", v.title); put("author", v.author); put("authorUrl", v.authorUrl)
        put("thumbnail", v.thumbnail); put("avatar", v.avatar); put("duration", v.duration); put("views", v.views)
        put("uploaded", v.uploaded); put("short", v.short); put("kind", v.kind.name); put("uploadedAt", v.uploadedAt); put("liveNow", v.liveNow); put("details",v.details); put("language",v.language); put("observed",v.observed); put("uncertainty",v.uncertainty)
    }
    internal fun video(o: JSONObject) = Video(canonicalVideoUrl(o.getString("url")), o.getString("title"), o.optString("author"), o.optString("authorUrl"),
        o.optString("thumbnail"), o.optString("avatar"), o.optLong("duration"), o.optLong("views", -1), o.optString("uploaded"), o.optBoolean("short"),
        runCatching { ItemKind.valueOf(o.optString("kind")) }.getOrDefault(ItemKind.VIDEO), o.optLong("uploadedAt"), o.optBoolean("liveNow"), o.optString("details"), o.optString("language"),o.optLong("observed"),o.optLong("uncertainty"))
}
