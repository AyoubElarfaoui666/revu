@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.content.Intent
import android.view.ViewGroup
import androidx.media3.common.C
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.*
import java.io.File

class PlaybackRecoveryTest {
    @Test fun brokenHlsFallsBackAndRendersVideoWithAudioAtRequestedPosition() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val clip = File(context.cacheDir, "rivu-playback-fixture.mp4")
        instrumentation.context.assets.open("playback-fixture.mp4").use { input ->
            clip.outputStream().use { input.copyTo(it) }
        }
        val url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ"
        val info = StreamInfo(0, url, url, StreamType.VIDEO_STREAM, "aqz-KE-bpKQ", "Fixture", 0).apply {
            hlsUrl = File(context.cacheDir, "missing-rivu-playlist.m3u8").toURI().toString()
            videoStreams = listOf(VideoStream.Builder().setId("fixture").setResolution("72p")
                .setIsVideoOnly(false).setMediaFormat(MediaFormat.MPEG_4)
                .setContent(clip.toURI().toString(), true).build())
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var surface: PlayerView
            try {
                scenario.onActivity {
                    surface = PlayerView(it)
                    it.addContentView(surface, ViewGroup.LayoutParams(240, 160))
                    PlaybackService.markRequest()
                    PlaybackService.play(it, info, 2000)
                }
                var rendered = false
                val deadline = android.os.SystemClock.elapsedRealtime() + 60_000
                while (!rendered && android.os.SystemClock.elapsedRealtime() < deadline) {
                    scenario.onActivity {
                        val player = PlaybackService.player.value
                        surface.player = player
                        rendered = player != null && player.isPlaying && player.currentPosition >= 2200 &&
                            player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) &&
                            player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) &&
                            PlaybackService.firstFrame.value?.url == url
                    }
                    if (!rendered) Thread.sleep(100)
                }
                assertTrue("Expected a rendered frame, selected audio and an advancing clock: ${PlaybackService.playbackError.value}", rendered)
                if(InstrumentationRegistry.getArguments().getString("benchmark")=="true") {
                    val timings=mutableListOf<Long>()
                    repeat(20) {
                        scenario.onActivity {
                            PlaybackService.markRequest()
                            PlaybackService.play(it,info,2000)
                        }
                        val end=android.os.SystemClock.elapsedRealtime()+15000
                        while(PlaybackService.firstFrame.value==null && android.os.SystemClock.elapsedRealtime()<end) Thread.sleep(30)
                        timings.add(requireNotNull(PlaybackService.firstFrame.value).millis)
                    }
                    android.util.Log.i("RivuBench","fallback warm ms="+timings.sorted())
                    scenario.onActivity {
                        PlaybackService.markRequest()
                        PlaybackService.play(it,info,1000,playWhenReady=false)
                    }
                    Thread.sleep(1500)
                    scenario.onActivity {
                        val player=requireNotNull(PlaybackService.player.value)
                        assertFalse(player.playWhenReady)
                        assertFalse(player.isPlaying)
                        player.seekTo(1500)
                        assertEquals(1500L,player.currentPosition)
                    }
                }
            } finally {
                scenario.onActivity {
                    surface.player = null
                    PlaybackService.cancelRequest()
                    it.stopService(Intent(it, PlaybackService::class.java))
                }
                clip.delete()
            }
        }
    }
}
