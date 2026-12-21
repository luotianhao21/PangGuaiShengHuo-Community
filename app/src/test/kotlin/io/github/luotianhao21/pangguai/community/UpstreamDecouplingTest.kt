package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamAccount
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamTokenStore
import io.github.luotianhao21.pangguai.community.data.repository.CommunityLinkResult
import io.github.luotianhao21.pangguai.community.data.repository.FakeCommunityLinker
import io.github.luotianhao21.pangguai.community.data.repository.InMemoryIdentityStore
import io.github.luotianhao21.pangguai.community.data.repository.LinkedCommunity
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamAuthRepository
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamIdentity
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamLoginGateway
import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * v0.1.3: upstream login and the community session are independent.
 *
 * A user logs in once with the official account. Login/restore return as soon as the upstream
 * side is ready — no community exchange is awaited inside them; the ViewModel starts that in the
 * background. When the exchange fails, only the *sync connection* degrades.
 */
class UpstreamDecouplingTest {

    private class FakeGateway(
        var configured: Boolean = true,
        var loginOutcome: Outcome<UpstreamAccount> = Outcome.success(
            UpstreamAccount(uid = "u-1", token = "upstream-token", nickname = "小胖", phone = "13800138000"),
        ),
    ) : UpstreamLoginGateway {
        var loginCalls: Int = 0
            private set

        override val isConfigured: Boolean get() = configured

        var precheckAnswer: Boolean = false
        var verifyAnswer: Boolean = true
        var sentCount: Int = 0

        override suspend fun precheckLoginCaptcha(phone: String): Outcome<Boolean> =
            Outcome.success(precheckAnswer)

        override suspend fun verifyLoginCaptcha(phone: String, captchaVerifyParam: String): Outcome<Boolean> =
            Outcome.success(verifyAnswer)

        override suspend fun sendLoginSmsCode(phone: String): Outcome<Unit> {
            sentCount += 1
            return Outcome.success(Unit)
        }

        override suspend fun loginWithCode(phone: String, verify: String): Outcome<UpstreamAccount> {
            loginCalls += 1
            return loginOutcome
        }
    }

    private fun repo(
        gateway: FakeGateway = FakeGateway(),
        store: InMemoryIdentityStore = InMemoryIdentityStore(),
        linker: FakeCommunityLinker = FakeCommunityLinker(),
        tokens: UpstreamTokenStore = UpstreamTokenStore(),
    ): Triple<UpstreamAuthRepository, InMemoryIdentityStore, UpstreamTokenStore> {
        val repository = UpstreamAuthRepository(
            gateway = gateway,
            tokenStore = tokens,
            identityStore = store,
            linker = linker,
        )
        return Triple(repository, store, tokens)
    }

    @Test
    fun `login returns before any community exchange`() = runBlocking {
        val linker = FakeCommunityLinker()
        val (auth, _, _) = repo(linker = linker)

        val result = auth.login("13800138000", "123456")

        assertIs<Outcome.Success<UpstreamIdentity>>(result)
        assertEquals(0, linker.linkCalls, "login must not wait on the community backend")
        assertTrue(auth.state.value.loggedIn)
        assertFalse(auth.state.value.communityLinked)

        // The ViewModel starts this in the background; it links exactly once.
        val linked = auth.ensureCommunityLink()

        assertIs<CommunityLinkResult.Linked>(linked)
        assertEquals(1, linker.linkCalls)
        assertTrue(auth.state.value.communityLinked)
        assertNull(auth.state.value.communityMessage)
    }

    @Test
    fun `upstream success with failing community link is still a successful login`() = runBlocking {
        val linker = FakeCommunityLinker(linkResult = { Outcome.failure(AppError.Network("社区后端不可达")) })
        val (auth, store, tokens) = repo(linker = linker)

        val result = auth.login("13800138000", "123456")

        assertIs<Outcome.Success<UpstreamIdentity>>(result)
        assertTrue(auth.state.value.loggedIn, "a community failure must never unsign the user")
        assertEquals("upstream-token", tokens.current())
        val saved = store.load()
        assertNotNull(saved)
        assertEquals("u-1", saved.uid)
        assertEquals("小胖", saved.nickname)
        assertEquals("138****8000", auth.state.value.identity?.maskedPhone)
        assertEquals(0, linker.linkCalls, "the exchange is not part of the login call")

        // The background/manual attempt is what reports the sync limitation.
        val failed = auth.ensureCommunityLink()

        assertIs<CommunityLinkResult.Failed>(failed)
        assertTrue(auth.state.value.loggedIn)
        assertFalse(auth.state.value.communityLinked)
        assertTrue(auth.state.value.communityMessage?.contains("社区同步暂不可用") == true)
    }

