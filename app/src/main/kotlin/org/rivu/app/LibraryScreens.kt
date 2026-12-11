package org.rivu.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable fun LibraryScreen(vm: RivuViewModel, newPlaylist: () -> Unit) {
    val historyVideos = remember(vm.library.history) { vm.library.history.filterNot { it.short } }
    val historyShorts = remember(vm.library.history) { vm.library.history.filter { it.short } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar("", "You", Modifier.size(64.dp))
                Column(Modifier.weight(1f)) { Text("You", fontSize = 26.sp, fontWeight = FontWeight.Bold); Text("Your library on this device", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
                IconAction("Settings", Icons.Outlined.Settings) { vm.navigate(Route(RouteKind.SETTINGS)) }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ vm.navigate(Route(RouteKind.DOWNLOADS)) }) { Icon(Icons.Outlined.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Downloads") }
                FilledTonalButton({ vm.navigate(Route(RouteKind.SUBSCRIPTIONS), true) }) { Text("Subscriptions") }
            }
        }
        item { HistoryShelf("History", historyVideos, false, vm) }
        if (historyShorts.isNotEmpty()) item { HistoryShelf("Shorts history", historyShorts, true, vm) }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Library", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(newPlaylist) { Icon(Icons.Outlined.Add, null); Text("New playlist") }
            }
        }
        item { LibraryPlaylistRow("Watch later", vm.library.saved, Icons.Outlined.Schedule) { vm.navigate(Route(RouteKind.SAVED)) } }
        item { LibraryPlaylistRow("Liked videos", vm.library.liked, Icons.Outlined.ThumbUp) { vm.navigate(Route(RouteKind.LIKED)) } }
        items(vm.library.playlists, key = { it.id }, contentType = { "playlist" }) { playlist ->
            LibraryPlaylistRow(playlist.name, playlist.videos, Icons.AutoMirrored.Outlined.PlaylistPlay) { vm.navigate(Route(RouteKind.LOCAL_PLAYLIST, playlist.id, playlist.name)) }
        }
    }
}
@Composable private fun HistoryShelf(title: String, videos: List<Video>, shorts: Boolean, vm: RivuViewModel) {
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TextButton({ vm.navigate(Route(RouteKind.HISTORY, filter = if (shorts) "shorts" else "videos")) }) { Text("View all") }
        }
        if (videos.isEmpty()) {
            Text("Videos you watch will appear here.", Modifier.padding(horizontal = 16.dp, vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(videos.take(12), key = Video::url, contentType = { "recent" }) { video ->
                Column(Modifier.width(if (shorts) 112.dp else 164.dp).clickable { vm.open(video) }) {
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
@Composable private fun LibraryPlaylistRow(title: String, videos: List<Video>, icon: ImageVector, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = action).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(136.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            val cover = videos.firstOrNull { it.kind == ItemKind.VIDEO }
            if (cover != null) VideoThumbnail(cover) else Icon(icon, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 2)
            Text("On this device · ${videos.size} videos", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable fun LibraryRow(title: String, subtitle: String = "", icon: ImageVector, action: () -> Unit) {
    ListItem(headlineContent = { Text(title) }, supportingContent = if (subtitle.isNotEmpty()) ({ Text(subtitle) }) else null,
        leadingContent = { Icon(icon, null) }, trailingContent = { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = action))
}
@Composable fun SettingsScreen(vm: RivuViewModel, export: () -> Unit, importSubscriptions: () -> Unit, clearHistory: () -> Unit) {
    var countryDialog by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }
    var previewDialog by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Text("Appearance", Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        items(listOf("system" to "Use device theme", "light" to "Light", "dark" to "Dark"), key = { it.first }, contentType = { "theme" }) { (value, label) ->
            Row(Modifier.fillMaxWidth().selectableCompat(vm.library.theme == value) { vm.theme(value) }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(vm.library.theme == value, null); Text(label, Modifier.padding(start = 12.dp))
            }
        }
        item { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
        item { Text("Playback & discovery", Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        item {
            ListItem(headlineContent = { Text("Autoplay next video") }, supportingContent = { Text("Continue with the first related video") }, trailingContent = { Switch(vm.library.autoplay, vm::autoplay) })
        }
        item { LibraryRow("Playback in feeds", vm.library.feedPreview.label, Icons.Outlined.PlayArrow) { previewDialog = true } }
        item { LibraryRow("Content region", vm.library.country, Icons.Outlined.Public) { countryDialog = true } }
        item { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
        item { Text("Your data", Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) }
        item { LibraryRow("Import subscriptions", "From a NewPipe or Revu subscriptions JSON export", Icons.Outlined.FileUpload, importSubscriptions) }
        item { LibraryRow("Export library", "Subscriptions, playlists, saved videos, and history", Icons.Outlined.FileDownload, export) }
        item { LibraryRow("Clear watch history", "Remove history and reset viewing signals", Icons.Outlined.History, clearHistory) }
        item { HorizontalDivider(Modifier.padding(vertical = 12.dp)) }
        item { LibraryRow("About Revu", "Version ${BuildConfig.VERSION_NAME} · GPL-3.0-or-later", Icons.Outlined.Info) { about = true } }
        item { Text("Your library stays on your device. Revu connects directly to YouTube through NewPipe Extractor. No Google account or API key is needed.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (countryDialog) AlertDialog(onDismissRequest = { countryDialog = false }, title = { Text("Content region") }, text = {
        LazyColumn { items(listOf("MA" to "Morocco", "US" to "United States", "GB" to "United Kingdom", "FR" to "France", "DE" to "Germany", "IN" to "India", "JP" to "Japan", "BR" to "Brazil", "SA" to "Saudi Arabia", "EG" to "Egypt"), key = { it.first }, contentType = { "country" }) { (code, label) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { vm.country(code); countryDialog = false }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(vm.library.country == code, null); Text(label)
            }
        } }
    }, confirmButton = { TextButton({ countryDialog = false }) { Text("Done") } })
    if (previewDialog) ChoiceDialog("Playback in feeds", FeedPreviewMode.entries.map { it.label }, vm.library.feedPreview.label, { previewDialog = false }) { label ->
        vm.feedPreview(FeedPreviewMode.entries.first { it.label == label }); previewDialog = false
    }
    if (about) AlertDialog(onDismissRequest = { about = false }, title = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { RivuMark(Modifier.size(40.dp)); Text("Revu") } },
        text = { Text("A free, independent video app.\n\nOriginal interface inspired by the supplied visual references. Extraction powered by Team NewPipe’s GPL-licensed NewPipe Extractor. Playback powered by AndroidX Media3.\n\nRevu is not affiliated with YouTube or Google. Subscriptions, likes, and playlists are local. Account posting and personalized YouTube recommendations are unavailable.\n\nLicensed GPL-3.0-or-later. See the source distribution for licenses and build instructions.") },
        confirmButton = { TextButton({ about = false }) { Text("Close") } })
}
private fun Modifier.selectableCompat(selected: Boolean, action: () -> Unit): Modifier = this.then(Modifier.heightIn(min = 56.dp).selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = action))

data class DownloadStatus(val status: Int, val bytes: Long = 0, val total: Long = 0)
@Composable fun DownloadsScreen(vm: RivuViewModel) {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager }
    var statuses by remember { mutableStateOf(mapOf<Long, DownloadStatus>()) }
    var chosenShorts by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val hasShorts = vm.library.downloads.any { it.video.short }
    val hasVideos = vm.library.downloads.any { !it.video.short }
    val showingShorts = chosenShorts ?: (hasShorts && !hasVideos)
    val displayedDownloads = remember(vm.library.downloads, showingShorts) { vm.library.downloads.filter { it.video.short == showingShorts } }
    LaunchedEffect(vm.library.downloads) {
        while (true) {
            statuses = withContext(Dispatchers.IO) {
                vm.library.downloads.associate { entry ->
                    val status = runCatching {
                        manager.query(DownloadManager.Query().setFilterById(entry.id))?.use { c ->
                            if (!c.moveToFirst()) DownloadStatus(-1) else DownloadStatus(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)), c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)), c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                        } ?: DownloadStatus(-1)
                    }.getOrDefault(DownloadStatus(-1))
                    entry.id to status
                }
            }
            delay(2000)
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (vm.library.downloads.isEmpty()) item { EmptyState("Take your videos with you", "Download an available video or audio stream from a video’s menu. Completed downloads can be opened here while offline.", Icons.Outlined.Download, "Find videos", { vm.searchOpen = true }) }
        if (hasShorts || showingShorts) item(key = "download-format", contentType = "download-format") {
            TopicChips(listOf("Videos", "Shorts"), if (showingShorts) "Shorts" else "Videos") { chosenShorts = it == "Shorts" }
        }
        if (vm.library.downloads.isNotEmpty() && displayedDownloads.isEmpty()) item {
            EmptyState(if (showingShorts) "No downloaded Shorts" else "No downloaded videos", "Downloads of this type will appear here.")
        }
        items(displayedDownloads, key = { it.id }, contentType = { "download" }) { entry ->
            val status = statuses[entry.id]
            Column {
                VideoCard(entry.video, {
                    if (status?.status == DownloadManager.STATUS_SUCCESSFUL) {
                        val uri = manager.getUriForDownloadedFile(entry.id)
                        if (uri != null) runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, manager.getMimeTypeForDownloadedFile(entry.id) ?: "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        }.onFailure { vm.notice = "No app can open this format. Check your Downloads folder." }
                        else vm.notice = "The downloaded file is no longer available."
                    } else vm.notice = "This download isn’t ready. Check its status below."
                }, {}, { vm.menuVideo = entry.video }, compact = true)
                val label = when (status?.status) {
                    DownloadManager.STATUS_SUCCESSFUL -> "Downloaded · Tap to open"
                    DownloadManager.STATUS_FAILED -> "Download failed · Retry from the video menu"
                    DownloadManager.STATUS_PAUSED -> "Paused · Waiting for a connection"
                    DownloadManager.STATUS_PENDING -> "Waiting to download"
                    DownloadManager.STATUS_RUNNING -> if (status.total > 0) "Downloading · ${status.bytes * 100 / status.total}%" else "Downloading…"
                    -1 -> "File removed or download unavailable"
                    else -> "Checking download…"
                }
                Text(label, Modifier.padding(start = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (status?.status == DownloadManager.STATUS_RUNNING && status.total > 0) LinearProgressIndicator(progress = { (status.bytes.toFloat() / status.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                HorizontalDivider()
            }
        }
    }
}
