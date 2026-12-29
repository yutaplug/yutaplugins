package com.github.yutaplug.fixes.filenames

import org.junit.Assert.assertEquals
import org.junit.Test

class FileNamesTest {
    @Test
    fun putsTheTitleBeforeTheExtension() {
        assertEquals("Renran - \u51ac\u610f.m4a", FileNames.original("Renran_-_.m4a", "Renran - \u51ac\u610f"))
        assertEquals("\uc6b4\uba85 - Instrumental.m4a", FileNames.original("-_Instrumental.m4a", "\uc6b4\uba85 - Instrumental"))
        assertEquals("my files.tar.gz", FileNames.original("my_files.tar.gz", "my files.tar"))
    }

    @Test
    fun keepsWhatItCannotImprove() {
        assertEquals("a.png", FileNames.original("a.png", " "))
        assertEquals("song.MP3", FileNames.original("x.mp3", "song.MP3"))
        assertEquals("read me", FileNames.original("read_me", "read me"))
    }

    @Test
    fun keepsSpoilersHidden() {
        assertEquals("SPOILER_\u51ac.png", FileNames.original("SPOILER_.png", "\u51ac"))
        assertEquals("SPOILER_\u51ac.png", FileNames.original("SPOILER_.png", "SPOILER_\u51ac"))
    }

    @Test
    fun staysTheSameWhenReadAgain() {
        val once = FileNames.original("_.m4a", "\u51ac \u610f")
        assertEquals(once, FileNames.original(once, "\u51ac \u610f"))
    }

    @Test
    fun sendsTheNameAsItIs() {
        assertEquals("09 - \u51ac\u610f \ud83c\udfb5.m4a", FileNames.toSend("09 - \u51ac\u610f \ud83c\udfb5.m4a"))
        assertEquals("caf\u00e9.png", FileNames.toSend("caf\u00e9.png"))
        assertEquals("a_b_.png", FileNames.toSend("a\nb\u0000.png"))
    }
}
