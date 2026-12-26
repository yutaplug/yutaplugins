package com.github.yutaplug.fixes.christmas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class ScenePickTest {
    private val all = Scene.values().toList()

    @Test
    fun picksDifferentOnesFromThoseThatAreOn() {
        val on = listOf(Scene.STARS, Scene.SNOW, Scene.PILE)
        val seen = HashSet<Scene>()
        var seed = 0L
        while (seed < 200) {
            val picked = Scene.pick(on, null, Random(seed))
            assertEquals(Scene.PICKED, picked.toSet().size)
            assertTrue(on.containsAll(picked))
            assertEquals(picked.sorted(), picked)
            seen.addAll(picked)
            seed++
        }
        assertEquals(on.toSet(), seen)
    }

    @Test
    fun alwaysHasTheWantedOne() {
        var seed = 0L
        while (seed < 50) {
            assertTrue(Scene.SLEIGH in Scene.pick(all, Scene.SLEIGH, Random(seed)))
            seed++
        }
    }

    @Test
    fun takesWhatThereIs() {
        assertEquals(listOf(Scene.SNOW), Scene.pick(listOf(Scene.SNOW), null, Random(1)))
        assertEquals(emptyList<Scene>(), Scene.pick(emptyList(), null, Random(1)))
        assertEquals(listOf(Scene.SNOW), Scene.pick(listOf(Scene.SNOW), Scene.PILE, Random(1)))
    }
}
