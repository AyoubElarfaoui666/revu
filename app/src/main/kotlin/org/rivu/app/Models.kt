package org.rivu.app

import java.util.Locale

enum class ItemKind { VIDEO, CHANNEL, PLAYLIST }
enum class QualityMode { AUTO, HIGHER, DATA_SAVER, ADVANCED }
enum class FeedPreviewMode(val label: String) { OFF("Off"), UNMETERED("Unmetered connections only"), ALWAYS("Always") }
data class Video(
    val url: String, val title: String, val author: String = "", val authorUrl: String = "",
    val thumbnail: String = "", val avatar: String = "", val duration: Long = 0,
    val views: Long = -1, val uploaded: String = "", val short: Boolean = false,
    val kind: ItemKind = ItemKind.VIDEO, val uploadedAt: Long = 0,
    val liveNow: Boolean = false,
    val details:String = "", val language:String = "", val observed:Long=0, val uncertainty:Long=0,
)
/** Unknown duration alone is not evidence that a broadcast is live. */
fun Video.isLiveNow(): Boolean = kind == ItemKind.VIDEO && liveNow

/** Typed destination IDs govern age policy and cache isolation — never infer from titles or labels. */
enum class DestinationId {
    HOME,
    SUBS,
    MUSIC,
    LIVE,
    PODCASTS,
    SHORTS,
    CUSTOM_FEED,
    UP_NEXT,
    SEARCH,
    CHANNEL,
    PLAYLIST,
    LOCAL_PLAYLIST,
    LIBRARY,
    HISTORY,
    SAVED,
    LIKED,
    DOWNLOADS,
    TOP_SONGS,
    SETTINGS,
}

enum class AgePolicy {
    RECENT_ONLY,
    ALL_ERAS,
    LIVE_ONLY,
    UNRESTRICTED,
}

fun DestinationId.agePolicy(): AgePolicy = when (this) {
    DestinationId.MUSIC, DestinationId.SHORTS, DestinationId.UP_NEXT -> AgePolicy.ALL_ERAS
    DestinationId.LIVE -> AgePolicy.LIVE_ONLY
    DestinationId.HOME,
    DestinationId.SUBS,
    DestinationId.PODCASTS,
    DestinationId.CUSTOM_FEED -> AgePolicy.RECENT_ONLY
    DestinationId.SEARCH,
    DestinationId.CHANNEL,
    DestinationId.PLAYLIST,
    DestinationId.LOCAL_PLAYLIST,
    DestinationId.LIBRARY,
    DestinationId.HISTORY,
    DestinationId.SAVED,
    DestinationId.LIKED,
    DestinationId.DOWNLOADS,
    DestinationId.TOP_SONGS,
    DestinationId.SETTINGS -> AgePolicy.UNRESTRICTED
}

internal fun defaultDestination(kind: RouteKind, value: String): DestinationId = when (kind) {
    RouteKind.HOME -> when {
        value == Route.BUILTIN_MUSIC_VALUE -> DestinationId.MUSIC
        value == Route.BUILTIN_LIVE_VALUE || value == "live now" -> DestinationId.LIVE
        value == Route.BUILTIN_PODCASTS_VALUE || value == "podcast full episode" -> DestinationId.PODCASTS
        value == Route.BUILTIN_UP_NEXT_VALUE -> DestinationId.UP_NEXT
        value.startsWith("feed/") -> DestinationId.CUSTOM_FEED
        else -> DestinationId.HOME
    }
    RouteKind.SUBSCRIPTIONS -> DestinationId.SUBS
    RouteKind.SHORTS -> DestinationId.SHORTS
    RouteKind.SEARCH -> DestinationId.SEARCH
    RouteKind.CHANNEL -> DestinationId.CHANNEL
    RouteKind.PLAYLIST -> DestinationId.PLAYLIST
    RouteKind.LOCAL_PLAYLIST -> DestinationId.LOCAL_PLAYLIST
    RouteKind.LIBRARY -> DestinationId.LIBRARY
    RouteKind.HISTORY -> DestinationId.HISTORY
    RouteKind.SAVED -> DestinationId.SAVED
    RouteKind.LIKED -> DestinationId.LIKED
    RouteKind.DOWNLOADS -> DestinationId.DOWNLOADS
    RouteKind.TOP_SONGS -> DestinationId.TOP_SONGS
    RouteKind.SETTINGS -> DestinationId.SETTINGS
}

