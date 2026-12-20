package org.rivu.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class CoreTest {
    @Test fun durationUsesHoursWithoutWrappingMinutes() {
        assertEquals("1:01:05", durationLabel(3665))
        assertEquals("9:05", durationLabel(545))
        assertEquals("LIVE", durationLabel(-1))
        assertEquals("", durationLabel(0))
    }
    @Test fun hiddenCountsDoNotBecomeFakeZeros() {
        assertEquals("", compactCount(-1))
        assertEquals("0", compactCount(0))
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("1.2K", compactCount(1200))
            assertEquals("1.5M", compactCount(1500000))
        } finally { Locale.setDefault(previous) }
    }
    @Test fun feedCacheSeparatesQueryAndFilter() {
        assertNotEquals(Route(RouteKind.SEARCH, "nature", filter = "videos").key, Route(RouteKind.SEARCH, "nature", filter = "channels").key)
        assertNotEquals(Route(RouteKind.HOME, "nature").key, Route(RouteKind.SEARCH, "nature").key)
    }
    @Test fun shortsAndSharedLinksUseTheSamePlaybackIdentity() {
        val expected = "https://www.youtube.com/watch?v=aqz-KE-bpKQ"
        assertEquals(expected, canonicalVideoUrl("https://www.youtube.com/shorts/aqz-KE-bpKQ"))
        assertEquals(expected, canonicalVideoUrl("https://www.youtube.com/shorts/aqz-KE-bpKQ/"))
        assertEquals(expected, canonicalVideoUrl("https://www.youtube.com/live/aqz-KE-bpKQ/?si=1"))
        assertEquals(expected, canonicalVideoUrl("https://www.youtube.com/embed/aqz-KE-bpKQ/"))
        assertEquals(expected, canonicalVideoUrl("https://youtu.be/aqz-KE-bpKQ?si=example"))
        assertEquals(expected, canonicalVideoUrl("https://m.youtube.com/watch?v=aqz-KE-bpKQ&t=10"))
        assertEquals("https://example.com/shorts/aqz-KE-bpKQ", canonicalVideoUrl("https://example.com/shorts/aqz-KE-bpKQ"))
    }
    @Test fun timestampsBecomeReadableDatesAndRelativeDatesStayIntact() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("Nov 10, 2014", displayUploadDate("2014-11-10T06:05:55-08:00"))
            assertEquals("2 days ago", displayUploadDate("2 days ago"))
        } finally { Locale.setDefault(previous) }
    }
    @Test fun openLinkExtractorAcceptsHttpBareAndSharedYoutubeLinks() {
        assertEquals("https://youtu.be/aqz-KE-bpKQ", extractYoutubeLink("Check this out: http://youtu.be/aqz-KE-bpKQ!"))
        assertEquals("https://www.youtube.com/shorts/aqz-KE-bpKQ", extractYoutubeLink("www.youtube.com/shorts/aqz-KE-bpKQ"))
        assertEquals("https://youtube.com/@NASA", extractYoutubeLink("https://youtube.com/@NASA"))
        assertNull(extractYoutubeLink("https://example.com/watch?v=aqz-KE-bpKQ"))
        assertNull(extractYoutubeLink("not a link"))
    }
}