    @Test
    fun `restore does not wait for the community backend`() = runBlocking {
        val store = InMemoryIdentityStore(
            UpstreamIdentity(token = "upstream-token", uid = "u-1", nickname = "小胖", phone = "13800138000"),
        )
        val linker = FakeCommunityLinker(
            linkResult = { Outcome.failure(AppError.Network("offline")) },
            restoreResult = { Outcome.success(null) },
        )
        val (auth, _, _) = repo(store = store, linker = linker)

        val restored = auth.restore()

        assertIs<Outcome.Success<Boolean>>(restored)
        assertTrue(restored.value)
        assertTrue(auth.state.value.loggedIn, "cold start must be logged in even offline")
        assertEquals(0, linker.linkCalls, "restore must not block on the exchange")
        assertFalse(auth.state.value.communityLinked)
    }

    @Test
    fun `restart with no community network still restores the login`() {
        runBlocking {
        val store = InMemoryIdentityStore()
        val failing = FakeCommunityLinker(
            linkResult = { Outcome.failure(AppError.Network("offline")) },
            restoreResult = { Outcome.failure(AppError.Network("offline")) },
        )
        val (first, _, _) = repo(store = store, linker = failing)
        first.login("13800138000", "123456")

        val (second, _, _) = repo(store = store, linker = failing)
        assertTrue(second.restore().let { it is Outcome.Success && it.value })

        assertTrue(second.state.value.loggedIn)
        second.ensureCommunityLink()
        assertTrue(second.state.value.loggedIn, "a failed exchange never unsigns")
            assertNotNull(second.state.value.communityMessage)
        }
    }

    @Test
    fun `failed upstream login persists nothing`() = runBlocking {
        val gateway = FakeGateway(loginOutcome = Outcome.failure(AppError.Unauthorized("验证码错误")))
        val (auth, store, tokens) = repo(gateway = gateway)

        val result = auth.login("13800138000", "000000")

        assertIs<Outcome.Failure>(result)
        assertNull(tokens.current())
        assertNull(store.load())
        assertFalse(auth.state.value.loggedIn)
        assertEquals(0, store.saved.size)
    }

    @Test
    fun `manual retry links once the backend comes back`() = runBlocking {
        var healthy = false
        val linker = FakeCommunityLinker(
            linkResult = { identity ->
                if (healthy) {
                    Outcome.success(LinkedCommunity("account-${identity.uid}"))
                } else {
                    Outcome.failure(AppError.Network("offline"))
                }
            },
        )
        val (auth, _, _) = repo(linker = linker)
        auth.login("13800138000", "123456")
        assertIs<CommunityLinkResult.Failed>(auth.ensureCommunityLink())

        healthy = true
        val retried = auth.ensureCommunityLink()

        assertIs<CommunityLinkResult.Linked>(retried)
        assertTrue(auth.state.value.communityLinked)
        assertEquals(2, linker.linkCalls)
    }

    /**
     * The ViewModel-level sequence: an established link whose session disappears must drop the
     * cached "connected" flag, so the next sync re-links instead of silently doing nothing.
     */
    @Test
    fun `lost community session is detected and reconnects while the login stays`() {
        runBlocking {
        val linker = FakeCommunityLinker()
        val (auth, store, tokens) = repo(linker = linker)
        auth.login("13800138000", "123456")
        assertIs<CommunityLinkResult.Linked>(auth.ensureCommunityLink())
        assertTrue(auth.state.value.communityLinked)

        // Server revoked the session (expiry / refresh-token replay).
        linker.seedSession(null)
        auth.markCommunityDisconnected("社区同步暂不可用：连接已失效")

        assertFalse(auth.state.value.communityLinked, "a stale flag would block every retry")
        assertTrue(auth.state.value.loggedIn)
        assertTrue(auth.state.value.communityMessage?.contains("社区同步暂不可用") == true)

        // Manual/background retry: exactly one new exchange, then sync is possible again.
        val relinked = auth.ensureCommunityLink()

        assertIs<CommunityLinkResult.Linked>(relinked)
        assertEquals(2, linker.linkCalls)
        assertTrue(auth.state.value.communityLinked)
        assertTrue(auth.state.value.loggedIn)
        assertEquals("upstream-token", tokens.current())
            assertNotNull(store.load())
        }
    }

