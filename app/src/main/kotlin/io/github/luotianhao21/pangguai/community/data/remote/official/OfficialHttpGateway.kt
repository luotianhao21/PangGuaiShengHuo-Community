package io.github.luotianhao21.pangguai.community.data.remote.official

import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.http.JsonHttpClient
import io.github.luotianhao21.pangguai.community.domain.device.DeviceDetail
import io.github.luotianhao21.pangguai.community.domain.device.DeviceIdentity
import io.github.luotianhao21.pangguai.community.domain.device.DeviceSnapshot
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.device.MachineReceipt
import io.github.luotianhao21.pangguai.community.domain.device.WaterUnlockTicket
import io.github.luotianhao21.pangguai.community.domain.order.Order
import io.github.luotianhao21.pangguai.community.domain.order.OrderPage
import io.github.luotianhao21.pangguai.community.domain.order.OrderStatus
import io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.payment.UnavailableReason
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

/**
 * Real upstream gateway.
 *
 * Wire behaviour reproduced from `docs/reverse/official`:
 *  - base `https://userapi.qiekj.com/`, `application/x-www-form-urlencoded`, `token` appended to
 *    the body **and** sent as the `Authorization` header;
 *  - `sign` / `orderRiskSign` computed by [OfficialSigner] with secrets that may be absent;
 *  - responses are `{code,msg,data}`; `code != 0` maps through [OfficialErrors].
 *
 * Every call fails fast with [OfficialErrors.NOT_CONFIGURED] when no `appSecret` was injected,
 * so a build without secrets can never look like it talked to PangGuai.
 */
