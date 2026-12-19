package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class BackgroundFeaturesTest {
    private val now = 1_800_000_000_000L
    private fun video(id: String, uploadedAt: Long) = Video(
        url = "https://www.youtube.com/watch?v=${id.padEnd(11, '_')}", title = id,
        author = "Creator", uploadedAt = uploadedAt,
    )

    @Test fun uploadCheckBaselinesOldVideosAndAlertsOnlyOnNewItems() {
        val previous = video("previous", now - 3 * HOUR)
        val older = video("older", now - 20 * HOUR)
        val fresh = video("fresh", now - 10 * 60_000L)
        val recentCheck = now - 30 * 60_000L
        assertTrue(newChannelUploads(null, 0, listOf(fresh, previous), now).isEmpty())
        assertEquals(listOf(fresh), newChannelUploads(setOf(canonicalVideoUrl(previous.url)), recentCheck,
            listOf(previous, older, fresh, fresh.copy(url = "https://youtu.be/${fresh.url.substringAfter("v=")}")), now))
        assertTrue(newChannelUploads(setOf(canonicalVideoUrl(fresh.url)), now, listOf(fresh), now).isEmpty())
    }

    @Test fun backgroundAiNeedsExplicitModeWifiAndMoreThanTwentyPercentBattery() {
        val ai = LibraryData(prefs = Preferences(ai = true))
        val good = DeviceEnvironment(batteryPercent = 21)
        assertTrue(canPrepareAi(ai, good))
        assertFalse(canPrepareAi(ai, good.copy(batteryPercent = 20)))
        assertFalse(canPrepareAi(ai, good.copy(wifi = false)))
        assertFalse(canPrepareAi(ai, good.copy(unmetered = false)))
        assertFalse(canPrepareAi(ai, good.copy(playbackActive = true)))
        assertFalse(canPrepareAi(ai, good.copy(foregroundBrowsing = true)))
        assertFalse(canPrepareAi(ai, good.copy(powerSaveMode = true)))
        assertFalse(canPrepareAi(ai.copy(prefs = ai.prefs.copy(privateMode = true)), good))
        assertFalse(canPrepareAi(LibraryData(), good))
    }

    @Test fun previewSurvivesNewViewingSignalsButNotChangedFilters() {
        val data = LibraryData(prefs = Preferences(profileVersion = 4))
        assertEquals(data.previewKey(), data.copy(prefs = data.prefs.copy(profileVersion = 5)).previewKey())
        assertNotEquals(data.previewKey(), data.copy(prefs = data.prefs.copy(hidden = setOf("hidden"))).previewKey())
    }

    @Test fun shortNotificationKeepsTheShortsRoute() {
        val normal = video("example", now)
        assertEquals(canonicalVideoUrl(normal.url), uploadNotificationUrl(normal))
        assertEquals("https://www.youtube.com/shorts/${normal.url.substringAfter("v=")}", uploadNotificationUrl(normal.copy(short = true)))
    }
}
