package org.rivu.app

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class ProfileJourneyTest {
    @get:Rule val compose=createEmptyComposeRule()
    @Test fun settingsAndPrivateSearch() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        Assume.assumeTrue(context.packageName.endsWith(".localtest") || context.packageName.endsWith(".uxstudy"))
        val store=LibraryStore(context)
        val previous=store.read()
        try {
            runBlocking { store.awaitWrites() }
            store.write(LibraryData())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var vm:RivuViewModel
                scenario.onActivity { vm=ViewModelProvider(it)[RivuViewModel::class.java] }
                compose.waitUntil(30000){vm.libraryReady}
                scenario.onActivity {vm.navigate(Route(RouteKind.SETTINGS))}
                compose.onNodeWithText("Recommendations & AI").performClick()
                compose.onNodeWithText("AI models").performClick()
                // A clean install starts in Lite. Selecting AI changes the mode
                // without downloading any model until the user explicitly opts in.
                val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
                compose.onNode(hasText("Lite") and radio).assertIsSelected()
                compose.onNode(hasText("AI") and radio).performScrollTo().performClick()
                compose.onNode(hasText("AI") and radio).assertIsSelected()
                ModeId.entries.forEach { mode ->
                    compose.onNode(hasText(mode.label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)).assertExists()
                }
                scenario.onActivity {
                    vm.preferences(vm.library.prefs.copy(privateMode=true))
                    val before=vm.library
                    val query="private fixture"
                    val search=Route(RouteKind.SEARCH,query,query,"all")
                    vm.feeds[search.key]=FeedState(items=listOf(Video("fixture","Private")))
                    vm.search(query)
                    vm.impression("fixture")
                    vm.feedback(Video("fixture","Private"),"negative")
                    assertEquals(before,vm.library)
                    vm.preferences(before.prefs.copy(privateMode=false))
                    assertFalse(vm.feeds.containsKey(search.key))
                    vm.preferences(vm.library.prefs.copy(paused=true))
                    vm.toggleLike(Video("ignored","Private"))
                    assertFalse(vm.library.profile().liked.any{it.url=="ignored"})
                    vm.clearRecommendations(true)
                    assertTrue(vm.library.profile().liked.isEmpty())
                    assertTrue(vm.library.liked.any{it.url=="ignored"})
                }
            }
        } finally { runBlocking { store.awaitWrites() }; store.write(previous) }
    }
}
