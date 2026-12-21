package io.github.luotianhao21.pangguai.community.data.local.secure

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.luotianhao21.pangguai.community.core.crypto.AesGcmSecretBox
import io.github.luotianhao21.pangguai.community.core.crypto.SecretBox
import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Session material held in memory only, sealed at rest with an Android Keystore key.
 *
 * What is stored: the upstream proof-derived tokens and the (masked) account identity.
 * What is never stored: passwords, SMS codes, raw phone numbers, or the upstream proof itself.
 */
data class SessionMaterial(
    val accountKey: String,
    val accessToken: String,
    val refreshToken: String,
    val accessExpiresAtMillis: Long,
    val refreshExpiresAtMillis: Long,
    val deviceKey: String,
    val displayName: String?,
    val maskedPhone: String?,
    /**
     * Upstream uid this community session belongs to (non-sensitive id, never a token).
     * `null` for sessions persisted by builds that did not record it.
     */
    val upstreamUid: String? = null,
)

/**
 * Wire format of the sealed session: unit-separator (0x1f) delimited fields.
 *
 * Field 9 (`upstreamUid`) was added in v0.1.3. Payloads written before that have only 8 fields and
 * decode with `upstreamUid = null`, which the auth layer treats as "unknown account" and handles
 * conservatively (see `UpstreamAuthRepository.login`).
 */
internal object SessionCodec {
    private const val SEP = '\u001f'
    private const val LEGACY_FIELD_COUNT = 8

    fun encode(session: SessionMaterial): String = buildString {
        append(session.accountKey).append(SEP)
        append(session.accessToken).append(SEP)
        append(session.refreshToken).append(SEP)
        append(session.accessExpiresAtMillis).append(SEP)
        append(session.refreshExpiresAtMillis).append(SEP)
        append(session.deviceKey).append(SEP)
        append(session.displayName.orEmpty()).append(SEP)
        append(session.maskedPhone.orEmpty()).append(SEP)
        append(session.upstreamUid.orEmpty())
    }

    fun decode(raw: String): SessionMaterial? {
        val parts = raw.split(SEP)
        if (parts.size < LEGACY_FIELD_COUNT) return null
        return runCatching {
            SessionMaterial(
                accountKey = parts[0],
                accessToken = parts[1],
                refreshToken = parts[2],
                accessExpiresAtMillis = parts[3].toLong(),
                refreshExpiresAtMillis = parts[4].toLong(),
                deviceKey = parts[5],
                displayName = parts[6].ifBlank { null },
                maskedPhone = parts[7].ifBlank { null },
                upstreamUid = parts.getOrNull(8)?.ifBlank { null },
            )
        }.getOrNull()
    }
}

/** Persistence boundary for the session; [InMemorySessionStore] backs unit tests. */
interface SessionStore {
    suspend fun load(): SessionMaterial?
    suspend fun save(session: SessionMaterial)
    suspend fun clear()
}

/**
 * Keystore-backed implementation. Ciphertext lives in a dedicated `SharedPreferences` file that
 * is excluded from cloud backup and device transfer (see `res/xml/backup_rules.xml`), so a
 * restored device cannot resurrect a session.
 */
class KeystoreSessionStore(
    context: Context,
    private val keyAlias: String = "pangguai_session_key",
) : SessionStore {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val secretBox: SecretBox = AesGcmSecretBox { loadOrCreateKey(keyAlias) }

    override suspend fun load(): SessionMaterial? = withContext(Dispatchers.IO) {
        val sealed = prefs.getString(KEY_SESSION, null) ?: return@withContext null
        val plain = secretBox.open(sealed) ?: run {
            PgLogger.w("session", "stored session could not be opened; clearing")
            prefs.edit().remove(KEY_SESSION).apply()
            return@withContext null
        }
        decode(plain)
    }

    override suspend fun save(session: SessionMaterial) = withContext(Dispatchers.IO) {
        prefs.edit().putString(KEY_SESSION, secretBox.seal(encode(session))).apply()
        Unit
    }

    override suspend fun clear() = withContext(Dispatchers.IO) {
        prefs.edit().remove(KEY_SESSION).apply()
        Unit
    }

    private fun encode(session: SessionMaterial): String = SessionCodec.encode(session)

    private fun decode(raw: String): SessionMaterial? = SessionCodec.decode(raw)

    private fun loadOrCreateKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    companion object {
        /** Kept in sync with `res/xml/backup_rules.xml` and `data_extraction_rules.xml`. */
        const val PREFS_NAME = "pangguai_session"
        private const val KEY_SESSION = "session_v1"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

/** Test double; also used by previews where no Keystore exists. */
class InMemorySessionStore(initial: SessionMaterial? = null) : SessionStore {
    private var session: SessionMaterial? = initial

    override suspend fun load(): SessionMaterial? = session

    override suspend fun save(session: SessionMaterial) {
        this.session = session
    }

    override suspend fun clear() {
        session = null
    }
}

/**
 * Masks a phone number for display.
 *
 * `13800138000` → `138****8000`; short numbers keep only two digits on each side so the mask
 * never degenerates into "nothing masked". Anything shorter than 5 digits is not shown at all.
 */
fun maskPhone(raw: String?): String? {
    if (raw == null) return null
    val digits = raw.filter { it.isDigit() }
    return when {
        digits.length >= 8 -> digits.replaceRange(3, digits.length - 4, "****")
        digits.length in 5..7 -> digits.replaceRange(2, digits.length - 2, "***")
        else -> null
    }
}
