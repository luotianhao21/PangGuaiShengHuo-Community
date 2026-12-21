package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialConfig
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialHttpGateway
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The *real* [OfficialHttpGateway] driven through a terminal OkHttp interceptor: no network, no
 * upper-layer fake gateway, so the anonymous-call plumbing (`tokenOverride`, form fields, sign,
 * headers) is exercised exactly as it ships.
 *
 * Regression background: `user/smsCode` used to go through `call()` without `tokenOverride`, so a
 * user who was not signed in got a local "尚未登录胖乖账号" and the request was never sent.
 */
class OfficialHttpGatewayTest {

    private val secret = "test-app-secret"
    private val version = "1.152.0"

    /** Captures every request and answers with a canned envelope — nothing leaves the JVM. */
    private class Recorder(var body: String) {
        val requests = mutableListOf<Request>()

        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    private fun gateway(recorder: Recorder, token: String?): OfficialHttpGateway =
        OfficialHttpGateway(
            config = OfficialConfig(
                appSecret = secret,
                locationSecret = "test-location-secret",
                installId = "device-1",
            ),
            tokenProvider = { token },
            installIdProvider = { "device-1" },
            client = recorder.client,
        )

    private fun Request.form(): Map<String, String> {
        val form = body as FormBody
        return (0 until form.size).associate { form.name(it) to form.value(it) }
    }

    /** Independent construction of the official signature formula (does not call OfficialSigner). */
    private fun expectedSign(token: String, path: String, timestampMillis: Long): String {
        val input = "appSecret=$secret&channel=android_app&timestamp=$timestampMillis" +
            "&token=$token&version=$version&$path"
        return MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @Test
    fun `anonymous sms code request is really sent with an empty token`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":true}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.sendSmsCode("13800138000", "1")

        assertIs<Outcome.Success<Unit>>(result, "anonymous sendSmsCode must reach the network")
        assertEquals(1, recorder.requests.size)

        val request = recorder.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/user/smsCode", request.url.encodedPath)
        assertEquals("", request.header("Authorization"))
        assertEquals(version, request.header("Version"))
        assertEquals("android_app", request.header("channel"))

        val form = request.form()
        assertEquals("13800138000", form["phone"])
        assertEquals("1", form["template"])
        assertFalse(form.containsKey("token"), "anonymous request must not send the token field")

        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("", "/user/smsCode", timestamp), request.header("sign"))
    }

    @Test
    fun `anonymous login exchanges the code and parses the upstream token`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":{"token":"up-token","userId":"u-1","nickName":"小胖"}}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.loginWithCode("13800138000", "123456")

        val account = (result as Outcome.Success).value
        assertEquals("u-1", account.uid)
        assertEquals("up-token", account.token)
        assertEquals("小胖", account.nickname)

        val request = recorder.requests.single()
        assertEquals("/user/reg", request.url.encodedPath)
        assertEquals("", request.header("Authorization"))
        val form = request.form()
        assertEquals("android_app", form["channel"])
        assertEquals("13800138000", form["phone"])
        assertEquals("123456", form["verify"])
        assertFalse(form.containsKey("token"))
        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("", "/user/reg", timestamp), request.header("sign"))
    }

    @Test
    fun `protected call without a token fails locally and sends nothing`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":[]}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.skus("goods-1")

        assertIs<Outcome.Failure>(result)
        val error = result.error
        assertTrue(error is AppError.Unauthorized, "expected Unauthorized, got $error")
        assertTrue(error.message.contains("尚未登录胖乖账号"))
        assertEquals(0, recorder.requests.size, "no request may leave the app while signed out")
    }

    @Test
    fun `signed-in request carries the token in header and form`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":[]}""")
        val gateway = gateway(recorder, token = "tok-123")

        assertIs<Outcome.Success<*>>(gateway.skus("goods-1"))

        val request = recorder.requests.single()
        assertEquals("/goods/normal/skus", request.url.encodedPath)
        assertEquals("tok-123", request.header("Authorization"))
        val form = request.form()
        assertEquals("goods-1", form["goodsId"])
        assertEquals("tok-123", form["token"])
        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("tok-123", "/goods/normal/skus", timestamp), request.header("sign"))
    }

    @Test
    fun `upstream error code is mapped and the message survives`() = runBlocking {
        val recorder = Recorder("""{"code":40001,"msg":"验证码错误"}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.loginWithCode("13800138000", "000000")

        assertIs<Outcome.Failure>(result)
        assertEquals("验证码错误", result.error.message)
        assertEquals(1, recorder.requests.size, "the failing call did reach the gateway")
    }
}
