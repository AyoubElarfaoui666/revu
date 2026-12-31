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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.res.stringResource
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

val LocalLiveChannelKeys = compositionLocalOf<Set<String>> { emptySet() }
internal val LocalDiscoveryImages = compositionLocalOf<DiscoveryImages?> { null }

@Composable fun IconAction(label: String, icon: ImageVector, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.size(RivuTokens.Touch)) { Icon(icon, label, Modifier.size(RivuTokens.Icon), tint = tint) }
}
@Composable fun Avatar(
    url: String,
    name: String,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = RivuTokens.Avatar,
    isLive: Boolean = false,
) {
    val preferred = remember(url) { sharperYouTubeAvatar(url) ?: url }
    var source by remember(url, preferred) { mutableStateOf(preferred) }
    var failed by remember(url) { mutableStateOf(false) }
    if (!isLive) {
        Box(modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            if (source.isNotEmpty() && !failed) AsyncImage(source, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onError = { if (source != url) source = url else failed = true })
            else Text(name.take(1).uppercase(), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val ringWidth = when {
        size >= 64.dp -> 2.5.dp
        size >= 48.dp -> 2.dp
        else -> 1.8.dp
    }
    val innerGap = when {
        size >= 64.dp -> 2.5.dp
        size >= 48.dp -> 2.dp
        else -> 1.5.dp
    }
    val badgeFontSize = when {
        size >= 64.dp -> 9.5.sp
        size >= 48.dp -> 8.sp
        size >= 34.dp -> 7.sp
        else -> 6.sp
    }
    val badgePadH = when {
        size >= 64.dp -> 5.dp
        size >= 48.dp -> 4.dp
        else -> 3.dp
    }
    val badgeHeightBoost = if (size >= 48.dp) 5.dp else 4.dp
    Box(
        modifier = modifier
            .size(width = size, height = size + badgeHeightBoost)
            .semantics { contentDescription = "$name is live" },
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier
                .size(size)
                .border(ringWidth, RivuTokens.Red, CircleShape)
                .padding(ringWidth + innerGap)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (source.isNotEmpty() && !failed) AsyncImage(source, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onError = { if (source != url) source = url else failed = true })
            else Text(name.take(1).uppercase(), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(3.dp))
                .background(MaterialTheme.colorScheme.surface)
                .padding(1.dp)
                .clip(RoundedCornerShape(2.5.dp))
                .background(RivuTokens.Red)
                .padding(horizontal = badgePadH, vertical = 0.5.dp)
                .testTag("live-avatar-badge"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "LIVE",
                color = Color.White,
                fontSize = badgeFontSize,
                lineHeight = badgeFontSize * 1.15f,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.3.sp,
                maxLines = 1,
            )
        }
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
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("feed-tabs")) {
        // Spread natural-width labels across the viewport. Only scroll when the
        // text and minimum touch targets actually need more space.
        val inset = if (maxWidth >= 380.dp) 11.dp else 7.dp
        Row(
            Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth)
                .padding(horizontal = 8.dp).selectableGroup(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { label ->
                val active = label == selected
                val full = stringResource(when (label) {
                    "Home" -> R.string.home
                    "Subs" -> R.string.subs_full
                    "Music" -> R.string.music
                    "Live" -> R.string.live
                    else -> R.string.podcasts
                })
                val display = when (label) {
                    "Subs" -> stringResource(R.string.subs_short)
                    "Live" -> stringResource(R.string.live_short)
                    else -> full
                }
                val requester = remember { BringIntoViewRequester() }
                LaunchedEffect(active, this@BoxWithConstraints.maxWidth, display) {
                    if (active) requester.bringIntoView()
                }
                Box(
                    Modifier.bringIntoViewRequester(requester).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .selectable(
                            selected = active, role = Role.Tab,
                            interactionSource = null, indication = null,
                            onClick = { onSelect(label) },
                        )
                        .semantics { if (display != full) contentDescription = full },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        display,
                        modifier = Modifier.padding(vertical = 6.dp)
                            .background(if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent, CircleShape)
                            .padding(horizontal = inset, vertical = 6.dp),
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, softWrap = false,
                    )
                }
            }
        }
    }
}
@Composable fun VideoCard(
    video: Video,
    onOpen: () -> Unit,
    onChannel: () -> Unit,
    onMenu: () -> Unit,
    compact: Boolean = false,
    sharperThumbnail: Boolean = true,
    preview: (@Composable () -> Unit)? = null,
    isChannelLive: Boolean = false,
    subtitleOverride: String? = null,
) {
    val details = remember(video) { metadata(video) }
    if (video.kind == ItemKind.CHANNEL) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open ${video.title}", onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(video.thumbnail, video.title, size = 72.dp, isLive = isChannelLive)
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
                    val secondaryLine = subtitleOverride ?: details
                    if (video.author.isNotBlank()) Text(video.author, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (secondaryLine.isNotBlank()) Text(secondaryLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Avatar(video.avatar, video.author, isLive = isChannelLive)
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
    val images = LocalDiscoveryImages.current
    val checkLocal = images != null && !images.isEmpty && original.contains(".ytimg.com")
    val local = if (checkLocal) {
        produceState<java.io.File?>(null, original, images) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { images?.cached(original) }
        }.value
    } else null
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
    val connectionError = message.startsWith("Couldn’t connect to YouTube") || message.startsWith("Couldn’t reach YouTube")
    EmptyState(androidx.compose.ui.res.stringResource(R.string.load_error),
        if (connectionError) androidx.compose.ui.res.stringResource(R.string.check_connection) else message,
        Icons.Outlined.WifiOff, androidx.compose.ui.res.stringResource(R.string.retry), onRetry)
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
@Composable fun ContinueWatchingCard(video: Video, positionMs: Long, onResume: () -> Unit, onDismiss: () -> Unit) {
    val resumeLabel = stringResource(R.string.resume_watching)
    val totalMs = (video.duration * 1000L).coerceAtLeast(1L)
    val progress = (positionMs.toFloat() / totalMs.toFloat()).coerceIn(0.03f, 0.98f)
    val remainingSec = ((totalMs - positionMs).coerceAtLeast(0L) / 1000L)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "$resumeLabel ${video.title}", onClick = onResume).padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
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
                Text(resumeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(video.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOf(if (remainingSec > 0) stringResource(R.string.time_left, durationLabel(remainingSec)) else "", video.author).filter(String::isNotBlank).joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Outlined.Close, stringResource(R.string.dismiss_resume), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Avatar(
                        representative.avatar,
                        representative.author,
                        size = 40.dp,
                        isLive = isChannelInKeySet(LocalLiveChannelKeys.current, representative.authorUrl, representative.author),
                    )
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
