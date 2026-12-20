package org.rivu.app

import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/** Optional end-to-end test: requires a working public provider and network. */
class TopicFeedsLiveTest {
    @Test fun podcastsPlayWhileARecentCustomFeedLoads() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveTopicFeed") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            fun waitFor(timeoutMs: Long = 120_000, condition: () -> Boolean): Boolean {
                val deadline = SystemClock.elapsedRealtime() + timeoutMs
                while (SystemClock.elapsedRealtime() < deadline) {
                    if (condition()) return true
                    Thread.sleep(250)
                }
                return false
            }
            fun onMain(condition: () -> Boolean): Boolean {
                var result = false
                scenario.onActivity { result = condition() }
                return result
            }
            assertTrue("The library should load", waitFor(30_000) { onMain { model.libraryReady } })
            val podcastRoute = Route.podcasts()
            val custom = UserFeed(id = UUID.randomUUID().toString(), name = "Rivu science check", topic = "science")
            try {
                scenario.onActivity { model.navigate(podcastRoute, true) }
                assertTrue("Podcasts should load", waitFor {
                    onMain { model.feeds[podcastRoute.key]?.items?.isNotEmpty() == true }
                })
                lateinit var video: Video
                scenario.onActivity { video = model.feeds[podcastRoute.key]!!.items.first() }
                scenario.onActivity { model.openVideo(video) }
                assertTrue("The podcast should render and play", waitFor {
                    onMain { PlaybackService.player.value?.isPlaying == true && PlaybackService.firstFrame.value?.url == video.url }
                })
                scenario.onActivity { model.minimizePlayer(); model.saveFeed(custom) }
                assertTrue("The custom feed should load while playback continues", waitFor {
                    onMain { model.feeds[custom.route().key]?.items?.isNotEmpty() == true && PlaybackService.player.value?.isPlaying == true }
                })
                scenario.onActivity {
                    val items = model.feeds[custom.route().key]!!.items
                    assertTrue("Custom results should still obey the active filters", FeedPolicy(model.library, custom.route()).filter(items).isNotEmpty())
                }
            } finally {
                scenario.onActivity {
                    model.library.tabs.firstOrNull { it.id == custom.id }?.let(model::deleteFeed)
                    model.closePlayer()
                }
            }
        }
    }
}
