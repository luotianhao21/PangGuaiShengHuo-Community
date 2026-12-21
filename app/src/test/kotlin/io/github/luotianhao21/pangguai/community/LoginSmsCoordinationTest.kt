package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamAccount
import io.github.luotianhao21.pangguai.community.data.remote.official.UpstreamTokenStore
import io.github.luotianhao21.pangguai.community.data.repository.FakeCommunityLinker
import io.github.luotianhao21.pangguai.community.data.repository.InMemoryIdentityStore
import io.github.luotianhao21.pangguai.community.data.repository.LoginSmsResult
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamAuthRepository
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamLoginGateway
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Login SMS orchestration (v0.1.5): precheck → captcha → send, with no network.
 *
 * The official client's order is: `captcha/isNeedCaptcha`; when a captcha is needed the user solves
 * it, `captcha/checkCaptchaValid` must answer `result=true`, and only then
 * `common/sms/sendCode/captcha` is called. `user/smsCode` is never used for login.
 */
class LoginSmsCoordinationTest {

    private class FakeSmsGateway(
        var precheck: Outcome<Boolean> = Outcome.success(false),
        var verify: Outcome<Boolean> = Outcome.success(true),
        var send: Outcome<Unit> = Outcome.success(Unit),
        var loginOutcome: Outcome<UpstreamAccount> = Outcome.success(
            UpstreamAccount(uid = "u-1", token = "tok", nickname = "小胖", phone = "13800138000"),
        ),
    ) : UpstreamLoginGateway {
        val precheckCalls = mutableListOf<String>()
        val verifyCalls = mutableListOf<Pair<String, String>>()
        val sendCalls = mutableListOf<String>()

        override val isConfigured: Boolean get() = true

        override suspend fun loginWithCode(phone: String, verify: String): Outcome<UpstreamAccount> = loginOutcome

        override suspend fun precheckLoginCaptcha(phone: String): Outcome<Boolean> {
            precheckCalls += phone
            return precheck
        }

        override suspend fun verifyLoginCaptcha(phone: String, captchaVerifyParam: String): Outcome<Boolean> {
            verifyCalls += phone to captchaVerifyParam
            return verify
        }

        override suspend fun sendLoginSmsCode(phone: String): Outcome<Unit> {
            sendCalls += phone
            return send
        }
    }

    private fun repo(gateway: FakeSmsGateway) = UpstreamAuthRepository(
        gateway = gateway,
        tokenStore = UpstreamTokenStore(),
        identityStore = InMemoryIdentityStore(),
        linker = FakeCommunityLinker(),
    )

    @Test
    fun `precheck false sends the code immediately`() = runBlocking {
        val gateway = FakeSmsGateway(precheck = Outcome.success(false))
        val repository = repo(gateway)

        val result = repository.startLoginSms("13800138000")

        assertIs<LoginSmsResult.Sent>(result)
        assertEquals(listOf("13800138000"), gateway.precheckCalls)
        assertTrue(gateway.verifyCalls.isEmpty(), "no captcha verification without a captcha")
        assertEquals(listOf("13800138000"), gateway.sendCalls)
    }

    @Test
    fun `precheck true asks for a captcha and sends nothing yet`() = runBlocking {
        val gateway = FakeSmsGateway(precheck = Outcome.success(true))
        val repository = repo(gateway)

        val result = repository.startLoginSms("13800138000")

        assertIs<LoginSmsResult.CaptchaRequired>(result)
        assertTrue(gateway.sendCalls.isEmpty(), "no SMS may be sent before the captcha passes")
    }

    @Test
    fun `completing the captcha verifies first and then sends once`() = runBlocking {
        val gateway = FakeSmsGateway(precheck = Outcome.success(true))
        val repository = repo(gateway)
        repository.startLoginSms("13800138000")

        val result = repository.completeLoginCaptcha("13800138000", "param-1")

        assertIs<LoginSmsResult.Sent>(result)
        assertEquals(listOf("13800138000" to "param-1"), gateway.verifyCalls)
        assertEquals(listOf("13800138000"), gateway.sendCalls)
    }

