package io.github.luotianhao21.pangguai.community.core.crypto

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Symmetric encryption boundary for session material.
 *
 * The production implementation wraps an Android Keystore AES/GCM key; tests use
 * [InMemorySecretBox]. Plaintext tokens never reach the database, the log or a backup.
 */
interface SecretBox {
    fun seal(plainText: String): String
    fun open(cipherText: String): String?
}

/**
 * AES-GCM implementation over a caller-provided [SecretKey].
 *
 * The key is handed to [Cipher] directly and the IV is taken from `cipher.iv` — it is **never**
 * derived from `SecretKey.getEncoded()`, because an Android Keystore key is non-exportable and
 * `getEncoded()` returns null (which would silently produce an empty key). The IV is stored in
 * front of the ciphertext so a later process can decrypt with the same key handle.
 */
class AesGcmSecretBox(
    private val keyProvider: () -> SecretKey,
) : SecretBox {

    override fun seal(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        require(iv.size in MIN_IV_LENGTH..MAX_IV_LENGTH) { "unexpected GCM IV length: ${iv.size}" }
        return "$VERSION:" + base64(iv + sealed)
    }

    override fun open(cipherText: String): String? {
        val parts = cipherText.split(':', limit = 2)
        if (parts.size != 2 || parts[0] != VERSION) return null
        val bytes = unBase64(parts[1]) ?: return null
        if (bytes.size <= IV_LENGTH + TAG_BYTES) return null
        val iv = bytes.copyOfRange(0, IV_LENGTH)
        val payload = bytes.copyOfRange(IV_LENGTH, bytes.size)
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keyProvider(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(payload), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun base64(bytes: ByteArray): String =
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun unBase64(text: String): ByteArray? =
        runCatching { java.util.Base64.getUrlDecoder().decode(text) }.getOrNull()

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH = 12
        private const val MIN_IV_LENGTH = 12
        private const val MAX_IV_LENGTH = 16
        private const val TAG_BITS = 128
        private const val TAG_BYTES = 16
        private const val VERSION = "v1"

        /** Deterministic 32-byte key for tests; production keys come from the Keystore. */
        fun deterministicKey(seed: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))

        /** JVM-testable box over a raw AES key (unit tests only). */
        fun withRawKey(keyBytes: ByteArray): AesGcmSecretBox =
            AesGcmSecretBox { SecretKeySpec(keyBytes, "AES") }
    }
}

/** Test/preview implementation; never used by the application container. */
class InMemorySecretBox(private val key: ByteArray = AesGcmSecretBox.deterministicKey("test")) : SecretBox {
    private val delegate = AesGcmSecretBox.withRawKey(key)
    override fun seal(plainText: String): String = delegate.seal(plainText)
    override fun open(cipherText: String): String? = delegate.open(cipherText)
}
