package org.rivu.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DiscoveryPersistenceTest {
    @Test fun liveAndDismissalFlagsSurviveRestartAndOlderEntriesRemainReadable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("rivu_library", Context.MODE_PRIVATE)
        val store = LibraryStore(context)
        store.awaitWrites()
        val before = prefs.getString("library", null)
        try {
            val stream = Video("live", "Live stream", duration = -1, liveNow = true)
            val dismissed = ViewSignal("hidden", skipped = true, title = "Hidden clip", short = true, dismissed = true)
            store.write(LibraryData(history = listOf(stream), signals = listOf(dismissed)))
            val restored = LibraryStore(context).read()
            assertTrue(restored.history.single().isLiveNow())
            assertTrue(restored.signals.single().dismissed)

            prefs.edit().putString("library", """{"history":[{"url":"old","title":"Old","duration":-1}],"signals":[{"url":"old","skipped":true}]}""").commit()
            val old = LibraryStore(context).read()
            assertFalse(old.history.single().isLiveNow())
            assertTrue(old.signals.single().skipped)
            assertFalse(old.signals.single().dismissed)
        } finally {
            val edit = prefs.edit()
            if (before == null) edit.remove("library") else edit.putString("library", before)
            edit.commit()
        }
    }
}
