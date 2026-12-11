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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable fun IconAction(label: String, icon: ImageVector, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.size(RivuTokens.Touch)) { Icon(icon, label, Modifier.size(RivuTokens.Icon), tint = tint) }
}
@Composable fun Avatar(url: String, name: String, modifier: Modifier = Modifier.size(RivuTokens.Avatar)) {
    val preferred = remember(url) { sharperYouTubeAvatar(url) ?: url }
    var source by remember(url, preferred) { mutableStateOf(preferred) }
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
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
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().selectableGroup()) {
        items(options, key = { it }, contentType = { "discovery-tab" }) { label ->
            val active = label == selected
            Box(Modifier.heightIn(min = 48.dp).clip(CircleShape)
                .background(if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                .selectable(selected = active, role = Role.Tab, onClick = { onSelect(label) })
                .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text(label, fontSize = 15.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}
@Composable fun VideoCard(video: Video, onOpen: () -> Unit, onChannel: () -> Unit, onMenu: () -> Unit, compact: Boolean = false, sharperThumbnail: Boolean = true, preview: (@Composable () -> Unit)? = null) {
    val details = remember(video, androidx.compose.ui.platform.LocalConfiguration.current.locales) { metadata(video) }
    if (video.kind == ItemKind.CHANNEL) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open ${video.title}", onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(video.thumbnail, video.title, Modifier.size(72.dp))
            Column(Modifier.weight(1f).padding(start = 20.dp)) {
                Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(details, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else if (compact || video.kind != ItemKind.VIDEO) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.width(144.dp).aspectRatio(if (video.kind == ItemKind.CHANNEL) 1.8f else 16f / 9f).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (video.kind == ItemKind.VIDEO) VideoThumbnail(video, sharperThumbnail)
                else AsyncImage(video.thumbnail, null, Modifier.fillMaxSize(), contentScale = if (video.kind == ItemKind.CHANNEL) ContentScale.Fit else ContentScale.Crop)
                if (video.kind == ItemKind.VIDEO) DurationBadge(video.duration, Modifier.align(Alignment.BottomEnd))
            }
            Column(Modifier.weight(1f).padding(start = 12.dp, top = 2.dp)) {
                Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(video.author, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
@Composable fun VideoThumbnail(video: Video, sharper: Boolean = true) {
    val original = video.thumbnail
    val preferred = remember(original, sharper) { if (sharper) sharperYouTubeThumbnail(original) else null }
    var source by remember(original, preferred) { mutableStateOf(preferred ?: original) }
    AsyncImage(source, "Thumbnail: ${video.title}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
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
