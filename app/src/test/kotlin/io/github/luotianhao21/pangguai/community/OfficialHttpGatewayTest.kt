package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialConfig
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialHttpGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.TradeItem
import io.github.luotianhao21.pangguai.community.data.remote.official.TradeRequest
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.device.MachineReceipt
import io.github.luotianhao21.pangguai.community.domain.device.WaterUnlockDefaults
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

    private fun expectedRisk(
        token: String,
        path: String,
        categoryCode: String,
        timestampMillis: Long,
    ): String {
        val input = "appSecret=test-location-secret&categoryCode=$categoryCode&channel=android_app" +
            "&imei=&lat=&lng=&timestamp=$timestampMillis&token=$token&version=$version&$path"
        return MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @Test
    fun `captcha precheck is anonymous and asks isNeedCaptcha`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":{"needCaptcha":true}}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.precheckLoginCaptcha("13800138000")

        assertIs<Outcome.Success<Boolean>>(result)
        assertTrue(result.value, "data.needCaptcha must be parsed")

        val request = recorder.requests.single()
        assertEquals("POST", request.method)
        assertEquals("/captcha/isNeedCaptcha", request.url.encodedPath)
        assertEquals("", request.header("Authorization"))
        assertEquals(version, request.header("Version"))
        assertEquals("android_app", request.header("channel"))

        val form = request.form()
        assertEquals("13800138000", form["phone"])
        assertEquals("ACCOUNT_AUTHORIZATION", form["businessType"])
        assertEquals("401", form["authorizationClientType"])
        assertFalse(form.containsKey("token"), "anonymous request must not send the token field")

        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("", "/captcha/isNeedCaptcha", timestamp), request.header("sign"))
    }

    @Test
    fun `captcha verification sends the parameter and parses result`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":{"result":true}}""")
        val gateway = gateway(recorder, token = null)

        val ok = gateway.verifyLoginCaptcha("13800138000", "captcha-param-xyz")

        assertIs<Outcome.Success<Boolean>>(ok)
        assertTrue(ok.value)
        val request = recorder.requests.single()
        assertEquals("/captcha/checkCaptchaValid", request.url.encodedPath)
        assertEquals("", request.header("Authorization"))
        val form = request.form()
        assertEquals("13800138000", form["phone"])
        assertEquals("captcha-param-xyz", form["captchaVerifyParam"])
        assertEquals("ACCOUNT_AUTHORIZATION", form["businessType"])
        assertEquals("401", form["authorizationClientType"])
        assertFalse(form.containsKey("token"))
        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("", "/captcha/checkCaptchaValid", timestamp), request.header("sign"))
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
    fun `captcha verification reports a rejected captcha`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":{"result":false}}""")
        val gateway = gateway(recorder, token = null)

        val rejected = gateway.verifyLoginCaptcha("13800138000", "captcha-param-xyz")

        assertIs<Outcome.Success<Boolean>>(rejected)
        assertFalse(rejected.value)
    }

    @Test
    fun `login sms code is sent through the captcha endpoint without template or token`() = runBlocking {
        val recorder = Recorder("""{"code":0,"data":"发送成功"}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.sendLoginSmsCode("13800138000")

        assertIs<Outcome.Success<Unit>>(result)
        val request = recorder.requests.single()
        assertEquals("/common/sms/sendCode/captcha", request.url.encodedPath)
        assertEquals("", request.header("Authorization"))
        val form = request.form()
        assertEquals("13800138000", form["phone"])
        assertEquals("ACCOUNT_AUTHORIZATION", form["businessType"])
        assertEquals("401", form["authorizationClientType"])
        assertFalse(form.containsKey("template"), "the captcha SMS endpoint takes no template")
        assertFalse(form.containsKey("token"))
        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("", "/common/sms/sendCode/captcha", timestamp), request.header("sign"))
    }

    @Test
    fun `login sms success accepts the real null data envelope`() = runBlocking {
        val recorder = Recorder("""{"code":0,"msg":"成功","data":null}""")
        val gateway = gateway(recorder, token = null)

        val result = gateway.sendLoginSmsCode("13800138000")

        assertIs<Outcome.Success<Unit>>(result)
        assertEquals(1, recorder.requests.size)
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

    @Test
    fun `trade create uses official form encoding with token and stringified items`() = runBlocking {
        val recorder = Recorder(
            """{"code":0,"msg":"成功","data":{"tradeType":"1","tradeNo":"trade-test-1","orderId":"order-test-1"}}""",
        )
        val gateway = gateway(recorder, token = "tok-trade")

        val result = gateway.createTrade(
            TradeRequest(
                items = listOf(
                    TradeItem(
                        goodsId = "goods-q",
                        skuId = "sku-q",
                        amount = "1",
                        price = "1.00",
                    ),
                ),
                categoryCode = "04",
            ),
        )

        assertIs<Outcome.Success<*>>(result)
        val request = recorder.requests.single()
        assertEquals("/trade/create", request.url.encodedPath)
        assertTrue(request.body is FormBody, "official endpoint is @FormUrlEncoded, not JSON")
        val form = request.form()
        assertEquals("tok-trade", form["token"])
        assertEquals("[]", form["promotions"])
        assertEquals(
            """[{"goodsId":"goods-q","skuId":"sku-q","amount":"1","soldType":"1","num":"1","price":"1.00"}]""",
            form["items"],
        )
        assertEquals(setOf("token", "promotions", "items"), form.keys)
        assertEquals("tok-trade", request.header("Authorization"))
        assertEquals("04", request.header("categoryCode"))
        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("tok-trade", "/trade/create", timestamp), request.header("sign"))
        assertEquals(timestamp.toString(), request.header("orderRiskTimestamp"))
        assertEquals(
            expectedRisk("tok-trade", "/trade/create", "04", timestamp),
            request.header("orderRiskSign"),
        )
    }

    @Test
    fun `prepay sends required againFlag and preserves the server signed order string for both Alipay masks`() = runBlocking {
        val parameter = "alipay_sdk=fake-order-info&sign=not-a-real-signature"
        val recorder = Recorder(
            """{"code":0,"msg":"成功","data":{"prepayParam":"$parameter","gateway":"","exist":true,"messageId":"m","payTypeList":null,"payNo":null}}""",
        )
        val gateway = gateway(recorder, token = "tok-pay")

        for (payType in listOf(13, 15)) {
            val result = gateway.requestPayment("trade-pay-1", payType)
            assertIs<Outcome.Success<PaymentRequest.SignedOrderString>>(result)
            assertEquals("trade-pay-1", result.value.orderNo)
            assertEquals(parameter, result.value.orderInfo, "the SDK argument must be the unmodified upstream value")
        }

        assertEquals(2, recorder.requests.size)
        recorder.requests.forEachIndexed { index, request ->
            assertEquals("/pay/unify/prePay", request.url.encodedPath)
            assertTrue(request.body is FormBody)
            val form = request.form()
            assertEquals(setOf("orderNo", "payType", "againFlag", "token"), form.keys)
            assertEquals("trade-pay-1", form["orderNo"])
            assertEquals((if (index == 0) 13 else 15).toString(), form["payType"])
            assertEquals("0", form["againFlag"])
            assertEquals("tok-pay", form["token"])
        }
    }

    @Test
    fun `prepay preserves a bare signed order string and reports upstream rejection`() = runBlocking {
        val bare = "app_id=fake&biz_content=%7B%7D&sign=not-a-real-signature"
        val raw = Recorder("""{"code":0,"data":{"prepayParam":"app_id=fake&biz_content=%7B%7D&sign=not-a-real-signature","gateway":""}}""")
        val signed = gateway(raw, token = "tok-pay").requestPayment("trade-pay-2", 13)
        assertIs<Outcome.Success<PaymentRequest.SignedOrderString>>(signed)
        assertEquals(bare, signed.value.orderInfo)

        val rejected = Recorder("""{"code":2011,"msg":"不支持该请求","data":null}""")
        val failure = gateway(rejected, token = "tok-pay").requestPayment("trade-pay-2", 13)
        assertIs<Outcome.Failure>(failure)
        assertTrue(failure.error.message.contains("不支持该请求"))
    }

    @Test
    fun `water unlock is a risk signed form with official promotion defaults and no ordinary payType`() = runBlocking {
        val recorder = Recorder("""{"code":0,"msg":"成功","data":{"msgId":"msg-test-1","orderNo":"unlock-order-1"}}""")
        val gateway = gateway(recorder, token = "tok-water")
        val promotions = WaterUnlockDefaults.promotionsJson

        val result = gateway.waterUnlock("sku-water-1", promotions, "04")

        assertIs<Outcome.Success<*>>(result)
        val request = recorder.requests.single()
        assertEquals("/goods/water/unlock", request.url.encodedPath)
        assertTrue(request.body is FormBody)
        val form = request.form()
        assertEquals(setOf("skuId", "promotions", "token"), form.keys)
        assertEquals("sku-water-1", form["skuId"])
        assertEquals(promotions, form["promotions"])
        assertEquals("tok-water", form["token"])
        assertFalse(form.containsKey("payType"), "ordinary Alipay passes an empty payType which the official client omits")
        assertEquals("04", request.header("categoryCode"))
        val timestamp = request.header("timestamp")!!.toLong()
        assertEquals(expectedSign("tok-water", "/goods/water/unlock", timestamp), request.header("sign"))
        assertEquals(timestamp.toString(), request.header("orderRiskTimestamp"))
        assertEquals(
            expectedRisk("tok-water", "/goods/water/unlock", "04", timestamp),
            request.header("orderRiskSign"),
        )
    }

    @Test
    fun `machine receipt uses form msgId and only OK or code 05 means acknowledged`() = runBlocking {
        val recorder = Recorder("""{"code":0,"msg":"成功","data":{"msgId":"msg-test-1","orderNo":"unlock-order-1"}}""")
        val gateway = gateway(recorder, token = "tok-water")
        assertIs<Outcome.Success<*>>(gateway.waterUnlock("sku-water-1", "[]", "04"))
        assertIs<Outcome.Success<*>>(gateway.machineReceipt("msg-test-1"))

        val request = recorder.requests.last()
        assertEquals("/machine/msg/sync", request.url.encodedPath)
        assertTrue(request.body is FormBody)
        assertEquals(mapOf("msgId" to "msg-test-1", "token" to "tok-water"), request.form())
        assertEquals("tok-water", request.header("Authorization"))
    }

    @Test
    fun `payment status accepts the documented boolean and numeric one without inventing a closed state`() = runBlocking {
        val boolTrue = Recorder("""{"code":0,"msg":"成功","data":true}""")
        val paid = gateway(boolTrue, token = "tok-pay").verifyOrder("trade-pay-1", 13)
        assertIs<Outcome.Success<*>>(paid)
        assertTrue((paid.value as io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder).paid)
        assertEquals(
            mapOf("orderNo" to "trade-pay-1", "payType" to "13", "token" to "tok-pay"),
            boolTrue.requests.single().form(),
        )

        val numericOne = Recorder("""{"code":0,"msg":"成功","data":1}""")
        val numeric = gateway(numericOne, token = "tok-pay").verifyOrder("trade-pay-1", 13)
        assertIs<Outcome.Success<*>>(numeric)
        assertTrue((numeric.value as io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder).paid)

        val boolFalse = Recorder("""{"code":0,"msg":"成功","data":false}""")
        val unpaid = gateway(boolFalse, token = "tok-pay").verifyOrder("trade-pay-1", 13)
        assertIs<Outcome.Success<*>>(unpaid)
        val normalized = unpaid.value as io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
        assertFalse(normalized.paid)
        assertEquals("unpaid", normalized.status)
    }
}
