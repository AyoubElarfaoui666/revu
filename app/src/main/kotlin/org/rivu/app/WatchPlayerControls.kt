@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
private fun VideoControlIcon(icon: ImageVector, label: String?, size: Dp, tint: Color = Color.White) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.fillMaxSize().offset(x = 1.dp, y = 1.dp), tint = Color.Black.copy(alpha = .75f * tint.alpha))
        Icon(icon, label, Modifier.fillMaxSize(), tint = tint)
    }
}

@Composable
private fun VideoControlAction(label: String, icon: ImageVector, onClick: () -> Unit) {
    IconButton(onClick = onClick) { VideoControlIcon(icon, label, 24.dp) }
}

/** Controls are overlaid on the picture, so the video never loses space to a separate toolbar. */
@Composable
fun WatchPlayerControls(
    player: Player?, playing: Boolean, fullscreen: Boolean, videoId: String,
    videoTitle: String, videoAuthor: String, canGoPrevious: Boolean, canGoNext: Boolean,
    onPrevious: () -> Unit, onNext: () -> Unit,
    onMinimize: () -> Unit, onSettings: () -> Unit, onPictureInPicture: () -> Unit,
    onFullscreen: () -> Unit, onVisibility: (Boolean) -> Unit,
) {
    var visible by remember(videoId) { mutableStateOf(true) }
    var interaction by remember(videoId) { mutableIntStateOf(0) }
    var captionsAvailable by remember(player) { mutableStateOf(false) }
    var captionsEnabled by remember(player) { mutableStateOf(false) }
    var seekable by remember(videoId) { mutableStateOf(false) }
    fun interact() { visible = true; interaction++ }
    fun refreshTrackState() {
        captionsAvailable = player?.currentTracks?.isTypeSupported(C.TRACK_TYPE_TEXT) == true
        captionsEnabled = player?.currentTracks?.isTypeSelected(C.TRACK_TYPE_TEXT) == true
        val dur = (player?.duration ?: 0L).coerceAtLeast(0L)
        seekable = player?.isCurrentMediaItemSeekable == true && dur > 0L
    }
    DisposableEffect(player, videoId) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { refreshTrackState() }
        }
        player?.addListener(listener)
        refreshTrackState()
        onDispose { player?.removeListener(listener) }
    }
    val onVisibilityLatest by rememberUpdatedState(onVisibility)
    LaunchedEffect(visible, interaction) {
        onVisibilityLatest(visible)
        if (visible) { delay(4_000); visible = false }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sideInset = if (fullscreen) ((maxWidth - maxHeight * (16f / 9f)) / 2 - 24.dp).coerceAtLeast(0.dp) else 0.dp
        fun seekBy(delta: Long) {
            val p = player ?: return
            val dur = p.duration.coerceAtLeast(0L)
            if (p.isCurrentMediaItemSeekable && dur > 0L) {
                p.seekTo((p.currentPosition + delta).coerceIn(0L, dur))
                interact()
            }
        }
        Box(Modifier.fillMaxSize().semantics {
            onClick(label = if (visible) "Hide player controls" else "Show player controls") { visible = !visible; interaction++; true }
            if (seekable) customActions = listOf(
                CustomAccessibilityAction("Rewind 10 seconds") { seekBy(-10_000); true },
                CustomAccessibilityAction("Forward 10 seconds") { seekBy(10_000); true },
            )
        }.pointerInput(player, seekable) {
            detectTapGestures(onTap = { visible = !visible; interaction++ }, onDoubleTap = { seekBy(if (it.x < size.width / 2) -10_000 else 10_000) })
        }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if ((event.type == PointerEventType.Enter || event.type == PointerEventType.Move) &&
                        event.changes.any { it.type == PointerType.Mouse || it.type == PointerType.Stylus }) interact()
                }
            }
        })
        if (visible) {
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter)
                .padding(horizontal = sideInset),
                verticalAlignment = Alignment.CenterVertically) {
                VideoControlAction(if (fullscreen) "Exit fullscreen" else "Minimize video", Icons.Outlined.KeyboardArrowDown, onClick = onMinimize)
                if (fullscreen) Column(Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)) {
                    Text(videoTitle, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black, androidx.compose.ui.geometry.Offset(1f, 1f), 3f)))
                    if (videoAuthor.isNotBlank()) Text(videoAuthor, color = Color.White.copy(alpha = .8f), fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black, androidx.compose.ui.geometry.Offset(1f, 1f), 3f)))
                } else Spacer(Modifier.weight(1f))
                VideoControlAction("Picture in picture", Icons.Outlined.PictureInPictureAlt) { interact(); onPictureInPicture() }
                IconButton(onClick = {
                    interact()
                    player?.let { setCaptionsEnabled(it, !captionsEnabled) }
                }, enabled = captionsAvailable) {
                    VideoControlIcon(if (captionsEnabled && captionsAvailable) RivuIcons.CaptionsOn else RivuIcons.CaptionsOff,
                        if (!captionsAvailable) "Captions unavailable" else if (captionsEnabled) "Turn captions off" else "Turn captions on",
                        24.dp, tint = Color.White.copy(alpha = if (captionsAvailable) 1f else .5f))
                }
                VideoControlAction("Player settings", Icons.Outlined.Settings) { interact(); onSettings() }
            }
            Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                IconButton(onClick = { interact(); onPrevious() }, enabled = canGoPrevious, modifier = Modifier.size(48.dp).background(Color.Black.copy(alpha = .25f), CircleShape)) {
                    VideoControlIcon(RivuIcons.Previous, "Previous video", 28.dp, tint = Color.White.copy(alpha = if (canGoPrevious) 1f else .4f))
                }
                IconButton(onClick = { interact(); player?.let { if (it.isPlaying) it.pause() else it.play() } }, enabled = player != null, modifier = Modifier.size(56.dp).background(Color.Black.copy(alpha = .25f), CircleShape)) {
                    VideoControlIcon(if (playing) Icons.Outlined.Pause else Icons.Filled.PlayArrow, if (playing) "Pause video" else "Play video", 38.dp)
                }
                IconButton(onClick = { interact(); onNext() }, enabled = canGoNext, modifier = Modifier.size(48.dp).background(Color.Black.copy(alpha = .25f), CircleShape)) {
                    VideoControlIcon(RivuIcons.Next, "Next video", 28.dp, tint = Color.White.copy(alpha = if (canGoNext) 1f else .4f))
                }
            }
        }
        // Isolate 250ms playback polling into a dedicated leaf so button overlays don't recompose 4x/sec.
        WatchProgressOverlay(
            player = player,
            videoId = videoId,
            visible = visible,
            fullscreen = fullscreen,
            sideInset = sideInset,
            onInteract = ::interact,
            onFullscreen = onFullscreen,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun WatchProgressOverlay(
    player: Player?,
    videoId: String,
    visible: Boolean,
    fullscreen: Boolean,
    sideInset: Dp,
    onInteract: () -> Unit,
    onFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var position by remember(videoId) { mutableLongStateOf(0L) }
    var duration by remember(videoId) { mutableLongStateOf(0L) }
    var seekable by remember(videoId) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(player, videoId, lifecycle, visible) {
        if (visible) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                duration = (player?.duration ?: 0L).coerceAtLeast(0L)
                seekable = player?.isCurrentMediaItemSeekable == true && duration > 0L
                delay(250)
            }
        }
    }
    val progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    fun seek(fraction: Float) {
        if (seekable) {
            position = (fraction.coerceIn(0f, 1f) * duration).toLong()
            player?.seekTo(position)
            onInteract()
        }
    }
    Box(modifier.fillMaxWidth()) {
        if (visible) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = sideInset, end = sideInset, bottom = if (fullscreen) 72.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (duration > 0) "${playerTime(position)} / ${playerTime(duration)}" else if (player?.isCurrentMediaItemLive == true) "LIVE" else playerTime(position),
                    Modifier.weight(1f).padding(start = 12.dp), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black, androidx.compose.ui.geometry.Offset(1f, 1f), 3f)))
                VideoControlAction(if (fullscreen) "Exit fullscreen" else "Fullscreen", if (fullscreen) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen) { onInteract(); onFullscreen() }
            }
        }
        if (visible) Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = sideInset, vertical = 0.dp)
            .padding(bottom = if (fullscreen && visible) 64.dp else 0.dp).height(if (visible) 24.dp else 8.dp)
            .semantics {
                contentDescription = "Video playback position"
                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                setProgress { value -> if (seekable) { seek(value); true } else false }
            }.pointerInput(player, duration, seekable) {
                detectTapGestures { seek(it.x / size.width) }
            }.pointerInput(player, duration, seekable) {
                detectDragGestures { change, _ -> change.consume(); seek(change.position.x / size.width) }
            }) {
            val y = size.height - 2.dp.toPx()
            if (visible) drawLine(Color.White.copy(alpha = .4f), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), 2.dp.toPx())
            drawLine(RivuTokens.Red, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width * progress, y), 2.dp.toPx())
            if (visible && seekable) drawCircle(RivuTokens.Red, 5.dp.toPx(), androidx.compose.ui.geometry.Offset(size.width * progress, y))
        }
    }
}

private fun playerTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
