package org.rivu.app

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class PreflightJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun foregroundLearningAndPrivateLiveBoundaries() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("disposable") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LibraryStore(context)
        val old = store.read()
        val channel = "https://www.youtube.com/channel/UC" + "T".repeat(22)
        val sub = Subscription(channel, "Fixture", "")
        try {
            store.write(LibraryData(prefs = Preferences(ai = true)))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm: RivuViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[RivuViewModel::class.java] }
                compose.waitUntil(30000) { vm.libraryReady }
                scenario.onActivity {
                    val live = Video("https://youtu.be/LIVEtest001", "Live fixture", author = sub.name,
                        authorUrl = sub.url, liveNow = true, observed = System.currentTimeMillis())
                    vm.impressions(listOf(live.url, canonicalVideoUrl(live.url)))
                    assertEquals(1, vm.library.prefs.impressions[canonicalVideoUrl(live.url)])
                    vm.toggleLike(live.copy(liveNow = false))
                    assertTrue(vm.semantic.active)
                    vm.subscribe(sub)
                    assertTrue(vm.semantic.active)
                    vm.updateSubscribedChannelLive(channel, sub.name, live.copy(observed = live.observed - LIVE_TTL_MS))
                    assertFalse(vm.isSubscribedChannelLive(channel, sub.name))
                    vm.updateSubscribedChannelLive(channel, sub.name, live)
                    assertTrue(vm.isSubscribedChannelLive(channel, sub.name))
                    vm.updateSubscribedChannelLive(channel, sub.name, live.copy(authorUrl = channel.replace('T', 'X')))
                    assertEquals(channel, vm.liveSubscribedChannels.values.single().authorUrl)
                    vm.updateSubscribedChannelLive(channel, sub.name, live.copy(observed = live.observed - LIVE_TTL_MS))
                    assertTrue(vm.isSubscribedChannelLive(channel, sub.name))
                    assertFalse(vm.isSubscribedChannelLive(channel.replace('T','X'), sub.name))
                    vm.feeds[Route.live().key] = FeedState(items = listOf(live))
                    vm.updateSubscribedChannelLive(channel, sub.name, null)
                    assertTrue(vm.feeds.getValue(Route.live().key).items.isEmpty())
                    vm.updateSubscribedChannelLive(channel, sub.name, live)
                    vm.preferences(vm.library.prefs.copy(privateMode = true))
                    assertFalse(vm.semantic.active)
                    assertTrue(vm.liveSubscribedChannels.isEmpty())
                    vm.updateSubscribedChannelLive(channel, sub.name, live)
                    assertTrue(vm.liveSubscribedChannels.isEmpty())
                    vm.preferences(vm.library.prefs.copy(privateMode = false))
                    assertTrue(vm.semantic.active)
                }
            }
        } finally {
            runBlocking { store.awaitWrites() }
            store.write(old)
        }
    }
}
