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
)
/** Unknown duration alone is not evidence that a broadcast is live. */
fun Video.isLiveNow(): Boolean = kind == ItemKind.VIDEO && liveNow
fun Route.isLiveDiscovery(): Boolean = kind == RouteKind.HOME && title == "Live"
data class Subscription(val url: String, val name: String, val avatar: String)
data class SavedPlaylist(val id: String, val name: String, val videos: List<Video>)
data class DownloadEntry(val id: Long, val video: Video)
data class LibraryData(
    val history: List<Video> = emptyList(), val saved: List<Video> = emptyList(),
    val liked: List<Video> = emptyList(), val subscriptions: List<Subscription> = emptyList(),
    val playlists: List<SavedPlaylist> = emptyList(), val downloads: List<DownloadEntry> = emptyList(),
    val searches: List<String> = emptyList(), val theme: String = "system", val country: String = "MA",
    val autoplay: Boolean = false, val signals: List<ViewSignal> = emptyList(),
    val feedPreview: FeedPreviewMode = FeedPreviewMode.UNMETERED,
)
enum class RouteKind { HOME, SEARCH, SHORTS, SUBSCRIPTIONS, LIBRARY, HISTORY, SAVED, LIKED, DOWNLOADS, CHANNEL, PLAYLIST, LOCAL_PLAYLIST, SETTINGS }
data class Route(val kind: RouteKind, val value: String = "", val title: String = "", val filter: String = "videos") {
    val key: String get() = "${kind.name}:$value:$filter"
}
data class FeedState(
    val items: List<Video> = emptyList(), val loading: Boolean = false,
    val error: String? = null, val hasMore: Boolean = false,
    val title: String = "", val description: String = "", val avatar: String = "", val banner: String = "",
    val subscribers: Long = -1,
    val channelTabs: List<String> = emptyList(),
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
fun canonicalVideoUrl(value: String): String {
    val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return value
    if (uri.host !in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")) return value
    val id = when {
        uri.host == "youtu.be" -> uri.path.orEmpty().trim('/')
        uri.path.orEmpty().startsWith("/shorts/") || uri.path.orEmpty().startsWith("/embed/") -> uri.path.substringAfterLast('/')
        else -> uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
    }
    return if (id != null && Regex("[A-Za-z0-9_-]{11}").matches(id)) "https://www.youtube.com/watch?v=$id" else value
}