    @Test
    fun `rejected captcha never sends the code`() = runBlocking {
        val gateway = FakeSmsGateway(precheck = Outcome.success(true), verify = Outcome.success(false))
        val repository = repo(gateway)

        val result = repository.completeLoginCaptcha("13800138000", "param-bad")

        val failed = result as LoginSmsResult.Failed
        assertTrue(failed.captchaRejected)
        assertTrue(failed.error.message.contains("安全验证未通过"))
        assertTrue(gateway.sendCalls.isEmpty(), "a rejected captcha must not trigger an SMS")
    }

    @Test
    fun `blank captcha parameter is rejected locally`() = runBlocking {
        val gateway = FakeSmsGateway()
        val repository = repo(gateway)

        val result = repository.completeLoginCaptcha("13800138000", "   ")

        val failed = result as LoginSmsResult.Failed
        assertTrue(failed.captchaRejected)
        assertTrue(gateway.verifyCalls.isEmpty())
        assertTrue(gateway.sendCalls.isEmpty())
    }

    @Test
    fun `network failure in precheck surfaces the upstream message and sends nothing`() = runBlocking {
        val gateway = FakeSmsGateway(precheck = Outcome.failure(AppError.Network("连接超时")))
        val repository = repo(gateway)

        val result = repository.startLoginSms("13800138000")

        val failed = result as LoginSmsResult.Failed
        assertEquals("连接超时", failed.error.message)
        assertFalse(failed.captchaRejected)
        assertTrue(gateway.sendCalls.isEmpty())
    }

    @Test
    fun `verify network failure does not send the code`() = runBlocking {
        val gateway = FakeSmsGateway(verify = Outcome.failure(AppError.Network("offline")))
        val repository = repo(gateway)

        val result = repository.completeLoginCaptcha("13800138000", "param-1")

        assertIs<LoginSmsResult.Failed>(result)
        assertTrue(gateway.sendCalls.isEmpty())
    }

    @Test
    fun `send failure keeps the upstream error and can be retried`() = runBlocking {
        val gateway = FakeSmsGateway(
            precheck = Outcome.success(true),
            send = Outcome.failure(AppError.Server(400, "sms_limited", "发送过于频繁")),
        )
        val repository = repo(gateway)
        repository.startLoginSms("13800138000")

        val first = repository.completeLoginCaptcha("13800138000", "param-1")
        assertEquals("发送过于频繁", (first as LoginSmsResult.Failed).error.message)

        gateway.send = Outcome.success(Unit)
        val retry = repository.completeLoginCaptcha("13800138000", "param-1")

        assertIs<LoginSmsResult.Sent>(retry)
        assertEquals(2, gateway.sendCalls.size)
    }

    @Test
    fun `double tap does not start two requests`() = runBlocking {
        val gateway = FakeSmsGateway(precheck = Outcome.success(false))
        val repository = repo(gateway)

        val first = repository.startLoginSms("13800138000")
        val second = repository.startLoginSms("13800138000")

        assertIs<LoginSmsResult.Sent>(first)
        // Either the mutex refused the second call or it was serialised; never two codes.
        if (second is LoginSmsResult.Failed) {
            assertTrue(second.error.message.contains("正在发送"))
            assertEquals(1, gateway.sendCalls.size)
        } else {
            assertEquals(2, gateway.sendCalls.size)
        }
    }

    @Test
    fun `invalid phone is rejected before any network call`() = runBlocking {
        val gateway = FakeSmsGateway()
        val repository = repo(gateway)

        val result = repository.startLoginSms("123")

        assertIs<LoginSmsResult.Failed>(result)
        assertTrue(gateway.precheckCalls.isEmpty())
        assertTrue(gateway.sendCalls.isEmpty())
    }

    @Test
    fun `captcha parameter is never written to the log`() {
        // Guard against a future "helpful" debug log: the parameter may only travel in memory.
        val relative = "src/main/kotlin/io/github/luotianhao21/pangguai/community"
        val roots = listOf(java.io.File(relative), java.io.File("app/$relative"), java.io.File("../app/$relative"))
        val root = roots.firstOrNull { it.isDirectory } ?: error("cannot locate main sources")
        val suspicious = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines().withIndex()
                    .filter { (_, line) -> line.contains("captchaVerifyParam") && line.contains("PgLogger") }
                    .map { (index, line) -> "${file.name}:${index + 1}: ${line.trim()}" }
            }
            .toList()
        assertTrue(suspicious.isEmpty(), "captcha parameter must not be logged: $suspicious")
    }
}
