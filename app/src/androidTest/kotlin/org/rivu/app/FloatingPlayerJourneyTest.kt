package org.rivu.app

import androidx.compose.ui.geometry.Offset
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FloatingPlayerJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun shortDragReturnsToWatchAndLongDragMinimizes() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { model.libraryReady }
            scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            compose.waitUntil(10_000) {
                var portrait = false
                scenario.onActivity { portrait = it.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT }
                portrait
            }
            scenario.onActivity { model.openVideo(Video("https://example.org/drag-fixture", "Drag fixture")) }
            compose.waitUntil(5_000) { model.watchExpanded }
            val watch = compose.onNodeWithTag("watch-player")
            val original = watch.fetchSemanticsNode().boundsInRoot
            watch.performTouchInput { swipe(start = center, end = center + Offset(0f, height * .18f), durationMillis = 400) }
            compose.waitForIdle()
            assertTrue("A short drag should settle back to the watch screen", model.watchExpanded && !model.miniPlayerVisible)
            assertEquals(original.width, watch.fetchSemanticsNode().boundsInRoot.width, 3f)

            watch.performTouchInput { swipe(start = Offset(width * .5f, height * .15f), end = Offset(width * .5f, height * .9f), durationMillis = 600) }
            compose.waitUntil(5_000) { model.miniPlayerVisible && !model.watchExpanded }
            compose.onNodeWithTag("expand-mini-player").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { model.watchExpanded && !model.miniPlayerVisible }
            scenario.onActivity { model.closePlayer() }
        }
    }

    @Test fun backMinimizesAndDraggingSnapsAcrossAllFourCorners() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { model.libraryReady }
            val video = Video("https://example.org/rivu-fixture", "Floating player fixture")
            scenario.onActivity { model.openVideo(video) }
            compose.waitUntil(5_000) { model.watchExpanded }
            compose.onNodeWithTag("watch-player").assertIsDisplayed()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(5_000) { model.miniPlayerVisible && !model.watchExpanded }
            assertEquals(video.url, model.selected?.url)
            compose.onNodeWithTag("expand-mini-player").assertIsDisplayed()

            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            fun dragTo(x: Float, y: Float) {
                val node = compose.onNodeWithTag("floating-player")
                val bounds = node.fetchSemanticsNode().boundsInRoot
                node.performTouchInput { swipe(start = center, end = Offset(x - bounds.left, y - bounds.top), durationMillis = 500) }
                compose.waitForIdle()
            }
            fun checkCorner(right: Boolean, bottom: Boolean) {
                val center = compose.onNodeWithTag("floating-player").fetchSemanticsNode().boundsInRoot.center
                assertEquals(right, center.x > root.center.x)
                assertEquals(bottom, center.y > root.center.y)
            }
            checkCorner(right = true, bottom = true)
            dragTo(20f, 80f); checkCorner(right = false, bottom = false)
            dragTo(root.right - 20f, 80f); checkCorner(right = true, bottom = false)
            dragTo(20f, root.bottom - 120f); checkCorner(right = false, bottom = true)
            dragTo(root.right - 20f, root.bottom - 120f); checkCorner(right = true, bottom = true)
            compose.onNodeWithContentDescription("Close player", useUnmergedTree = true).performClick()
            compose.waitUntil(5_000) { model.selected == null }
        }
    }

    @Test fun cornersStayOnScreenInRightToLeftLayouts() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { model.libraryReady }
            scenario.onActivity { activity ->
                model.openVideo(Video("https://example.org/rtl-fixture", "RTL fixture"))
                model.minimizePlayer()
                activity.setContent {
                    RivuTheme("dark") {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Box(Modifier.fillMaxSize()) { FloatingPlayerLayer(model) }
                        }
                    }
                }
            }
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val player = compose.onNodeWithTag("floating-player")
            val initial = player.fetchSemanticsNode().boundsInRoot
            assertTrue(initial.left >= root.left && initial.right <= root.right)
            assertTrue(initial.center.x > root.center.x)
            player.performTouchInput { swipe(start = center, end = Offset(-initial.left + 20f, -initial.top + 80f), durationMillis = 500) }
            compose.waitForIdle()
            val moved = player.fetchSemanticsNode().boundsInRoot
            assertTrue(moved.left >= root.left && moved.right <= root.right)
            assertTrue(moved.center.x < root.center.x && moved.center.y < root.center.y)
            scenario.onActivity { model.closePlayer() }
        }
    }
}
