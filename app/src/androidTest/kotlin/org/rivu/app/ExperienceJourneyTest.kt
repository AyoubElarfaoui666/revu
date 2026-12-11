@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class ExperienceJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun barsHideAndReturnOnReverseWithoutDiscardingSavedFeed() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var model: RivuViewModel? = null
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(10_000) { model?.libraryReady == true }
            scenario.onActivity {
                model!!.library.saved.filter { it.url.startsWith("fixture-") }.forEach(model!!::toggleSave)
                for (i in (0..35).reversed()) model!!.toggleSave(Video("fixture-$i", "Scroll fixture $i", author = "Test", duration = 120))
                model!!.navigate(Route(RouteKind.SAVED))
            }
            compose.onNodeWithContentDescription("Search", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("video-feed").performTouchInput { swipeUp(durationMillis = 800) }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Search", useUnmergedTree = true).assertIsNotDisplayed()
            compose.onNodeWithTag("video-feed").performTouchInput { swipeDown(startY = height * .25f, endY = height * .5f, durationMillis = 700) }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Search", useUnmergedTree = true).assertIsDisplayed()
            scenario.onActivity { assertEquals(36, model!!.library.saved.count { it.url.startsWith("fixture-") }) }
            runBlocking { model!!.store.awaitWrites() }
        }
    }
    @Test fun openingAnExplicitShortSeedsItsPageBeforeDiscoveryCompletes() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(10_000) { model.libraryReady }
            scenario.onActivity {
                model.open(Video("https://www.youtube.com/shorts/aqz-KE-bpKQ", "Explicit Short fixture", short = true))
                assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", model.feeds[Route(RouteKind.SHORTS).key]!!.items.first().url)
                assertTrue(model.selected!!.short)
                model.closePlayer()
            }
        }
    }
    @Test fun liveShortPreparesTheNextItemAndStopsWhenLeavingShorts() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(10_000) { model.libraryReady }
            scenario.onActivity { model.navigate(Route(RouteKind.SHORTS), true) }
            compose.waitUntil(120_000) { PlaybackService.firstFrame.value != null && PlaybackService.playing.value }
            var next: Video? = null
            scenario.onActivity {
                val items = model.feeds[Route(RouteKind.SHORTS).key]!!.items
                val current = items.indexOfFirst { it.url == model.selected?.url }
                next = items.getOrNull(current + 1)
            }
            assertNotNull(next)
            val metered = InstrumentationRegistry.getInstrumentation().targetContext
                .getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered
            if (!metered) compose.waitUntil(60_000) { PlaybackService.preloadReady.value == next!!.url }
            compose.onAllNodesWithContentDescription("Next Short", useUnmergedTree = true).onFirst().assertIsDisplayed().performClick()
            compose.waitUntil(90_000) { PlaybackService.firstFrame.value?.url == next!!.url && PlaybackService.playing.value }
            if (!metered) assertTrue("The next Short uses Media3's prepared source", PlaybackService.firstFrame.value!!.prepared)
            println("RIVU_SHORTS_FIRST_FRAME: ${PlaybackService.firstFrame.value}")
            scenario.onActivity { model.navigate(Route(RouteKind.HOME), true) }
            compose.waitUntil(10_000) { PlaybackService.player.value == null }
            assertNull(model.selected)
        }
    }
}