fun Route.isLiveDiscovery(): Boolean = destination == DestinationId.LIVE
fun Route.isMusicDestination(): Boolean = destination == DestinationId.MUSIC
fun Route.isPodcastsDestination(): Boolean = destination == DestinationId.PODCASTS
data class Subscription(val url: String, val name: String, val avatar: String)
data class SavedPlaylist(val id: String, val name: String, val videos: List<Video>)
enum class DownloadState { QUEUED, DOWNLOADING, MUXING, COMPLETED, FAILED, LEGACY, TRANSFERRED }
data class DownloadEntry(
    val id: Long,
    val video: Video,
    val label: String = "",
    val mime: String = "",
    val fileUri: String = "",
    val isAudioOnly: Boolean = false,
    val state: DownloadState = DownloadState.LEGACY,
)
data class LibraryData(
    val history: List<Video> = emptyList(), val saved: List<Video> = emptyList(),
    val liked: List<Video> = emptyList(), val subscriptions: List<Subscription> = emptyList(),
    val playlists: List<SavedPlaylist> = emptyList(), val downloads: List<DownloadEntry> = emptyList(),
    val searches: List<String> = emptyList(), val theme: String = "system", val country: String = validRegion(""),
    val autoplay: Boolean = false, val signals: List<ViewSignal> = emptyList(),
    val feedPreview: FeedPreviewMode = FeedPreviewMode.UNMETERED,
    val prefs: Preferences = Preferences(), val custom:List<UserFeed> = emptyList(),
)
enum class RouteKind { HOME, SEARCH, SHORTS, SUBSCRIPTIONS, LIBRARY, HISTORY, SAVED, LIKED, DOWNLOADS, TOP_SONGS, CHANNEL, PLAYLIST, LOCAL_PLAYLIST, SETTINGS }
data class Route(
    val kind: RouteKind,
    val value: String = "",
    val title: String = "",
    val filter: String = "videos",
    val destination: DestinationId = defaultDestination(kind, value),
) {
    val key: String get() = "${kind.name}:${destination.name}:$value:$filter"

    companion object {
        const val BUILTIN_MUSIC_VALUE = "builtin/music"
        const val BUILTIN_LIVE_VALUE = "live now"
        const val BUILTIN_PODCASTS_VALUE = "podcast full episode"
        const val BUILTIN_UP_NEXT_VALUE = "builtin/up_next"

        fun home() = Route(RouteKind.HOME, "", "", "videos", DestinationId.HOME)
        fun subs() = Route(RouteKind.SUBSCRIPTIONS, "", "Subs", "videos", DestinationId.SUBS)
        fun music() = Route(RouteKind.HOME, BUILTIN_MUSIC_VALUE, "Music", "videos", DestinationId.MUSIC)
        fun live() = Route(RouteKind.HOME, BUILTIN_LIVE_VALUE, "Live", "videos", DestinationId.LIVE)
        fun podcasts() = Route(RouteKind.HOME, BUILTIN_PODCASTS_VALUE, "Podcasts", "videos", DestinationId.PODCASTS)
        fun upNext() = Route(RouteKind.HOME, BUILTIN_UP_NEXT_VALUE, "Up Next", "videos", DestinationId.UP_NEXT)
        fun topSongs() = Route(RouteKind.TOP_SONGS, "", "Your Top Songs", "videos", DestinationId.TOP_SONGS)
    }
}
data class FeedState(
    val items: List<Video> = emptyList(), val loading: Boolean = false,
    val error: String? = null, val hasMore: Boolean = false,
    val title: String = "", val description: String = "", val avatar: String = "", val banner: String = "",
    val subscribers: Long = -1,
    val channelTabs: List<String> = emptyList(),
    val channelUrl: String = "",
)
data class Comment(val id: String, val author: String, val avatar: String, val text: String, val likes: Long, val date: String,
    val replyCount: Int = -1, val repliesPage: org.schabi.newpipe.extractor.Page? = null)
data class CommentsState(val items: List<Comment> = emptyList(), val loading: Boolean = false, val error: String? = null, val hasMore: Boolean = false)
data class RepliesState(val expanded: Boolean = false, val items: List<Comment> = emptyList(), val loading: Boolean = false, val error: String? = null, val hasMore: Boolean = false)

