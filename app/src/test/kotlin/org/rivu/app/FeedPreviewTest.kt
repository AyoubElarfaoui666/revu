package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class FeedPreviewTest {
    @Test fun previewsRespectConnectionAndPreference() {
        val wifi = PreviewNetwork(connected = true, metered = false)
        val mobile = PreviewNetwork(connected = true, metered = true)
        val offline = PreviewNetwork(connected = false, metered = false)
        assertTrue(previewAllowed(FeedPreviewMode.UNMETERED, wifi))
        assertFalse(previewAllowed(FeedPreviewMode.UNMETERED, mobile))
        assertTrue(previewAllowed(FeedPreviewMode.ALWAYS, mobile))
        assertFalse(previewAllowed(FeedPreviewMode.ALWAYS, offline))
        assertFalse(previewAllowed(FeedPreviewMode.OFF, wifi))
    }

    @Test fun choosesOnlyOneVisibleRowAndHandlesTallLandscapeCards() {
        assertEquals("first", visiblePreview(listOf(
            PreviewViewportItem("first", 0, 300), PreviewViewportItem("next", 300, 300)), 0, 200))
        assertNull(visiblePreview(listOf(PreviewViewportItem("clipped", -190, 220)), 0, 200))
        assertEquals("next", visiblePreview(listOf(
            PreviewViewportItem("first", -210, 300), PreviewViewportItem("next", 90, 180)), 0, 250))
        assertNull(visiblePreview(emptyList(), 0, 0))
    }
}
