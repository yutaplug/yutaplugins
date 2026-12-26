package com.github.yutaplug.fixes.christmas

import com.github.yutaplug.fixes.FixOption
import java.util.Collections
import java.util.Random

/** The effects to choose from, in the order they're drawn: the later ones are in front. */
internal enum class Scene(key: String, title: String, description: String) {
    NORTHERN_LIGHTS("christmasAurora", "Northern lights", "Slow green, blue and purple waves at the top."),
    STARS("christmasStars", "Twinkling stars", "With a shooting star now and then."),
    FROST("christmasFrost", "Frosty edges", "Ice that grows in from the corners."),
    SNOW("christmasSnow", "Snow", "Falling snowflakes."),
    TREATS("christmasTreats", "Gifts and treats", "Falling presents, candy canes and baubles."),
    SLEIGH("christmasSleigh", "Santa's sleigh", "Flies past with his reindeer."),
    LIGHTS("christmasLights", "Fairy lights", "A string of blinking lights under the bar at the top."),
    PILE("christmasPile", "Snow piling up", "On the chat box, until there's a snowman."),
    ;

    val option = FixOption(key, title, description, default = true)

    fun make(density: Float, endless: Boolean): Effect = when (this) {
        NORTHERN_LIGHTS -> NorthernLights()
        STARS -> Stars(density)
        FROST -> Frost()
        SNOW -> Snow(endless)
        TREATS -> Treats(density, endless)
        SLEIGH -> Sleigh(density)
        LIGHTS -> FairyLights()
        PILE -> SnowPile(density)
    }

    companion object {
        /** How many are picked at random: together they're still easy to look past. */
        const val PICKED = 2

        /** [PICKED] of the scenes that are [on], at random, with [wanted] among them if there is one. */
        fun pick(on: List<Scene>, wanted: Scene?, random: Random): List<Scene> {
            val left = ArrayList(on)
            Collections.shuffle(left, random)
            if (wanted != null && left.remove(wanted)) left.add(0, wanted)
            val picked = ArrayList(left.subList(0, Math.min(PICKED, left.size)))
            Collections.sort(picked)
            return picked
        }
    }
}
