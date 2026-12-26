package com.github.yutaplug.fixes.logs

import org.junit.Assert.assertEquals
import org.junit.Test

class LogSecretsTest {
    @Test
    fun hidesACallsKeyAndKeepsTheRest() {
        assertEquals(
            "data={\"audio_codec\":\"opus\",\"secret_key\":‹hidden›,\"mode\":\"lite\"}",
            LogSecrets.hide("data={\"audio_codec\":\"opus\",\"secret_key\":[12,236,162,0],\"mode\":\"lite\"}"),
        )
    }

    @Test
    fun hidesAKeyWrittenAsAKotlinField() {
        assertEquals("Description(secretKey=‹hidden›, mode=lite)", LogSecrets.hide("Description(secretKey=[12, -20, 3], mode=lite)"))
    }

    @Test
    fun hidesAKeyThatWasCutOff() {
        assertEquals("{\"secret_key\":‹hidden›", LogSecrets.hide("{\"secret_key\":[12,236,16"))
    }

    @Test
    fun stillHidesTokensAndAddresses() {
        assertEquals("{\"token\":\"‹hidden›\"} from ‹ip›:50", LogSecrets.hide("{\"token\":\"abc\"} from 203.0.113.7:50"))
    }
}
