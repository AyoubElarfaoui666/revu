package org.rivu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaylistSortTest {
    private val unknown = Video("unknown", "Unknown metadata")
    private val older = Video("older", "Older", views = 50, uploadedAt = 100)
    private val newer = Video("newer", "Newer", views = 200, uploadedAt = 200)
    private val manual = listOf(unknown, older, newer)

    @Test fun sortingUsesKnownMetadataAndKeepsUnknownItemsLast() {
        assertEquals(listOf(newer, older, unknown), sortPlaylist(manual, PlaylistSort.POPULAR))
        assertEquals(listOf(newer, older, unknown), sortPlaylist(manual, PlaylistSort.NEWEST))
        assertEquals(listOf(older, newer, unknown), sortPlaylist(manual, PlaylistSort.OLDEST))
        assertEquals(listOf(unknown, older, newer), sortPlaylist(manual, PlaylistSort.MANUAL))
        assertEquals("Sorting must not change the stored manual order", listOf(unknown, older, newer), manual)
    }

    @Test fun playlistMembershipRecognizesEquivalentYoutubeLinks() {
        val watch = Video("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "Video")
        val shortLink = Video("https://youtu.be/aqz-KE-bpKQ", "Video")
        assertEquals(listOf(watch), playlistWithVideo(listOf(watch), shortLink, true))
        assertEquals(emptyList<Video>(), playlistWithVideo(listOf(watch), shortLink, false))
        assertEquals(listOf(watch), playlistWithVideo(emptyList(), watch, true))
    }

    @Test fun mixedCollectionSeparatesFormatsWithoutChangingStoredOrder() {
        val regular = Video("regular", "Regular video")
        val short = Video("short", "Short", short = true)
        val later = Video("later", "Another video")
        val items = listOf(regular, short, later)
        assertEquals(listOf(regular, later), collectionItemsByFormat(items, shorts = false))
        assertEquals(listOf(short), collectionItemsByFormat(items, shorts = true))
        assertEquals(listOf(regular, short, later), items)
    }

    @Test fun itemsFromAShortsTabRemainShortsEvenWhenMetadataIsMissing() {
        val creator = Subscription("https://example.com/channel", "Creator", "avatar")
        val video = Video("https://example.com/short", "Short with missing type")
        assertEquals(true, video.withCreatorFallback(creator, fromShortsTab = true).short)
        assertEquals(false, video.withCreatorFallback(creator).short)
        assertEquals(false, video.copy(kind = ItemKind.PLAYLIST).withCreatorFallback(creator, fromShortsTab = true).short)
    }
}
