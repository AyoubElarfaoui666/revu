@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package org.rivu.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.min

internal data class PreviewNetwork(val connected: Boolean, val metered: Boolean)
internal fun previewAllowed(mode: FeedPreviewMode, network: PreviewNetwork): Boolean =
    network.connected && when (mode) {
        FeedPreviewMode.OFF -> false
        FeedPreviewMode.UNMETERED -> !network.metered
        FeedPreviewMode.ALWAYS -> true
    }

internal data class PreviewViewportItem(val url: String, val offset: Int, val size: Int)

/** Choose at most one sufficiently visible feed row, including rows taller than the viewport. */
internal fun visiblePreview(items: List<PreviewViewportItem>, start: Int, end: Int): String? {
    val viewportSize = (end - start).coerceAtLeast(0)
    if (viewportSize == 0) return null
    return items.mapNotNull { item ->
        if (item.size <= 0) return@mapNotNull null
        val visible = (min(item.offset + item.size, end) - maxOf(item.offset, start)).coerceAtLeast(0)
        val reference = min(item.size, viewportSize)
        if (visible < reference * .65f) null else item.url to visible.toFloat() / reference
    }.maxByOrNull { it.second }?.first
}

private fun currentNetwork(manager: ConnectivityManager): PreviewNetwork = runCatching {
    val network = manager.activeNetwork
    val capabilities = network?.let(manager::getNetworkCapabilities)
    PreviewNetwork(capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true, manager.isActiveNetworkMetered)
}.getOrDefault(PreviewNetwork(false, true))

/** Re-check when the default network changes, so a preview stops before using mobile data. */
@Composable internal fun rememberFeedPreviewAllowed(mode: FeedPreviewMode): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    var network by remember(manager) { mutableStateOf(currentNetwork(manager)) }
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ -> resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(manager) {
        val handler = Handler(Looper.getMainLooper())
        var active = true
        fun refresh() { handler.post { if (active) network = currentNetwork(manager) } }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = refresh()
            override fun onLost(network: Network) = refresh()
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
        }
        val registered = runCatching { manager.registerDefaultNetworkCallback(callback); true }.getOrDefault(false)
        if (!registered) network = PreviewNetwork(false, true)
        onDispose {
            active = false
            if (registered) runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }
    return resumed && previewAllowed(mode, network)
}

private class PreviewPlayer(context: Context, private val firstFrame: () -> Unit) : Player.Listener {
    private val http = DefaultHttpDataSource.Factory()
        .setUserAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
        .setDefaultRequestProperties(mapOf("Referer" to "https://www.youtube.com/"))
        .setConnectTimeoutMs(10_000)
        .setReadTimeoutMs(10_000)
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
        .build().apply {
            volume = 0f
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            addListener(this@PreviewPlayer)
        }
    private var remaining: Iterator<PlaybackSource> = emptyList<PlaybackSource>().iterator()
    fun play(sources: List<PlaybackSource>) { remaining = sources.iterator(); next() }
    private fun next() {
        while (remaining.hasNext()) {
            val track = remaining.next().primary
            try {
                player.setMediaItem(MediaItem.Builder().setUri(track.url).setMimeType(track.mime).build())
                player.prepare()
                player.playWhenReady = true
                return
            } catch (_: IllegalArgumentException) { /* Try another available delivery path. */ }
        }
        player.stop()
    }
    override fun onRenderedFirstFrame() = firstFrame()
    override fun onPlayerError(error: PlaybackException) = next()
    fun release() { player.removeListener(this); player.release() }
}

/** A single, muted, short-lived preview; never writes history or starts the playback service. */
@Composable internal fun FeedPreview(video: Video, repository: ExtractorRepository) {
    var finished by remember(video.url) { mutableStateOf(false) }
    if (finished) return
    val context = LocalContext.current
    var rendered by remember(video.url) { mutableStateOf(false) }
    var progress by remember(video.url) { mutableFloatStateOf(0f) }
    val controller = remember(context, video.url) { PreviewPlayer(context) { rendered = true } }
    DisposableEffect(controller) { onDispose { controller.release() } }
    LaunchedEffect(controller, video.url) {
        try {
            val info = repository.stream(video.url, priority = false)
            controller.play(PlaybackSources(info).candidates("360p"))
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep the thumbnail when a preview is unavailable. */ }
    }
    LaunchedEffect(rendered) {
        if (rendered) {
            val started = android.os.SystemClock.elapsedRealtime()
            while (android.os.SystemClock.elapsedRealtime() - started < 30_000) {
                val duration = controller.player.duration
                progress = if (duration > 0) (controller.player.currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
                delay(500)
            }
            finished = true
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { ctx -> TextureView(ctx).also { controller.player.setVideoTextureView(it) } },
            onRelease = { runCatching { controller.player.clearVideoTextureView(it) } }, modifier = Modifier.fillMaxSize())
        if (!rendered) VideoThumbnail(video)
        if (rendered) {
            Icon(RivuIcons.Muted, "Muted preview", Modifier.align(Alignment.TopEnd).padding(8.dp).size(32.dp)
                .clip(CircleShape).background(Color.Black.copy(alpha = .65f)).padding(6.dp), tint = Color.White)
            Canvas(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp)) {
                drawRect(Color.White.copy(alpha = .4f))
                drawRect(RivuTokens.Red, size = androidx.compose.ui.geometry.Size(size.width * progress, size.height))
            }
        }
    }
}
