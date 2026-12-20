package org.rivu.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LandscapePlayerSettingsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun settingsFitLandscapeAndAllOptionsRemainReachable() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(15_000) {
                var landscape = false
                scenario.onActivity { landscape = it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
                landscape
            }
            var screenHeight = 0
            scenario.onActivity { activity ->
                screenHeight = activity.resources.displayMetrics.heightPixels
                activity.setContent {
                    RivuTheme("dark") {
                        PlayerSettingsSheet("Auto", QualityMode.AUTO, listOf("720p", "480p"), null, { _, _ -> }, {})
                    }
                }
            }
            val node = compose.onNodeWithTag("player-settings-sheet").fetchSemanticsNode()
            val sheet = node.boundsInRoot
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            var captured: android.graphics.Bitmap? = null
            // Wait for the popup's separate window to be drawn by Android, not
            // just for its Compose semantics tree to become available.
            compose.waitUntil(10_000) {
                val frame = instrumentation.uiAutomation.takeScreenshot()
                captured = frame
                frame.getPixel(frame.width / 2, (screenHeight * .95f).toInt()) == android.graphics.Color.rgb(33, 33, 33)
            }
            val screenshot = requireNotNull(captured)
            java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "landscape-player-settings.png")
                .outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue("The landscape sheet should leave the video visible above it", sheet.height <= screenHeight * .80f)
            // Semantics bounds are local to the sheet's translated popup. Check
            // screen pixels to verify the actual placement after translation.
            val center = screenshot.width / 2
            val topPixel = screenshot.getPixel(center, (screenHeight * .05f).toInt())
            val bottomPixel = screenshot.getPixel(center, (screenHeight * .95f).toInt())
            assertEquals("The sheet surface should reach the bottom", android.graphics.Color.rgb(33, 33, 33), bottomPixel)
            assertNotEquals("The area above the sheet should stay uncovered", bottomPixel, topPixel)
            compose.onNodeWithText("On-the-go").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Quality").performScrollTo().performClick()
            compose.onNodeWithText("Advanced").performScrollTo().performClick()
            compose.onNodeWithText("720p").performScrollTo().assertIsDisplayed()
        }
    }
}
