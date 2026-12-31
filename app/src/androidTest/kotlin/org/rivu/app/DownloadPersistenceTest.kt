package org.rivu.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadPersistenceTest {
    @Test fun completedDownloadSurvivesAnOlderLibrarySnapshotAndMatchesTheVideo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("rivu_library", Context.MODE_PRIVATE)
        val store = LibraryStore(context)
        store.awaitWrites()
        val id = 8765432101001L
        val key = "download_state:$id"
        val oldLibrary = prefs.getString("library", null)
        val oldState = prefs.getString(key, null)
        try {
            val video = Video("https://www.youtube.com/watch?v=aaaaaaaaaaa", "Example")
            val stale = LibraryData(downloads = listOf(DownloadEntry(id, video, state = DownloadState.QUEUED)))
            store.write(stale)
            store.recordDownloadState(id, video.url, DownloadState.COMPLETED, "content://downloads/42")
            // A UI save can have been queued before the worker completed.
            store.writeAsync(stale.copy(liked = listOf(video)))
            store.awaitWrites()
            val restored = LibraryStore(context).read()
            assertEquals(listOf(video), restored.liked)
            assertEquals(DownloadState.COMPLETED, restored.downloads.single().state)
            assertEquals("content://downloads/42", restored.downloads.single().fileUri)

            // An unrelated entry with the same numeric ID must not inherit it.
            val other = video.copy(url = "https://www.youtube.com/watch?v=bbbbbbbbbbb")
            store.write(stale.copy(downloads = listOf(DownloadEntry(id, other, state = DownloadState.QUEUED))))
            assertEquals(DownloadState.QUEUED, LibraryStore(context).read().downloads.single().state)

            store.clearDownloadState(id)
            store.write(stale)
            assertEquals(DownloadState.QUEUED, LibraryStore(context).read().downloads.single().state)
        } finally {
            store.awaitWrites()
            prefs.edit().apply {
                if (oldLibrary == null) remove("library") else putString("library", oldLibrary)
                if (oldState == null) remove(key) else putString(key, oldState)
            }.commit()
        }
    }

    @Test fun cancellationPreventsLateWorkerStateFromReturning() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("rivu_library", Context.MODE_PRIVATE)
        val specs = context.getSharedPreferences("rivu_download_specs", Context.MODE_PRIVATE)
        val id = 8765432101002L
        val stateKey = "download_state:$id"
        val specKey = "spec:$id"
        val oldState = prefs.getString(stateKey, null)
        val oldSpec = specs.getString(specKey, null)
        val url = "https://www.youtube.com/watch?v=ccccccccccc"
        try {
            specs.edit().putString(specKey, JSONObject().put("videoUrl", url).toString()).commit()
            MediaDownloader.persistFinalState(context, id, DownloadState.COMPLETED, "content://downloads/43")
            assertTrue(prefs.contains(stateKey))
            MediaDownloader.cancel(context, id)
            MediaDownloader.persistFinalState(context, id, DownloadState.FAILED, "")
            assertFalse(prefs.contains(stateKey))
        } finally {
            prefs.edit().apply { if (oldState == null) remove(stateKey) else putString(stateKey, oldState) }.commit()
            specs.edit().apply { if (oldSpec == null) remove(specKey) else putString(specKey, oldSpec) }.commit()
            MediaDownloader.clearProgress(id)
        }
    }
}
