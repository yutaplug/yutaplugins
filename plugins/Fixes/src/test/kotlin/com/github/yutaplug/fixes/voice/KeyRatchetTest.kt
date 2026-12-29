package com.github.yutaplug.fixes.voice

import org.bouncycastle.mls.crypto.Secret
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class KeyRatchetTest {
    private val base = ByteArray(16) { (it * 7 + 3).toByte() }

    @Test
    fun keysAreTheSameAsTheLibrarys() {
        val ratchet = KeyRatchet(base)
        var secret = Secret(base)
        var generation = 0
        while (generation < 20) {
            val expected = secret.deriveTreeSecret(KeyRatchet.SUITE, "key", generation, KeyRatchet.KEY_BYTES).value()
            assertArrayEquals(expected, ratchet.key(generation))
            secret = secret.deriveTreeSecret(KeyRatchet.SUITE, "secret", generation, 32)
            generation++
        }
    }

    @Test
    fun skippedGenerationsKeepTheirKeys() {
        val inOrder = KeyRatchet(base)
        val first = inOrder.key(0)
        inOrder.key(1)
        val third = inOrder.key(2)
        val skipping = KeyRatchet(base)
        assertArrayEquals(third, skipping.key(2))
        assertArrayEquals(first, skipping.key(0))
        assertNull(skipping.key(3 + KeyRatchet.MAX_GENERATION_GAP + 1))
    }

    /** The gateway thread holds the suite while it waits for the encryptor, so encrypting must not need the suite. */
    @Test
    fun encryptingDoesNotWaitForTheSuite() {
        val encryptor = FrameEncryptor()
        encryptor.passthrough = false
        encryptor.setRatchet(KeyRatchet(base))
        var frame: ByteArray? = null
        val media = Thread { frame = encryptor.encrypt(byteArrayOf(1, 2, 3)) }
        media.isDaemon = true
        KeyRatchet.withSuite {
            media.start()
            media.join(5000)
            assertFalse(media.isAlive)
        }
        assertNotNull(frame)
    }
}
