package io.github.luotianhao21.pangguai.community

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.luotianhao21.pangguai.community.data.local.secure.KeystoreSessionStore
import io.github.luotianhao21.pangguai.community.data.local.secure.SessionMaterial
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented proof that the Android Keystore path works: a non-exportable AES/GCM key is used
 * directly by the cipher (no `getEncoded`), and the sealed session survives a full vault rebuild —
 * which is exactly the failure mode the code audit flagged.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreSecretBoxTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alias = "pangguai_test_session_key"

    private fun store() = KeystoreSessionStore(context, keyAlias = alias)

    @Before
    fun clean() = runBlocking { store().clear() }

    @After
    fun tearDown() = runBlocking { store().clear() }

    @Test
    fun sessionSurvivesVaultRecreation() = runBlocking {
        val material = SessionMaterial(
            accountKey = "acc-1",
            accessToken = "access-token",
            refreshToken = "refresh-token",
            accessExpiresAtMillis = 1_766_232_000_000,
            refreshExpiresAtMillis = 1_766_292_000_000,
            deviceKey = "android-test",
            displayName = "测试账号",
            maskedPhone = "138****8000",
        )
        store().save(material)

        // A brand new instance simulates a process restart: the key handle must still decrypt.
        val reopened = store().load()
        assertNotNull("sealed session must be readable after reopening the vault", reopened)
        assertEquals(material, reopened)
    }

    @Test
    fun clearRemovesTheSealedSession() = runBlocking {
        store().save(
            SessionMaterial(
                accountKey = "acc-2",
                accessToken = "a",
                refreshToken = "r",
                accessExpiresAtMillis = 1L,
                refreshExpiresAtMillis = 2L,
                deviceKey = "android-test",
                displayName = null,
                maskedPhone = null,
            ),
        )
        store().clear()
        assertNull(store().load())
    }

    @Test
    fun tamperedCiphertextIsRejected() = runBlocking {
        store().save(
            SessionMaterial(
                accountKey = "acc-3",
                accessToken = "a",
                refreshToken = "r",
                accessExpiresAtMillis = 1L,
                refreshExpiresAtMillis = 2L,
                deviceKey = "android-test",
                displayName = null,
                maskedPhone = null,
            ),
        )
        val prefs = context.getSharedPreferences(KeystoreSessionStore.PREFS_NAME, Context.MODE_PRIVATE)
        val sealed = prefs.getString("session_v1", null)
        assertNotNull(sealed)
        // Flip the last base64 character: the GCM tag must fail, and the store reports "no session".
        val tampered = sealed!!.dropLast(1) + if (sealed.last() == 'A') 'B' else 'A'
        prefs.edit().putString("session_v1", tampered).commit()
        assertNull(store().load())
    }
}
