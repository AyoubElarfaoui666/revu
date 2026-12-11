package org.rivu.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ScrollChromeTest {
    @Test fun barsConsumeOnlyTheirTravelAndReverseBeforeFeedReturnsToTop() = runTest {
        val bars = ScrollChrome(backgroundScope).apply { travelPx = 100f }
        assertEquals(-100f, bars.connection.onPreScroll(Offset(0f, -300f), NestedScrollSource.UserInput).y)
        assertEquals(1f, bars.fraction)
        assertEquals(0f, bars.connection.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput).y)
        assertEquals(25f, bars.connection.onPreScroll(Offset(0f, 25f), NestedScrollSource.UserInput).y)
        assertEquals(.75f, bars.fraction)
        bars.show(); assertEquals(0f, bars.fraction)
    }
    @Test fun horizontalAndDisabledGesturesKeepControlsAvailable() = runTest {
        val bars = ScrollChrome(backgroundScope)
        bars.connection.onPreScroll(Offset(100f, 0f), NestedScrollSource.UserInput)
        assertEquals(0f, bars.fraction)
        bars.enabled = false
        assertEquals(Offset.Zero, bars.connection.onPreScroll(Offset(0f, -300f), NestedScrollSource.UserInput))
        assertEquals(0f, bars.fraction)
    }
}
