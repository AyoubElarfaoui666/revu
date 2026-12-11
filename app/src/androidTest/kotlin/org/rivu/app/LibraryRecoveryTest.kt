package org.rivu.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryRecoveryTest {
    @Test fun corruptEntriesDoNotDiscardTheRestOfTheLibrary() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("rivu_library", Context.MODE_PRIVATE)
        val previous = prefs.getString("library", null)
        try {
            prefs.edit().putString("library", """{
                "history":[{"url":"https://example.com/good","title":"Good"},{"url":"bad"},42],
                "subscriptions":[{"url":"https://example.com/channel","name":"Channel"},{}],
                "playlists":[{"id":"1","name":"Saved","videos":[{}, {"url":"https://example.com/v","title":"Video"}]}],
                "searches":["useful",null,42],
                "theme":"dark"
            }""").commit()
            val library = LibraryStore(context).read()
            assertEquals(listOf("Good"), library.history.map { it.title })
            assertEquals(listOf("Channel"), library.subscriptions.map { it.name })
            assertEquals(listOf("Video"), library.playlists.single().videos.map { it.title })
            assertEquals(listOf("useful"), library.searches)
            assertEquals("dark", library.theme)
        } finally {
            val editor = prefs.edit()
            if (previous == null) editor.remove("library") else editor.putString("library", previous)
            editor.commit()
        }
    }
}
