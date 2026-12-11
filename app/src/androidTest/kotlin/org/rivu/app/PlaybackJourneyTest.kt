@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import androidx.media3.ui.PlayerView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run explicitly with instrumentation argument livePlayback=true. */
class PlaybackJourneyTest {
    private fun findPlayerView(view: View): PlayerView? {
        if (view is PlayerView) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            findPlayerView(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    @Test fun retryKeepsTheRenderedViewAndResumesFromTheSamePosition() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            val video = runBlocking { model.repository.first(Route(RouteKind.SEARCH, "nature documentary")).state.items.first { it.kind == ItemKind.VIDEO && !it.short && it.duration > 60 } }
            try {
                scenario.onActivity { model.openVideo(video) }
                val firstDeadline = android.os.SystemClock.elapsedRealtime() + 90_000
                var playing = false
                while (!playing && android.os.SystemClock.elapsedRealtime() < firstDeadline) {
                    scenario.onActivity {
                        val player = PlaybackService.player.value
                        playing = player?.isPlaying == true && player.currentPosition >= 2_000 && PlaybackService.firstFrame.value?.url == video.url
                    }
                    if (!playing) Thread.sleep(250)
                }
                assertTrue("Video must render before retry: ${PlaybackService.playbackError.value} / ${model.streamError}", playing)
                var oldView: PlayerView? = null
                var oldPlayer: androidx.media3.exoplayer.ExoPlayer? = null
                var oldPosition = 0L
                scenario.onActivity { activity ->
                    oldView = findPlayerView(activity.window.decorView)
                    oldPlayer = PlaybackService.player.value
                    oldPosition = oldPlayer!!.currentPosition
                    val oldInfo = model.streamInfo
                    assertNotNull("The rendered PlayerView must be attached", oldView)
                    model.retryVideo()
                    assertTrue("Retry retains the displayed frame while the stream refreshes", model.holdingLastFrame)
                    assertSame("The existing player remains attached during refresh", oldInfo, model.streamInfo)
                }
                Thread.sleep(300)
                scenario.onActivity { assertSame("Retry must not replace the rendering view", oldView, findPlayerView(it.window.decorView)) }
                val retryDeadline = android.os.SystemClock.elapsedRealtime() + 90_000
                var resumed = false
                while (!resumed && android.os.SystemClock.elapsedRealtime() < retryDeadline) {
                    scenario.onActivity {
                        val player = PlaybackService.player.value
                        resumed = player === oldPlayer && player?.isPlaying == true && !model.holdingLastFrame &&
                            PlaybackService.firstFrame.value?.url == video.url && player.currentPosition >= oldPosition - 2_000
                    }
                    if (!resumed) Thread.sleep(250)
                }
                assertTrue("The same player should resume near the previous position: ${PlaybackService.playbackError.value} / ${model.streamError}", resumed)
            } finally {
                scenario.onActivity { model.closePlayer() }
            }
        }
    }

    @Test fun playlistAdvancesWhenTheFirstVideoEnds() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            val videos = runBlocking { model.repository.first(Route(RouteKind.SEARCH, "nature documentary")).state.items.filter { it.kind == ItemKind.VIDEO && !it.short && it.duration > 10 }.take(2) }
            assertEquals(2, videos.size)
            scenario.onActivity { model.navigate(Route(RouteKind.LOCAL_PLAYLIST, "fixture", "Fixture")); model.playPlaylist(videos) }
            val firstDeadline = android.os.SystemClock.elapsedRealtime() + 90_000
            var ready = false
            while (!ready && android.os.SystemClock.elapsedRealtime() < firstDeadline) {
                scenario.onActivity { ready = PlaybackService.player.value?.isPlaying == true && PlaybackService.player.value?.isCurrentMediaItemSeekable == true }
                if (!ready) Thread.sleep(250)
            }
            assertTrue("The first playlist video should start", ready)
            scenario.onActivity {
                val player = PlaybackService.player.value!!
                player.seekTo((player.duration - 500).coerceAtLeast(0))
            }
            val nextDeadline = android.os.SystemClock.elapsedRealtime() + 90_000
            var advanced = false
            while (!advanced && android.os.SystemClock.elapsedRealtime() < nextDeadline) {
                scenario.onActivity { advanced = model.selected?.url == videos[1].url && model.playlistPosition == 1 }
                if (!advanced) Thread.sleep(250)
            }
            assertTrue("The second playlist video should start after the first ends", advanced)
            scenario.onActivity { model.closePlayer() }
        }
    }
    @Test fun liveBroadcastActuallyRenders() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            val video = runBlocking {
                val candidates = model.repository.first(Route(RouteKind.SEARCH, "live now")).state.items.filter { it.kind == ItemKind.VIDEO && it.duration < 0 }
                candidates.take(8).firstOrNull { candidate ->
                    runCatching { model.repository.stream(candidate.url) }.getOrNull()?.let {
                        it.streamType == org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM && PlaybackSources(it).candidates("Auto").isNotEmpty()
                    } == true
                }
            }
            assertNotNull("An extractable current live broadcast is required", video)
            val liveVideo = video!!
            scenario.onActivity { model.openVideo(liveVideo) }
            val deadline = android.os.SystemClock.elapsedRealtime() + 90_000
            var playingLive = false
            while (!playingLive && android.os.SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity {
                    val player = PlaybackService.player.value
                    playingLive = player?.isPlaying == true && player.isCurrentMediaItemLive && PlaybackService.firstFrame.value?.url == liveVideo.url
                }
                if (!playingLive) Thread.sleep(250)
            }
            assertTrue("A live broadcast should render and play: ${PlaybackService.playbackError.value} / ${model.streamError}", playingLive)
            Thread.sleep(40_000)
            scenario.onActivity {
                assertTrue("The broadcast should still be playing after 40 seconds: ${PlaybackService.playbackError.value}", PlaybackService.player.value?.isPlaying == true)
            }
            scenario.onActivity { model.closePlayer() }
        }
    }
    @Test fun liveVideoStartsAndKeepsPlayingInBackground() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            val video = runBlocking { model.repository.first(Route(RouteKind.SEARCH, "nature documentary")).state.items.first { it.kind == ItemKind.VIDEO } }
            scenario.onActivity { model.openVideo(video) }
            val deadline = System.currentTimeMillis() + 90_000
            var playing = false
            while (!playing && System.currentTimeMillis() < deadline) {
                scenario.onActivity { playing = PlaybackService.player.value?.isPlaying == true }
                if (!playing) Thread.sleep(250)
            }
            assertTrue("Live media must actually start playing", playing)
            var position = 0L
            scenario.onActivity {
                position = PlaybackService.player.value!!.currentPosition
                it.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Thread.sleep(4000)
            scenario.onActivity {
                assertTrue("Playback continues after leaving Rivu", PlaybackService.player.value?.isPlaying == true)
                assertTrue("The media clock advances in the background", PlaybackService.player.value!!.currentPosition > position + 1000)
                model.closePlayer()
            }
        }
    }
}
