package org.rivu.app

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private val sharedYoutubeRegex = Regex("(?:https?://)?(?:www\\.|m\\.|music\\.)?(?:youtube\\.com|youtu\\.be)/[^\\s]+", RegexOption.IGNORE_CASE)

internal fun extractYoutubeLink(raw: String): String? {
    val matched = sharedYoutubeRegex.find(raw.trim())?.value
        ?.trimEnd('.', ',', ';', '!', '?', ')', ']', '>', '"', '\'')
        ?: return null
    return when {
        matched.startsWith("https://", ignoreCase = true) -> "https://" + matched.substring(8)
        matched.startsWith("http://", ignoreCase = true) -> "https://" + matched.substring(7)
        else -> "https://$matched"
    }
}

class MainActivity : ComponentActivity() {
    private val model: RivuViewModel by viewModels()
    var inPip by mutableStateOf(false); private set
    private var pipEnabled = false
    private var pipSourceRect: Rect? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent {
            ReportDrawnWhen { model.libraryReady }
            RivuTheme(model.library.theme) {
                val light = androidx.compose.material3.MaterialTheme.colorScheme.surface != RivuTokens.Night
                val lightStatusIconsBackground = light && model.route.kind != RouteKind.SHORTS
                val player by PlaybackService.player.collectAsStateWithLifecycle()
                val canEnterPip = player != null && model.selected != null && model.selected?.short == false
                LaunchedEffect(canEnterPip) { updateAutomaticPictureInPicture(canEnterPip) }
                SideEffect {
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = lightStatusIconsBackground
                        isAppearanceLightNavigationBars = light && model.route.kind != RouteKind.SHORTS
                    }
                }
                RivuApp(model, this)
            }
        }
        if (savedInstanceState == null) receive(intent)
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) model.semantic.trim()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); receive(intent) }
    private fun receive(intent: Intent?) {
        val url = if (intent?.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT) else intent?.dataString
        if (!url.isNullOrBlank()) {
            val link = extractYoutubeLink(url)
            if (link != null) model.openLinkWhenReady(link) else model.notice = "Open a YouTube video, channel, or playlist link."
        }
    }
    fun updatePipSourceRect(rect: Rect?) {
        if (pipSourceRect == rect) return
        pipSourceRect = rect
        if (pipEnabled) updateAutomaticPictureInPicture(true)
    }
    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        pipSourceRect?.takeIf { !it.isEmpty }?.let { rect -> builder.setSourceRectHint(rect) }
        if (Build.VERSION.SDK_INT >= 31) {
            if (autoEnter) builder.setAutoEnterEnabled(true) else builder.setAutoEnterEnabled(false)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }
    fun pictureInPicture() {
        if (packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            val entered = runCatching { enterPictureInPictureMode(buildPipParams(pipEnabled)) }.getOrDefault(false)
            if (!entered) model.notice = "Allow picture-in-picture for Rivu in Android settings."
        } else model.notice = "Picture-in-picture isn’t available on this device."
    }
    private fun updateAutomaticPictureInPicture(enabled: Boolean) {
        pipEnabled = enabled
        if (Build.VERSION.SDK_INT >= 31 && packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            runCatching { setPictureInPictureParams(buildPipParams(enabled)) }
        }
    }
    @Deprecated("Used for picture-in-picture on Android 8–11")
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && model.selected?.short == false && PlaybackService.player.value != null) pictureInPicture()
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig); inPip = isInPictureInPictureMode
    }
    private var resumeShort = false
    override fun onStart() {
        super.onStart()
        model.discovery.foregroundBrowsing = true
        model.discovery.recordUserActivity()
        model.recheck()
        model.refreshSubscribedLiveStatus(force = false)
        if (resumeShort && model.selected?.short == true && model.route.kind == RouteKind.SHORTS) PlaybackService.player.value?.play()
        resumeShort = false
    }
    override fun onStop() {
        model.discovery.foregroundBrowsing = false
        model.savePosition()
        if (model.libraryReady && !isChangingConfigurations) {
            // Both workers use the same inference engine. Give a due search the
            // first opportunity, leaving cached-only scoring to its regular job.
            val searchQueued = model.discovery.scheduleAfterClose(model.library)
            model.discovery.scheduleAiPreparation(model.library, checkSoon = !searchQueued)
        }
        if (model.selected?.short == true && !inPip) {
            resumeShort = PlaybackService.player.value?.isPlaying == true
            PlaybackService.player.value?.pause()
        }
        super.onStop()
    }
}
