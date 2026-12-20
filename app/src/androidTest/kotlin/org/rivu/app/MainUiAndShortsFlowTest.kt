package org.rivu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MainUiAndShortsFlowTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun bottomBarOmitsShortsAndKeepsHomeOpenLinkAndYou() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: RivuViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { vm.libraryReady }

            compose.onNodeWithTag("bottom-nav").assertIsDisplayed()
            compose.onNodeWithContentDescription("Home").assertIsDisplayed()
            compose.onNodeWithContentDescription("Open link").assertIsDisplayed()
            compose.onNodeWithContentDescription("You").assertIsDisplayed()
            compose.onAllNodesWithContentDescription("Shorts").assertCountEquals(0)
            compose.onAllNodesWithText("Shorts").assertCountEquals(0)
        }
    }

    @Test fun openingShortFromChannelPreservesBackStackHidesBottomBarAndStopsOnBack() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: RivuViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { vm.libraryReady }

            val channelRoute = Route(RouteKind.CHANNEL, "https://www.youtube.com/channel/UC" + "A".repeat(22), "Creator A", "shorts")
            val short1 = Video("https://www.youtube.com/shorts/aqz-KE-bpKQ", "Channel Short 1", author = "Creator A", authorUrl = channelRoute.value, short = true)
            val short2 = Video("https://www.youtube.com/shorts/dQw4w9WgXcQ", "Channel Short 2", author = "Creator A", authorUrl = channelRoute.value, short = true)

            scenario.onActivity {
                vm.feeds[channelRoute.key] = FeedState(items = listOf(short1, short2), title = "Creator A", channelTabs = listOf("videos", "shorts", "about"), channelUrl = channelRoute.value)
                vm.navigate(channelRoute)
            }
            compose.waitForIdle()
            assertEquals(RouteKind.CHANNEL, vm.route.kind)

            scenario.onActivity { vm.open(short1, listOf(short1, short2)) }
            compose.waitForIdle()
            assertEquals(RouteKind.SHORTS, vm.route.kind)
            assertTrue(vm.selected?.short == true)
            assertEquals(2, vm.feeds[Route(RouteKind.SHORTS).key]?.items?.size)
            compose.onAllNodesWithTag("bottom-nav").assertCountEquals(0)
            compose.onAllNodesWithContentDescription("Back", useUnmergedTree = true).onFirst().assertIsDisplayed().performClick()
            compose.waitForIdle()

            scenario.onActivity {
                assertEquals(RouteKind.CHANNEL, vm.route.kind)
                assertNull(vm.selected)
            }
            compose.onNodeWithTag("bottom-nav").assertIsDisplayed()
        }
    }
}
