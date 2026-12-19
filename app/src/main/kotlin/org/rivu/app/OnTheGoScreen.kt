@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import java.util.Locale

/** A listening-first view using the existing media session and system lock-screen controls. */
@Composable
internal fun OnTheGoScreen(video: Video, player: Player?, onNext: () -> Unit, onClose: () -> Unit) {
    val playing by PlaybackService.playing.collectAsStateWithLifecycle()
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var speed by remember(player) { mutableFloatStateOf(player?.playbackParameters?.speed ?: 1f) }
    DisposableEffect(player) {
        val wasDisabled = player?.trackSelectionParameters?.disabledTrackTypes?.contains(C.TRACK_TYPE_VIDEO) == true
        player?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build() }
        onDispose {
            player?.let { it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, wasDisabled).build() }
        }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player?.currentPosition?.coerceAtLeast(0) ?: 0L
            duration = (player?.duration ?: 0L).coerceAtLeast(0)
            speed = player?.playbackParameters?.speed ?: 1f
            delay(500)
        }
    }
    fun time(ms: Long): String {
        val sec = ms / 1000
        return if (sec >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60)
        else String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
    }
    fun seek(delta: Long) {
        if (player?.isCurrentMediaItemSeekable == true) {
            val max = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
            player.seekTo((player.currentPosition + delta).coerceIn(0L, max))
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).statusBarsPadding().navigationBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconAction("Back to video", Icons.AutoMirrored.Outlined.ArrowBack, onClick = onClose)
            Text("On-the-go", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth(.85f).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) { VideoThumbnail(video) }
        Text(video.title, Modifier.fillMaxWidth().padding(top = 24.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(video.author, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text("Audio-only playback", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Slider(value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
            onValueChange = { if (player?.isCurrentMediaItemSeekable == true) player.seekTo((it * duration).toLong()) },
            enabled = player?.isCurrentMediaItemSeekable == true && duration > 0, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Playback position" })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(time(position), style = MaterialTheme.typography.bodySmall)
            Text(time(duration), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { seek(-10_000) }, enabled = player?.isCurrentMediaItemSeekable == true, modifier = Modifier.size(64.dp).semantics { contentDescription = "Rewind 10 seconds" }) { Text("−10", style = MaterialTheme.typography.titleLarge) }
            FilledIconButton(onClick = { player?.let { if (it.isPlaying) it.pause() else it.play() } }, enabled = player != null, modifier = Modifier.size(72.dp)) {
                Icon(if (playing) Icons.Outlined.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(36.dp))
            }
            TextButton(onClick = { seek(10_000) }, enabled = player?.isCurrentMediaItemSeekable == true, modifier = Modifier.size(64.dp).semantics { contentDescription = "Forward 10 seconds" }) { Text("+10", style = MaterialTheme.typography.titleLarge) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = {
                val speeds = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)
                player?.setPlaybackSpeed(speeds.firstOrNull { it > speed + .01f } ?: speeds.first())
            }, enabled = player != null) { Text("Speed · ${speed}×") }
            TextButton(onClick = onNext) { Text("Next video") }
        }
        Spacer(Modifier.weight(1f))
        OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Back to video") }
    }
}
