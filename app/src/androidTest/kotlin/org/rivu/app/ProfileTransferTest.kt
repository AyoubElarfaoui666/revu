package org.rivu.app

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class ProfileTransferTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = LibraryStore(context)
    private val channel = "https://www.youtube.com/@study"
    private val video = Video("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "تعلم Kotlin", "Study", channel,
        duration = 600, language = "ar")
    private val source = LibraryData(
        history = listOf(video), saved = listOf(video), liked = listOf(video),
        subscriptions = listOf(Subscription(channel, "Study", "")),
        playlists = listOf(SavedPlaylist("pl", "Études", listOf(video))),
        downloads = listOf(DownloadEntry(45, video, "1080p", "video/mp4", "content://local/45", state = DownloadState.COMPLETED)),
        searches = listOf("français", "برمجة"), country = "MA", theme = "dark", autoplay = true,
        feedPreview = FeedPreviewMode.OFF, custom = listOf(UserFeed("usr", "Cours", topic = "Kotlin")),
        signals = listOf(ViewSignal(video.url, 91_000, 1800000000000, title = video.title, authorUrl = channel,
            short = false, coverageMs = 71_000, ranges = "0-71000", replays = 1, playCount = 2)),
        prefs = Preferences(ai = true, mode = ModeId.PRO, paused = true, actions = emptySet(), queries = listOf("برمجة"),
            topics = listOf("Kotlin"), musicSeeds = listOf("Jazz"), languages = listOf("ar", "fr"),
            excludedLanguages = setOf("de"), hidden = setOf("hidden"), muted = setOf("muted"),
            blocked = setOf("blocked"), boosts = mapOf("false:video" to "Kotlin"), hours = 72,
            impressions = mapOf(video.url to 4), profileVersion = 75)
    )
    private val options = DiscoveryOptions(enabled = true, publicFeeds = true, charging = true, approvedTopics = setOf("Kotlin"),
        excludedChannels = setOf(channel), quietEnabled = true, enabledCustomFeeds = setOf("usr"))

    @Test fun completeProfileAndLegacyRoundTripWithoutTrustingDeviceIds() {
        val raw = store.exportProfile(source, options, true)
        assertFalse(raw.decodeToString().contains("content:"))
        val transfer = store.readProfile(raw.inputStream())
        assertEquals(source.copy(downloads = emptyList()), transfer.data.copy(downloads = emptyList()))
        assertEquals(options, transfer.discovery)
        assertEquals(true, transfer.notifications)
        val old = store.readProfile(store.export(source).byteInputStream())
        assertNull(old.discovery)
        val local = DownloadEntry(45, video, isAudioOnly = true)
        val restored = old.withLocalDownloads(listOf(local))
        assertEquals(local, restored.downloads.first())
        assertEquals(DownloadState.TRANSFERRED, restored.downloads.last().state)
        assertEquals("", restored.downloads.last().fileUri)
        assertNotEquals(45L, restored.downloads.last().id)
        assertEquals(restored, old.withLocalDownloads(restored.downloads))
    }

    @Test fun invalidFilesDoNotChangeExistingData() {
        val previous = store.read()
        val json = store.exportProfile(source, options, true).decodeToString()
        val unsafe = JSONObject(json).apply { getJSONArray("liked").getJSONObject(0).put("thumbnail", "file:///tmp/data") }
        val corrupt = JSONObject(json).apply { getJSONArray("history").put(123) }
        for (bad in listOf("{}", "{\"subscriptions\":[]}", json.dropLast(12), json + "{}", unsafe.toString(),
            corrupt.toString(), JSONObject(json).put("transferVersion", 9).toString(), "[".repeat(1000),
            JSONObject(json).apply { getJSONObject("recommendations").remove("private") }.toString())) {
            assertTrue(runCatching { store.readProfile(bad.byteInputStream()) }.isFailure)
        }
        assertEquals(previous, store.read())
    }

    // Run only on an isolated disposable emulator. Verify persistence with the
    // separate checkRestart method in a subsequent instrumentation process.
    @Test fun restorePreviewCancelConfirm() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposable") == "true")
        val file = File(context.cacheDir, "fixture.json")
        store.position(video.url, 32_000)
        file.writeBytes(store.exportProfile(source, options, true))
        store.position(video.url, 12_000)
        store.write(LibraryData(searches = listOf("local")))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: RivuViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(30000) { vm.libraryReady }
            scenario.onActivity { vm.navigate(Route(RouteKind.SETTINGS)); vm.previewProfile(Uri.fromFile(file)) }
            compose.waitUntil(30000) { !vm.transferBusy }
            compose.onNodeWithText("Cancel").performClick()
            assertEquals(listOf("local"), vm.library.searches)
            assertEquals(12_000L, store.position(video.url))
            scenario.onActivity { vm.previewProfile(Uri.fromFile(file)) }
            compose.waitUntil(30000) { !vm.transferBusy }
            compose.onNodeWithText("Replace profile").performClick()
            compose.waitUntil(30000) { !vm.transferBusy && vm.route == Route.home() }
            assertEquals(source.prefs, vm.library.prefs)
            assertTrue(vm.library.profile().liked.isEmpty())
            assertEquals(setOf(video.url), vm.likedIdSet)
            assertEquals(32_000L, vm.continueWatching?.second)
            assertFalse(vm.discovery.options.value.enabled)
            assertFalse(vm.uploadNotificationsEnabled)
            runBlocking { store.awaitWrites() }
        }
        file.delete()
    }

    @Test fun checkRestart() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyRestart") == "true")
        val data = store.read()
        assertEquals(source.copy(downloads = emptyList()), data.copy(downloads = emptyList()))
        assertEquals(DownloadState.TRANSFERRED, data.downloads.single().state)
        assertEquals(32_000L, store.position(video.url))
        assertEquals(options.copy(enabled = false), Discovery.get(context).options.value)
        assertFalse(UploadNotifications.enabled(context))
    }
}
