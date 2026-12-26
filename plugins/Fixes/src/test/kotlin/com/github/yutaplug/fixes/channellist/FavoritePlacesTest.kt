package com.github.yutaplug.fixes.channellist

import com.github.yutaplug.fixes.ProtoMessage
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class FavoritePlacesTest {
    private fun entry(id: Long, type: Long, position: Long, parent: Long = 0L, name: String = ""): ByteArray {
        val value = ByteArrayOutputStream()
        if (name.isNotEmpty()) value.write(ProtoMessage.text(1, name))
        value.write(ProtoMessage.varint(2, type))
        if (position != 0L) value.write(ProtoMessage.varint(3, position))
        if (parent != 0L) value.write(ProtoMessage.fixed64(4, parent))
        val pair = ByteArrayOutputStream()
        pair.write(ProtoMessage.fixed64(1, id))
        pair.write(ProtoMessage.nested(2, value.toByteArray()))
        return ProtoMessage.nested(1, pair.toByteArray())
    }

    private fun layout(vararg entries: ByteArray): FavoriteLayout {
        val section = ByteArrayOutputStream()
        for (entry in entries) section.write(entry)
        return FavoriteLayout.of(ProtoMessage.read(section.toByteArray()))
    }

    /** The channels in [category] (0: in none), in the order they're shown. */
    private fun FavoriteLayout.shown(category: Long = 0L): List<Long> =
        places.entries.filter { it.value.category == category }.sortedBy { it.value.position }.map { it.key }

    @Test
    fun followsSavedPositions() {
        assertEquals(listOf(12L, 10L, 11L), layout(entry(10, 1, 5), entry(11, 1, 9), entry(12, 1, 2)).shown())
    }

    @Test
    fun samePositionKeepsSavedOrder() {
        assertEquals(listOf(12L, 11L, 10L), layout(entry(12, 1, 0), entry(11, 1, 0), entry(10, 1, 0)).shown())
    }

    @Test
    fun categoriesHaveTheirNamesOrderAndChannels() {
        val layout = layout(
            entry(1, 2, 8, name = "Later"),
            entry(2, 2, 3, name = "r/xc"),
            entry(10, 1, 1, parent = 1),
            entry(11, 1, 7, parent = 2),
            entry(12, 1, 6, parent = 2),
            entry(13, 1, 9),
        )
        assertEquals(listOf(2L, 1L), layout.categories.map { it.id })
        assertEquals(listOf("r/xc", "Later"), layout.categories.map { it.name })
        assertEquals(listOf(13L), layout.shown())
        assertEquals(listOf(12L, 11L), layout.shown(2))
        assertEquals(listOf(10L), layout.shown(1))
    }

    @Test
    fun missingCategoryCountsAsNone() {
        val layout = layout(entry(1, 2, 1), entry(11, 1, 1, parent = 1), entry(10, 1, 4, parent = 99))
        assertEquals(listOf(10L), layout.shown())
        assertEquals(listOf(11L), layout.shown(1))
    }

    @Test
    fun nothingSaved() {
        assertEquals(emptyList<Long>(), layout().shown())
        assertEquals(0, layout().categories.size)
    }
}