    @Test
    fun `marking the community down without a login is a no-op`() = runBlocking {
        val (auth, _, _) = repo()

        auth.markCommunityDisconnected()

        assertFalse(auth.state.value.loggedIn)
        assertNull(auth.state.value.communityMessage)
    }

    @Test
    fun `logout clears both halves even if the community call fails`() = runBlocking {
        val linker = FakeCommunityLinker()
        val (auth, store, tokens) = repo(linker = linker)
        auth.login("13800138000", "123456")
        auth.ensureCommunityLink()

        auth.signOut()

        assertNull(tokens.current())
        assertNull(store.load())
        assertFalse(auth.state.value.loggedIn)
        assertEquals(1, linker.logoutCalls)
        assertNull(linker.sessionSnapshot())
    }

    @Test
    fun `concurrent ensure performs exactly one exchange`() = runBlocking {
        val linker = FakeCommunityLinker(linkDelayMillis = 40)
        val (auth, _, _) = repo(linker = linker)
        auth.login("13800138000", "123456")
        assertEquals(0, linker.linkCalls, "login does not exchange")
        assertIs<CommunityLinkResult.Linked>(auth.ensureCommunityLink())
        assertEquals(1, linker.linkCalls)

        // Drop the session (server-side revocation) without touching the upstream login.
        linker.seedSession(null)

        val results = coroutineScope {
            (1..5).map { async { auth.ensureCommunityLink() } }.awaitAll()
        }

        assertEquals(2, linker.linkCalls, "concurrent callers must share exactly one new exchange")
        assertTrue(results.all { it is CommunityLinkResult.Linked || it is CommunityLinkResult.AlreadyLinked })
        assertTrue(auth.state.value.communityLinked)
    }

    @Test
    fun `account labels describe login, not binding`() {
        assertEquals("未登录", AccountBinding.Unbound.label)
        assertEquals("已登录", AccountBinding.Bound.label)
        assertEquals("登录已过期", AccountBinding.Expired.label)
        AccountBinding.entries.forEach { binding ->
            assertFalse(binding.label.contains("绑定"), "binding wording leaked: ${binding.label}")
        }
    }

    @Test
    fun `exchange finishing after sign-out is dropped instead of resurrecting the session`() {
        runBlocking {
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val linker = FakeCommunityLinker(linkGate = gate)
            val (auth, store, tokens) = repo(linker = linker)
            auth.login("13800138000", "123456")

            val inFlight = async { auth.ensureCommunityLink() }
            // Let the exchange start, then sign out while it is still on the wire.
            kotlinx.coroutines.yield()
            auth.signOut()
            gate.complete(Unit)
            val result = inFlight.await()

            assertIs<CommunityLinkResult.Failed>(result)
            assertFalse(auth.state.value.loggedIn)
            assertFalse(auth.state.value.communityLinked)
            assertNull(linker.sessionSnapshot(), "the late session must be dropped")
            assertTrue(linker.logoutCalls >= 1, "the late session is logged out")
            assertNull(tokens.current())
            assertNull(store.load())
        }
    }

    @Test
    fun `signing in as another account drops the previous community session`() {
        runBlocking {
            var activeUid = "u-1"
            val gateway = FakeGateway()
            val linker = FakeCommunityLinker(
                linkResult = { identity ->
                    if (identity.uid == activeUid) {
                        Outcome.success(
                            LinkedCommunity(
                                accountKey = "account-${identity.uid}",
                                upstreamUid = identity.uid,
                            ),
                        )
                    } else {
                        Outcome.failure(AppError.Network("offline"))
                    }
                },
            )
            val (auth, _, _) = repo(gateway = gateway, linker = linker)

            auth.login("13800138000", "111111")
            assertIs<CommunityLinkResult.Linked>(auth.ensureCommunityLink())
            assertEquals("account-u-1", linker.sessionSnapshot()?.accountKey)

            // Account B logs in; the community backend is unreachable for B.
            activeUid = "u-2"
            gateway.loginOutcome = Outcome.success(
                UpstreamAccount(uid = "u-2", token = "token-b", nickname = "小二", phone = "13900139000"),
            )
            auth.login("13900139000", "222222")

            assertEquals("u-2", auth.state.value.identity?.uid)
            assertTrue(auth.state.value.loggedIn)
            assertNull(linker.sessionSnapshot(), "A's session must not be reused for B")
            assertTrue(linker.logoutCalls >= 1)
            assertFalse(auth.state.value.communityLinked)
        }
    }

