package org.rivu.app

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ExtractionCacheTest {
    private fun scope(parent: CoroutineScope) = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))
    @Test fun concurrentWaitersShareWorkAndCanceledWaiterDoesNotCancelOthers() = runTest {
        val cache = ExtractionCache<String, String>(2, 1000, scope(backgroundScope))
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val first = async { cache.get("a") { calls++; gate.await(); "video" } }
        val second = async { cache.get("a") { error("must share first extraction") } }
        testScheduler.runCurrent()
        first.cancelAndJoin()
        gate.complete(Unit)
        assertEquals("video", second.await())
        assertEquals(1, calls)
    }
    @Test fun abandonedPrefetchIsCancelledAndAPlaybackRequestCanStartFresh() = runTest {
        val cache = ExtractionCache<String, String>(2, 1000, scope(backgroundScope))
        var cancelled = false
        val prefetch = launch {
            cache.get("a") {
                try { awaitCancellation() } finally { cancelled = true }
            }
        }
        testScheduler.runCurrent()
        prefetch.cancelAndJoin()
        testScheduler.runCurrent()
        assertTrue("Unobserved extraction should release its resources", cancelled)
        assertEquals("playback", cache.get("a") { "playback" })
    }
    @Test fun expiryAndLeastRecentlyUsedEvictionNeverServeAnExpiredUrl() = runTest {
        var now = 0L
        var loads = 0
        val cache = ExtractionCache<String, Int>(2, 1000, scope(backgroundScope)) { now }
        suspend fun get(key: String) = cache.get(key) { ++loads }
        assertEquals(1, get("a")); assertEquals(2, get("b"))
        assertEquals(1, get("a")) // a is more recent than b
        assertEquals(3, get("c")); assertEquals(4, get("b"))
        now = 1001
        assertEquals(5, get("b"))
    }
    @Test fun failuresCanBeRetriedAndExplicitInvalidationRefreshesResults() = runTest {
        val cache = ExtractionCache<String, Int>(2, 1000, scope(backgroundScope))
        assertTrue(runCatching { cache.get("a") { error("offline") } }.isFailure)
        assertEquals(1, cache.get("a") { 1 })
        cache.invalidate("a")
        assertEquals(2, cache.get("a") { 2 })
    }
    @Test fun pageMergePreservesOrderAndRemovesDuplicatesWithinBothPages() {
        val a = Video("a", "A"); val b = Video("b", "B"); val c = Video("c", "C")
        assertEquals(listOf(a, b, c), mergeVideos(listOf(a, a, b), listOf(b, c, c)))
    }
    @Test fun requestCancellationIsPropagatedInsteadOfBecomingAFeedError() {
        assertThrows(CancellationException::class.java) { cancellableResult { throw CancellationException("left route") } }
    }
}
