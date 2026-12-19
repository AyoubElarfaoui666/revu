@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CaptionTracksTest {
    @Test fun captionsSelectAndRenderASupportedTextTrack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File(context.cacheDir, "caption-test-video.mp4")
        instrumentation.context.assets.open("playback-fixture.mp4").use { input -> video.outputStream().use { input.copyTo(it) } }
        val captions = File(context.cacheDir, "caption-test.vtt")
        captions.writeText("WEBVTT\n\n00:00:00.000 --> 00:00:10.000\nCaption fixture.\n")
        fun <T> onMain(block: () -> T): T {
            var result: Result<T>? = null
            instrumentation.runOnMainSync { result = runCatching(block) }
            return result!!.getOrThrow()
        }
        fun waitFor(message: String, condition: () -> Boolean) {
            val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
            while (!onMain(condition) && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
            assertTrue(message, onMain(condition))
        }
        val player = onMain {
            ExoPlayer.Builder(context).build().apply {
                val subtitle = MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(captions))
                    .setMimeType(MimeTypes.TEXT_VTT).setLanguage("en").build()
                setCaptionsEnabled(this, false)
                setMediaItem(MediaItem.Builder().setUri(Uri.fromFile(video)).setSubtitleConfigurations(listOf(subtitle)).build())
                prepare()
                play()
            }
        }
        try {
            waitFor("A supported text track should be available") { player.currentTracks.isTypeSupported(C.TRACK_TYPE_TEXT) }
            assertTrue("Turning captions on should select a track", onMain { setCaptionsEnabled(player, true) })
            waitFor("Captions should become selected") { player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
            waitFor("The selected captions should render") { player.currentCues.cues.isNotEmpty() }
            assertTrue("Turning captions off should succeed", onMain { setCaptionsEnabled(player, false) })
            waitFor("Captions should become disabled") { !player.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
        } finally {
            onMain { player.release() }
            video.delete()
            captions.delete()
        }
    }
}
