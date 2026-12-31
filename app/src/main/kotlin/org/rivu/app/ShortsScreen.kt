@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable fun ShortsScreen(vm: RivuViewModel, activity: MainActivity) {
    val route = remember { Route(RouteKind.SHORTS) }
    val state = vm.feeds[route.key] ?: FeedState(loading = true)
    val videos = remember(state.items) { state.items.filter { it.kind == ItemKind.VIDEO && it.short } }
    val selectedCanon = vm.selected?.url?.let(::canonicalVideoUrl)
    val indexByUrl = remember(videos) {
        buildMap { videos.forEachIndexed { index, video -> putIfAbsent(canonicalVideoUrl(video.url), index) } }
    }
    val initial = (selectedCanon?.let(indexByUrl::get) ?: 0)
    val pager = rememberPagerState(initialPage = initial, pageCount = { videos.size })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val player by PlaybackService.player.collectAsStateWithLifecycle()
    val playbackError by PlaybackService.playbackError.collectAsStateWithLifecycle()
    val playing by PlaybackService.playing.collectAsStateWithLifecycle()
    val liked = remember(vm.library.liked) { vm.library.liked.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) } }
    val saved = remember(vm.library.saved) { vm.library.saved.mapTo(hashSetOf()) { canonicalVideoUrl(it.url) } }
    val subscribed = remember(vm.library.subscriptions) { vm.library.subscriptions.mapTo(hashSetOf()) { channelId(it.url) ?: canonicalChannelUrl(it.url) } }
    val liveChannelKeys = vm.liveChannelLookupKeys
    val gradient = remember { Brush.verticalGradient(listOf(Color.Black.copy(alpha = .35f), Color.Transparent, Color.Transparent, Color.Black.copy(alpha = .78f))) }
    var comments by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (vm.feeds[route.key]?.items.isNullOrEmpty()) vm.load(route)
    }
    LaunchedEffect(selectedCanon, indexByUrl) {
        if (selectedCanon != null && videos.isNotEmpty()) {
            val targetIdx = indexByUrl[selectedCanon]
            if (targetIdx != null && targetIdx != pager.currentPage && !pager.isScrollInProgress) {
                pager.scrollToPage(targetIdx)
            }
        }
    }
    val activeVideo = videos.getOrNull(pager.settledPage)
    LaunchedEffect(activeVideo?.url) { activeVideo?.let { vm.openVideo(it, false) } }
    LaunchedEffect(pager.settledPage, videos.size, state.hasMore, state.loading, state.error) {
        if (videos.isNotEmpty() && pager.settledPage >= videos.size - 4 && state.hasMore && !state.loading && state.error == null) vm.more(route)
        vm.prefetch(videos.getOrNull(pager.settledPage + 1))
    }
    DisposableEffect(Unit) { onDispose { vm.prefetch(null) } }
    LaunchedEffect(vm.streamInfo, state.loading) { if (!state.loading) vm.appendShortRelated() }
    if (videos.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (state.loading) CircularProgressIndicator(color = Color.White)
            else Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
                if (state.error != null) ErrorState(state.error) { vm.load(route, true) }
                else EmptyState("No Shorts available", "Search for a short video or open a channel's Shorts tab to watch.", Icons.Outlined.Bolt, "Search", { vm.searchOpen = true })
            }
            IconAction("Back", Icons.AutoMirrored.Outlined.ArrowBack, Modifier.align(Alignment.TopStart).statusBarsPadding(), tint = Color.White) { vm.back() }
        }
    } else VerticalPager(pager, Modifier.fillMaxSize().background(Color.Black), beyondViewportPageCount = 1, key = { videos[it].url }) { index ->
        val video = videos[index]
        val active = pager.settledPage == index
        fun togglePlayback() {
            if (active && !vm.streamLoading && vm.streamError == null && playbackError == null) { if (player?.isPlaying == true) player?.pause() else player?.play() }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxHeight().widthIn(max = 540.dp).fillMaxWidth().clickable(onClickLabel = if (playing) "Pause Short" else "Play Short", onClick = ::togglePlayback)) {
            if (active && canonicalVideoUrl(vm.selected?.url.orEmpty()) == canonicalVideoUrl(video.url)) PlayerSurface(vm, Modifier.fillMaxSize(), controls = false)
            else coil.compose.AsyncImage(video.thumbnail, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            Box(Modifier.fillMaxSize().background(gradient))
            if (active && !playing && !vm.streamLoading && vm.streamError == null && playbackError == null) Icon(Icons.Outlined.PlayArrow, null, Modifier.align(Alignment.Center).size(64.dp), tint = Color.White.copy(alpha = .85f))
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth().statusBarsPadding(), horizontalArrangement = Arrangement.SpaceBetween) {
                IconAction("Back", Icons.AutoMirrored.Outlined.ArrowBack, tint = Color.White) { vm.back() }
                Row {
                    IconAction("Search", Icons.Outlined.Search, tint = Color.White) { vm.searchOpen = true }
                    IconAction("Short options", Icons.Outlined.MoreVert, tint = Color.White) { vm.menuVideo = video }
                }
            }
            Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 8.dp, bottom = 116.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val videoId = remember(video.url) { canonicalVideoUrl(video.url) }
                val isLiked = videoId in liked
                val isSaved = videoId in saved
                val likeCount = vm.streamInfo?.takeIf { canonicalVideoUrl(vm.selected?.url.orEmpty()) == videoId }?.likeCount ?: -1
                ShortAction(if (isLiked) "Unlike" else "Like", RivuIcons.Heart,
                    caption = if (likeCount >= 0) compactCount(likeCount) else if (isLiked) "Liked" else "Like",
                    selected = isLiked) { vm.toggleLike(video) }
                ShortAction("Comments", RivuIcons.Comment) { comments = true; vm.loadComments() }
                ShortAction(if (isSaved) "Remove from Watch later" else "Save", RivuIcons.Bookmark, caption = if (isSaved) "Saved" else "Save", selected = isSaved) { vm.toggleSave(video) }
                ShortAction("Share", RivuIcons.Share) { shareVideo(context, video) }
            }
            Column(Modifier.align(Alignment.BottomStart).navigationBarsPadding().fillMaxWidth().padding(start = 14.dp, end = 82.dp, bottom = 52.dp)) {
                Row(Modifier.clickable(enabled = video.authorUrl.isNotBlank()) { vm.openChannel(video.authorUrl, video.author) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Avatar(video.avatar, video.author, size = 28.dp, isLive = isChannelInKeySet(liveChannelKeys, video.authorUrl, video.author))
                    Text(video.author, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    val follows = (channelId(video.authorUrl) ?: canonicalChannelUrl(video.authorUrl)) in subscribed
                    // A channel handle in the initial result may resolve to a subscribed channel ID.
                    // Avoid offering a duplicate subscription while its creator is being resolved.
                    val resolvingCreator = active && vm.streamLoading && !follows
                    if (video.authorUrl.isNotBlank()) Button({ vm.subscribe(Subscription(canonicalChannelUrl(video.authorUrl), video.author, video.avatar)) },
                        enabled = !resolvingCreator,
                        colors = ButtonDefaults.buttonColors(containerColor = if (follows) Color.White.copy(alpha = .2f) else Color.White,
                            contentColor = if (follows) Color.White else Color.Black),
                        contentPadding = PaddingValues(horizontal = 10.dp)) { Text(if (resolvingCreator) "…" else if (follows) "Subscribed" else "Subscribe", fontSize = 12.sp) }
                }
                Text(video.title, Modifier.padding(top = 4.dp), color = Color.White, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (index == videos.lastIndex && state.error != null) TextButton({ vm.retryFeed() }) { Text("Retry loading more Shorts", color = Color.White) }
            }
            Column(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(bottom = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (index > 0) IconAction("Previous Short", Icons.Outlined.KeyboardArrowUp, tint = Color.White) { scope.launch { pager.animateScrollToPage(index - 1) } }
                if (index < videos.lastIndex) IconAction("Next Short", Icons.Outlined.KeyboardArrowDown, tint = Color.White) { scope.launch { pager.animateScrollToPage(index + 1) } }
                else if (state.hasMore) IconAction("Load more Shorts", Icons.Outlined.Refresh, tint = Color.White) { vm.more(route) }
            }
            if (active) ShortTimeline(player, video.url, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
        }
    }
    if (comments) CommentsSheet(vm) { comments = false }
}
@Composable private fun ShortAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, caption: String = label, selected: Boolean = false, action: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = action, modifier = Modifier.size(48.dp)) {
            Icon(icon, label, Modifier.size(30.dp), tint = if (selected) RivuTokens.DarkRed else Color.White)
        }
        Text(caption, color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
    }
}
@Composable private fun ShortTimeline(player: ExoPlayer?, mediaId: String, modifier: Modifier) {
    var position by remember(mediaId) { mutableLongStateOf(0) }
    var duration by remember(mediaId) { mutableLongStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val canonicalId = remember(mediaId) { canonicalVideoUrl(mediaId) }
    LaunchedEffect(player, canonicalId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (canonicalVideoUrl(player?.currentMediaItem?.mediaId.orEmpty()) == canonicalId) {
                    position = player?.currentPosition?.coerceAtLeast(0) ?: 0
                    duration = player?.duration?.coerceAtLeast(0) ?: 0
                }
                delay(250)
            }
        }
    }
    Canvas(modifier.fillMaxWidth().height(48.dp).semantics {
        contentDescription = "Short playback position"
        progressBarRangeInfo = ProgressBarRangeInfo(if (duration > 0) position.toFloat() / duration else 0f, 0f..1f)
        setProgress { value -> if (duration > 0) player?.seekTo((value.coerceIn(0f, 1f) * duration).toLong()); duration > 0 }
    }.pointerInput(player, mediaId) {
        detectTapGestures { offset -> if (duration > 0) player?.seekTo((offset.x / size.width * duration).toLong()) }
    }) {
        val y = size.height - 3.dp.toPx()
        drawLine(Color.White.copy(alpha = .3f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 2.dp.toPx())
        if (duration > 0) drawLine(RivuTokens.Red, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width * (position.toFloat() / duration).coerceIn(0f, 1f), y), 2.dp.toPx())
    }
}
