package com.github.yutaplug.fixes.voice

/**
 * Where a zoomed picture may be, along one axis. The picture is [size] long with its middle at [middle] when it isn't
 * zoomed, inside a [frame] that's as long as the space it's shown in. The results are how far to move it, like
 * a view's translation.
 */
internal class ZoomMath(
    private val size: Float,
    private val middle: Float,
    private val frame: Float,
) {
    /** Zooming from [from] to [to] with the picture moved by [moved], keeping what's at [focus] where it is. */
    fun zoom(from: Float, to: Float, moved: Float, focus: Float): Float {
        val ratio = to / from
        return keep(moved * ratio + (focus - middle) * (1 - ratio), to)
    }

    /** [moved], or the nearest place that leaves no empty space the zoomed picture could fill. */
    fun keep(moved: Float, zoom: Float): Float {
        val half = size * zoom / 2
        // Still shorter than the frame: it stays where Discord put it.
        if (half * 2 <= frame) return 0f
        return Math.max(frame - half - middle, Math.min(half - middle, moved))
    }
}
