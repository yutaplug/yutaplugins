package com.github.yutaplug.fixes.readablenames

/**
 * Finds the nearest shade of a color that can be read on a background, by WCAG's contrast ratio: how much brighter
 * the lighter of the two is, from 1 (the same) to 21 (black and white).
 *
 * It works on the amounts of light a color is made of rather than on its numbers, where a shade has an exact answer:
 * multiplying all three makes it darker or lighter without changing its hue, and adding white the same way makes it
 * paler. So there's nothing to search for, and it's cheap enough to do for each name shown.
 */
internal object NameContrast {
    /** Added to both sides of the ratio by WCAG, for the light a screen reflects. */
    private const val FLARE = 0.05

    /** Aimed for a little over the wanted ratio, so rounding to whole color numbers doesn't end up under it. */
    private const val MARGIN = 1.03

    /** The light each of the 256 values of a color channel gives, from 0 to 1. */
    private val light = DoubleArray(256).also {
        var value = 0
        while (value < it.size) {
            val share = value / 255.0
            it[value] = if (share <= 0.04045) share / 12.92 else Math.pow((share + 0.055) / 1.055, 2.4)
            value++
        }
    }

    /** How bright [color] looks, from 0 (black) to 1 (white). Its alpha is ignored. */
    fun brightness(color: Int): Double =
        weigh(light[(color shr 16) and 0xFF], light[(color shr 8) and 0xFF], light[color and 0xFF])

    fun ratio(one: Double, other: Double): Double = (Math.max(one, other) + FLARE) / (Math.min(one, other) + FLARE)

    /**
     * [color], or when its contrast with a background of [behind]'s brightness is under [wanted], the shade of it that
     * reaches it: lighter on dark backgrounds, darker on light ones. The alpha stays.
     * On a middling background nothing may reach a [wanted] over 4.5: then it becomes white or black.
     */
    fun readable(color: Int, behind: Double, wanted: Double): Int {
        val own = brightness(color)
        if (ratio(own, behind) >= wanted) return color
        // To the side with more room; on any background one of them reaches at least 4.5.
        val lighter = ratio(1.0, behind) >= ratio(0.0, behind)
        val aim = wanted * MARGIN
        val target = if (lighter) (behind + FLARE) * aim - FLARE else (behind + FLARE) / aim - FLARE
        return shade(color, own, Math.max(0.0, Math.min(1.0, target)))
    }

    /** [color] made as bright as [target], from its brightness [own]. */
    private fun shade(color: Int, own: Double, target: Double): Int {
        var red = light[(color shr 16) and 0xFF]
        var green = light[(color shr 8) and 0xFF]
        var blue = light[color and 0xFF]
        var reached = own
        val strongest = Math.max(red, Math.max(green, blue))
        if (strongest > 0.0) {
            // As far as the color goes with its full strength.
            val times = Math.min(target / own, 1.0 / strongest)
            red *= times
            green *= times
            blue *= times
            reached *= times
        }
        if (reached < target) {
            // Brighter than that only by getting paler.
            val white = (target - reached) / (1.0 - reached)
            red += (1.0 - red) * white
            green += (1.0 - green) * white
            blue += (1.0 - blue) * white
        }
        return (color and OPAQUE) or (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
    }

    private fun channel(amount: Double): Int {
        val share = if (amount <= 0.0031308) amount * 12.92 else 1.055 * Math.pow(amount, 1 / 2.4) - 0.055
        return Math.max(0, Math.min(255, (share * 255 + 0.5).toInt()))
    }

    private fun weigh(red: Double, green: Double, blue: Double) = 0.2126 * red + 0.7152 * green + 0.0722 * blue

    private const val OPAQUE = -0x1000000
}
