@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.ui.res.stringResource

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.text.HtmlCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable fun PlayerSurface(vm: RivuViewModel, modifier: Modifier = Modifier, controls: Boolean = true, fit: Boolean = true,
    onControlsVisibilityChanged: (Boolean) -> Unit = {}, captionBottomInset: androidx.compose.ui.unit.Dp = 0.dp,
    transitionFrame: ImageBitmap? = null, onFrameConsumed: () -> Unit = {}, onPlayerView: (PlayerView?) -> Unit = {}) {
    val player by PlaybackService.player.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val error by PlaybackService.playbackError.collectAsStateWithLifecycle()
    val playing by PlaybackService.playing.collectAsStateWithLifecycle()
    val loaded by PlaybackService.nowPlaying.collectAsStateWithLifecycle()
    val firstFrame by PlaybackService.firstFrame.collectAsStateWithLifecycle()
    val captionBottomInsetPx = with(LocalDensity.current) { captionBottomInset.roundToPx() }
    val onVisibility by rememberUpdatedState(onControlsVisibilityChanged)
    val onView by rememberUpdatedState(onPlayerView)
    val consumeFrame by rememberUpdatedState(onFrameConsumed)
    var showingFrame by remember(transitionFrame) { mutableStateOf(transitionFrame != null) }
    DisposableEffect(player, transitionFrame) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { showingFrame = false; consumeFrame() }
        }
        if (transitionFrame != null) player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(transitionFrame) {
        if (transitionFrame != null) {
            kotlinx.coroutines.delay(900)
            showingFrame = false
            consumeFrame()
        }
    }
    val visibilityListener = remember { PlayerView.ControllerVisibilityListener { visibility -> onVisibility(visibility == android.view.View.VISIBLE) } }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val streamCanonical = vm.streamInfo?.url?.let(::canonicalVideoUrl)
        val loadedCanonical = loaded?.url?.let(::canonicalVideoUrl)
        if (player != null && streamCanonical != null && loadedCanonical == streamCanonical) AndroidView(
            factory = { ctx -> (android.view.LayoutInflater.from(ctx).inflate(R.layout.rivu_player_view, android.widget.FrameLayout(ctx), false) as PlayerView).apply {
                useController = controls; setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setKeepContentOnPlayerReset(true)
                setShowSubtitleButton(true); setShowNextButton(false); setShowPreviousButton(false)
                subtitleView?.setPadding(0, 0, 0, captionBottomInsetPx)
                // Keep Media3's audio-track menu available without showing a second settings gear.
                findViewById<android.widget.ImageView>(androidx.media3.ui.R.id.exo_settings)?.apply {
                    setImageResource(R.drawable.ic_player_more)
                    contentDescription = "More playback options"
                }
                resizeMode = if (fit) AspectRatioFrameLayout.RESIZE_MODE_FIT else AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                setControllerVisibilityListener(visibilityListener)
                this.player = player
                onView(this)
                // The controller may start hidden without emitting a visibility change.
                onVisibility(controls && isControllerFullyVisible)
                keepScreenOn = playing
            } },
            update = { it.player = player; it.useController = controls; it.keepScreenOn = playing; it.subtitleView?.setPadding(0, 0, 0, captionBottomInsetPx) },
            onRelease = { onView(null); it.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?); it.player = null }, modifier = Modifier.fillMaxSize())
        if (showingFrame && transitionFrame != null) {
            Image(transitionFrame, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        }
        if ((streamCanonical == null || (!vm.holdingLastFrame && firstFrame?.url != streamCanonical)) && vm.selected?.thumbnail?.isNotBlank() == true) {
            coil.compose.AsyncImage(vm.selected?.thumbnail, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
        }
        if (vm.streamLoading) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)))
            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(36.dp))
        }
        val message = vm.streamError ?: if (vm.streamInfo != null) error else null
        if (message != null) Column(Modifier.fillMaxWidth().background(RivuTokens.Scrim).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = Color.White, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row {
                TextButton(vm::retryVideo) { Text(stringResource(R.string.retry), color = Color.White) }
                TextButton({
                    val url = vm.selected?.url ?: return@TextButton
                    val open = Intent(Intent.ACTION_VIEW, url.toUri())
                    val chooser = Intent.createChooser(open, "Open video with").apply {
                        putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(context, MainActivity::class.java)))
                    }
                    try { context.startActivity(chooser) }
                    catch (_: android.content.ActivityNotFoundException) { vm.notice = "No app is available to open this video." }
                }) { Text(stringResource(R.string.external_action), color = Color.White) }
            }
        }
    }
}
@Composable fun MiniPlayer(vm: RivuViewModel, modifier: Modifier = Modifier, transitionFrame: ImageBitmap? = null, onFrameConsumed: () -> Unit = {}) {
    if (vm.selected == null) return
    val playing by PlaybackService.playing.collectAsStateWithLifecycle()
    Surface(modifier.aspectRatio(16f / 9f), shape = RoundedCornerShape(10.dp), shadowElevation = 8.dp, color = Color.Black) {
        Box(Modifier.fillMaxSize()) {
            PlayerSurface(vm, Modifier.fillMaxSize(), controls = false, transitionFrame = transitionFrame, onFrameConsumed = onFrameConsumed)
            Box(Modifier.fillMaxSize().testTag("expand-mini-player").clickable(onClickLabel = "Open player", onClick = vm::expandPlayer))
            IconButton(onClick = { PlaybackService.player.value?.let { if (it.isPlaying) it.pause() else it.play() } }, modifier = Modifier.align(Alignment.TopStart).size(48.dp)) {
                Icon(if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (playing) "Pause player" else "Play player", Modifier.size(28.dp).background(RivuTokens.Scrim, androidx.compose.foundation.shape.CircleShape).padding(4.dp), tint = Color.White)
            }
            IconButton(onClick = vm::closePlayer, modifier = Modifier.align(Alignment.TopEnd).size(48.dp)) {
                Icon(Icons.Outlined.Close, "Close player", Modifier.size(28.dp).background(RivuTokens.Scrim, androidx.compose.foundation.shape.CircleShape).padding(4.dp), tint = Color.White)
            }
        }
    }
}
@Composable fun WatchScreen(vm: RivuViewModel, activity: MainActivity, modifier: Modifier = Modifier,
    minimizeProgressProvider: () -> Float = { 0f }, minimizeScaleProvider: () -> Float = { 1f }, onMinimize: () -> Unit = vm::minimizePlayer,
    onDragProgress: (Float) -> Unit = {}, onDragFinished: (Boolean) -> Unit = {}, onPlayerView: (PlayerView?) -> Unit = {}) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val fullscreen = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val fullscreenSideInset = with(density) {
        (((containerSize.width.toDp().value - containerSize.height.toDp().value * 16f / 9f) / 2f) - 24f).coerceAtLeast(0f).dp
    }
    var showDescription by remember(vm.selected?.url) { mutableStateOf(false) }
    var showComments by remember(vm.selected?.url) { mutableStateOf(false) }
    var showPlayerSettings by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var unlockPrompt by remember { mutableStateOf(false) }
    var onTheGo by remember { mutableStateOf(false) }
    val player by PlaybackService.player.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val video = vm.selected ?: return
    var controlsVisible by remember(video.url) { mutableStateOf(true) }
    val info = vm.streamInfo
    val related = vm.upNext
    val liveChannelKeys = vm.liveChannelLookupKeys
    val listState = rememberLazyListState()
    LaunchedEffect(video.url) { vm.loadComments() }
    LaunchedEffect(listState, video.url, related.size, vm.upNextHasMore, vm.upNextLoading, vm.upNextError) {
        snapshotFlow { listState.layoutInfo.totalItemsCount to (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) }.collect { (count, index) ->
            if (count > 0 && index >= count - 4 && vm.upNextHasMore && !vm.upNextLoading && vm.upNextError == null) vm.moreUpNext()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            activity.updatePipSourceRect(null)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    DisposableEffect(fullscreen) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    val surfaceColor = MaterialTheme.colorScheme.surface
    LaunchedEffect(locked, unlockPrompt) {
        if (locked && unlockPrompt) { kotlinx.coroutines.delay(3_000); unlockPrompt = false }
    }
    BackHandler {
        when {
            locked -> locked = false
            onTheGo -> onTheGo = false
            fullscreen -> activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            else -> onMinimize()
        }
    }
    Box(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().drawBehind {
        val progress = minimizeProgressProvider()
        drawRect(surfaceColor.copy(alpha = (1f - progress).coerceIn(0f, 1f)))
    }.then(if (!fullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)) {
        Box((if (fullscreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            .onPlaced { coords ->
                val bounds = coords.boundsInWindow()
                if (minimizeProgressProvider() == 0f && bounds.width > 0f && bounds.height > 0f) {
                    activity.updatePipSourceRect(Rect(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt()))
                }
            }
            .graphicsLayer {
                val progress = minimizeProgressProvider()
                if (progress > 0f) {
                    val scale = minimizeScaleProvider().coerceAtLeast(.1f)
                    shape = RoundedCornerShape((10f * progress / scale).dp)
                    clip = true
                }
            }
            .testTag("watch-player").pointerInput(video.url, fullscreen) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var dx = 0f
                var dy = 0f
                var dragging = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    dx += change.position.x - change.previousPosition.x
                    dy += change.position.y - change.previousPosition.y
                    if (!dragging && dy > 16.dp.toPx() && dy > abs(dx) * 1.5f) dragging = true
                    if (dragging) {
                        change.consume()
                        if (!fullscreen) onDragProgress((dy / 360.dp.toPx()).coerceIn(0f, .85f))
                    }
                } while (change.pressed)
                if (dragging) {
                    if (fullscreen) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    else onDragFinished(dy > maxOf(90.dp.toPx(), size.height * .32f))
                }
            }
        }) {
            PlayerSurface(vm, Modifier.fillMaxSize(), controls = false, onPlayerView = onPlayerView,
                captionBottomInset = if (!controlsVisible) 16.dp else if (fullscreen) 88.dp else 40.dp)
            val playing by PlaybackService.playing.collectAsStateWithLifecycle()
            val playbackError by PlaybackService.playbackError.collectAsStateWithLifecycle()
            if (vm.streamError == null && (vm.streamInfo == null || playbackError == null)) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - minimizeProgressProvider() * 7f).coerceIn(0f, 1f) }) {
                    WatchPlayerControls(player, playing, fullscreen, video.url,
                        videoTitle = video.title, videoAuthor = video.author,
                        canGoPrevious = vm.playlistPosition > 0,
                        canGoNext = (vm.playlistPosition >= 0 && vm.playlistPosition + 1 < vm.playlistQueue.size) || related.any { it.kind == ItemKind.VIDEO && !it.short },
                        onPrevious = vm::playPreviousVideo, onNext = vm::playNextVideo,
                        onMinimize = { if (fullscreen) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else onMinimize() },
                        onSettings = { showPlayerSettings = true }, onPictureInPicture = { activity.pictureInPicture() },
                        onFullscreen = { activity.requestedOrientation = if (fullscreen) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE },
                        onVisibility = { controlsVisible = it })
                }
            } else {
                IconAction(if (fullscreen) "Exit fullscreen" else "Minimize video", if (fullscreen) Icons.AutoMirrored.Outlined.ArrowBack else Icons.Outlined.KeyboardArrowDown,
                    Modifier.align(Alignment.TopStart), tint = Color.White) { if (fullscreen) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else onMinimize() }
            }
            if (fullscreen && controlsVisible) {
                val videoId = remember(video.url) { canonicalVideoUrl(video.url) }
                val liked = videoId in vm.likedIdSet
                val saved = videoId in vm.savedIdSet
                Row(Modifier.align(Alignment.BottomStart).padding(start = fullscreenSideInset, bottom = 8.dp)
                    .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = .65f)),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconAction(if (liked) "Unlike video" else "Like video", Icons.Outlined.ThumbUp, tint = if (liked) RivuTokens.Red else Color.White) { vm.toggleLike(video) }
                    IconAction("Open comments", RivuIcons.Comment, tint = Color.White) { showComments = true; vm.loadComments() }
                    IconAction(if (saved) "Remove from Watch later" else "Save to Watch later", RivuIcons.Bookmark, tint = if (saved) RivuTokens.DarkRed else Color.White) { vm.toggleSave(video) }
                    IconAction("Share video", RivuIcons.Share, tint = Color.White) { shareVideo(context, video) }
                    IconAction("More video options", Icons.Outlined.MoreVert, tint = Color.White) { vm.menuVideo = video }
                }
            }
        }
        if (!fullscreen) LazyColumn(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - minimizeProgressProvider() * 16f).coerceIn(0f, 1f) }.testTag("watch-details"), state = listState) {
            item(key = "watch-title", contentType = "watch-title") {
                Column(Modifier.fillMaxWidth().clickable { showDescription = true }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(video.title, Modifier.weight(1f), fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Outlined.KeyboardArrowDown, "Show description", Modifier.padding(start = 8.dp))
                    }
                    Text(metadata(video), Modifier.padding(top = RivuTokens.SpaceSmall), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (vm.playlistPosition >= 0) Text("Playlist · ${vm.playlistPosition + 1} of ${vm.playlistQueue.size}", Modifier.padding(top = 4.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "watch-channel", contentType = "watch-channel") {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 56.dp).clickable(enabled = video.authorUrl.isNotBlank()) {
                        vm.openChannel(video.authorUrl, video.author)
                    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Avatar(video.avatar, video.author, isLive = isChannelInKeySet(liveChannelKeys, video.authorUrl, video.author))
                        Column {
                            Text(video.author, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if ((info?.uploaderSubscriberCount ?: -1) >= 0) Text("${compactCount(info!!.uploaderSubscriberCount)} subscribers", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    val targetChannel = remember(video.authorUrl) { channelId(video.authorUrl) ?: canonicalChannelUrl(video.authorUrl) }
                    val subscribed = targetChannel in vm.subscribedIdSet
                    Button({ vm.subscribe(Subscription(canonicalChannelUrl(video.authorUrl), video.author, video.avatar)) }, enabled = video.authorUrl.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = if (subscribed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.onSurface,
                            contentColor = if (subscribed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surface)) { Text(if (subscribed) stringResource(R.string.subscribed_action) else stringResource(R.string.subscribe_action), fontSize = 13.sp) }
                }
            }
            item(key = "watch-actions", contentType = "watch-actions") {
                val videoId = remember(video.url) { canonicalVideoUrl(video.url) }
                val liked = videoId in vm.likedIdSet
                val saved = videoId in vm.savedIdSet
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionPill(if (liked) stringResource(R.string.liked_local) else if ((info?.likeCount ?: -1) >= 0) compactCount(info!!.likeCount) else stringResource(R.string.like_action), Icons.Outlined.ThumbUp, liked) { vm.toggleLike(video) }
                    ActionPill(stringResource(R.string.share_action), Icons.AutoMirrored.Outlined.Reply) { shareVideo(context, video) }
                    ActionPill(stringResource(R.string.download_action), Icons.Outlined.Download) { vm.prepareDownload(video) }
                    ActionPill(if (saved) stringResource(R.string.saved_action) else stringResource(R.string.save_action), if (saved) Icons.Outlined.Check else Icons.AutoMirrored.Outlined.PlaylistAdd, saved) { vm.toggleSave(video) }
                    ActionPill(stringResource(R.string.playlist_action), Icons.AutoMirrored.Outlined.PlaylistAdd) { vm.playlistVideo = video }
                }
            }
            item(key = "watch-comments", contentType = "watch-comments") {
                Column(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable { showComments = true; vm.loadComments() }.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.comments_action), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp); Icon(Icons.Outlined.UnfoldMore, null, Modifier.size(20.dp)) }
                    val preview = vm.comments.items.firstOrNull()
                    if (preview != null) Row(Modifier.padding(top = RivuTokens.SpaceSmall), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(preview.avatar, preview.author, size = 24.dp)
                        Text(remember(preview.text) { HtmlCompat.fromHtml(preview.text, HtmlCompat.FROM_HTML_MODE_LEGACY).toString() },
                            maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 18.sp)
                    } else Text(if (vm.comments.loading) "Loading comments…" else "See what people are saying",
                        Modifier.padding(top = RivuTokens.SpaceSmall), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "up-next-header", contentType = "section-header") { HorizontalDivider(); Text(stringResource(R.string.up_next), Modifier.padding(16.dp), fontWeight = FontWeight.SemiBold) }
            items(related, key = { it.url }, contentType = { it.kind }) { item ->
                VideoCard(
                    item,
                    { vm.open(item) },
                    { vm.openChannel(item.authorUrl, item.author) },
                    { vm.menuVideo = item },
                    sharperThumbnail = true,
                    isChannelLive = isChannelInKeySet(liveChannelKeys, item.authorUrl, item.author),
                )
            }
            if (vm.upNextLoading) item(key = "up-next-loading", contentType = "loading") { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
            else if (vm.upNextError != null) item(key = "up-next-error", contentType = "action") { TextButton(onClick = { vm.moreUpNext(retry = true) }, modifier = Modifier.fillMaxWidth()) { Text("Retry loading suggestions") } }
            else if (vm.upNextHasMore) item(key = "up-next-more", contentType = "action") { TextButton(onClick = { vm.moreUpNext() }, modifier = Modifier.fillMaxWidth()) { Text("Load more suggestions") } }
            else if (related.isEmpty() && !vm.streamLoading) item(key = "up-next-empty", contentType = "empty") { Text("No related videos are available for this video.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    if (onTheGo) OnTheGoScreen(video, player, vm::playNextVideo) { onTheGo = false }
    if (locked) {
        Box(Modifier.fillMaxSize().clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = null,
            onClickLabel = "Show unlock control",
        ) { unlockPrompt = true }, contentAlignment = Alignment.Center) {
            if (unlockPrompt) Button(onClick = { locked = false; unlockPrompt = false }) {
                Icon(RivuIcons.Lock, null); Spacer(Modifier.width(8.dp)); Text("Tap to unlock")
            }
        }
    }
    }
    if (showComments) CommentsSheet(vm) { showComments = false }
    if (showPlayerSettings) {
        val sources = remember(info) { info?.let(::PlaybackSources) }
        PlayerSettingsSheet(vm.quality, vm.qualityMode, sources?.qualities.orEmpty(), player, vm::chooseQuality,
            dismiss = { showPlayerSettings = false }, audioChoices = sources?.audioChoices.orEmpty(),
            selectedAudioId = vm.audioTrackId, onAudio = vm::chooseAudioTrack,
            onLock = { locked = true; unlockPrompt = true }, onTheGo = { onTheGo = true })
    }
    if (showDescription) ContentSheet("Description", { showDescription = false }) {
        Text(video.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if ((info?.likeCount ?: -1) >= 0) DescriptionStat(compactCount(info!!.likeCount), "Likes")
            if (video.views >= 0) DescriptionStat(compactCount(video.views), "Views")
            if (video.uploaded.isNotBlank()) DescriptionStat(displayUploadDate(video.uploaded), "Published")
        }
        val description = remember(info) { HtmlCompat.fromHtml(info?.description?.content.orEmpty(), HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim().ifBlank { "No description is available." } }
        Text(description, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(14.dp), style = MaterialTheme.typography.bodyMedium)
        if (video.author.isNotBlank()) Row(Modifier.fillMaxWidth().padding(top = 20.dp).clickable(enabled = video.authorUrl.isNotBlank()) {
            showDescription = false; vm.openChannel(video.authorUrl, video.author)
        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(video.avatar, video.author, size = 44.dp, isLive = isChannelInKeySet(liveChannelKeys, video.authorUrl, video.author))
            Column(Modifier.weight(1f)) {
                Text(video.author, fontWeight = FontWeight.SemiBold)
                if ((info?.uploaderSubscriberCount ?: -1) >= 0) Text("${compactCount(info!!.uploaderSubscriberCount)} subscribers", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
        }
    }
}
@Composable private fun DescriptionStat(value: String, label: String) {
    Column { Text(value, fontWeight = FontWeight.Bold, fontSize = 14.sp); Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
@Composable fun ActionPill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean = false, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = RivuTokens.SpaceMedium),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceVariant,
            contentColor = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface)) {
        Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(label, fontSize = 13.sp)
    }
}
fun shareVideo(context: android.content.Context, video: Video) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${video.title}\n${video.url}"), "Share video"))
}
