package org.rivu.app

import androidx.compose.ui.res.stringResource

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable fun LibraryScreen(vm: RivuViewModel, newPlaylist: () -> Unit) {
    val historyVideos = remember(vm.library.history) { vm.library.history.filterNot { it.short } }
    val historyShorts = remember(vm.library.history) { vm.library.history.filter { it.short } }
    LazyColumn(Modifier.fillMaxSize().testTag("library-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "library-header", contentType = "header") {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar("", stringResource(R.string.you), size = 64.dp)
                Column(Modifier.weight(1f)) { Text(stringResource(R.string.you), fontSize = 26.sp, fontWeight = FontWeight.Bold); Text(stringResource(R.string.local_library), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
                IconAction(stringResource(R.string.settings), Icons.Outlined.Settings) { vm.navigate(Route(RouteKind.SETTINGS)) }
            }
        }
        vm.continueWatching?.takeIf { !vm.library.prefs.privateMode }?.let { (resumeVideo, resumePos) ->
            item(key = "library-continue-watching", contentType = "banner") {
                ContinueWatchingCard(resumeVideo, resumePos, onResume = { vm.openVideo(resumeVideo) }, onDismiss = vm::dismissContinueWatching)
            }
        }
        item(key = "history-shelf", contentType = "shelf") { HistoryShelf(stringResource(R.string.history), historyVideos, false, vm) }
        if (historyShorts.isNotEmpty()) item(key = "shorts-history-shelf", contentType = "shelf") { HistoryShelf("Shorts history", historyShorts, true, vm) }
        item(key = "library-section", contentType = "section") {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.library), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(newPlaylist) { Icon(Icons.Outlined.Add, null); Text(stringResource(R.string.new_playlist)) }
            }
        }
        item(key = "watch-later", contentType = "playlist") { LibraryPlaylistRow(stringResource(R.string.later), vm.library.saved, Icons.Outlined.Schedule) { vm.navigate(Route(RouteKind.SAVED)) } }
        item(key = "liked-videos", contentType = "playlist") { LibraryPlaylistRow(stringResource(R.string.liked), vm.library.liked, Icons.Outlined.ThumbUp) { vm.navigate(Route(RouteKind.LIKED)) } }
        item(key = "downloads", contentType = "playlist") {
            val downloadedVideos = remember(vm.library.downloads) { vm.library.downloads.map { it.video } }
            val downloadsSubtitle = remember(vm.library.downloads) { downloadCollectionSubtitle(vm.library.downloads, if (vm.library.downloads.any { it.state == DownloadState.TRANSFERRED }) "All downloads" else "On this device") }
            LibraryPlaylistRow(
                title = stringResource(R.string.downloads),
                videos = downloadedVideos,
                icon = Icons.Outlined.Download,
                subtitleOverride = downloadsSubtitle,
                modifier = Modifier.testTag("library-downloads-playlist"),
            ) { vm.navigate(Route(RouteKind.DOWNLOADS)) }
        }
        items(vm.library.playlists, key = { "playlist:${it.id}" }, contentType = { "playlist" }) { playlist ->
            LibraryPlaylistRow(playlist.name, playlist.videos, Icons.AutoMirrored.Outlined.PlaylistPlay) { vm.navigate(Route(RouteKind.LOCAL_PLAYLIST, playlist.id, playlist.name)) }
        }
    }
}
@Composable private fun HistoryShelf(title: String, videos: List<Video>, shorts: Boolean, vm: RivuViewModel) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TextButton({ vm.navigate(Route(RouteKind.HISTORY, filter = if (shorts) "shorts" else "videos")) }) { Text(stringResource(R.string.view_all)) }
        }
        if (videos.isEmpty()) {
            Text("Videos you watch will appear here.", Modifier.padding(horizontal = 16.dp, vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(videos.take(12), key = Video::url, contentType = { "recent" }) { video ->
                Column(Modifier.width(if (shorts) 112.dp else 164.dp).clickable {
                    if (shorts) vm.open(video, videos) else vm.open(video)
                }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(if (shorts) 9f / 16f else 16f / 9f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        VideoThumbnail(video)
                        DurationBadge(video.duration, Modifier.align(Alignment.BottomEnd))
                    }
                    Text(video.title, Modifier.padding(top = 8.dp), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp)
                    Text(video.author, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}
internal fun downloadCollectionSubtitle(entries: List<DownloadEntry>, prefix: String): String {
    if (entries.isEmpty()) return "$prefix · 0 videos"
    val audioCount = entries.count { it.isAudioOnly }
    val videoCount = entries.size - audioCount
    return when {
        audioCount == 0 -> "$prefix · $videoCount ${if (videoCount == 1) "video" else "videos"}"
        videoCount == 0 -> "$prefix · $audioCount audio"
        else -> "$prefix · $videoCount ${if (videoCount == 1) "video" else "videos"} · $audioCount audio"
    }
}
@Composable private fun LibraryPlaylistRow(
    title: String,
    videos: List<Video>,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitleOverride: String? = null,
    action: () -> Unit,
) {
    Row(modifier.fillMaxWidth().clickable(onClick = action).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        PlaylistArtwork(videos.firstOrNull { it.kind == ItemKind.VIDEO }, videos.size.toLong(), Modifier.width(136.dp), icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Text(subtitleOverride ?: "On this device · ${videos.size} videos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable fun LibraryRow(title: String, subtitle: String = "", icon: ImageVector, action: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = if (subtitle.isNotEmpty()) ({ Text(subtitle) }) else null,
        leadingContent = { Icon(icon, null) }, trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = action))
}
@Composable fun SettingsScreen(vm: RivuViewModel, export: () -> Unit, restore: () -> Unit, importSubscriptions: () -> Unit, clearHistory: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var notificationPermission by remember { mutableStateOf(UploadNotifications.permissionGranted(context)) }
    LaunchedEffect(vm.uploadNotificationsEnabled) { notificationPermission = UploadNotifications.permissionGranted(context) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationPermission = UploadNotifications.permissionGranted(context)
                if (notificationPermission && vm.uploadNotificationsEnabled) UploadNotifications.schedule(context, vm.library, checkSoon = true)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var showRecommendations by remember { mutableStateOf(false) }
    if(showRecommendations) RecommendationSettings(vm){showRecommendations=false}
    var countryDialog by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var previewDialog by remember { mutableStateOf(false) }
    val themeLabels = listOf("system" to stringResource(R.string.system_theme), "light" to stringResource(R.string.light), "dark" to stringResource(R.string.dark))
    LazyColumn(Modifier.fillMaxSize().testTag("library-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "settings-rec", contentType = "row") { LibraryRow(stringResource(R.string.rec_title), if (vm.library.prefs.ai && vm.models.isAbiSupported(vm.library.prefs.mode)) vm.library.prefs.mode.label else "Lite", Icons.Outlined.Settings) {showRecommendations=true} }
        item(key = "settings-appearance", contentType = "section") { Text(stringResource(R.string.appearance), Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        items(themeLabels, key = { it.first }, contentType = { "theme" }) { (value, label) ->
            Row(Modifier.fillMaxWidth().selectableCompat(vm.library.theme == value) { vm.theme(value) }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(vm.library.theme == value, null); Text(label, Modifier.padding(start = 12.dp))
            }
        }
        item(key = "settings-div-1", contentType = "divider") { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
        item(key = "settings-playback", contentType = "section") { Text(stringResource(R.string.playback), Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        item(key = "settings-upload-alerts", contentType = "toggle") {
            ListItem(headlineContent = { Text("Channel upload & live notifications") },
                supportingContent = { Text(if (notificationPermission) "Get alerts when subscribed channels upload or go live" else "Allow notifications to receive upload and live alerts") },
                trailingContent = { Switch(vm.uploadNotificationsEnabled && notificationPermission, { checked ->
                    if (checked && !notificationPermission) vm.requestUploadNotificationPermission = true
                    else vm.uploadNotifications(checked)
                }) })
        }
        item(key = "settings-autoplay", contentType = "toggle") {
            ListItem(headlineContent = { Text(stringResource(R.string.autoplay)) }, supportingContent = { Text("Continue with the first related video") }, trailingContent = { Switch(vm.library.autoplay, vm::autoplay) })
        }
        item(key = "settings-preview", contentType = "row") { LibraryRow(stringResource(R.string.preview), vm.library.feedPreview.label, Icons.Outlined.PlayArrow) { previewDialog = true } }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            item(key = "settings-language", contentType = "row") {
                val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                LibraryRow(stringResource(R.string.app_language), locale.getDisplayName(locale), Icons.Outlined.Public) {
                    val uri = android.net.Uri.fromParts("package", context.packageName, null)
                    try {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, uri))
                    } catch (_: android.content.ActivityNotFoundException) {
                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                    }
                }
            }
        }
        item(key = "settings-region", contentType = "row") { LibraryRow(stringResource(R.string.region), java.util.Locale.Builder().setRegion(vm.library.country).build().displayCountry, Icons.Outlined.Public) { countryDialog = true } }
        item(key = "settings-div-2", contentType = "divider") { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
        item(key = "settings-data", contentType = "section") { Text(stringResource(R.string.your_data), Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        item(key = "settings-export", contentType = "row") { LibraryRow(stringResource(R.string.profile_export), stringResource(R.string.profile_export_detail), Icons.Outlined.FileDownload, export) }
        item(key = "settings-restore", contentType = "row") { LibraryRow(stringResource(R.string.profile_restore), stringResource(R.string.profile_restore_detail), Icons.Outlined.FileUpload, restore) }
        item(key = "settings-import", contentType = "row") { LibraryRow(stringResource(R.string.profile_subs), stringResource(R.string.profile_subs_detail), Icons.Outlined.FileUpload, importSubscriptions) }
        item(key = "settings-clear", contentType = "row") { LibraryRow("Clear watch history", "Remove history and reset viewing signals", Icons.Outlined.History, clearHistory) }
        item(key = "settings-div-3", contentType = "divider") { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
        item(key = "settings-about", contentType = "row") { LibraryRow(stringResource(R.string.about), "Version ${BuildConfig.VERSION_NAME} · GPL-3.0-or-later", Icons.Outlined.Info) { about = true } }
        item(key = "settings-privacy-note", contentType = "note") { Text("Your library stays on your device. Rivu connects directly to YouTube through NewPipe Extractor. No Google account or API key is needed.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (countryDialog) RegionPicker(vm.library.country, { countryDialog = false }, vm::country)
    if (previewDialog) ChoiceDialog(stringResource(R.string.preview), FeedPreviewMode.entries.map { it.label }, vm.library.feedPreview.label, { previewDialog = false }) { label ->
        vm.feedPreview(FeedPreviewMode.entries.first { it.label == label }); previewDialog = false
    }
    if (about) AlertDialog(onDismissRequest = { about = false }, title = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { RivuMark(Modifier.size(40.dp)); Text("Rivu") } },
        text = { Text("A free, independent video app.\n\nExtraction powered by Team NewPipe’s GPL-licensed NewPipe Extractor. Playback powered by AndroidX Media3.\n\nRivu is not affiliated with YouTube or Google. Subscriptions, likes, and playlists are local. Account posting and personalized YouTube recommendations are unavailable.\n\nLicensed GPL-3.0-or-later. See the source distribution for licenses and build instructions.") },
        confirmButton = { TextButton({ about = false }) { Text(stringResource(R.string.close_action)) } })
}
private fun Modifier.selectableCompat(selected: Boolean, action: () -> Unit): Modifier = this.then(Modifier.heightIn(min = 56.dp).selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = action))

data class DownloadStatus(val status: Int, val bytes: Long = 0, val total: Long = 0)
@Composable fun DownloadsScreen(vm: RivuViewModel) {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }
    val activeProgress by MediaDownloader.progress.collectAsStateWithLifecycle()
    var legacyStatuses by remember { mutableStateOf(mapOf<Long, DownloadStatus>()) }
    var selectedFilter by rememberSaveable { mutableStateOf("All") }
    var playlistSort by rememberSaveable { mutableStateOf(PlaylistSort.MANUAL) }
    var showPlaylistSort by remember { mutableStateOf(false) }
    val legacyEntries = remember(vm.library.downloads) { vm.library.downloads.filter { it.state == DownloadState.LEGACY } }
    val hasAudio = remember(vm.library.downloads) { vm.library.downloads.any { it.isAudioOnly } }
    val hasShorts = remember(vm.library.downloads) { vm.library.downloads.any { it.video.short && !it.isAudioOnly } }
    val filterOptions = remember(hasAudio, hasShorts) {
        buildList {
            add("All")
            add("Videos")
            if (hasAudio) add("Audio")
            if (hasShorts) add("Shorts")
        }
    }
    LaunchedEffect(filterOptions) {
        if (selectedFilter !in filterOptions) selectedFilter = "All"
    }
    val displayedDownloads = remember(vm.library.downloads, selectedFilter, playlistSort) {
        val filtered = when (selectedFilter) {
            "Videos" -> vm.library.downloads.filter { !it.isAudioOnly && !it.video.short }
            "Audio" -> vm.library.downloads.filter { it.isAudioOnly }
            "Shorts" -> vm.library.downloads.filter { it.video.short && !it.isAudioOnly }
            else -> vm.library.downloads
        }
        when (playlistSort) {
            PlaylistSort.MANUAL -> filtered
            PlaylistSort.POPULAR -> filtered.sortedWith(compareBy<DownloadEntry> { it.video.views < 0 }.thenByDescending { it.video.views })
            PlaylistSort.NEWEST -> filtered.sortedWith(compareBy<DownloadEntry> { it.video.uploadedAt <= 0 }.thenByDescending { it.video.uploadedAt })
            PlaylistSort.OLDEST -> filtered.sortedWith(compareBy<DownloadEntry> { it.video.uploadedAt <= 0 }.thenBy { it.video.uploadedAt })
        }
    }
    val resolvedDisplayed = remember(displayedDownloads, activeProgress) {
        displayedDownloads.map { entry ->
            val live = activeProgress[entry.id]
            val state = live?.state ?: entry.state
            val uri = live?.fileUri?.takeIf { it.isNotBlank() } ?: entry.fileUri
            if (state != entry.state || uri != entry.fileUri) entry.copy(state = state, fileUri = uri) else entry
        }
    }
    val playableDisplayed = remember(resolvedDisplayed) {
        resolvedDisplayed.filter { it.state == DownloadState.COMPLETED && it.fileUri.isNotBlank() }
    }
    val displayedVideos = remember(resolvedDisplayed) { resolvedDisplayed.map { it.video } }
    LaunchedEffect(legacyEntries) {
        if (legacyEntries.isEmpty()) {
            legacyStatuses = emptyMap()
            return@LaunchedEffect
        }
        while (true) {
            val next = withContext(Dispatchers.IO) {
                legacyEntries.associate { entry ->
                    val status = runCatching {
                        manager.query(DownloadManager.Query().setFilterById(entry.id))?.use { c ->
                            if (!c.moveToFirst()) DownloadStatus(-1)
                            else DownloadStatus(
                                c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                                c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                            )
                        } ?: DownloadStatus(-1)
                    }.getOrDefault(DownloadStatus(-1))
                    entry.id to status
                }
            }
            legacyStatuses = next
            val anyActive = next.values.any { it.status == DownloadManager.STATUS_RUNNING || it.status == DownloadManager.STATUS_PENDING || it.status == DownloadManager.STATUS_PAUSED }
            if (!anyActive) break
            delay(2000)
        }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("downloads-list"), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "downloads-playlist-header", contentType = "playlist-header") {
            PlaylistHeader(
                title = stringResource(R.string.downloads),
                videos = displayedVideos,
                hasMore = false,
                local = true,
                emptyIcon = Icons.Outlined.Download,
                subtitleOverride = downloadCollectionSubtitle(resolvedDisplayed, "Playlist · On this device"),
                playEnabled = playableDisplayed.isNotEmpty(),
                onPlay = { vm.playDownloadedPlaylist(playableDisplayed, 0) },
                onShuffle = if (playableDisplayed.size > 1) ({ vm.playDownloadedPlaylist(playableDisplayed.shuffled(), 0) }) else null,
            )
            if (vm.library.downloads.isNotEmpty()) {
                OutlinedButton({ showPlaylistSort = true }, Modifier.padding(start = 16.dp, top = 4.dp)) {
                    Text(playlistSort.label); Spacer(Modifier.width(4.dp)); Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(20.dp))
                }
            }
        }
        if (vm.library.downloads.isNotEmpty() && filterOptions.size > 2) item(key = "download-format", contentType = "download-format") {
            TopicChips(filterOptions, selectedFilter) { selectedFilter = it }
        }
        if (vm.library.downloads.isEmpty()) item(key = "downloads-empty", contentType = "empty") {
            EmptyState(
                "Take your videos with you",
                "Download any video resolution or audio quality from a video’s Download button or menu. Completed downloads play offline here.",
                Icons.Outlined.Download,
                "Find videos",
                { vm.searchOpen = true },
            )
        }
        if (vm.library.downloads.isNotEmpty() && resolvedDisplayed.isEmpty()) item(key = "downloads-type-empty", contentType = "empty") {
            EmptyState("No matching downloads", "Downloads of this type will appear here.")
        }
        items(resolvedDisplayed, key = { it.id }, contentType = { "download" }) { entry ->
            val live = activeProgress[entry.id]
            val effectiveState = entry.state
            val legacyStatus = if (effectiveState == DownloadState.LEGACY) legacyStatuses[entry.id] else null
            val effectiveUri = entry.fileUri
            val prefix = entry.label.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
            val statusSubtitle = when (effectiveState) {
                DownloadState.QUEUED -> "${prefix}Waiting to download…"
                DownloadState.DOWNLOADING -> {
                    val pct = live?.percent ?: -1
                    if (pct >= 0) "${prefix}Downloading · $pct%" else "${prefix}Downloading…"
                }
                DownloadState.MUXING -> "${prefix}Combining video & audio…"
                DownloadState.COMPLETED -> entry.label.ifBlank { if (entry.isAudioOnly) "Audio · Offline" else "Video · Offline" }
                DownloadState.TRANSFERRED -> prefix + stringResource(R.string.transferred_download)
                DownloadState.FAILED -> "${prefix}Download failed"
                DownloadState.LEGACY -> when (legacyStatus?.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Downloaded · Offline"
                    DownloadManager.STATUS_FAILED -> "Download failed"
                    DownloadManager.STATUS_PAUSED -> "Paused · Waiting for connection"
                    DownloadManager.STATUS_PENDING -> "Waiting to download"
                    DownloadManager.STATUS_RUNNING -> if (legacyStatus.total > 0) "Downloading · ${legacyStatus.bytes * 100 / legacyStatus.total}%" else "Downloading…"
                    -1 -> "File removed or unavailable"
                    else -> "Checking download…"
                }
            }
            Column {
                VideoCard(
                    video = entry.video,
                    onOpen = {
                        when {
                            effectiveState == DownloadState.TRANSFERRED -> vm.prepareDownload(entry.video)
                            effectiveState == DownloadState.COMPLETED && effectiveUri.isNotBlank() -> {
                                val playableIndex = playableDisplayed.indexOfFirst { it.id == entry.id }
                                val opened = if (playableIndex >= 0) vm.playDownloadedPlaylist(playableDisplayed, playableIndex) else vm.openDownloaded(entry)
                                if (!opened) vm.notice = "The downloaded file is no longer available."
                            }
                            effectiveState == DownloadState.LEGACY && legacyStatus?.status == DownloadManager.STATUS_SUCCESSFUL -> {
                                val uri = manager.getUriForDownloadedFile(entry.id)
                                if (uri != null) runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, manager.getMimeTypeForDownloadedFile(entry.id) ?: "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                }.onFailure { vm.notice = "No app can open this format. The file is in Downloads/Rivu." }
                                else vm.notice = "The downloaded file is no longer available."
                            }
                            else -> vm.notice = "This download isn’t ready yet."
                        }
                    },
                    onChannel = { if (entry.video.authorUrl.isNotBlank()) vm.navigate(Route(RouteKind.CHANNEL, entry.video.authorUrl, entry.video.author)) },
                    onMenu = {
                        vm.menuDownloadEntry = entry
                        vm.menuVideo = entry.video
                    },
                    compact = true,
                    subtitleOverride = statusSubtitle,
                )
                if (effectiveState == DownloadState.DOWNLOADING && (live?.percent ?: -1) >= 0) {
                    LinearProgressIndicator(progress = { (live!!.percent / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp))
                } else if (effectiveState == DownloadState.QUEUED || effectiveState == DownloadState.MUXING || (effectiveState == DownloadState.DOWNLOADING && (live?.percent ?: -1) < 0)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp))
                } else if (effectiveState == DownloadState.LEGACY && legacyStatus?.status == DownloadManager.STATUS_RUNNING && legacyStatus.total > 0) {
                    LinearProgressIndicator(progress = { (legacyStatus.bytes.toFloat() / legacyStatus.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp))
                }
            }
        }
    }
    if (showPlaylistSort) ChoiceDialog("Sort playlist", PlaylistSort.entries.map { it.label }, playlistSort.label, { showPlaylistSort = false }) { label ->
        playlistSort = PlaylistSort.entries.first { it.label == label }; showPlaylistSort = false
    }
}

@Composable
private fun RegionPicker(selected: String, dismiss: () -> Unit, select: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val options = remember(locale) {
        val collator = java.text.Collator.getInstance(locale)
        countryCodes.map { code ->
            val country = java.util.Locale.Builder().setRegion(code).build()
            Triple(code, country.getDisplayCountry(locale), country.getDisplayCountry(java.util.Locale.ENGLISH))
        }.sortedWith { a, b -> collator.compare(a.second, b.second) }
    }
    val matches = remember(options, query) {
        options.filter { (code, label, english) ->
            val term = query.trim()
            code.startsWith(term, true) || label.contains(term, true) || english.contains(term, true)
        }.sortedByDescending { it.first.equals(query.trim(), true) }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.region)) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.search)) })
                LazyColumn(Modifier.heightIn(max = 380.dp).selectableGroup()) {
                    items(matches, key = { it.first }) { (code, name, _) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectableCompat(selected == code) {
                            select(code)
                            dismiss()
                        }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected == code, null)
                            Text(name, Modifier.weight(1f).padding(horizontal = 8.dp))
                            Text(code, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(dismiss) { Text(stringResource(R.string.done)) } })
}
