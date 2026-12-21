package io.github.luotianhao21.pangguai.community.data.repository

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.luotianhao21.pangguai.community.core.crypto.AesGcmSecretBox
import io.github.luotianhao21.pangguai.community.core.crypto.SecretBox
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialErrors
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamTokenStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Keystore-sealed persistence for the upstream PangGuai identity (token + uid/nickname/phone).
 *
 * The token can place orders, so it is AES-256-GCM encrypted with a non-exportable Keystore key in
 * a prefs file excluded from backup/transfer. Entries written by older versions (token + phone
 * only) are still readable: the missing fields simply come back as `null`.
 */
class UpstreamTokenVault(
    context: Context,
    alias: String = "pangguai_upstream_key",
) : UpstreamIdentityStore {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val box: SecretBox = AesGcmSecretBox { key(alias) }

    override fun save(identity: UpstreamIdentity) {
        prefs.edit()
            .putString(KEY_TOKEN, box.seal(identity.token))
            .putString(KEY_PHONE, box.seal(identity.phone.orEmpty()))
            .putString(KEY_UID, box.seal(identity.uid.orEmpty()))
            .putString(KEY_NICKNAME, box.seal(identity.nickname.orEmpty()))
            .apply()
    }

    override fun load(): UpstreamIdentity? {
        val sealedToken = prefs.getString(KEY_TOKEN, null) ?: return null
        val token = box.open(sealedToken)?.takeIf { it.isNotBlank() } ?: return null
        return UpstreamIdentity(
            token = token,
            uid = optional(KEY_UID),
            nickname = optional(KEY_NICKNAME),
            phone = optional(KEY_PHONE),
        )
    }

    override fun clear() {
        prefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_PHONE)
            .remove(KEY_UID)
            .remove(KEY_NICKNAME)
            .apply()
    }

    private fun optional(key: String): String? =
        prefs.getString(key, null)?.let(box::open)?.takeIf { it.isNotBlank() }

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
        private const val KEY_UID = "upstream_uid_v1"
        private const val KEY_NICKNAME = "upstream_nickname_v1"
    }
}

/**
 * Production [CommunityLinker]: trades the upstream token for our own sync session through
 * [SessionRepository]. All failures stay recoverable — the upstream login is not affected.
 */
class SessionCommunityLinker(private val sessions: SessionRepository) : CommunityLinker {

    override fun hasSession(): Boolean = sessions.session.value != null

    override fun current(): LinkedCommunity? = sessions.session.value?.let { material ->
        LinkedCommunity(
            accountKey = material.accountKey,
            displayName = material.displayName,
            maskedPhone = material.maskedPhone,
            upstreamUid = material.upstreamUid,
        )
    }

    override suspend fun link(identity: UpstreamIdentity): Outcome<LinkedCommunity> =
        when (val bound = sessions.bind(identity.token, identity.nickname)) {
            is Outcome.Failure -> bound
            is Outcome.Success -> Outcome.success(
                LinkedCommunity(
                    accountKey = bound.value.accountKey,
                    displayName = bound.value.displayName,
                    maskedPhone = bound.value.maskedPhone,
                    upstreamUid = bound.value.upstreamUid,
                ),
            )
        }

    override suspend fun restore(): Outcome<LinkedCommunity?> =
        when (val restored = sessions.restore()) {
            is Outcome.Failure -> restored
            is Outcome.Success -> Outcome.success(
                restored.value?.let { material ->
                    LinkedCommunity(
                        accountKey = material.accountKey,
                        displayName = material.displayName,
                        maskedPhone = material.maskedPhone,
                        upstreamUid = material.upstreamUid,
                    )
                },
            )
        }

    override suspend fun logout(): Outcome<Unit> = sessions.logout()
}

/**
 * Upstream login and community linking, deliberately decoupled.
 *
 * A user logs in **once** with the official PangGuai account
 * (`captcha/isNeedCaptcha` → `captcha/checkCaptchaValid` → `common/sms/sendCode/captcha` → `user/reg`). That
 * call alone decides whether login succeeded: the token + identity are sealed locally and the
 * state flips to "logged in" before any community work starts.
 *
 * The community exchange (`POST /auth/exchange`) runs separately through [ensureCommunityLink]:
 * it is idempotent, serialised by a [Mutex], reuses an existing session, and on failure only
 * switches the *sync* connection to "temporarily unavailable". It never logs the user out.
 */
