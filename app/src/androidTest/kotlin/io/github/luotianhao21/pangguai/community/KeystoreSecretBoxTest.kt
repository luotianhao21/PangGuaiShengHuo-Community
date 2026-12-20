package io.github.luotianhao21.pangguai.community

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.luotianhao21.pangguai.community.data.local.secure.KeystoreSessionStore
import io.github.luotianhao21.pangguai.community.data.local.secure.SessionMaterial
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.util.Base64

/**
 * Instrumented proof that the Android Keystore path works: a non-exportable AES/GCM key is used
 * directly by the cipher (no `getEncoded`), and the sealed session survives a full vault rebuild —
 * the failure mode the code audit flagged.
 *
 * Every case uses its own key alias and wipes both the key and the (product-owned) preferences file
 * before and after running, so a failure cannot leak into the next test or a later run.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreSecretBoxTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val aliasRecreate = "pangguai_test_key_recreate"
    private val aliasClear = "pangguai_test_key_clear"
    private val aliasTamper = "pangguai_test_key_tamper"

    /** Product-owned constants; the test only reads them. */
    private val prefsName = KeystoreSessionStore.PREFS_NAME
    private val sealedKey = "session_v1"

    private fun store(alias: String) = KeystoreSessionStore(context, keyAlias = alias)

    private fun prefs(): SharedPreferences =
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private fun deleteKeys() {
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.apply {
                listOf(aliasRecreate, aliasClear, aliasTamper).forEach { alias ->
                    runCatching { deleteEntry(alias) }
                }
            }
        }
    }

    @Before
    fun clean() {
        prefs().edit().clear().commit()
        deleteKeys()
    }

    @After
    fun tearDown() {
        prefs().edit().clear().commit()
        deleteKeys()
    }

    private fun material(tag: String) = SessionMaterial(
        accountKey = "acc-$tag",
        accessToken = "access-$tag",
        refreshToken = "refresh-$tag",
        accessExpiresAtMillis = 1_766_232_000_000,
        refreshExpiresAtMillis = 1_766_292_000_000,
        deviceKey = "android-test",
        displayName = "测试账号 $tag",
        maskedPhone = "138****8000",
    )

    @Test
    fun sessionSurvivesVaultRecreation() = runBlocking {
        val expected = material("recreate")
        store(aliasRecreate).save(expected)
        // A brand new instance simulates a process restart: the key handle must still decrypt.
        val reopened = store(aliasRecreate).load()
        assertNotNull("sealed session must be readable after reopening the vault", reopened)
        assertEquals(expected, reopened)
    }

    @Test
    fun clearRemovesTheSealedSession() = runBlocking {
        store(aliasClear).save(material("clear"))
        store(aliasClear).clear()
        assertNull(store(aliasClear).load())
    }

    @Test
    fun tamperedCiphertextIsRejected() = runBlocking {
        store(aliasTamper).save(material("tamper"))
        val sealed = prefs().getString(sealedKey, null)
        assertNotNull(sealed)

        // Flip a byte in the *decoded* ciphertext. Editing the last base64 character is unreliable:
        // for a payload whose length is not a multiple of three, the final character carries only a
        // few significant bits, so 'A' -> 'B' can decode to identical bytes and skip the tampering
        // entirely (this was the flaky false negative).
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val decoder = Base64.getUrlDecoder()
        val prefix = "v1:"
        assertTrue("sealed payload must carry the $prefix prefix", sealed!!.startsWith(prefix))

        val bytes = decoder.decode(sealed.removePrefix(prefix))
        // 12-byte IV + ciphertext + 16-byte GCM tag.
        assertTrue("ciphertext must be long enough to tamper, got ${bytes.size}", bytes.size > 20)

        val middle = bytes.size / 2
        val tamperedBytes = bytes.copyOf()
        tamperedBytes[middle] = (tamperedBytes[middle].toInt() xor 0x01).toByte()
        assertFalse("tamper must actually change the payload", tamperedBytes.contentEquals(bytes))

        val tampered = prefix + encoder.encodeToString(tamperedBytes)
        assertNotEquals(sealed, tampered)
        prefs().edit().putString(sealedKey, tampered).commit()

        // GCM authenticates the whole payload, so the store must report "no usable session".
        assertNull(store(aliasTamper).load())
    }
}
