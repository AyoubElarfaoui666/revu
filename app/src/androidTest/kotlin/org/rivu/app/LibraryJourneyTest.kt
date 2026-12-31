package org.rivu.app

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*

class LibraryJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Before fun launch() {
        context.getSharedPreferences("rivu_library", Context.MODE_PRIVATE).edit().clear().commit()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        var ready = false
        compose.waitUntil(10_000) { scenario.onActivity { ready = ViewModelProvider(it)[RivuViewModel::class.java].libraryReady }; ready }
    }
    @After fun close() { kotlinx.coroutines.runBlocking { LibraryStore(context).awaitWrites() }; scenario.close() }
    private fun persisted() { kotlinx.coroutines.runBlocking { LibraryStore(context).awaitWrites() } }

    @Test fun createPlaylistThroughUiAndKeepItAcrossActivityRestart() {
        compose.onNodeWithContentDescription(context.getString(R.string.you)).performClick()
        compose.onNodeWithText("New playlist").performClick()
        compose.onNodeWithText("Playlist name").performTextInput("Weekend watching")
        compose.onNodeWithText("Create", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Weekend watching").assertIsDisplayed()
        scenario.recreate()
        compose.onNodeWithText("Weekend watching").assertIsDisplayed()
        persisted()
        assertEquals("Weekend watching", LibraryStore(context).read().playlists.single().name)
    }
    @Test fun savedVideoSurvivesPersistenceAndAppearsInWatchLater() {
        val clip = Video("https://www.youtube.com/watch?v=test-fixture", "Library persistence fixture", author = "Rivu test", duration = 90)
        scenario.onActivity {
            val vm = ViewModelProvider(it)[RivuViewModel::class.java]
            vm.toggleSave(clip)
            vm.navigate(Route(RouteKind.SAVED))
        }
        compose.onNodeWithText(clip.title).assertIsDisplayed()
        persisted()
        assertEquals(clip, LibraryStore(context).read().saved.single())
        scenario.recreate()
        compose.onNodeWithText(clip.title).assertIsDisplayed()
    }
    @Test fun localPlaylistCanBeReorderedAndRenamed() {
        lateinit var model: RivuViewModel
        val first = Video("fixture-first", "First fixture")
        val second = Video("fixture-second", "Second fixture")
        scenario.onActivity {
            model = ViewModelProvider(it)[RivuViewModel::class.java]
            model.addPlaylist("Weekend", first)
            val playlist = model.library.playlists.single()
            model.addToPlaylist(playlist.id, second)
            model.navigate(Route(RouteKind.LOCAL_PLAYLIST, playlist.id, playlist.name))
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Added to playlist").fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("Playlist created").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithContentDescription("More options for Second fixture").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Move up").performScrollTo().performClick()
        scenario.onActivity { assertEquals(listOf(second, first), model.library.playlists.single().videos) }
        compose.onNodeWithText("Rename").performScrollTo().performClick()
        compose.onNodeWithText("New name").performTextInput("New weekend")
        compose.onNodeWithText("Save", useUnmergedTree = true).performClick()
        scenario.onActivity {
            assertEquals("New weekend", model.library.playlists.single().name)
            model.playPlaylist(model.library.playlists.single().videos)
            val queue = model.playlistQueue
            model.retryVideo()
            assertEquals("Retry keeps the remaining playlist", queue, model.playlistQueue)
            assertEquals(0, model.playlistPosition)
            model.closePlayer()
        }
        persisted()
    }
    @Test fun themeSelectionPersistsAndSearchAcceptsText() {
        compose.onNodeWithContentDescription(context.getString(R.string.you)).performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Dark").performClick()
        persisted()
        assertEquals("dark", LibraryStore(context).read().theme)
        compose.onNodeWithContentDescription("Search", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("Search input").performTextInput("nature")
        compose.onNodeWithContentDescription("Submit search").assertExists()
        compose.onNodeWithContentDescription("Voice search").assertExists()
    }

    @Test fun feedPreviewPreferencePersists() {
        compose.onNodeWithContentDescription(context.getString(R.string.you)).performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Playback in feeds").performScrollTo().performClick()
        compose.onNodeWithText("Off").performClick()
        persisted()
        assertEquals(FeedPreviewMode.OFF, LibraryStore(context).read().feedPreview)
        scenario.recreate()
        assertEquals(FeedPreviewMode.OFF, LibraryStore(context).read().feedPreview)
    }

    @Test fun mixedWatchLaterShowsVideosAndShortsInSeparateViews() {
        val regular = Video("https://example.com/long", "Long fixture", duration = 120)
        val short = Video("https://example.com/short", "Short fixture", duration = 20, short = true)
        scenario.onActivity {
            val model = ViewModelProvider(it)[RivuViewModel::class.java]
            model.toggleSave(regular)
            model.toggleSave(short)
            model.navigate(Route(RouteKind.SAVED))
        }
        compose.onNodeWithText("Long fixture").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Short fixture").assertDoesNotExist()
        compose.onNode(hasText("Shorts") and hasAnyAncestor(hasScrollAction())).performScrollTo().performClick()
        compose.onNodeWithText("Short fixture").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Long fixture").assertDoesNotExist()
        persisted()
        assertEquals(listOf(short, regular), LibraryStore(context).read().saved)
    }

    @Test fun saveSheetCanAddToAndRemoveFromSeveralPlaylists() {
        lateinit var model: RivuViewModel
        val video = Video("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "Picker fixture")
        scenario.onActivity {
            model = ViewModelProvider(it)[RivuViewModel::class.java]
            model.addPlaylist("First collection", null)
            model.addPlaylist("Second collection", null)
            model.playlistVideo = video
        }
        compose.onNodeWithText("First collection").performClick()
        compose.onNodeWithText("Second collection").performClick()
        scenario.onActivity { assertTrue(model.library.playlists.all { it.videos == listOf(video) }) }
        compose.onNodeWithText("First collection").performClick()
        scenario.onActivity {
            assertTrue(model.library.playlists.first { it.name == "First collection" }.videos.isEmpty())
            assertEquals(listOf(video), model.library.playlists.first { it.name == "Second collection" }.videos)
        }
        compose.onNodeWithText("Done").performClick()
        scenario.onActivity { assertNull(model.playlistVideo) }
    }

    @Test fun sortedPlaylistPlaysInDisplayedOrderWithoutChangingManualOrder() {
        lateinit var model: RivuViewModel
        val first = Video("https://example.com/first", "First", views = 10)
        val second = Video("https://example.com/second", "Second", views = 100)
        scenario.onActivity {
            model = ViewModelProvider(it)[RivuViewModel::class.java]
            model.addPlaylist("Sorting fixture", first)
            val playlist = model.library.playlists.single()
            model.addToPlaylist(playlist.id, second)
            model.navigate(Route(RouteKind.LOCAL_PLAYLIST, playlist.id, playlist.name))
        }
        compose.onNodeWithText("Manual").performClick()
        compose.onNodeWithText("Most popular").performClick()
        compose.onNodeWithText("Play all").performClick()
        scenario.onActivity {
            assertEquals(listOf(first, second), model.library.playlists.single().videos)
            assertEquals(listOf(second, first), model.playlistQueue)
            model.closePlayer()
        }
    }

    @Test fun playlistVideosAndShortsOpenInSeparatePlayers() {
        val first = Video("https://example.com/first", "First")
        val short = Video("https://example.com/short", "Short", short = true)
        val last = Video("https://example.com/last", "Last")
        scenario.onActivity {
            val model = ViewModelProvider(it)[RivuViewModel::class.java]
            model.playPlaylist(listOf(first, short, last))
            assertEquals(listOf(first, last), model.playlistQueue)
            model.playPlaylist(listOf(first, short, last), 1)
            assertEquals(RouteKind.SHORTS, model.route.kind)
            assertTrue(model.selected?.short == true)
            assertTrue(model.playlistQueue.isEmpty())
            model.closePlayer()
        }
    }
}
