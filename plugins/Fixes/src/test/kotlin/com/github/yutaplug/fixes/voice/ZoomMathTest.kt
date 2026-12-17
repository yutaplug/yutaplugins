package com.github.yutaplug.fixes.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomMathTest {
    private fun same(expected: Float, actual: Float) = assertEquals(expected, actual, 0.01f)

    /** A picture as wide as the screen, 1000 px. */
    private val wide = ZoomMath(1000f, 500f, 1000f)

    /** A sideways picture on an upright screen: 600 px high in the middle of 2000. */
    private val low = ZoomMath(600f, 1000f, 2000f)

    /** Where a point of the picture is on screen. */
    private fun onScreen(
        point: Float,
        middle: Float,
        zoom: Float,
        moved: Float,
    ) = middle + (point - middle) * zoom + moved

    @Test
    fun whatsBetweenTheFingersStaysThere() {
        val moved = wide.zoom(1f, 2f, 0f, 300f)
        same(300f, onScreen(300f, 500f, 2f, moved))
        // Zooming further around another point keeps that one.
        val point = (800f - 500f - moved) / 2f + 500f
        same(800f, onScreen(point, 500f, 3f, wide.zoom(2f, 3f, moved, 800f)))
    }

    @Test
    fun theEdgesNeverComeInside() {
        // At 2x it can move by half the screen either way.
        same(500f, wide.keep(9000f, 2f))
        same(-500f, wide.keep(-9000f, 2f))
        same(120f, wide.keep(120f, 2f))
    }

    @Test
    fun zoomingOutAllTheWayPutsItBack() {
        same(0f, wide.zoom(2f, 1f, 500f, 900f))
        same(0f, low.zoom(4f, 1f, 200f, 1500f))
    }

    @Test
    fun aPictureLowerThanTheScreenStaysInTheMiddleUntilItFillsIt() {
        same(0f, low.keep(300f, 3f))
        same(0f, low.zoom(1f, 3f, 0f, 1200f))
        // 2400 px high at 4x: 200 px to spare on each side.
        same(200f, low.keep(300f, 4f))
        same(-200f, low.keep(-300f, 4f))
    }
}
