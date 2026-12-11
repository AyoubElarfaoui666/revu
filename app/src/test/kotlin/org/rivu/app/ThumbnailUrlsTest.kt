package org.rivu.app

import org.junit.Assert.*
import org.junit.Test

class ThumbnailUrlsTest {
    @Test fun upgradesYouTubesSmallSignedThumbnails() {
        assertEquals("https://i.ytimg.com/vi/1iCApDKS3Bs/hq720.jpg",
            sharperYouTubeThumbnail("https://i.ytimg.com/vi/1iCApDKS3Bs/hqdefault.jpg?sqp=small&rs=signed"))
    }
    @Test fun leavesUnknownOrInvalidHostsUntouched() {
        assertNull(sharperYouTubeThumbnail("https://example.com/vi/1iCApDKS3Bs/hqdefault.jpg"))
        assertNull(sharperYouTubeThumbnail("https://i.ytimg.com/vi/not-an-id/hqdefault.jpg"))
    }
    @Test fun upgradesSmallChannelImagesWithoutAlteringUnknownHostsOrLargeImages() {
        assertEquals("https://yt3.ggpht.com/avatar=s320-c-k-c0x00ffffff-no-rj", sharperYouTubeAvatar("https://yt3.ggpht.com/avatar=s88-c-k-c0x00ffffff-no-rj"))
        assertNull(sharperYouTubeAvatar("https://yt3.ggpht.com/avatar=s800-c"))
        assertNull(sharperYouTubeAvatar("https://example.com/avatar=s88-c"))
    }
}
