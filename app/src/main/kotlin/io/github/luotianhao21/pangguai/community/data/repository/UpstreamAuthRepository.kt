package io.github.luotianhao21.pangguai.community.data.repository

import android.content.Context
import android.content.SharedPreferences
import io.github.luotianhao21.pangguai.community.core.crypto.AesGcmSecretBox
import io.github.luotianhao21.pangguai.community.core.crypto.SecretBox
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.local.secure.maskPhone
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialErrors
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamTokenStore
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Keystore-sealed persistence for the upstream PangGuai token.
 *
 * The token can place orders, so it is AES-256-GCM encrypted with a non-exportable Keystore key
 * and stored in a dedicated prefs file excluded from backup/transfer.
 */
class UpstreamTokenVault(context: Context, alias: String = "pangguai_upstream_key") {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val box: SecretBox = AesGcmSecretBox { key(alias) }

    fun save(token: String, phone: String?) {
        prefs.edit()
            .putString(KEY_TOKEN, box.seal(token))
            .putString(KEY_PHONE, box.seal(phone.orEmpty()))
            .apply()
    }

    fun load(): Pair<String, String?>? {
        val sealed = prefs.getString(KEY_TOKEN, null) ?: return null
        val token = box.open(sealed) ?: return null
        val phone = prefs.getString(KEY_PHONE, null)?.let(box::open)
        return token to phone
    }

    fun clear() = prefs.edit().remove(KEY_TOKEN).remove(KEY_PHONE).apply()

    private fun key(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    companion object {
        private const val PREFS = "pangguai_session"
        private const val KEY_TOKEN = "upstream_token_v1"
        private const val KEY_PHONE = "upstream_phone_v1"
    }
}

/**
 * Upstream login + community account exchange.
 *
 * Flow: `user/smsCode` → `user/reg` (phone + code) → upstream token → sealed locally →
 * `POST /api/v1/auth/exchange` swaps it for our own sync tokens. Passwords/SMS codes are never
 * persisted; only the upstream token is (encrypted) and the app never logs it.
 */
class UpstreamAuthRepository(
    private val gateway: OfficialGateway,
    private val tokenStore: UpstreamTokenStore,
    private val vault: UpstreamTokenVault,
    private val sessionRepository: SessionRepository,
) {
    val configured: Boolean get() = gateway.isConfigured

    suspend fun sendCode(phone: String): Outcome<Unit> {
        val trimmed = phone.trim()
        if (trimmed.length < 6) return Outcome.failure(AppError.InvalidInput("请输入正确的手机号"))
        return gateway.sendSmsCode(trimmed)
    }

    suspend fun login(phone: String, verify: String): Outcome<String> {
        val trimmedPhone = phone.trim()
        val code = verify.trim()
        if (trimmedPhone.length < 6 || code.isEmpty()) {
            return Outcome.failure(AppError.InvalidInput("手机号或验证码不完整"))
        }
        return when (val upstream = gateway.loginWithCode(trimmedPhone, code)) {
            is Outcome.Failure -> upstream
            is Outcome.Success -> {
                val account = upstream.value
                tokenStore.set(account.token)
                vault.save(account.token, account.phone)
                when (val bound = sessionRepository.bind(account.token, account.nickname)) {
                    is Outcome.Failure -> bound
                    is Outcome.Success -> Outcome.success(maskPhone(account.phone) ?: "")
                }
            }
        }
    }

    /** Restores the sealed upstream token and re-establishes our sync session. */
    suspend fun restore(): Outcome<Boolean> {
        val stored = vault.load() ?: return Outcome.success(false)
        tokenStore.set(stored.first)
        val session = sessionRepository.restore()
        return when (session) {
            is Outcome.Failure -> session
            is Outcome.Success -> Outcome.success(session.value != null)
        }
    }

    suspend fun signOut(): Outcome<Unit> {
        tokenStore.clear()
        vault.clear()
        return sessionRepository.logout()
    }

    fun requireConfigured(): Outcome<Unit> =
        if (configured) Outcome.success(Unit) else Outcome.failure(OfficialErrors.NOT_CONFIGURED)
}
