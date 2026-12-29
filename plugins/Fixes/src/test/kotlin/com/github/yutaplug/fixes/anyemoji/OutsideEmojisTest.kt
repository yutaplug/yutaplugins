package com.github.yutaplug.fixes.anyemoji

import org.junit.Assert.assertEquals
import org.junit.Test

class OutsideEmojisTest {
    private val cat = OutsideEmoji(859801776232202280L, "cat", false)
    private val otherCat = OutsideEmoji(392938283556143104L, "Cat", true)
    private val all = listOf(cat, otherCat)

    @Test
    fun saving() {
        val read = OutsideEmojis.read(OutsideEmojis.write(all))
        assertEquals(all.map { it.tag }, read.map { it.tag })
        assertEquals(0, OutsideEmojis.read("").size)
        assertEquals(0, OutsideEmojis.read("x s cat\n12 s\n12 s ").size)
    }

    @Test
    fun naming() {
        assertEquals(listOf("cat", "Cat-3104"), OutsideEmojis.shownNames(all, emptySet()))
        assertEquals(listOf("cat-2280", "Cat-3104"), OutsideEmojis.shownNames(all, setOf("cat")))
    }

    @Test
    fun resolving() {
        fun send(text: String) = OutsideEmojis.resolve(text, all)
        assertEquals("<:cat:859801776232202280> ", send(":cat: "))
        assertEquals("a<:cat:859801776232202280><a:Cat:392938283556143104>b", send("a:cat-2280::Cat-3104:b"))
        assertEquals(":dog<:cat:859801776232202280>", send(":dog:cat:"))
        for (same in listOf("hi", ":dog:", "`:cat:`", "```\n:cat:\n```", "\\:cat:", "<:cat:111111111111111111>", "10:30", ":")) {
            assertEquals(same, send(same))
        }
    }
}
