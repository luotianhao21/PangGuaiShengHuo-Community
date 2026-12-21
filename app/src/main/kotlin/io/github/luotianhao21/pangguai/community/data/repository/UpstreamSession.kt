package io.github.luotianhao21.pangguai.community.data.repository

import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.data.local.secure.maskPhone
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamAccount
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay

/**
 * The slice of the official gateway that the auth flow needs. Kept narrow so the whole login +
 * community-link pipeline can be unit tested on the JVM without Android or a network.
 */
interface UpstreamLoginGateway {
    val isConfigured: Boolean

    suspend fun loginWithCode(phone: String, verify: String): Outcome<UpstreamAccount>

    /**
     * `captcha/isNeedCaptcha` (anonymous): whether the Ali Cloud slider has to be solved before an
     * SMS code may be requested for [phone].
     */
    suspend fun precheckLoginCaptcha(phone: String): Outcome<Boolean>

    /** `captcha/checkCaptchaValid` (anonymous): validates the `captchaVerifyParam` from the SDK. */
    suspend fun verifyLoginCaptcha(phone: String, captchaVerifyParam: String): Outcome<Boolean>

    /** `common/sms/sendCode/captcha` (anonymous): actually sends the login SMS code. */
    suspend fun sendLoginSmsCode(phone: String): Outcome<Unit>
}

/**
 * Identity returned by the upstream (official PangGuai) login.
 *
 * This is the app's **account** identity: as long as a token + identity are present the user is
 * logged in, whether or not the community backend has been linked yet.
 */
data class UpstreamIdentity(
    val token: String,
    val uid: String? = null,
    val nickname: String? = null,
    val phone: String? = null,
) {
    val maskedPhone: String? get() = maskPhone(phone)

    val displayName: String
        get() = nickname?.takeIf { it.isNotBlank() } ?: "胖乖用户"
}

/**
 * Observable login/link state.
 *
 * [loggedIn] is driven only by the upstream identity; [communityLinked] is the (recoverable)
 * sync connection. Keeping them apart is what stops a community outage from looking like a
 * login failure.
 */
data class UpstreamAuthState(
    val loggedIn: Boolean = false,
    val identity: UpstreamIdentity? = null,
    val communityLinked: Boolean = false,
    /** Human-readable, recoverable reason shown next to the sync card. */
    val communityMessage: String? = null,
    /** True while a community exchange is in flight (drives the spinner, never the login state). */
    val linking: Boolean = false,
)

/** Result of one [UpstreamAuthRepository.ensureCommunityLink] attempt. */
sealed interface CommunityLinkResult {
    data class Linked(val accountKey: String) : CommunityLinkResult

    data object AlreadyLinked : CommunityLinkResult

    /** Community exchange failed; the upstream login is untouched. */
    data class Failed(val reason: String) : CommunityLinkResult
}

/** Outcome of a login SMS request, including the Ali Cloud captcha step. */
sealed interface LoginSmsResult {
    /** Code was requested successfully. */
    data object Sent : LoginSmsResult

    /** The backend wants a captcha first; the UI must show the verification overlay. */
    data object CaptchaRequired : LoginSmsResult

    data class Failed(
        val error: AppError,
        /** True when the captcha itself was rejected (so the overlay may be shown again). */
        val captchaRejected: Boolean = false,
    ) : LoginSmsResult
}

/** Storage boundary for the sealed upstream identity (Keystore in production, memory in tests). */
interface UpstreamIdentityStore {
    fun save(identity: UpstreamIdentity)

    fun load(): UpstreamIdentity?

    fun clear()
}

/** Minimal view of the community session that the auth repository needs. */
data class LinkedCommunity(
    val accountKey: String,
    val displayName: String? = null,
    val maskedPhone: String? = null,
    /** Upstream uid this session was created for; `null` for sessions persisted by older builds. */
    val upstreamUid: String? = null,
)

/**
 * Boundary between upstream login and the community backend: trading the upstream token for our
 * own sync session. Implementations may fail (offline, backend down); that never revokes a login.
 */
interface CommunityLinker {
    fun hasSession(): Boolean

    /** Snapshot of the current session (used to detect a session belonging to another account). */
    fun current(): LinkedCommunity?

    suspend fun link(identity: UpstreamIdentity): Outcome<LinkedCommunity>

    suspend fun restore(): Outcome<LinkedCommunity?>

    suspend fun logout(): Outcome<Unit>
}

/** In-memory identity store for unit tests and previews. */
class InMemoryIdentityStore(private var identity: UpstreamIdentity? = null) : UpstreamIdentityStore {
    val saved: MutableList<UpstreamIdentity> = mutableListOf()
    var clearCount: Int = 0
        private set

    override fun save(identity: UpstreamIdentity) {
        this.identity = identity
        saved += identity
    }

    override fun load(): UpstreamIdentity? = identity

    override fun clear() {
        identity = null
        clearCount += 1
    }
}

/** Test double that counts link attempts so "only one exchange" can be asserted. */
class FakeCommunityLinker(
    private var session: LinkedCommunity? = null,
    private val linkResult: (UpstreamIdentity) -> Outcome<LinkedCommunity> = { identity ->
        Outcome.success(
            LinkedCommunity(
                accountKey = "account-${identity.uid ?: "unknown"}",
                upstreamUid = identity.uid,
            ),
        )
    },
    private val restoreResult: () -> Outcome<LinkedCommunity?> = { Outcome.success(session) },
    private val linkDelayMillis: Long = 0L,
    /** When set, [link] suspends until the gate completes — used to script logout-during-exchange. */
    private val linkGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
) : CommunityLinker {
    var linkCalls: Int = 0
        private set
    var logoutCalls: Int = 0
        private set
    var hasSessionCalls: Int = 0
        private set

    override fun hasSession(): Boolean {
        hasSessionCalls += 1
        return session != null
    }

    override fun current(): LinkedCommunity? = session

    override suspend fun link(identity: UpstreamIdentity): Outcome<LinkedCommunity> {
        linkCalls += 1
        linkGate?.await()
        if (linkDelayMillis > 0) delay(linkDelayMillis)
        return linkResult(identity).also { outcome ->
            if (outcome is Outcome.Success) session = outcome.value
        }
    }

    override suspend fun restore(): Outcome<LinkedCommunity?> = restoreResult().also { outcome ->
        if (outcome is Outcome.Success) session = outcome.value
    }

    override suspend fun logout(): Outcome<Unit> {
        logoutCalls += 1
        session = null
        return Outcome.success(Unit)
    }

    fun sessionSnapshot(): LinkedCommunity? = session

    fun seedSession(linked: LinkedCommunity?) {
        session = linked
    }
}
