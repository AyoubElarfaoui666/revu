package org.rivu.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Bounded, expiring results; concurrent callers share one extraction. Failures are never cached. */
internal class ExtractionCache<K, V>(
    private val capacity: Int,
    private val ttlMillis: Long,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Entry<V>(val value: V, val expires: Long)
    private class Pending<V>(val task: Deferred<V>, var waiters: Int = 0)
    private val lock = Any()
    private val entries = LinkedHashMap<K, Entry<V>>(capacity, .75f, true)
    private val pending = mutableMapOf<K, Pending<V>>()

    suspend fun get(key: K, load: suspend () -> V): V {
        val request = synchronized(lock) {
            entries[key]?.let {
                if (clock() < it.expires) return it.value
                entries.remove(key)
            }
            val existing = pending[key]
            val request = existing ?: Pending(scope.async(start = CoroutineStart.LAZY) {
                load().also { value ->
                    synchronized(lock) {
                        coroutineContext.ensureActive()
                        entries[key] = Entry(value, clock() + ttlMillis)
                        while (entries.size > capacity) entries.remove(entries.keys.first())
                    }
                }
            }).also { created ->
                pending[key] = created
                created.task.invokeOnCompletion { synchronized(lock) {
                    if (pending[key] === created) pending.remove(key)
                } }
            }
            request.waiters++
            request
        }
        try {
            return request.task.await()
        } finally {
            synchronized(lock) {
                request.waiters--
                // Do not let abandoned prefetches occupy the limited extraction slots.
                if (request.waiters == 0 && !request.task.isCompleted) {
                    if (pending[key] === request) pending.remove(key)
                    request.task.cancel()
                }
            }
        }
    }

    fun invalidate(key: K) = synchronized(lock) {
        entries.remove(key)
        // Other screens may still be waiting for this in-flight request. Share it
        // until it completes. The last departing waiter still cancels abandoned work.
        Unit
    }
}

/** Preserve page order and remove duplicates in O(existing + incoming) time. */
internal fun mergeVideos(existing: List<Video>, incoming: List<Video>): List<Video> {
    val seen = HashSet<String>(existing.size + incoming.size)
    return buildList(existing.size + incoming.size) {
        existing.forEach { if (seen.add(canonicalVideoUrl(it.url))) add(it) }
        incoming.forEach { if (seen.add(canonicalVideoUrl(it.url))) add(it) }
    }
}
