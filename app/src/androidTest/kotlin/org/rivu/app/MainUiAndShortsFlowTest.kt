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

    @Test fun profileOmitsSubscriptionsButtonAndShowsLiveChannelBadgeAcrossPages() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: RivuViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
            compose.waitUntil(15_000) { vm.libraryReady }

            // 1. Profile ("You") screen shows Downloads as a Library playlist (no top quick-action pill) and omits Subscriptions.
            compose.onNodeWithContentDescription("You").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("library-list").performScrollToNode(hasTestTag("library-downloads-playlist"))
            compose.onNodeWithTag("library-downloads-playlist").assertIsDisplayed()
            compose.onAllNodesWithText("Downloads").assertCountEquals(1)
            compose.onAllNodesWithText("Subscriptions").assertCountEquals(0)

            // 2. Subscribed channel going live displays red LIVE ring/badge on Subs & Channel Profile, then removes when stopped.
            val chUrl = "https://www.youtube.com/channel/UC" + "L".repeat(22)
            val sub = Subscription(chUrl, "Live News Channel", "")
            val liveVid = Video(
                url = "https://www.youtube.com/watch?v=liveBadge01",
                title = "Live Breaking Coverage",
                author = "Live News Channel",
                authorUrl = chUrl,
                duration = -1,
                liveNow = true,
                observed = System.currentTimeMillis(),
            )
            val channelRoute = Route(RouteKind.CHANNEL, chUrl, "Live News Channel", "videos")
            scenario.onActivity {
                vm.subscribe(sub)
                vm.updateSubscribedChannelLive(chUrl, "Live News Channel", liveVid)
                vm.navigate(Route.subs(), true)
            }
            compose.waitForIdle()
            compose.onAllNodesWithTag("live-avatar-badge", useUnmergedTree = true).onFirst().assertIsDisplayed()

            scenario.onActivity {
                vm.feeds[channelRoute.key] = FeedState(items = listOf(liveVid), title = "Live News Channel", channelTabs = listOf("videos", "livestreams", "about"), channelUrl = chUrl)
                vm.navigate(channelRoute)
            }
            compose.waitForIdle()
            compose.onAllNodesWithTag("live-avatar-badge", useUnmergedTree = true).onFirst().assertIsDisplayed()

            // Stopping the live immediately removes the red circle & LIVE badge!
            scenario.onActivity { vm.updateSubscribedChannelLive(chUrl, "Live News Channel", null) }
            compose.waitForIdle()
            compose.onAllNodesWithTag("live-avatar-badge", useUnmergedTree = true).assertCountEquals(0)
        }
    }

    @Test fun musicTabShowsTopLikedSongsPlaylistAndDownloadPickerOffersVideoAndAudio() {
        // A restored profile may intentionally exclude new likes from learning.
        // Test the chart on a fresh profile and keep the previous privacy choices.
        val store = LibraryStore(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext)
        val backup = store.read()
        try {
            store.write(LibraryData())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: RivuViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
                compose.waitUntil(15_000) { vm.libraryReady }

                val song = Video(
                    url = "https://www.youtube.com/watch?v=songTop0001",
                    title = "Fairuz - Kifak Inta (Official Audio)",
                    author = "Fairuz - Topic",
                    authorUrl = "https://www.youtube.com/channel/UC" + "M".repeat(22),
                    duration = 240,
                    details = "Music",
                )
                scenario.onActivity {
                    if (canonicalVideoUrl(song.url) !in vm.likedIdSet) vm.toggleLike(song)
                    vm.navigate(Route.music(), true)
                }
                compose.waitForIdle()
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("music-top-songs").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithTag("music-top-songs").assertIsDisplayed()
                compose.onNodeWithText("Your Top Songs").assertIsDisplayed()
                compose.onNodeWithText("Ranked by listens · Playlist").assertIsDisplayed()
                compose.onNodeWithContentDescription("More options for Your Top Songs").assertIsDisplayed()

                // Tapping Your Top Songs opens the normal playlist screen.
                compose.onNodeWithTag("music-top-songs").performClick()
                compose.waitForIdle()
                assertEquals(RouteKind.TOP_SONGS, vm.route.kind)
                compose.waitUntil(10_000) { compose.onAllNodesWithText("Play all").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Play all").assertIsDisplayed()
                compose.onNodeWithTag("video-feed").performScrollToNode(hasText(song.title))
                compose.onNodeWithText(song.title).assertIsDisplayed()

                // Verify DownloadPicker displays both Video resolutions and Audio options.
                scenario.onActivity {
                    vm.downloadVideo = song
                    vm.downloadOptions = listOf(
                        DownloadOption("v1080", "1080p", "MP4 · Full HD · Video + Audio", "https://example.org/v.mp4", "https://example.org/a.m4a", "mp4", "video/mp4", false, "1080p"),
                        DownloadOption("a128", "128 kbps · M4A", "Audio only", "https://example.org/a.m4a", null, "m4a", "audio/mp4", true, "", 128),
                    )
                }
                compose.waitForIdle()
                compose.onNodeWithText("Video (1)").assertIsDisplayed()
                compose.onNodeWithText("Audio (1)").assertIsDisplayed()
                compose.onNodeWithText("1080p").assertIsDisplayed()
                compose.onNodeWithText("Audio (1)").performClick()
                compose.onNodeWithText("128 kbps · M4A").assertIsDisplayed()
            }
        } finally {
            kotlinx.coroutines.runBlocking { store.awaitWrites() }
            store.write(backup)
        }
    }

    @Test fun downloadsLibraryPlaylistDisplaysVideoAndAudioAndRemovesViaThreeDotsMenu() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore(context)
        val backup = store.read()
        val videoItem = Video(
            url = "https://www.youtube.com/watch?v=dlVid000001",
            title = "Downloaded Documentary 1080p",
            author = "Science Channel",
            duration = 600,
        )
        val audioItem = Video(
            url = "https://www.youtube.com/watch?v=dlAud000002",
            title = "Downloaded Podcast Episode Audio",
            author = "Podcast Host",
            duration = 1200,
        )
        val videoEntry = DownloadEntry(
            id = 9001L,
            video = videoItem,
            label = "Video · 1080p · MP4",
            mime = "video/mp4",
            fileUri = "file:///tmp/video.mp4",
            isAudioOnly = false,
            state = DownloadState.COMPLETED,
        )
        val audioEntry = DownloadEntry(
            id = 9002L,
            video = audioItem,
            label = "Audio · 128 kbps · M4A",
            mime = "audio/mp4",
            fileUri = "file:///tmp/audio.m4a",
            isAudioOnly = true,
            state = DownloadState.COMPLETED,
        )
        try {
            store.write(backup.copy(downloads = listOf(videoEntry, audioEntry)))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: RivuViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
                compose.waitUntil(15_000) { vm.libraryReady }

                // Open You -> Library -> Downloads playlist.
                compose.onNodeWithContentDescription("You").performClick()
                compose.waitForIdle()
                compose.onNodeWithTag("library-list").performScrollToNode(hasTestTag("library-downloads-playlist"))
                compose.onNodeWithTag("library-downloads-playlist").assertIsDisplayed()
                compose.onNodeWithText("On this device · 1 video · 1 audio").assertIsDisplayed()
                compose.onNodeWithTag("library-downloads-playlist").performClick()
                compose.waitForIdle()

                assertEquals(RouteKind.DOWNLOADS, vm.route.kind)
                compose.waitUntil(10_000) { compose.onAllNodesWithText("Play all").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Play all").assertIsDisplayed()
                compose.onNodeWithText("Shuffle").assertIsDisplayed()
                compose.onNodeWithTag("downloads-list").performScrollToNode(hasText("Downloaded Documentary 1080p"))
                compose.onNodeWithText("Downloaded Documentary 1080p").assertIsDisplayed()
                compose.onNodeWithTag("downloads-list").performScrollToNode(hasText("Downloaded Podcast Episode Audio"))
                compose.onNodeWithText("Downloaded Podcast Episode Audio").assertIsDisplayed()
                // No inline Remove / Open with buttons underneath each item.
                compose.onAllNodesWithText("Remove").assertCountEquals(0)
                compose.onAllNodesWithText("Open with").assertCountEquals(0)

                // Open the 3-dots menu on the video and remove it via the 3-dots options.
                compose.onNodeWithTag("downloads-list").performScrollToNode(hasContentDescription("More options for Downloaded Documentary 1080p"))
                compose.onNodeWithContentDescription("More options for Downloaded Documentary 1080p").performClick()
                compose.waitForIdle()
                compose.onNodeWithText("Open with").assertIsDisplayed()
                compose.onNodeWithText("Remove from Downloads").assertIsDisplayed().performClick()
                compose.waitForIdle()

                assertEquals(listOf(audioEntry), vm.library.downloads)
                compose.onAllNodesWithText("Downloaded Documentary 1080p").assertCountEquals(0)
                compose.onNodeWithTag("downloads-list").performScrollToNode(hasText("Downloaded Podcast Episode Audio"))
                compose.onNodeWithText("Downloaded Podcast Episode Audio").assertIsDisplayed()
            }
        } finally {
            kotlinx.coroutines.runBlocking { store.awaitWrites() }
            store.write(backup)
        }
    }
}
