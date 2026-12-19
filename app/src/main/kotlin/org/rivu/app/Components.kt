package org.rivu.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable fun IconAction(label: String, icon: ImageVector, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.size(RivuTokens.Touch)) { Icon(icon, label, Modifier.size(RivuTokens.Icon), tint = tint) }
}
@Composable fun Avatar(url: String, name: String, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = RivuTokens.Avatar) {
    val preferred = remember(url) { sharperYouTubeAvatar(url) ?: url }
    var source by remember(url, preferred) { mutableStateOf(preferred) }
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (source.isNotEmpty() && !failed) AsyncImage(source, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onError = { if (source != url) source = url else failed = true })
        else Text(name.take(1).uppercase(), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable fun TopicChips(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(selected, options) {
        val index = options.indexOf(selected)
        val layout = state.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (index >= 0 && (item == null || item.offset < layout.viewportStartOffset || item.offset + item.size > layout.viewportEndOffset)) {
            state.animateScrollToItem(index)
        }
    }
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        items(options, key = { it }, contentType = { "topic" }) { label ->
            val active = label == selected
            FilterChip(active, { onSelect(label) }, label = { Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                modifier = Modifier.heightIn(min = 32.dp).padding(vertical = 4.dp), shape = RoundedCornerShape(8.dp), border = null,
                colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    selectedContainerColor = MaterialTheme.colorScheme.onSurface, selectedLabelColor = MaterialTheme.colorScheme.surface))
        }
    }
}
@Composable fun DiscoveryTabs(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(selected, options) {
        val index = options.indexOf(selected)
        val layout = state.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (index >= 0 && (item == null || item.offset < layout.viewportStartOffset || item.offset + item.size > layout.viewportEndOffset)) {
            state.animateScrollToItem(index)
        }
    }
    LazyRow(state = state, contentPadding = PaddingValues(start = 2.dp, end = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth().selectableGroup().testTag("feed-tabs")) {
        items(options, key = { it }, contentType = { "discovery-tab" }) { label ->
            val active = label == selected
            Box(Modifier.heightIn(min = 48.dp)
                .clip(CircleShape)
                .selectable(selected = active, role = Role.Tab,
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = { onSelect(label) })
                .padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.heightIn(min = 34.dp).clip(CircleShape)
                    .background(if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .padding(horizontal = 11.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
@Composable fun VideoCard(video: Video, onOpen: () -> Unit, onChannel: () -> Unit, onMenu: () -> Unit, compact: Boolean = false, sharperThumbnail: Boolean = true, preview: (@Composable () -> Unit)? = null) {
    val details = remember(video, androidx.compose.ui.platform.LocalConfiguration.current.locales) { metadata(video) }
    if (video.kind == ItemKind.CHANNEL) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open ${video.title}", onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(video.thumbnail, video.title, size = 72.dp)
            Column(Modifier.weight(1f).padding(start = 20.dp)) {
                Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(details, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else if (compact || video.kind != ItemKind.VIDEO) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
            if (video.kind == ItemKind.PLAYLIST) PlaylistArtwork(video, video.views.takeIf { it >= 0 }, Modifier.width(144.dp))
            else Box(Modifier.width(144.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                VideoThumbnail(video, sharperThumbnail)
                DurationBadge(video.duration, Modifier.align(Alignment.BottomEnd))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 2.dp)) {
                Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (video.kind == ItemKind.PLAYLIST) Text(listOf(video.author, "Playlist").filter(String::isNotBlank).joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    Text(video.author, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconAction("More options for ${video.title}", Icons.Outlined.MoreVert, onClick = onMenu)
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant).clickable(onClick = onOpen)) {
                VideoThumbnail(video, sharperThumbnail)
                preview?.invoke()
                DurationBadge(video.duration, Modifier.align(Alignment.BottomEnd))
            }
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 16.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(RivuTokens.Touch).clickable(enabled = video.authorUrl.isNotBlank(), onClick = onChannel), contentAlignment = Alignment.Center) {
                    Avatar(video.avatar, video.author)
                }
                Column(Modifier.weight(1f).clickable(onClick = onOpen).padding(start = 8.dp, top = 3.dp)) {
                    Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
                    Text(listOf(video.author, details).filter { it.isNotBlank() }.joinToString(" · "),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconAction("More options for ${video.title}", Icons.Outlined.MoreVert, onClick = onMenu)
            }
        }
    }
}
@Composable internal fun PlaylistArtwork(cover: Video?, count: Long?, modifier: Modifier = Modifier, emptyIcon: ImageVector = Icons.AutoMirrored.Outlined.PlaylistPlay) {
    Box(modifier.aspectRatio(16f / 9f)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(6.dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .48f)))
        Box(Modifier.fillMaxSize().padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            if (cover == null) Icon(emptyIcon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (cover.kind == ItemKind.PLAYLIST) AsyncImage(cover.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else VideoThumbnail(cover)
            Row(Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(4.dp)).background(RivuTokens.Scrim).padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, null, Modifier.size(16.dp), tint = Color.White)
                if (count != null) Text(" ${compactCount(count)}", color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
@Composable fun VideoThumbnail(video: Video, sharper: Boolean = true) {
    val original = video.thumbnail
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val images = remember(app) { Discovery.get(app).images }
    val checkLocal = !images.isEmpty && original.contains(".ytimg.com")
    val local by produceState<java.io.File?>(null, original, checkLocal) {
        value = if (!checkLocal) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { images.cached(original) }
    }
    val preferred = remember(original, sharper) { if (sharper) sharperYouTubeThumbnail(original) else null }
    var source by remember(original, preferred) { mutableStateOf(preferred ?: original) }
    AsyncImage(local ?: source, "Thumbnail: ${video.title}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
        onError = { if (source != original) source = original },
        onSuccess = {
            // YouTube sometimes returns a tiny placeholder with HTTP 200 for unavailable sizes.
            if (source != original && !it.result.isSampled && it.result.drawable.intrinsicWidth in 1..160) source = original
        })
}
fun metadata(v: Video) = when (v.kind) {
    ItemKind.CHANNEL -> if (v.views >= 0) "${compactCount(v.views)} subscribers" else "Channel"
    ItemKind.PLAYLIST -> if (v.views >= 0) "${v.views} videos · Playlist" else "Playlist"
    ItemKind.VIDEO -> listOf(if (v.views >= 0) "${compactCount(v.views)} ${if (v.duration < 0) "watching" else "views"}" else "", displayUploadDate(v.uploaded)).filter(String::isNotBlank).joinToString(" · ")
}
@Composable fun DurationBadge(seconds: Long, modifier: Modifier = Modifier) {
    val label = remember(seconds) { durationLabel(seconds) }
    if (label.isNotEmpty()) Text(label, modifier.padding(RivuTokens.SpaceSmall).clip(RoundedCornerShape(3.dp)).background(if (seconds < 0) RivuTokens.ActionRed else RivuTokens.Scrim).padding(horizontal = 4.dp, vertical = 1.dp),
        color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
}
@Composable fun EmptyState(title: String, body: String, icon: ImageVector = Icons.Outlined.VideoLibrary, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) OutlinedButton(onAction, Modifier.heightIn(min = RivuTokens.Touch)) { Text(action) }
    }
}
@Composable fun ErrorState(message: String, onRetry: () -> Unit) {
    EmptyState(if (message.contains("offline")) "You’re offline" else "Couldn’t load this content", message, Icons.Outlined.WifiOff, "Retry", onRetry)
}
@Composable fun FeedSkeleton(columns: Int = 1) {
    Column(Modifier.fillMaxWidth().semantics { contentDescription = "Loading videos" }) {
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (columns > 1) 16.dp else 0.dp)) {
                repeat(columns.coerceAtLeast(1)) {
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
                        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.fillMaxWidth(.85f).height(16.dp).background(MaterialTheme.colorScheme.surfaceVariant))
                                Box(Modifier.fillMaxWidth(.6f).height(12.dp).background(MaterialTheme.colorScheme.surfaceVariant))
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable fun ShortsShelf(videos: List<Video>, onOpen: (Video) -> Unit) {
    val shelf = remember(videos) { videos.take(12) }
    val gradient = remember { androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .9f))) }
    Column(Modifier.padding(bottom = 16.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Bolt, null, tint = MaterialTheme.colorScheme.primary)
            Text("Shorts", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shelf, key = { it.url }, contentType = { "short" }) { video ->
                Box(Modifier.width(160.dp).height(272.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black).clickable { onOpen(video) }) {
                    AsyncImage(video.thumbnail, video.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(gradient))
                    Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                        Text(video.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 18.sp)
                        if (video.views >= 0) Text("${compactCount(video.views)} views", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable fun ContinueWatchingCard(video: Video, positionMs: Long, onResume: () -> Unit, onDismiss: () -> Unit) {
    val totalMs = (video.duration * 1000L).coerceAtLeast(1L)
    val progress = (positionMs.toFloat() / totalMs.toFloat()).coerceIn(0.03f, 0.98f)
    val remainingSec = ((totalMs - positionMs).coerceAtLeast(0L) / 1000L)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Continue watching ${video.title}", onClick = onResume).padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                VideoThumbnail(video, sharper = false)
                Box(Modifier.align(Alignment.Center).size(28.dp).clip(CircleShape).background(RivuTokens.Scrim), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.PlayArrow, null, Modifier.size(18.dp), tint = Color.White)
                }
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.35f))) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(RivuTokens.Red))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Continue watching", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(video.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOf(if (remainingSec > 0) "${durationLabel(remainingSec)} left" else "", video.author).filter(String::isNotBlank).joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Close, "Dismiss continue watching", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable fun SuggestedChannelCard(
    videos: List<Video>,
    whyLabel: String,
    onChannel: (Video) -> Unit,
    onVideo: (Video) -> Unit,
    onSubscribe: (Video) -> Unit,
    onWhy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val representative = videos.firstOrNull() ?: return
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f).clickable(enabled = representative.authorUrl.isNotBlank()) { onChannel(representative) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Avatar(representative.avatar, representative.author, size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(representative.author, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Suggested channel", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                Button(
                    onClick = { onSubscribe(representative) },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface),
                ) { Text("Subscribe", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                IconButton(onClick = onWhy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Info, whyLabel, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Close, "Dismiss channel suggestion", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                videos.forEach { upload ->
                    Column(Modifier.width(172.dp).clickable { onVideo(upload) }) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface)) {
                            VideoThumbnail(upload, sharper = false)
                            DurationBadge(upload.duration, Modifier.align(Alignment.BottomEnd))
                        }
                        Text(upload.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val meta = remember(upload) { metadata(upload) }
                        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
