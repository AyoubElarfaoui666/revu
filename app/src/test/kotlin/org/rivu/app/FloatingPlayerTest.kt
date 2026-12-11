package org.rivu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingPlayerTest {
    @Test fun snapsToTheQuadrantContainingMostOfThePlayer() {
        assertEquals(PlayerCorner.TOP_LEFT, playerCorner(0f, 0f, 200f, 100f, 400f, 800f))
        assertEquals(PlayerCorner.TOP_RIGHT, playerCorner(200f, 0f, 200f, 100f, 400f, 800f))
        assertEquals(PlayerCorner.BOTTOM_LEFT, playerCorner(0f, 700f, 200f, 100f, 400f, 800f))
        assertEquals(PlayerCorner.BOTTOM_RIGHT, playerCorner(200f, 700f, 200f, 100f, 400f, 800f))
        assertEquals(PlayerCorner.BOTTOM_RIGHT, playerCorner(101f, 351f, 200f, 100f, 400f, 800f))
        assertEquals(PlayerCorner.TOP_LEFT, playerCorner(99f, 349f, 200f, 100f, 400f, 800f))
    }
}
