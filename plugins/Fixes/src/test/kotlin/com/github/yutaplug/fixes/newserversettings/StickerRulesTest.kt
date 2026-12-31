package com.github.yutaplug.fixes.newserversettings

import com.github.yutaplug.fixes.newserversettings.stickers.ServerSticker
import com.github.yutaplug.fixes.newserversettings.stickers.StickerRules
import com.github.yutaplug.fixes.newserversettings.stickers.StickerRules.FileKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class StickerRulesTest {
    private fun numbers(count: Int): List<Int> {
        val all = ArrayList<Int>()
        while (all.size < count) all.add(all.size)
        return all
    }

    @Test
    fun fillsTheLevelsInOrder() {
        assertEquals(listOf(0, 0, 0, 0), StickerRules.byLevel(numbers(0)).map { it.size })
        assertEquals(listOf(5, 2, 0, 0), StickerRules.byLevel(numbers(7)).map { it.size })
        assertEquals(listOf(5, 10, 13, 0), StickerRules.byLevel(numbers(28)).map { it.size })
        assertEquals(listOf(5, 10, 15, 30), StickerRules.byLevel(numbers(60)).map { it.size })
        // Some servers have more than the levels give.
        val many = StickerRules.byLevel(numbers(70))
        assertEquals(40, many[3].size)
        assertEquals(15, many[2][0])
    }

    @Test
    fun countsTheSlotsOfALevel() {
        assertEquals(listOf(5, 15, 30, 60), listOf(0, 1, 2, 3).map { StickerRules.slotsAt(it) })
    }

    @Test
    fun saysWhatIsMissing() {
        assertNull(StickerRules.problem("cat", "", "1"))
        assertNull(StickerRules.problem("cat", "a cat", "1"))
        assertNotNull(StickerRules.problem("c", "", "1"))
        assertNotNull(StickerRules.problem("cat", "", ""))
        assertNotNull(StickerRules.problem("cat", "a", "1"))
    }

    private fun png(vararg parts: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        for (part in parts) {
            // 13 bytes in each, and a checksum.
            out.write(byteArrayOf(0, 0, 0, 13))
            out.write(part.toByteArray())
            out.write(ByteArray(17))
        }
        return out.toByteArray()
    }

    @Test
    fun tellsFilesByTheirContent() {
        assertEquals(FileKind.PNG, StickerRules.kindOf(png("IHDR", "IDAT", "acTL")))
        assertEquals(FileKind.APNG, StickerRules.kindOf(png("IHDR", "acTL", "IDAT")))
        assertEquals(FileKind.PNG, StickerRules.kindOf(png()))
        assertEquals(FileKind.GIF, StickerRules.kindOf("GIF89a".toByteArray()))
        assertEquals(FileKind.OTHER, StickerRules.kindOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertEquals(FileKind.OTHER, StickerRules.kindOf(ByteArray(0)))
    }

    @Test
    fun readsWhatDiscordSends() {
        val json = """{"id":"9","name":"cat","description":null,"tags":"123","format_type":4,"available":false,"user":{"id":"7"}}"""
        val sticker = ServerSticker.read(JSONObject(json))
        assertEquals("", sticker.description)
        assertEquals("123", sticker.tags)
        assertEquals(7L, sticker.authorId)
        assertFalse(sticker.available)
        val without = ServerSticker.read(JSONObject("""{"id":"9","name":"cat"}"""), JSONObject().put("id", "8"))
        assertEquals(8L, without.authorId)
        assertTrue(without.available)
        assertEquals(0L, ServerSticker.read(JSONObject("{}")).authorId)
    }

    @Test
    fun createExpressionsIsOnlyForYourOwn() {
        val creator = ExpressionRights(1L shl 43, 7L)
        assertTrue(creator.canCreate && creator.onlyOwn && creator.canChange(7L))
        assertFalse(creator.canManage || creator.canChange(8L))
        val manager = ExpressionRights(1L shl 30, 7L)
        assertTrue(manager.canChange(8L))
        assertFalse(manager.canCreate || manager.onlyOwn)
        val admin = ExpressionRights(1L shl 3, 7L)
        assertTrue(admin.canCreate && admin.canManage && !admin.onlyOwn)
        assertFalse(ExpressionRights(null, 7L).canChange(7L))
    }
}