class UpstreamAuthRepository(
    private val gateway: UpstreamLoginGateway,
    private val tokenStore: UpstreamTokenStore,
    private val identityStore: UpstreamIdentityStore,
    private val linker: CommunityLinker,
) {
    private val _state = MutableStateFlow(UpstreamAuthState())
    val state: StateFlow<UpstreamAuthState> = _state.asStateFlow()

    private val linkMutex = Mutex()

    /** Serialises the SMS/captcha exchange so a double tap cannot request two codes. */
    private val smsMutex = Mutex()

    /**
     * Monotonic auth generation. `signOut` bumps it so an exchange that completes afterwards can
     * detect that it belongs to a session the user already abandoned and drop it instead of
     * resurrecting the community link.
     */
    private val epoch = java.util.concurrent.atomic.AtomicLong(0L)

    val configured: Boolean get() = gateway.isConfigured

    fun snapshot(): UpstreamAuthState = _state.value

    /**
     * Login SMS request, in the order the official client uses:
     * `captcha/isNeedCaptcha` → (captcha) → `common/sms/sendCode/captcha`.
     *
     * The old `user/smsCode` endpoint is never called: it is the signed-in phone-change endpoint and
     * answers `code=2 未登录`, which used to surface as a bogus "please sign in" error.
     */
    suspend fun startLoginSms(phone: String): LoginSmsResult {
        val trimmed = phone.trim()
        if (trimmed.length < 6) {
            return LoginSmsResult.Failed(AppError.InvalidInput("请输入正确的手机号"))
        }
        if (!smsMutex.tryLock()) {
            return LoginSmsResult.Failed(AppError.InvalidInput("正在发送验证码，请稍候"))
        }
        return try {
            when (val precheck = gateway.precheckLoginCaptcha(trimmed)) {
                is Outcome.Failure -> LoginSmsResult.Failed(precheck.error)
                is Outcome.Success ->
                    if (precheck.value) LoginSmsResult.CaptchaRequired else sendLoginSmsNow(trimmed)
            }
        } finally {
            smsMutex.unlock()
        }
    }

    /**
     * Second half of the captcha flow: the Ali Cloud parameter must validate (`data.result == true`)
     * before the SMS code is requested.
     */
    suspend fun completeLoginCaptcha(phone: String, captchaVerifyParam: String): LoginSmsResult {
        val trimmed = phone.trim()
        if (trimmed.length < 6) {
            return LoginSmsResult.Failed(AppError.InvalidInput("请输入正确的手机号"))
        }
        if (captchaVerifyParam.isBlank()) {
            return LoginSmsResult.Failed(
                AppError.InvalidInput("安全验证未完成，请重新获取"),
                captchaRejected = true,
            )
        }
        if (!smsMutex.tryLock()) {
            return LoginSmsResult.Failed(AppError.InvalidInput("正在发送验证码，请稍候"))
        }
        return try {
            when (val verified = gateway.verifyLoginCaptcha(trimmed, captchaVerifyParam)) {
                is Outcome.Failure -> LoginSmsResult.Failed(verified.error)
                is Outcome.Success ->
                    if (!verified.value) {
                        LoginSmsResult.Failed(
                            AppError.InvalidInput("安全验证未通过，请重试"),
                            captchaRejected = true,
                        )
                    } else {
                        sendLoginSmsNow(trimmed)
                    }
            }
        } finally {
            smsMutex.unlock()
        }
    }

    private suspend fun sendLoginSmsNow(phone: String): LoginSmsResult =
        when (val sent = gateway.sendLoginSmsCode(phone)) {
            is Outcome.Failure -> LoginSmsResult.Failed(sent.error)
            is Outcome.Success -> LoginSmsResult.Sent
        }

    /**
     * Logs in to the upstream account. The outcome depends **only** on the upstream call: a
     * community failure afterwards is reported as a sync limitation, never as a login failure.
     */
    suspend fun login(phone: String, verify: String): Outcome<UpstreamIdentity> {
        val trimmedPhone = phone.trim()
        val code = verify.trim()
        if (trimmedPhone.length < 6 || code.isEmpty()) {
            return Outcome.failure(AppError.InvalidInput("手机号或验证码不完整"))
        }
        val account = when (val upstream = gateway.loginWithCode(trimmedPhone, code)) {
            is Outcome.Failure -> return upstream
            is Outcome.Success -> upstream.value
        }
        if (account.token.isBlank()) {
            return Outcome.failure(AppError.Serialization("上游登录响应缺少令牌"))
        }
        val identity = UpstreamIdentity(
            token = account.token,
            uid = account.uid,
            nickname = account.nickname,
            phone = account.phone ?: trimmedPhone,
        )
        // New identity: any exchange still in flight belongs to the previous account and must not
        // be able to publish (and keep) its session. Bumping the generation makes it roll back.
        epoch.incrementAndGet()
        // A session created for another upstream account must not be reused: that would sync this
        // user's rows into the previous account. An unknown uid (legacy session) is treated as a
        // mismatch on purpose.
        val existing = linker.current()
        // Same account when the recorded uid matches, or when the session's account key is exactly
        // the key this uid maps to. Anything unknown (legacy session without uid) counts as a
        // mismatch: reuse would sync the new user's rows into the previous account.
        val sameAccount = existing != null && identity.uid != null && (
            existing.upstreamUid == identity.uid ||
                existing.accountKey == io.github.luotianhao21.pangguai.community.core.id.AccountKeys.of(identity.uid)
            )
        if (existing != null && !sameAccount) {
            runCatching { linker.logout() }
        }
        tokenStore.set(identity.token)
        identityStore.save(identity)
        _state.value = UpstreamAuthState(loggedIn = true, identity = identity, communityLinked = sameAccount)
        // Deliberately no community exchange here: login must return as soon as the upstream call
        // succeeds. Callers (the ViewModel) start [ensureCommunityLink] in the background.
        return Outcome.success(identity)
    }

    /**
     * Ensures the community session exists. Idempotent and serialised: concurrent callers share a
     * single exchange, and an existing session is reused without any network call.
     */
    suspend fun ensureCommunityLink(): CommunityLinkResult = linkMutex.withLock {
        val startEpoch = epoch.get()
        val identity = _state.value.identity
            ?: return CommunityLinkResult.Failed("未登录胖乖账号")
        if (linker.hasSession()) {
            publishIfCurrent(startEpoch) { it.copy(communityLinked = true, communityMessage = null, linking = false) }
            return CommunityLinkResult.AlreadyLinked
        }
        publishIfCurrent(startEpoch) { it.copy(linking = true) }
        return when (val attempt = linker.link(identity)) {
            is Outcome.Success -> {
                if (epoch.get() != startEpoch) {
                    // Signed out or signed in as somebody else while the exchange was in flight.
                    // A late session is only harmless when it belongs to the identity that is
                    // logged in *now*; otherwise drop it so it can never be reused.
                    val currentUid = _state.value.identity?.uid
                    val stillOurs = _state.value.loggedIn && currentUid != null && currentUid == identity.uid
                    if (!stillOurs) runCatching { linker.logout() }
                    CommunityLinkResult.Failed("登录状态已变化，已丢弃迟到的社区会话")
                } else {
                    publishIfCurrent(startEpoch) {
                        it.copy(communityLinked = true, communityMessage = null, linking = false)
                    }
                    CommunityLinkResult.Linked(attempt.value.accountKey)
                }
            }
            is Outcome.Failure -> {
                val reason = attempt.error.message
                publishIfCurrent(startEpoch) {
                    it.copy(
                        communityLinked = false,
                        communityMessage = "社区同步暂不可用：$reason",
                        linking = false,
                    )
                }
                CommunityLinkResult.Failed(reason)
            }
        }
    }

    /** Applies [transform] only when the auth generation has not changed in the meantime. */
    private fun publishIfCurrent(startEpoch: Long, transform: (UpstreamAuthState) -> UpstreamAuthState) {
        _state.update { current ->
            if (epoch.get() == startEpoch) transform(current) else current
        }
    }

    /**
     * Restores the upstream identity first, so a cold start is logged in even when the community
     * backend is unreachable. The community session is restored (or linked) afterwards.
     */
    suspend fun restore(): Outcome<Boolean> {
        val identity = identityStore.load()
        if (identity == null) {
            tokenStore.clear()
            _state.value = UpstreamAuthState()
            return Outcome.success(false)
        }
        tokenStore.set(identity.token)
        _state.value = UpstreamAuthState(
            loggedIn = true,
            identity = identity,
            communityLinked = linker.hasSession(),
        )

        val restoredSession = when (val restored = linker.restore()) {
            is Outcome.Success -> restored.value
            is Outcome.Failure -> {
                _state.value = _state.value.copy(
                    communityLinked = false,
                    communityMessage = "社区同步暂不可用：${restored.error.message}",
                )
                null
            }
        }
        if (restoredSession != null) {
            _state.value = _state.value.copy(communityLinked = true, communityMessage = null)
        }
        // No exchange here either: a cold start must not wait on the community backend. The
        // ViewModel kicks off [ensureCommunityLink] in the background when it is missing.
        return Outcome.success(true)
    }

    /**
     * Records that the community session is gone (expired, replay-revoked, logged out server side)
     * **without** touching the upstream login. Without this the published [UpstreamAuthState] would
     * keep claiming `communityLinked = true` and the sync path would never try to reconnect.
     */
    fun markCommunityDisconnected(reason: String? = null) {
        _state.update { current ->
            if (!current.loggedIn) {
                current
            } else {
                current.copy(
                    communityLinked = false,
                    linking = false,
                    communityMessage = reason ?: "社区同步暂不可用：连接已失效",
                )
            }
        }
    }

    /** Clears both halves. A failed community logout never keeps the user logged in. */
    suspend fun signOut(): Outcome<Unit> {
        epoch.incrementAndGet()
        tokenStore.clear()
        identityStore.clear()
        _state.update { UpstreamAuthState() }
        runCatching { linker.logout() }
        return Outcome.success(Unit)
    }

    fun requireConfigured(): Outcome<Unit> =
        if (configured) Outcome.success(Unit) else Outcome.failure(OfficialErrors.NOT_CONFIGURED)
}
