package org.rivu.app

import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DiscoveryTabsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun noPressOverlayAndOnlySelectedTabKeepsItsPill() {
        val selected = mutableStateOf("Home")
        compose.setContent {
            RivuTheme("dark") {
                Surface { DiscoveryTabs(fixedTabs, selected.value) { selected.value = it } }
            }
        }
        val bar = compose.onNodeWithTag("feed-tabs")
        for (label in fixedTabs.drop(1) + "Home") {
            val tab = compose.onNodeWithText(label)
            tab.assertIsNotSelected()
            val idle = bar.captureToImage().asAndroidBitmap()
            tab.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(250)
            val touching = bar.captureToImage().asAndroidBitmap()
            tab.performTouchInput { up() }
            assertTrue("Press changed the bar for $label", idle.sameAs(touching))
            tab.assertIsSelected()
            val image = tab.captureToImage().asAndroidBitmap()
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            assertTrue("Selected pill missing for $label", pixels.count { it == RivuTokens.NightChip.toArgb() } > pixels.size / 5)
        }
    }
}
