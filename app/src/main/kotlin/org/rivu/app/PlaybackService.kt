@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.content.Context
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.*
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.PreloadManagerListener
import androidx.media3.exoplayer.source.preload.PreloadException
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.flow.MutableStateFlow
import android.os.Handler
import android.os.Looper
import org.schabi.newpipe.extractor.stream.StreamInfo

data class PlaybackTiming(val url: String, val millis: Long, val prepared: Boolean)
data class PlaybackRequest(val info: StreamInfo, val position: Long, val quality: String = "Auto", val short: Boolean = false, val playWhenReady: Boolean = true)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var activeRequest: PlaybackRequest? = null
    private var remaining: Iterator<PlaybackSource> = emptyList<PlaybackSource>().iterator()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var usedPrepared = false
    private var liveEdgeRecoveries = 0
    private lateinit var exo: ExoPlayer
    private lateinit var preloadManager: DefaultPreloadManager
    private data class WarmSource(val item: MediaItem, val created: Long)
    private val warmSources = linkedMapOf<String, WarmSource>()
    private lateinit var mediaSources: DefaultMediaSourceFactory
    override fun onCreate() {
        super.onCreate()
        // Android's foreground-service deadline starts before extraction/decoder setup.
        // Publish immediately; Media3 replaces this with its transport notification.
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("rivu_playback", "Playback", NotificationManager.IMPORTANCE_LOW))
        val launch = android.app.PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val preparing = NotificationCompat.Builder(this, "rivu_playback")
            .setSmallIcon(R.drawable.ic_launcher_foreground).setContentTitle("Revu")
            .setContentText("Preparing playback…").setContentIntent(launch)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT).setOngoing(true).setOnlyAlertOnce(true).build()
        ServiceCompat.startForeground(this, 1001, preparing, if (android.os.Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        val http = DefaultHttpDataSource.Factory().setUserAgent("Mozilla/5.0")
            .setDefaultRequestProperties(mapOf("Referer" to "https://www.youtube.com/"))
        mediaSources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http))
        val preloads = DefaultPreloadManager.Builder(this) { ranking: Int ->
            if (ranking == 1) DefaultPreloadManager.Status(DefaultPreloadManager.Status.STAGE_LOADED_FOR_DURATION_MS, 1500) else null
        }.setMediaSourceFactory(mediaSources)
        preloadManager = preloads.build().apply {
            addListener(object : PreloadManagerListener {
                override fun onCompleted(mediaItem: MediaItem) { preloadReady.value = mediaItem.mediaId }
                override fun onError(exception: PreloadException) { removeWarm(exception.mediaItem.mediaId) }
            })
        }
        exo = preloads.buildExoPlayer(ExoPlayer.Builder(this).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)).apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing.value = isPlaying
                    if (isPlaying) { liveEdgeRecoveries = 0; warmCandidate?.let(::warmNext) }
                }
                override fun onRenderedFirstFrame() {
                    if (firstFrame.value?.url != currentMediaItem?.mediaId) {
                        val timing = PlaybackTiming(currentMediaItem?.mediaId.orEmpty(), if (requestedAt > 0) SystemClock.elapsedRealtime() - requestedAt else 0, usedPrepared)
                        firstFrame.value = timing
                        android.util.Log.i("RivuPlayback", "First frame: ${timing.millis}ms; prepared=${timing.prepared}")
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    val request = activeRequest ?: return
                    val position = currentPosition.coerceAtLeast(0)
                    val resume = playWhenReady
                    val httpStatus = generateSequence<Throwable>(error) { it.cause }
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                    val recoverable = httpStatus !in setOf(401, 429) && error.errorCode in 2000..4999 &&
                        error.errorCode != PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                    mainHandler.post {
                        if (activeRequest !== request) return@post
                        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && liveEdgeRecoveries < 1) {
                            liveEdgeRecoveries++
                            exo.seekToDefaultPosition()
                            exo.prepare()
                            exo.playWhenReady = resume
                        } else if (recoverable && remaining.hasNext()) {
                            usedPrepared = false
                            startNext(request, position, resume)
                        } else {
                            playbackError.value = when (httpStatus) {
                                401, 403 -> "The media server refused playback (HTTP $httpStatus). Retry for fresh streams, or open the video externally."
                                429 -> "The media server is limiting requests. Try again later."
                                else -> "Playback stopped (${error.errorCodeName}). Tap Retry to request fresh streams."
                            }
                        }
                    }
                }
                override fun onPlaybackStateChanged(playbackState: Int) { ended.value = playbackState == Player.STATE_ENDED }
            })
        }
        val activity = android.app.PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, exo).setSessionActivity(activity).build()
        // The in-process UI uses ExoPlayer directly, so no controller bind calls
        // onGetSession. Register explicitly for Media3 notification/lifecycle management.
        addSession(session!!)
        instance = this
        player.value = exo
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        pending?.let { request ->
            pending = null
            runCatching {
                playbackError.value = null
                nowPlaying.value = request.info
                nowShort.value = request.short
                exo.repeatMode = if (request.short) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                activeRequest = request
                liveEdgeRecoveries = 0
                remaining = PlaybackSources(request.info).candidates(request.quality).iterator()
                val warm = warmSources[request.info.url]?.takeIf {
                    request.quality == "Auto" && SystemClock.elapsedRealtime() - it.created < 120_000
                }
                val prepared = warm?.let { preloadManager.getMediaSource(it.item) }
                usedPrepared = prepared != null
                startNext(request, request.position, request.playWhenReady, prepared)
            }.onFailure { playbackError.value = "Couldn’t prepare this video. Tap Retry to request fresh streams." }
        }
        return START_NOT_STICKY
    }
    private fun startNext(request: PlaybackRequest, position: Long, resume: Boolean, prepared: MediaSource? = null) {
        var warm = prepared
        while (remaining.hasNext()) {
            val candidate = remaining.next()
            try {
                val source = warm ?: source(request.info, candidate)
                if (position == 0L) exo.setMediaSource(source) else exo.setMediaSource(source, position)
                exo.prepare()
                exo.playWhenReady = resume
                return
            } catch (_: IllegalArgumentException) {
                warm = null
                usedPrepared = false
            }
        }
        playbackError.value = "No playable stream is available for this video. Tap Retry to refresh it."
    }
    private fun warmNext(info: StreamInfo) {
        if (info.url == nowPlaying.value?.url || warmSources.containsKey(info.url)) return
        // One next item, only on unmetered connections, after foreground playback is ready.
        if (getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) return
        val current = nowPlaying.value?.url
        warmSources.keys.filter { it != current }.toList().forEach(::removeWarm)
        runCatching {
            val plan = PlaybackSources(info).candidates("Auto").firstOrNull() ?: return
            val candidate = source(info, plan)
            preloadManager.add(candidate, 1)
            warmSources[info.url] = WarmSource(candidate.mediaItem, SystemClock.elapsedRealtime())
            preloadManager.setCurrentPlayingIndex(0)
            preloadManager.invalidate()
        }.onFailure { removeWarm(info.url) }
    }
    private fun removeWarm(url: String) {
        warmSources.remove(url)?.let { preloadManager.remove(it.item) }
        if (preloadReady.value == url) preloadReady.value = null
    }
    private fun source(info: StreamInfo, candidate: PlaybackSource): MediaSource {
        val factory = mediaSources
        val subtitles = info.subtitles.filter { it.isUrl }.map {
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(it.content))
                .setMimeType(it.format?.mimeType ?: MimeTypes.TEXT_VTT).setLanguage(it.languageTag).setLabel(it.displayLanguageName).build()
        }
        val meta = MediaMetadata.Builder().setTitle(info.name).setArtist(info.uploaderName)
            .setArtworkUri(ExtractorRepository.image(info.thumbnails).takeIf { it.isNotBlank() }?.let(Uri::parse)).build()
        fun item(url: String, mime: String? = null) = MediaItem.Builder().setUri(url).setMediaId(info.url).setMimeType(mime)
            .setMediaMetadata(meta).setSubtitleConfigurations(subtitles).build()
        val primary = factory.createMediaSource(item(candidate.primary.url, candidate.primary.mime))
        val audio = candidate.audio ?: return primary
        val audioItem = MediaItem.Builder().setUri(audio.url).setMimeType(audio.mime).build()
        return MergingMediaSource(true, primary, factory.createMediaSource(audioItem))
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onDestroy() {
        activeRequest = null
        mainHandler.removeCallbacksAndMessages(null)
        instance = null
        warmCandidate = null
        preloadReady.value = null
        preloadManager.release()
        playing.value = false
        ended.value = false
        player.value = null
        nowPlaying.value = null
        nowShort.value = false
        session?.release(); exo.release()
        super.onDestroy()
    }
    companion object {
        val player = MutableStateFlow<ExoPlayer?>(null)
        val nowPlaying = MutableStateFlow<StreamInfo?>(null)
        val nowShort = MutableStateFlow(false)
        val playbackError = MutableStateFlow<String?>(null)
        val ended = MutableStateFlow(false)
        val playing = MutableStateFlow(false)
        val preloadReady = MutableStateFlow<String?>(null)
        val firstFrame = MutableStateFlow<PlaybackTiming?>(null)
        private var requestedAt = 0L
        fun cancelRequest() {
            pending = null
            instance?.activeRequest = null
            warmCandidate = null
        }
        fun markRequest() {
            cancelRequest()
            requestedAt = SystemClock.elapsedRealtime()
            firstFrame.value = null
            playbackError.value = null
            ended.value = false
        }
        private var instance: PlaybackService? = null
        private var warmCandidate: StreamInfo? = null
        private var pending: PlaybackRequest? = null
        fun preload(context: Context, info: StreamInfo) {
            warmCandidate = info
            instance?.takeIf { it.exo.isPlaying }?.warmNext(info)
        }
        fun dropPreload(url: String) { instance?.removeWarm(url) }
        fun play(context: Context, info: StreamInfo, position: Long = 0, quality: String = "Auto", short: Boolean = info.isShortFormContent, playWhenReady: Boolean = true) {
            pending = PlaybackRequest(info, position, quality, short, playWhenReady)
            ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
        }
    }
}
