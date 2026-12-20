package org.rivu.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.After
import org.junit.Test

/** Explicitly opt in: RIVU_LIVE_TEST=1 ./gradlew testDebugUnitTest --tests '*ExtractorLiveTest'. */
class ExtractorLiveTest {
    private lateinit var repository: ExtractorRepository
    @Before fun setup() {
        assumeTrue("Live YouTube test is opt-in", System.getenv("RIVU_LIVE_TEST") == "1")
        repository = ExtractorRepository("MA")
    }
    @After fun close() { if (::repository.isInitialized) repository.close() }
    @Test fun liveSearchPaginatesAndReturnsPlayableVideoDetails() = runBlocking {
        val start=System.nanoTime()
        val route=Route(RouteKind.SEARCH, "nature documentary")
        val first = repository.first(route)
        val cold=(System.nanoTime()-start)/1e6
        val warm=List(20) {
            val time=System.nanoTime()
            assertSame(first,repository.first(route))
            (System.nanoTime()-time)/1e6
        }.sorted()
        println("RIVU_SEARCH cold=$cold warm=$warm")
        assertTrue("Search returned videos", first.state.items.any { it.kind == ItemKind.VIDEO })
        assertTrue("Search exposes a next page", first.state.hasMore)
        val second = repository.more(first.cursor!!)
        assertTrue("Next page contains new videos", second.state.items.any { item -> first.state.items.none { it.url == item.url } })
        val details = repository.stream(first.state.items.first { it.kind == ItemKind.VIDEO }.url)
        assertTrue("Title is present", details.name.isNotBlank())
        assertTrue("Extractor returns playable media", details.hlsUrl.isNotBlank() || details.videoStreams.isNotEmpty() || details.videoOnlyStreams.isNotEmpty())
        val cachedStart = System.nanoTime()
        val cached = repository.stream(first.state.items.first { it.kind == ItemKind.VIDEO }.url)
        val cachedMs = (System.nanoTime() - cachedStart) / 1_000_000.0
        assertSame("Reopening shares the unexpired extracted details", details, cached)
        println("RIVU_CACHE: cached_stream_ms=$cachedMs")
        println("RIVU_LIVE: search=${first.state.items.size}, next=${second.state.items.size}, combined=${details.videoStreams.size}, separate=${details.videoOnlyStreams.size}, hls=${details.hlsUrl.isNotBlank()}")
        val related = details.relatedItems.filterIsInstance<org.schabi.newpipe.extractor.stream.StreamInfoItem>().firstOrNull()
        println("RIVU_THUMBNAILS: ${related?.thumbnails?.joinToString { "${it.width}x${it.height}" }}")
    }
    @Test fun liveChannelSearchOpensChannelVideos() = runBlocking {
        val search = repository.first(Route(RouteKind.SEARCH, "NASA", filter = "channels"))
        val channel = search.state.items.first { it.kind == ItemKind.CHANNEL }
        val result = repository.first(Route(RouteKind.CHANNEL, channel.url))
        assertTrue(result.state.title.isNotBlank())
        assertTrue(result.state.items.isNotEmpty())
        assertTrue("Channel rows should retain their creator avatar", result.state.items.filter { it.kind == ItemKind.VIDEO }.all { it.avatar.isNotBlank() })
        println("RIVU_LIVE: channel=${result.state.title}, videos=${result.state.items.size}")
        assertTrue("Channel should expose its video tab", "videos" in result.state.channelTabs)
        assertTrue("Channel should expose its About section", "about" in result.state.channelTabs)
        if ("livestreams" in result.state.channelTabs) {
            val liveTab = repository.first(Route(RouteKind.CHANNEL, channel.url, filter = "livestreams"))
            assertTrue("The live tab retains channel information", liveTab.state.title.isNotBlank())
        }
    }
    @Test fun shortsDiscoveryReturnsIdentifiedShorts() = runBlocking {
        val batches = java.util.concurrent.CopyOnWriteArrayList<List<Video>>()
        val result = repository.first(Route(RouteKind.SHORTS)) { batches.add(it) }
        assertTrue("Shorts discovery must return real identified Shorts", result.state.items.any { it.short })
        assertTrue("A usable batch is emitted before all discovery sources finish", batches.any { it.isNotEmpty() })
        val creators = result.state.items.map { it.authorUrl.ifBlank { it.author } }.filter { it.isNotBlank() }.toSet()
        assertTrue("Discovery should contain more than one creator when the sources are available", creators.size >= 2)
        println("RIVU_LIVE: shorts=${result.state.items.count { it.short }}, creators=${creators.size}, total=${result.state.items.size}")
    }
    @Test fun liveBroadcastProvidesAUsableStreamCandidate() = runBlocking {
        val videos = repository.first(Route(RouteKind.SEARCH, "live now")).state.items.filter { it.kind == ItemKind.VIDEO && it.duration < 0 }
        assertTrue("Search should return currently live broadcasts", videos.isNotEmpty())
        val failures = mutableListOf<String>()
        val details = videos.take(8).firstNotNullOfOrNull { video ->
            cancellableResult { repository.stream(video.url) }.fold(
                onSuccess = { if (it.streamType == org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM && PlaybackSources(it).candidates("Auto").isNotEmpty()) it else null },
                onFailure = { failures.add(it.javaClass.simpleName); null })
        }
        assertNotNull("No live candidate could be extracted: ${failures.joinToString()}", details)
        details!!
        println("RIVU_LIVE_BROADCAST: candidates=${PlaybackSources(details).candidates("Auto").size}, hls=${details.hlsUrl.isNotBlank()}")
    }

    @Test fun discoveryPagesOnlyContainActiveBroadcasts() = runBlocking {
        val first = repository.first(Route(RouteKind.HOME, "live now", "Live"))
        assertTrue("Live discovery must not include recordings", first.state.items.all { it.isLiveNow() })
        val second = first.cursor?.takeIf { first.state.hasMore }?.let { repository.more(it) }
        assertTrue("Live continuation must not include recordings", second?.state?.items.orEmpty().all { it.isLiveNow() })
        assertTrue("Expected at least one active broadcast across the first pages", first.state.items.isNotEmpty() || second?.state?.items?.isNotEmpty() == true)
    }

    @Test fun searchWithShortsFilterReturnsPlayableShorts() = runBlocking {
        val result = repository.first(Route(RouteKind.SEARCH, "coding", "coding", "shorts"))
        val shorts = searchItemsForType(result.state.items, "shorts")
        println("RIVU_LIVE_SHORTS_SEARCH: total=${result.state.items.size}, shorts=${shorts.size}")
        assertTrue("Search filtered by Shorts should return real identified Shorts", shorts.isNotEmpty())
        val details = repository.stream(shorts.first().url)
        assertTrue("Short from Search should expose playable stream candidates", PlaybackSources(details).candidates("Auto").isNotEmpty())
    }
}
