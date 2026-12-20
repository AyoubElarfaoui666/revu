@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class WatchInteractionTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun liveWatchHidesControlsPaginatesAndKeepsPlayingThroughTheMiniPlayer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { model.libraryReady }
            val video = runBlocking { model.repository.first(Route(RouteKind.SEARCH, "nature documentary")).state.items.first { it.kind == ItemKind.VIDEO && !it.short } }
            scenario.onActivity { model.openVideo(video) }
            compose.waitUntil(90_000) { PlaybackService.firstFrame.value?.url == video.url && PlaybackService.playing.value }
            var initialRecommendations = 0
            scenario.onActivity { initialRecommendations = model.upNext.size }
            compose.onNodeWithTag("watch-details").performScrollToIndex(initialRecommendations + 4)
            compose.waitUntil(60_000) {
                model.upNext.size > initialRecommendations || model.upNextError != null || !model.upNextHasMore
            }
            scenario.onActivity {
                assertNull("Suggestion continuation should succeed", model.upNextError)
                assertTrue("Continuation adds new suggestions", model.upNext.size > initialRecommendations)
            }

            // The custom toolbar must follow the Media3 controller's timeout.
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("Player settings", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("watch-player").performTouchInput { click(center) }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Fullscreen", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Player settings", useUnmergedTree = true).performClick()
            compose.onNodeWithText("Quality").assertIsDisplayed()
            compose.onNodeWithText("Playback speed").assertIsDisplayed()
            compose.onNodeWithText("Quality").performClick()
            compose.onNodeWithContentDescription("Close Playback settings", useUnmergedTree = true).performClick()
            if (compose.onAllNodesWithContentDescription("Fullscreen", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithTag("watch-player").performTouchInput { click(center) }
            }
            compose.onNodeWithContentDescription("Fullscreen", useUnmergedTree = true).performClick()
            compose.waitUntil(10_000) {
                var landscape = false
                scenario.onActivity { landscape = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
                landscape
            }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithContentDescription("Player settings", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("watch-player").performTouchInput { click(center) }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Exit fullscreen", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Open comments", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Share video", useUnmergedTree = true).assertIsDisplayed()
            compose.onAllNodesWithContentDescription("Exit fullscreen", useUnmergedTree = true).onFirst().performClick()
            compose.waitUntil(10_000) {
                var portrait = false
                scenario.onActivity { portrait = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT }
                portrait
            }
            var player: androidx.media3.exoplayer.ExoPlayer? = null
            var before = 0L
            scenario.onActivity { player = PlaybackService.player.value; before = player!!.currentPosition }
            compose.onNodeWithTag("watch-player").performTouchInput {
                swipeDown(startY = height * .2f, endY = height * .85f, durationMillis = 700)
            }
            compose.waitUntil(10_000) { model.miniPlayerVisible && !model.watchExpanded && model.route.kind == RouteKind.HOME }
            compose.onNodeWithTag("expand-mini-player").assertIsDisplayed()
            compose.onNodeWithContentDescription("Close player", useUnmergedTree = true).assertIsDisplayed()
            compose.waitUntil(10_000) {
                var advanced = false
                scenario.onActivity { advanced = PlaybackService.player.value === player && player!!.isPlaying && player!!.currentPosition > before + 500 }
                advanced
            }
            compose.onNodeWithTag("expand-mini-player").performClick()
            compose.waitUntil(10_000) { model.watchExpanded && !model.miniPlayerVisible }
            scenario.onActivity { assertSame("Expanding must keep the player instance", player, PlaybackService.player.value) }
            compose.onNodeWithTag("watch-player").performTouchInput {
                swipeDown(startY = height * .2f, endY = height * .85f, durationMillis = 700)
            }
            compose.waitUntil(10_000) { model.miniPlayerVisible }
            compose.onNodeWithContentDescription("Close player", useUnmergedTree = true).performClick()
            compose.waitUntil(10_000) { model.selected == null && PlaybackService.player.value == null }
        }
    }
}
