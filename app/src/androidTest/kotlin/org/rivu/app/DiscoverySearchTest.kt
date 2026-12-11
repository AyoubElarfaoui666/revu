package org.rivu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import org.junit.Rule
import org.junit.Test

/** Exercises filtering through the real screen with deterministic, offline search results. */
class DiscoverySearchTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun selectedChannelTypeIsBroughtIntoView() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(10_000) { model.libraryReady }
            val search = Route(RouteKind.SEARCH, "test channels", "test channels", "channels")
            scenario.onActivity {
                model.feeds[search.key] = FeedState(items = listOf(Video("channel-fixture", "A channel", kind = ItemKind.CHANNEL)))
                model.navigate(search, true)
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Channels").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Channels").assertIsDisplayed()
        }
    }

    @Test fun applyingAndClearingADurationFilterUpdatesTheResults() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var model: RivuViewModel
            scenario.onActivity { model = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(10_000) { model.libraryReady }
            val search = Route(RouteKind.SEARCH, "test documentaries", "test documentaries", "all")
            scenario.onActivity {
                model.feeds[search.key] = FeedState(items = listOf(
                    Video("fixture-short", "A brief documentary", duration = 120),
                    Video("fixture-long", "A lengthy documentary", duration = 1800),
                ))
                model.navigate(search, true)
            }
            compose.onNodeWithText("A brief documentary").assertExists()
            compose.onNodeWithText("A lengthy documentary").assertExists()
            compose.onNodeWithText("Filters").performClick()
            compose.onNodeWithText("Under 3 minutes").performClick()
            compose.onNodeWithText("Apply").performScrollTo().performClick()
            compose.onNodeWithText("A brief documentary").assertExists()
            compose.onNodeWithText("A lengthy documentary").assertDoesNotExist()
            compose.onNodeWithText("Filters (1)").performClick()
            compose.onNodeWithText("Clear").performScrollTo().performClick()
            compose.onNodeWithText("Apply").performScrollTo().performClick()
            compose.onNodeWithText("A lengthy documentary").assertExists()
        }
    }
}
