package com.github.yutaplug.fixes.signin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

class RemoteAuthKeysTest {
    private val keys = RemoteAuthKeys()
    private val sentKey = Base64.getDecoder().decode(keys.encodedPublicKey)

    /** What Discord does with the public key it's sent. */
    private fun encrypt(bytes: ByteArray): String {
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(sentKey))
        val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
        return Base64.getEncoder().encodeToString(cipher.doFinal(bytes))
    }

    @Test
    fun decrypts() {
        val nonce = ByteArray(32) { (it * 37).toByte() }
        assertArrayEquals(nonce, keys.decrypt(encrypt(nonce)))
        assertEquals("tökén.x-_", keys.decryptText(encrypt("tökén.x-_".toByteArray())))
        assertArrayEquals(nonce, Base64.getUrlDecoder().decode(keys.prove(encrypt(nonce))))
    }

    @Test
    fun forLinks() {
        val hash = MessageDigest.getInstance("SHA-256").digest(sentKey)
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(hash), keys.fingerprint)
        assertEquals("-_-_", RemoteAuthKeys.forUrl(byteArrayOf(-5, -1, -65)))
        assertEquals("_w", RemoteAuthKeys.forUrl(byteArrayOf(-1)))
    }

    @Test
    fun usernames() {
        assertEquals("dolfies", RemoteAuthKeys.usernameOf("852892297661906993:0:05145cc5646fbcba277b6d5ea2030610:dolfies"))
        assertEquals("a:b", RemoteAuthKeys.usernameOf("1:1234:0:a:b"))
        assertNull(RemoteAuthKeys.usernameOf("something else"))
    }
}