    /**
     * Auditor case: A's exchange is still on the wire when B signs in. A's late session must be
     * dropped (not adopted by B), and B must be able to link normally afterwards.
     */
    @Test
    fun `account switch during an in-flight exchange drops the late session`() {
        runBlocking {
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val linker = FakeCommunityLinker(linkGate = gate)
            val gateway = FakeGateway()
            val (auth, _, _) = repo(gateway = gateway, linker = linker)

            auth.login("13800138000", "111111") // A → u-1
            val inFlight = async { auth.ensureCommunityLink() }
            kotlinx.coroutines.yield() // let A's exchange reach the gate

            gateway.loginOutcome = Outcome.success(
                UpstreamAccount(uid = "u-2", token = "token-b", nickname = "小二", phone = "13900139000"),
            )
            auth.login("13900139000", "222222") // B signs in mid-flight

            assertEquals("u-2", auth.state.value.identity?.uid)
            assertFalse(auth.state.value.communityLinked)

            gate.complete(Unit)
            val stale = inFlight.await()

            assertIs<CommunityLinkResult.Failed>(stale)
            assertNull(linker.sessionSnapshot(), "A's late session must not survive the switch")
            assertTrue(auth.state.value.loggedIn)
            assertEquals("u-2", auth.state.value.identity?.uid)

            val relinked = auth.ensureCommunityLink()

            assertIs<CommunityLinkResult.Linked>(relinked)
            assertEquals("u-2", linker.sessionSnapshot()?.upstreamUid)
            assertTrue(auth.state.value.communityLinked)
        }
    }

    @Test
    fun `view model keeps a single sign-out path and one history collector`() {
        val relative = "src/main/kotlin/io/github/luotianhao21/pangguai/community/app/PangGuaiViewModel.kt"
        val roots = listOf(File(relative), File("app/$relative"), File("../app/$relative"))
        val file = roots.firstOrNull { it.isFile }
        assertNotNull(file, "cannot locate PangGuaiViewModel.kt from ${File(".").absolutePath}")
        val text = file.readText()

        // The confirmation dialog must not bypass the shared sign-out path.
        assertFalse(
            text.contains("is ConfirmAction.UnbindAccount -> container.upstreamAuthRepository.signOut()"),
            "confirmDialog must call signOutInternal() so the cached scope and UI are cleared too",
        )
        assertTrue(text.contains("signOutInternal()"), "shared sign-out path is missing")

        // Migrating guest rows must never overwrite the real guest key (checked inside the function
        // body, since the initializer legitimately assigns the install-scoped guest key).
        val migration = text.substringAfter("private suspend fun migrateGuestRows")
            .substringBefore("private fun observeHome")
        assertFalse(
            migration.contains("guestKey ="),
            "migrateGuestRows must not repoint guestKey at the account scope",
        )

        // The history collector must be cancellable and cancelled on scope changes.
        assertTrue(text.contains("private var historyJob: Job?"), "history collector is not tracked")
        assertTrue(
            Regex("historyJob\\?\\.cancel\\(\\)").findAll(text).count() >= 2,
            "historyJob must be cancelled when the observed scope changes",
        )
    }

    @Test
    fun `visible login screens avoid the bind-then-login loop wording`() {
        val forbidden = listOf("登录并绑定", "需绑定", "绑定胖乖账号", "绑定账号")
        val relative = "src/main/kotlin/io/github/luotianhao21/pangguai/community/ui/screens"
        val roots = listOf(File(relative), File("app/$relative"), File("../app/$relative"))
        val screens = roots.firstOrNull { it.isDirectory }
        assertNotNull(screens, "cannot locate the screens source tree from ${File(".").absolutePath}")

        val files = listOf("profile/SettingsScreen.kt", "profile/ProfileScreen.kt", "call/CallScreen.kt", "home/HomeScreen.kt")
        files.forEach { name ->
            val file = File(screens, name)
            assertTrue(file.isFile, "missing screen source: $name")
            val text = file.readText()
            forbidden.forEach { phrase ->
                assertFalse(text.contains(phrase), "$name still contains the binding-loop phrase: $phrase")
            }
        }
    }
}