/** Keep formats in separate views without changing the underlying collection. */
fun collectionItemsByFormat(items: List<Video>, shorts: Boolean): List<Video> =
    items.filter { it.kind != ItemKind.VIDEO || it.short == shorts }

enum class PlaylistSort(val label: String) {
    MANUAL("Manual"), POPULAR("Most popular"), NEWEST("Date published (newest)"), OLDEST("Date published (oldest)")
}

/** Sort a local playlist without changing the saved manual order. Unknown metadata stays last. */
fun sortPlaylist(videos: List<Video>, sort: PlaylistSort): List<Video> = when (sort) {
    PlaylistSort.MANUAL -> videos
    PlaylistSort.POPULAR -> videos.sortedWith(compareBy<Video> { it.views < 0 }.thenByDescending { it.views })
    PlaylistSort.NEWEST -> videos.sortedWith(compareBy<Video> { it.uploadedAt <= 0 }.thenByDescending { it.uploadedAt })
    PlaylistSort.OLDEST -> videos.sortedWith(compareBy<Video> { it.uploadedAt <= 0 }.thenBy { it.uploadedAt })
}

fun playlistWithVideo(videos: List<Video>, video: Video, included: Boolean): List<Video> {
    val id = canonicalVideoUrl(video.url)
    val withoutVideo = videos.filterNot { canonicalVideoUrl(it.url) == id }
    return if (included && withoutVideo.size == videos.size) videos + video
    else if (included) videos
    else withoutVideo
}

fun compactCount(value: Long): String = when {
    value < 0 -> ""
    value < 1_000 -> value.toString()
    value < 1_000_000 -> String.format(Locale.getDefault(), "%.1fK", value / 1000.0).replace(".0K", "K")
    value < 1_000_000_000 -> String.format(Locale.getDefault(), "%.1fM", value / 1_000_000.0).replace(".0M", "M")
    else -> String.format(Locale.getDefault(), "%.1fB", value / 1_000_000_000.0)
}
fun durationLabel(seconds: Long): String = when {
    seconds < 0 -> "LIVE"
    seconds == 0L -> ""
    seconds >= 3600 -> String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else -> String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
private val uploadDateFormatter = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
fun displayUploadDate(value: String): String {
    // Relative dates are already display-ready; avoid throwing a parsing exception per card.
    if (value.length < 11 || value.getOrNull(4) != '-' || value.getOrNull(10) != 'T') return value
    return runCatching {
        java.time.OffsetDateTime.parse(value).format(uploadDateFormatter.withLocale(Locale.getDefault()))
    }.getOrDefault(value)
}

/** Use one identity for watch, Shorts, youtu.be and embed links. */
private val validVideoId = Regex("[A-Za-z0-9_-]{11}")
private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")
private const val canonicalPrefix = "https://www.youtube.com/watch?v="
fun canonicalVideoUrl(value: String): String {
    val trimmed = value.trim()
    if (!trimmed.contains("://")) return trimmed
    if (trimmed.length == canonicalPrefix.length + 11 && trimmed.startsWith(canonicalPrefix) &&
        validVideoId.matches(trimmed.substring(canonicalPrefix.length))) return trimmed
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return trimmed
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return trimmed
    if (scheme != "https" && scheme != "http") return trimmed
    val host = uri.host?.lowercase(Locale.ROOT) ?: return trimmed
    if (host !in youtubeHosts) return trimmed
    val trimmedPath = uri.path.orEmpty().trim('/')
    val id = when {
        host == "youtu.be" -> trimmedPath.substringBefore('/')
        trimmedPath.startsWith("shorts/") || trimmedPath.startsWith("live/") || trimmedPath.startsWith("embed/") || trimmedPath.startsWith("v/") ->
            trimmedPath.substringAfter('/').substringBefore('/')
        else -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")?.substringBefore('/')
    }
    return if (id != null && validVideoId.matches(id)) "$canonicalPrefix$id" else trimmed
}
fun canonicalChannelUrl(value: String): String {
    val trimmed = value.trim()
    val id = channelId(trimmed)
    if (id != null) return "https://www.youtube.com/channel/$id"
    return trimmed.substringBefore('?').substringBefore('#').trimEnd('/')
}