class OfficialHttpGateway(
    override val config: OfficialConfig,
    private val tokenProvider: suspend () -> String?,
    private val installIdProvider: suspend () -> String = { config.installId },
    private val client: OkHttpClient = JsonHttpClient.defaultClient(),
    private val json: Json = OfficialJson,
    private val time: TimeProvider = TimeProvider.Wall,
) : OfficialGateway {

    private val baseUrl = config.baseUrl.trimEnd('/') + "/"

    override suspend fun scan(
        rawPayload: String,
        scanField: String,
        scanValue: String,
    ): Outcome<ScannedDevice> = call(
        path = "goods/scan/v2",
        fields = mapOf(scanField to scanValue),
    ) { data ->
        val obj = data.asObject() ?: return@call null
        val goodsId = obj.string("id", "goodsId", "goodsIdStr") ?: return@call null
        val categoryCode = obj.string("categoryCode", "category_code").orEmpty()
        ScannedDevice(
            goodsId = goodsId,
            deviceKey = obj.string("machineId", "imei", "deviceId", "sn") ?: goodsId,
            rawName = obj.string("categoryName", "goodsName", "machineName", "name").orEmpty(),
            categoryCode = categoryCode,
            type = ScannedDevice.typeOf(categoryCode),
            isBluetooth = obj.int("isBluetooth") == 1,
        )
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    /**
     * `captcha/isNeedCaptcha` — anonymous. Returns whether the Ali Cloud slider must be solved
     * before an SMS code can be requested.
     *
     * The old `user/smsCode` endpoint is gone from this gateway on purpose: it is the *signed-in*
     * phone-change endpoint and answers `code=2 未登录`, so using it for login always looked like a
     * login-state error.
     */
    override suspend fun precheckLoginCaptcha(phone: String): Outcome<Boolean> {
        val outcome = call(
            path = "captcha/isNeedCaptcha",
            fields = anonymousCaptchaFields() + ("phone" to phone),
            tokenOverride = "",
        ) { data ->
            (data as? JsonObject)?.get("needCaptcha")?.asBoolean() ?: data.asBoolean() ?: false
        } ?: return Outcome.failure(OfficialErrors.NOT_CONFIGURED)
        return outcome
    }

    /** `captcha/checkCaptchaValid` — anonymous; `data.result` must be `true`. */
    override suspend fun verifyLoginCaptcha(phone: String, captchaVerifyParam: String): Outcome<Boolean> {
        if (captchaVerifyParam.isBlank()) {
            return Outcome.failure(AppError.InvalidInput("安全验证参数为空"))
        }
        val outcome = call(
            path = "captcha/checkCaptchaValid",
            fields = anonymousCaptchaFields() + mapOf(
                "phone" to phone,
                "captchaVerifyParam" to captchaVerifyParam,
            ),
            tokenOverride = "",
        ) { data ->
            (data as? JsonObject)?.get("result")?.asBoolean() ?: data.asBoolean() ?: false
        } ?: return Outcome.failure(OfficialErrors.NOT_CONFIGURED)
        return outcome
    }

    /**
     * `common/sms/sendCode/captcha` — anonymous.
     *
     * The real server answers `{"code":0,"msg":"成功","data":null}` when it accepts the send.
     * `deliver` has already established that the business code is zero, so a null/missing `data`
     * must not be treated as a malformed success envelope. Verified against the real endpoint
     * after the human CAPTCHA challenge was solved (v0.1.6).
     */
    override suspend fun sendLoginSmsCode(phone: String): Outcome<Unit> {
        val outcome = call(
            path = "common/sms/sendCode/captcha",
            fields = anonymousCaptchaFields() + ("phone" to phone),
            tokenOverride = "",
        ) { _ -> true }
            ?: return Outcome.failure(OfficialErrors.NOT_CONFIGURED)
        return when (outcome) {
            is Outcome.Failure -> outcome
            is Outcome.Success -> Outcome.success(Unit)
        }
    }

    /** Fields every anonymous captcha/SMS endpoint takes (mirrors the official client). */
    private fun anonymousCaptchaFields(): Map<String, String> = mapOf(
        "businessType" to BUSINESS_TYPE_ACCOUNT_AUTHORIZATION,
        "authorizationClientType" to AUTHORIZATION_CLIENT_TYPE,
    )

    override suspend fun loginWithCode(phone: String, verify: String): Outcome<UpstreamAccount> =
        call(
            path = "user/reg",
            fields = mapOf("channel" to config.channel, "phone" to phone, "verify" to verify),
            tokenOverride = "",
        ) { data ->
            val obj = data.asObject() ?: return@call null
            val token = obj.string("token", "accessToken", "ticket") ?: return@call null
            UpstreamAccount(
                uid = obj.string("userId", "uid", "id", "idCard").orEmpty().ifBlank { phone },
                token = token,
                nickname = obj.string("nickName", "nickname", "userName", "name"),
                phone = phone,
            )
        } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun skus(goodsId: String): Outcome<List<ServiceSku>> =
        call(path = "goods/normal/skus", fields = mapOf("goodsId" to goodsId)) { data ->
            val array = data as? kotlinx.serialization.json.JsonArray ?: return@call null
            array.mapNotNull { element ->
                val obj = element.asObject() ?: return@mapNotNull null
                val id = obj.string("skuId", "id") ?: return@mapNotNull null
                ServiceSku(
                    id = id,
                    name = obj.string("skuName", "name").orEmpty().ifBlank { "服务 $id" },
                    price = obj.string("price", "salePrice")?.let(Money::parseYuan),
                    minutes = obj.int("minutes", "markMinutes"),
                    amount = obj.int("amount") ?: 1,
                    rawPrice = obj.string("price")?.trim().orEmpty(),
                )
            }
        } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun createTrade(request: TradeRequest): Outcome<CreatedTrade> {
        if (request.items.isEmpty()) {
            return Outcome.failure(AppError.InvalidInput("没有可下单的项目"))
        }
        // Official OrderPayPreviewVm.createOrder sends form fields whose values are Gson strings.
        // Field order mirrors OrderPreviewQuest: goodsId, skuId, amount, soldType, num, price.
        val itemsJson = request.items.joinToString(prefix = "[", postfix = "]") { item ->
            """{"goodsId":"${item.goodsId.escapeJson()}","skuId":"${item.skuId.escapeJson()}","amount":"${item.amount.escapeJson()}","soldType":"${item.soldType.escapeJson()}","num":"${item.quantity.escapeJson()}","price":"${item.price.escapeJson()}"}"""
        }
        return call(
            path = "trade/create",
            fields = linkedMapOf(
                "promotions" to "[]",
                "items" to itemsJson,
            ),
            riskValues = buildMap {
                put("categoryCode", request.categoryCode)
                request.imei?.let { put("imei", it) }
                request.latitude?.let { put("lat", it) }
                request.longitude?.let { put("lng", it) }
            },
        ) { data ->
            val obj = data.asObject() ?: return@call null
            val tradeNo = obj.string("tradeNo", "orderNo") ?: return@call null
            CreatedTrade(
                orderId = obj.string("orderId"),
                tradeNo = tradeNo,
                tradeType = obj.string("tradeType"),
            )
        } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)
    }

    override suspend fun deviceDetail(goodsId: String, deviceKey: String): Outcome<DeviceDetail> = call(
        path = "goods/normal/details",
        fields = mapOf("goodsId" to goodsId),
    ) { data ->
        val obj = data.asObject() ?: return@call null
        val errorCode = obj.string("deviceErrorCode").orEmpty()
        val state = DeviceState.fromDeviceErrorCode(errorCode)
            ?: if (errorCode.isEmpty()) DeviceState.IDLE else DeviceState.UNKNOWN
        val categoryCode = obj.string("categoryCode")
        val name = obj.string("goodsName", "machineName", "name").orEmpty()
        DeviceDetail(
            identity = DeviceIdentity.fromDeviceKey(
                deviceKey = obj.string("machineId", "imei").orEmpty().ifBlank { deviceKey },
                defaultVendor = "pangguai",
            ),
            originalName = name.ifBlank { ScannedDevice.typeOf(categoryCode).displayName },
            type = ScannedDevice.typeOf(categoryCode),
            deviceTypeToken = ScannedDevice.typeOf(categoryCode).token,
            locationText = obj.string("orgName", "shopName", "address"),
            snapshot = DeviceSnapshot(
                state = state,
                remainingSeconds = obj.long("remainTime")?.takeIf { it > 0 },
                fetchedAtMillis = time.nowMillis(),
            ),
            pricePerMinute = obj.string("price", "markPrice")?.let(Money::parseYuan),
            minimumMinutes = obj.int("markMinutes"),
            paymentRequired = obj.int("payModel") != 0,
        )
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun agreementSigned(): Outcome<Boolean> = call(
        path = "alipay/isSign",
        fields = emptyMap(),
    ) { data -> data.asBoolean() } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun agreementSignUrl(): Outcome<String> = call(
        path = "alipay/signUrl",
        fields = emptyMap(),
    ) { data ->
        val obj = data.asObject()
        obj?.string("url", "signUrl") ?: data.asString()
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun requestPayment(orderNo: String, payType: Int): Outcome<PaymentRequest> = call(
        path = "pay/unify/prePay",
        fields = mapOf(
            "orderNo" to orderNo,
            "payType" to payType.toString(),
            "againFlag" to "0",
        ),
    ) { data ->
        val obj = data.asObject()
        val prepayParam = obj?.string("prepayParam", "prepay_param") ?: data.asString()
        val gateway = obj?.string("gateway")
        toPaymentRequest(orderNo, prepayParam, gateway)
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun verifyOrder(orderNo: String, payType: Int): Outcome<AuthoritativeOrder> {
        val outcome = call(
            path = "order/pay_status",
            fields = mapOf("orderNo" to orderNo, "payType" to payType.toString()),
        ) { data ->
            // Retrofit declares ApiResponse<Boolean>; tolerate the common numeric 1 encoding too.
            data.asBoolean() ?: ((data as? JsonPrimitive)?.content?.toIntOrNull() == 1)
        } ?: return Outcome.failure(OfficialErrors.NOT_CONFIGURED)
        return when (outcome) {
            is Outcome.Failure -> outcome
            is Outcome.Success -> Outcome.success(
                AuthoritativeOrder(
                    orderNo = orderNo,
                    paid = outcome.value,
                    status = if (outcome.value) "paid" else "unpaid",
                    checkedAtMillis = time.nowMillis(),
                ),
            )
        }
    }

    override suspend fun waterUnlock(
        skuId: String,
        promotions: String,
        categoryCode: String,
    ): Outcome<WaterUnlockTicket> = call(
        path = "goods/water/unlock",
        fields = linkedMapOf(
            "skuId" to skuId,
            "promotions" to promotions,
        ),
        riskValues = mapOf("categoryCode" to categoryCode),
    ) { data ->
        val obj = data.asObject() ?: return@call null
        val msgId = obj.string("msgId") ?: return@call null
        WaterUnlockTicket(msgId = msgId, orderNo = obj.string("orderNo"))
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun machineReceipt(msgId: String): Outcome<MachineReceipt> = call(
        path = "machine/msg/sync",
        fields = mapOf("msgId" to msgId),
    ) { data ->
        val obj = data.asObject()
        MachineReceipt(state = obj?.string("state"), code = obj?.string("code"))
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun orders(page: Int, pageSize: Int): Outcome<OrderPage> = call(
        path = "order/list",
        fields = mapOf("page" to page.toString(), "pageSize" to pageSize.toString()),
    ) { data ->
        val obj = data.asObject() ?: return@call null
        val items = (obj["items"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { element ->
            element.asObject()?.toOrder()
        }.orEmpty()
        val total = obj.int("total") ?: items.size
        OrderPage(items = items, page = page, pageSize = pageSize, total = total)
    } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun sessionSnapshot(skuId: String, categoryCode: String): Outcome<SessionSnapshot> {
        val path = when (ScannedDevice.typeOf(categoryCode)) {
            io.github.luotianhao21.pangguai.community.domain.device.DeviceType.WATER -> "goods/water/sync"
            io.github.luotianhao21.pangguai.community.domain.device.DeviceType.SHOWER -> "goods/shower/sync"
            else -> return Outcome.failure(AppError.InvalidInput("该设备类型没有会话轮询接口"))
        }
        return call(path = path, fields = mapOf("skuId" to skuId)) { data ->
            val obj = data.asObject() ?: return@call null
            val status = obj.int("status")
            val workStatus = obj.int("workStatus")
            SessionSnapshot(
                state = DeviceState.fromSession(status, workStatus) ?: DeviceState.UNKNOWN,
                remainingSeconds = obj.long("remainTime")?.takeIf { it > 0 },
                amount = obj.string("amount")?.let(Money::parseYuan),
                statusCode = status,
                workStatusCode = workStatus,
                identify = obj.string("identify"),
            )
        } ?: Outcome.failure(OfficialErrors.NOT_CONFIGURED)
    }

    // -----------------------------------------------------------------------------------------
    // transport
    // -----------------------------------------------------------------------------------------

    private suspend fun <T> call(
        path: String,
        fields: Map<String, String>,
        tokenOverride: String? = null,
        riskValues: Map<String, String> = emptyMap(),
        parse: (JsonElement) -> T?,
    ): Outcome<T>? {
        if (!isConfigured) return null
        val token = tokenOverride ?: tokenProvider()
            ?: return Outcome.failure(AppError.Unauthorized("尚未登录胖乖账号"))
        val bodyBuilder = FormBody.Builder()
        fields.forEach { (key, value) -> bodyBuilder.add(key, value) }
        // The official client only appends the form field when a token exists. Anonymous calls
        // sign with an empty token and send `Authorization: ""`, but must not send `token=`.
        if (token.isNotEmpty()) bodyBuilder.add("token", token)
        val request = prepare(path, token, riskValues).post(bodyBuilder.build()).build()
        return deliver(path, enqueue(request), parse)
    }

    /**
     * JSON-bodied variant. `trade/create` takes a JSON body (`items`/`promotions` per
     * `docs/reverse/official/05-alipay-payment.md` §②); everything else about the request (signing,
     * auth headers, risk headers, error envelope) is shared with [call].
     */
    private suspend fun <T> callJson(
        path: String,
        tokenOverride: String? = null,
        riskValues: Map<String, String> = emptyMap(),
        buildBody: (token: String) -> String,
        parse: (JsonElement) -> T?,
    ): Outcome<T>? {
        if (!isConfigured) return null
        val token = tokenOverride ?: tokenProvider()
            ?: return Outcome.failure(AppError.Unauthorized("尚未登录胖乖账号"))
        val request = prepare(path, token, riskValues)
            .post(buildBody(token).toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return deliver(path, enqueue(request), parse)
    }

    private suspend fun prepare(
        path: String,
        token: String,
        riskValues: Map<String, String>,
    ): Request.Builder {
        val timestamp = time.nowMillis()
        val sign = OfficialSigner.sign(
            secret = config.appSecret!!,
            versionName = config.versionName,
            timestampMillis = timestamp,
            token = token,
            encodedPath = path,
        )
        val builder = Request.Builder()
            .url(baseUrl + path)
            .header("Authorization", token)
            .header("Version", config.versionName)
            .header("channel", config.channel)
            .header("phoneBrand", config.phoneBrand)
            .header("deviceId", installIdProvider())
            .header("timestamp", timestamp.toString())
            .header("sign", sign)

        if (OfficialSigner.normalizePath(path) in OfficialConfig.RISK_SIGNED_PATHS) {
            val categoryCode = riskValues["categoryCode"].orEmpty()
            val imei = riskValues["imei"] ?: config.imei.orEmpty()
            val lat = riskValues["lat"] ?: config.latitude.orEmpty()
            val lng = riskValues["lng"] ?: config.longitude.orEmpty()
            val riskSign = OfficialSigner.orderRiskSign(
                secret = config.locationSecret.orEmpty(),
                categoryCode = categoryCode,
                imei = imei,
                lat = lat,
                lng = lng,
                timestampMillis = timestamp,
                token = token,
                versionName = config.versionName,
                encodedPath = path,
            )
            builder
                .header("orderRiskSign", riskSign)
                .header("orderRiskTimestamp", timestamp.toString())
                .header("categoryCode", categoryCode)
                .header("imei", imei)
                .header("lat", lat)
                .header("lng", lng)
        }
        return builder
    }

    private fun <T> deliver(path: String, raw: RawResponse, parse: (JsonElement) -> T?): Outcome<T> {
        raw.error?.let { return Outcome.failure(it) }
        val envelope = runCatching { json.parseToJsonElement(raw.body.orEmpty()).jsonObject }.getOrNull()
            ?: return Outcome.failure(AppError.Serialization("上游响应不是 JSON"))
        val code = envelope.int("code") ?: -1
        if (code != 0) {
            PgLogger.w("official", "upstream code=$code path=/$path")
            return Outcome.failure(OfficialErrors.map(code, envelope.string("msg")))
        }
        val data = envelope["data"] ?: JsonNull
        val parsed = parse(data) ?: return Outcome.failure(AppError.Serialization("上游响应字段缺失"))
        return Outcome.success(parsed)
    }

    private class RawResponse(val body: String?, val error: AppError? = null)

    private suspend fun enqueue(request: Request): RawResponse =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isActive) return
                    val error = if (e is SocketTimeoutException) AppError.Timeout(cause = e) else AppError.Network(cause = e)
                    continuation.resume(RawResponse(null, error))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        val body = runCatching { response.body?.string() }.getOrNull()
                        continuation.resume(RawResponse(body))
                    }
                }
            })
        }

    private fun toPaymentRequest(
        orderNo: String,
        prepayParam: String?,
        gateway: String?,
    ): PaymentRequest {
        val param = prepayParam?.trim().orEmpty()
        return when {
            param.isEmpty() -> PaymentRequest.Unavailable(orderNo, UnavailableReason.GATEWAY_DOWN, "上游未返回支付串")
            gateway.equals("AliPay", ignoreCase = true) || param.startsWith("alipay_sdk=") ->
                PaymentRequest.SignedOrderString(orderNo, param)
            param.startsWith("http", ignoreCase = true) -> PaymentRequest.Redirect(orderNo, param)
            else -> PaymentRequest.SignedOrderString(
                orderNo = orderNo,
                orderInfo = param,
            )
        }
    }
}

/** Shared tolerant JSON helpers; upstream payloads omit fields freely. */
internal val OfficialJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    /** Captcha/SMS business context used by the official client for the login flow. */
    private val BUSINESS_TYPE_ACCOUNT_AUTHORIZATION = "ACCOUNT_AUTHORIZATION"
    private val AUTHORIZATION_CLIENT_TYPE = "401"

/** Minimal JSON string escaping for the two hand-built request bodies (token / ids). */
internal fun String.escapeJson(): String = buildString(length + 8) {
    for (ch in this@escapeJson) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
}

internal fun JsonElement.asObject(): JsonObject? = this as? JsonObject

internal fun JsonElement.asBoolean(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
    ?: (this as? JsonPrimitive)?.content?.toBooleanStrictOrNull()

internal fun JsonElement.asString(): String? = (this as? JsonPrimitive)?.content

internal fun JsonObject.string(vararg keys: String): String? {
    keys.forEach { key ->
        val element = this[key] as? JsonPrimitive ?: return@forEach
        if (element is JsonNull) return@forEach
        val value = element.content
        if (value.isNotEmpty()) return value
    }
    return null
}

internal fun JsonObject.int(vararg keys: String): Int? {
    keys.forEach { key ->
        val value = (this[key] as? JsonPrimitive)?.content ?: return@forEach
        value.toIntOrNull()?.let { return it }
        value.toDoubleOrNull()?.let { return it.toInt() }
    }
    return null
}

internal fun JsonObject.long(vararg keys: String): Long? {
    keys.forEach { key ->
        val value = (this[key] as? JsonPrimitive)?.content ?: return@forEach
        value.toLongOrNull()?.let { return it }
        value.toDoubleOrNull()?.let { return it.toLong() }
    }
    return null
}

internal fun JsonObject.double(vararg keys: String): Double? {
    keys.forEach { key ->
        (this[key] as? JsonPrimitive)?.doubleOrNull?.let { return it }
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()?.let { return it }
    }
    return null
}

/** Upstream timestamps are Beijing-time `yyyy-MM-dd HH:mm:ss` strings. */
object OfficialTime {
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val zone = ZoneId.of("Asia/Shanghai")

    fun parseMillis(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toLongOrNull()?.let { return it }
        return runCatching {
            LocalDateTime.parse(raw.trim(), formatter).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull()
    }
}

internal fun JsonObject.toOrder(): Order? {
    val orderNo = string("orderNo", "tradeNo") ?: return null
    val status = OrderStatus.fromOfficialCode(string("orderStatus"))
    val paidYuan = string("payPrice", "payAmount", "actualPrice")
    val amount = Money.parseYuan(paidYuan) ?: Money.ZERO
    val refunded = Money.parseYuan(string("refundPrice", "refundAmount")) ?: Money.ZERO
    val deviceName = string("goodsName", "machineName", "shopName").orEmpty()
    return Order(
        orderId = string("orderId", "id") ?: orderNo,
        orderNo = orderNo,
        deviceKey = string("machineId", "imei", "goodsId"),
        deviceName = deviceName,
        deviceType = ScannedDevice.typeOf(string("categoryCode")),
        amount = amount,
        refundedAmount = refunded,
        status = status,
        createdAtMillis = OfficialTime.parseMillis(string("createTime", "createdAt")) ?: 0L,
        paidAtMillis = OfficialTime.parseMillis(string("payTime", "paidAt", "completeTime")),
        channel = string("payTypeName", "payChannel"),
        tradeNo = string("tradeNo"),
    )
}
