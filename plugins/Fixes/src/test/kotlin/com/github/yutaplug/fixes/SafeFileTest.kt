package com.github.yutaplug.fixes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class SafeFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val file get() = File(folder.root, "Fixes.json")
    private var damaged = 0

    /** Windows' rename doesn't replace files like Android's does. */
    private fun safe(swaps: Boolean = true) = SafeFile(file) { from, to ->
        if (swaps) Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        swaps
    }

    private fun read(): String? = safe().read({ JSONObject(it).getString("a") }, { damaged++ })

    @Test
    fun savesAndReplaces() {
        safe().write("""{"a":"1"}""")
        safe().write("""{"a":"2"}""")
        assertEquals("2", read())
        assertEquals(0, damaged)
        assertEquals(1, folder.root.list()!!.size)
    }

    /** What Aliucord's own saving leaves behind when the app closes in the middle. */
    @Test
    fun damagedFileUsesTheCopy() {
        safe().write("""{"a":"1"}""")
        safe().keepCopy("""{"a":"1"}""")
        for (text in listOf("", "{\"a\":\"")) {
            file.writeText(text)
            assertEquals("1", read())
        }
        assertEquals(2, damaged)
    }

    @Test
    fun damagedWithoutACopy() {
        file.writeText("")
        assertNull(read())
        assertEquals(1, damaged)
    }

    /** Deleting the file is how settings are reset by hand. */
    @Test
    fun deletedFileStaysReset() {
        safe().keepCopy("""{"a":"1"}""")
        assertNull(read())
        assertEquals(0, damaged)
    }

    /** The app closed after writing part of the new version: the old one is still there. */
    @Test
    fun leftoverIsIgnored() {
        safe().write("""{"a":"1"}""")
        File(file.path + ".tmp").writeText("{\"a")
        assertEquals("1", read())
        safe().write("""{"a":"2"}""")
        assertEquals("2", read())
    }

    @Test
    fun storageThatCannotSwap() {
        safe(false).write("""{"a":"1"}""")
        safe(false).write("""{"a":"2"}""")
        assertEquals("2", read())
        assertEquals(1, folder.root.list()!!.size)
    }

    @Test
    fun failedSaveKeepsTheOldVersion() {
        safe().write("""{"a":"1"}""")
        // Can't be written to, like when the storage is full.
        assertTrue(File(file.path + ".tmp").mkdir())
        try {
            safe().write("""{"a":"2"}""")
            fail()
        } catch (_: IOException) {
        }
        assertEquals("1", read())
        assertFalse(File(file.path + ".tmp").exists())
    }
}
