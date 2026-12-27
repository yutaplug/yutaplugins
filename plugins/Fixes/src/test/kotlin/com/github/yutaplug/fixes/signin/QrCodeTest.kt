package com.github.yutaplug.fixes.signin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class QrCodeTest {
    /** Each row of squares as a hexadecimal number. */
    private fun rows(text: String): String = QrCode.encode(text).joinToString(" ") { row ->
        java.lang.Long.toHexString(row.fold(0L) { number, dark -> number * 2 + (if (dark) 1 else 0) })
    }

    /** This one was read back with ZXing, the reader Discord 126.21 has, along with 300 random ones. */
    @Test
    fun sameAsTheOneThatScans() {
        assertEquals(
            "1fc4c0e7f 105c3c741 17505825d 1749ffc5d 175df0b5d 10552b441 1fd55557f 1649a00 1a63fa276 7ab3dce9 1f530ed09 " +
                "a9fa7a83 147630ac9 180a2135f 137e41e0a 7a69db6a 1cc59c471 5157658c 96f4c4ab e9d59dc8 35cb918a ea2f88c5 " +
                "1870df439 8a4c086b 16fdb01f0 178d311 1fd59cd5e 104dfd913 174ed25f3 175c5adf7 174c9513f 10529bdc0 1fdb401d2",
            rows("https://discord.com/ra/UZ0-kOVzXDZTFVV5_QlpURSO2BQHrtkKWHNpIGoDI0k"),
        )
    }

    @Test
    fun longestText() {
        assertEquals(QrCode.SIZE, QrCode.encode("x".repeat(QrCode.MAX_BYTES)).size)
        assertThrows(IllegalArgumentException::class.java) { QrCode.encode("x".repeat(QrCode.MAX_BYTES + 1)) }
    }
}
