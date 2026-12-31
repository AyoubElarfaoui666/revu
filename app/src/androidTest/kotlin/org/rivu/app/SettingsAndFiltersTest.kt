@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package org.rivu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SettingsAndFiltersTest {
    @get:Rule val compose = createComposeRule()

    @Test fun filterSheetAppliesATypeAndDurationTogether() {
        var type = ""
        var filters = SearchRefinements()
        compose.setContent {
            RivuTheme("dark") {
                SearchFilterSheet("all", SearchRefinements(), {}, { chosenType, chosenFilters -> type = chosenType; filters = chosenFilters })
            }
        }
        compose.onNodeWithText("Videos").performClick()
        compose.onNodeWithText("Under 3 minutes").performClick()
        compose.onNodeWithText("Apply").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("videos", type)
            assertEquals(SearchDuration.SHORT, filters.duration)
        }
    }

    @Test fun qualitySheetReturnsTheResolutionChosenInAdvanced() {
        var selected = ""
        var mode = QualityMode.AUTO
        compose.setContent {
            RivuTheme("dark") { PlayerSettingsSheet("Auto", QualityMode.AUTO, listOf("1080p60", "720p", "360p"), null, { value, choice -> selected = value; mode = choice }, {}) }
        }
        compose.onNodeWithText("Quality").performClick()
        compose.onNodeWithText("Quality for current video").assertIsDisplayed()
        compose.onNodeWithText("Auto (recommended)").assertIsDisplayed()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithText("720p").performClick()
        compose.runOnIdle { assertEquals("720p", selected); assertEquals(QualityMode.ADVANCED, mode) }
    }

    @Test fun qualityModeIsSelectedAndBackArrowReturnsToThePreviousPage() {
        compose.setContent {
            RivuTheme("dark") { PlayerSettingsSheet("360p", QualityMode.DATA_SAVER, listOf("1080p", "360p"), null, { _, _ -> }, {}) }
        }
        compose.onNodeWithText("Quality").performClick()
        compose.onNodeWithText("Data saver").assertIsSelected()
        compose.onNodeWithText("Advanced").performClick()
        compose.onNodeWithContentDescription("Back to playback settings").performClick()
        compose.onNodeWithText("Quality for current video").assertIsDisplayed()
    }

    @Test fun speedPresetChangesTheRealPlayer() {
        lateinit var player: ExoPlayer
        compose.runOnUiThread { player = ExoPlayer.Builder(InstrumentationRegistry.getInstrumentation().targetContext).build() }
        try {
            compose.setContent { RivuTheme("dark") { PlayerSettingsSheet("Auto", QualityMode.AUTO, emptyList(), player, { _, _ -> }, {}) } }
            compose.onNodeWithText("Playback speed").performClick()
            compose.onNodeWithText("1.5×").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(1.5f, player.playbackParameters.speed, .001f) }
        } finally {
            compose.runOnUiThread { player.release() }
        }
    }
}
