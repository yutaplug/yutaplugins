package com.github.yutaplug.fixes.signin

import org.bouncycastle.util.encoders.Base64
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.MGF1ParameterSpec
import java.util.regex.Pattern
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * The keys of one QR login. Discord encrypts what it sends (who's logging in, and the token itself) with the public
 * one, so only this phone can read it. Making them takes a moment, so not on the main thread.
 */
internal class RemoteAuthKeys {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    /** The public key as Discord wants it. */
    val encodedPublicKey: String = Base64.toBase64String(pair.public.encoded)

    /** What the QR code has in it: a hash of the public key, so the login can't be swapped for someone else's. */
    val fingerprint: String = forUrl(MessageDigest.getInstance("SHA-256").digest(pair.public.encoded))

    fun decrypt(encoded: String): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
        // Spelled out: Java's own names for this padding use SHA-1 for its second half.
        val padding = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT)
        cipher.init(Cipher.DECRYPT_MODE, pair.private, padding)
        return cipher.doFinal(Base64.decode(encoded))
    }

    fun decryptText(encoded: String): String = String(decrypt(encoded), Charsets.UTF_8)

    /** The answer to Discord's check that this phone has the private key. */
    fun prove(encryptedNonce: String): String = forUrl(decrypt(encryptedNonce))

    companion object {
        private val COLON = Pattern.compile(":")

        fun forUrl(bytes: ByteArray): String =
            Base64.toBase64String(bytes).replace('+', '-').replace('/', '_').replace("=", "")

        /** The username in `id:discriminator:avatar:username`, or null when it's something else. */
        fun usernameOf(payload: String): String? = COLON.split(payload, 4).let { if (it.size == 4) it[3] else null }
    }
}
