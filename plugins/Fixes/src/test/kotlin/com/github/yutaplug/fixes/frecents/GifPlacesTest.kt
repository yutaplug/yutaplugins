package com.github.yutaplug.fixes.frecents

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifPlacesTest {
    /** A tall GIF first, with the short ones next to it until its column is the shortest. */
    private val places = GifPlaces(intArrayOf(500, 100, 200, 190, 50, 60), 2, 10)

    @Test
    fun fillsTheShortestColumn() {
        assertArrayEquals(intArrayOf(0, 1, 1, 1, 0, 1), places.columnOf)
        assertArrayEquals(intArrayOf(0, 0, 110, 320, 510, 520), places.tops)
        assertEquals(590, places.height)
    }

    @Test
    fun findsWhatIsOnScreen() {
        // The tall one still reaches into the screen, the one next to it doesn't.
        assertEquals(0, places.firstBelow(400))
        assertTrue(places.isBetween(0, 400, 515))
        assertFalse(places.isBetween(2, 400, 515))
        assertEquals(5, places.firstFrom(515))
        // Below the tall one's end.
        assertEquals(3, places.firstBelow(505))
        assertEquals(6, places.firstBelow(1000))
        assertEquals(6, places.firstFrom(1000))
    }
}
