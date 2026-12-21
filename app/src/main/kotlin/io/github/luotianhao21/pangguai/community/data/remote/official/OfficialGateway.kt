package io.github.luotianhao21.pangguai.community.data.remote.official

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.domain.device.DeviceDetail
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.device.MachineReceipt
import io.github.luotianhao21.pangguai.community.domain.device.WaterUnlockTicket
import io.github.luotianhao21.pangguai.community.domain.order.OrderPage
import io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import java.security.MessageDigest

/**
 * Upstream (official PangGuai) gateway configuration.
 *
 * Secrets are **never** committed: [appSecret] / [locationSecret] are injected from a local
 * Gradle property or an environment variable into `BuildConfig` and may legitimately be null.
 * When they are missing the gateway reports [isConfigured] = false and every network call
 * returns an explicit "not configured" failure instead of pretending to succeed.
 */
data class OfficialConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val versionName: String = "1.152.0",
    val channel: String = "android_app",
    val appSecret: String? = null,
    val locationSecret: String? = null,
    val installId: String,
    val phoneBrand: String = "Android",
    val imei: String? = null,
    val latitude: String? = null,
    val longitude: String? = null,
) {
    val isConfigured: Boolean get() = !appSecret.isNullOrBlank()

    companion object {
        const val DEFAULT_BASE_URL = "https://userapi.qiekj.com/"

        /** Paths that additionally require the location/risk signature. */
        val RISK_SIGNED_PATHS: Set<String> = setOf(
            "/goods/shower/unlock",
            "/goods/water/unlock",
            "/trade/create",
        )
    }
}

/**
 * Signature scheme of `HeadInterceptor` (high confidence, see
 * `docs/reverse/official/fixtures/request-headers.txt`):
 *
 * ```
 * sign = SHA256("appSecret=<K>&channel=android_app&timestamp=<ms>&token=<T>&version=<ver>&<encodedPath>")
 * ```
 *
 * `version` participates, so upgrading the client changes the signature input; the encoded path
 * keeps its leading slash. The risk signature prefixes the same value set with `categoryCode`,
 * `imei`, `lat` and `lng` and uses a different secret.
 */
object OfficialSigner {

    fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun normalizePath(path: String): String = if (path.startsWith('/')) path else "/$path"

    fun signInput(
        secret: String,
        versionName: String,
        timestampMillis: Long,
        token: String,
        encodedPath: String,
    ): String = buildString {
        append("appSecret=").append(secret)
        append("&channel=android_app")
        append("&timestamp=").append(timestampMillis)
        append("&token=").append(token)
        append("&version=").append(versionName)
        append('&').append(normalizePath(encodedPath))
    }

    fun sign(
        secret: String,
        versionName: String,
        timestampMillis: Long,
        token: String,
        encodedPath: String,
    ): String = sha256Hex(signInput(secret, versionName, timestampMillis, token, encodedPath))

    fun orderRiskSignInput(
        secret: String,
        categoryCode: String,
        imei: String,
        lat: String,
        lng: String,
        timestampMillis: Long,
        token: String,
        versionName: String,
        encodedPath: String,
    ): String = buildString {
        append("appSecret=").append(secret)
        append("&categoryCode=").append(categoryCode)
        append("&channel=android_app")
        append("&imei=").append(imei)
        append("&lat=").append(lat)
        append("&lng=").append(lng)
        append("&timestamp=").append(timestampMillis)
        append("&token=").append(token)
        append("&version=").append(versionName)
        append('&').append(normalizePath(encodedPath))
    }

    fun orderRiskSign(
        secret: String,
        categoryCode: String,
        imei: String,
        lat: String,
        lng: String,
        timestampMillis: Long,
        token: String,
        versionName: String,
        encodedPath: String,
    ): String = sha256Hex(
        orderRiskSignInput(secret, categoryCode, imei, lat, lng, timestampMillis, token, versionName, encodedPath),
    )
}

/** Pay channels of the official `PayTypeEnum`. */
object PayChannel {
    const val WALLET = 2
    const val ALIPAY = 13
    const val ALIPAY_NO_PASSWORD = 15
    const val WECHAT = 32
}

/** Result of `goods/scan/v2`. */
data class ScannedDevice(
    val goodsId: String,
    val deviceKey: String,
    val rawName: String,
    val categoryCode: String,
    val type: DeviceType,
    val isBluetooth: Boolean = false,
) {
    companion object {
        /**
         * `categoryCode` → device family. `00` 洗衣机 and `02` 烘干机 both map to the wash/dry
         * family, `04` 饮水机 → water, `08` 淋浴 → shower, `03` 吹风机 → hair dryer.
         */
        fun typeOf(categoryCode: String?): DeviceType = when (categoryCode?.trim()) {
            "00", "02" -> DeviceType.WASH_DRY
            "04" -> DeviceType.WATER
            "08" -> DeviceType.SHOWER
            "03" -> DeviceType.DRYER
            else -> DeviceType.UNKNOWN
        }
    }
}

/** Logged-in official account. */
data class UpstreamAccount(
    val uid: String,
    val token: String,
    val nickname: String? = null,
    val phone: String? = null,
)

/** One purchasable programme (`goods/normal/skus`). */
data class ServiceSku(
    val id: String,
    val name: String,
    val price: Money? = null,
    val minutes: Int? = null,
    /** Raw `Sku.amount` used by the official order-preview item. */
    val amount: Int = 1,
    /** Raw price string as returned by upstream; order creation is not a re-formatting point. */
    val rawPrice: String = "",
)

/** One line item of a `trade/create` request. */
data class TradeItem(
    val goodsId: String,
    val skuId: String,
    val amount: String = "1",
    val soldType: String = "1",
    val quantity: String = "1",
    val price: String = "",
)

/**
 * `trade/create` request. `categoryCode`/`imei`/`lat`/`lng` are the risk-signed headers the
 * upstream interceptor requires (`docs/reverse/official/01-identity-auth.md` §2.2).
 */
data class TradeRequest(
    val items: List<TradeItem>,
    val categoryCode: String,
    val imei: String? = null,
    val latitude: String? = null,
    val longitude: String? = null,
)

/** `OrderCreate{orderId, tradeNo, tradeType}`; every later `orderNo` is [tradeNo]. */
data class CreatedTrade(
    val orderId: String?,
    val tradeNo: String,
    val tradeType: String? = null,
)

/** Session polling snapshot (`goods/water/sync`, `goods/shower/sync`). */
data class SessionSnapshot(
    val state: DeviceState,
    val remainingSeconds: Long?,
    val amount: Money?,
    val statusCode: Int?,
    val workStatusCode: Int?,
    val identify: String? = null,
)

/** The upstream gateway. Implemented by [OfficialHttpGateway] and [FixtureOfficialGateway]. */
interface OfficialGateway : io.github.luotianhao21.pangguai.community.data.repository.UpstreamLoginGateway {
    val config: OfficialConfig

    override val isConfigured: Boolean get() = config.isConfigured

    suspend fun scan(rawPayload: String, scanField: String, scanValue: String): Outcome<ScannedDevice>

    /** `captcha/isNeedCaptcha` — anonymous precheck before sending a login SMS code. */
    override suspend fun precheckLoginCaptcha(phone: String): Outcome<Boolean>

    /** `captcha/checkCaptchaValid` — anonymous validation of the Ali Cloud captcha parameter. */
    override suspend fun verifyLoginCaptcha(phone: String, captchaVerifyParam: String): Outcome<Boolean>

    /** `common/sms/sendCode/captcha` — anonymous login SMS code request. */
    override suspend fun sendLoginSmsCode(phone: String): Outcome<Unit>

    /** `user/reg` — phone + SMS code login. Returns the upstream token on success. */
    override suspend fun loginWithCode(phone: String, verify: String): Outcome<UpstreamAccount>

    /** `goods/normal/skus` — programmes available for one device. */
    suspend fun skus(goodsId: String): Outcome<List<ServiceSku>>

    /** `trade/create` — creates the order; the returned `tradeNo` is the `orderNo` for payment. */
    suspend fun createTrade(request: TradeRequest): Outcome<CreatedTrade>

    suspend fun deviceDetail(goodsId: String, deviceKey: String): Outcome<DeviceDetail>

    /** `alipay/isSign` — whether the account has an agreement (免密) in place. */
    suspend fun agreementSigned(): Outcome<Boolean>

    /** `alipay/signUrl` — the `sign_params` string the Alipay SDK needs for signing. */
    suspend fun agreementSignUrl(): Outcome<String>

    /** `pay/unify/prePay` → a [PaymentRequest] the UI can hand to the Alipay SDK. */
    suspend fun requestPayment(orderNo: String, payType: Int): Outcome<PaymentRequest>

    /** Authoritative confirmation via `order/pay_status`. */
    suspend fun verifyOrder(orderNo: String, payType: Int): Outcome<AuthoritativeOrder>

    /** Starts a water session after authoritative payment confirmation, never before it. */
    suspend fun waterUnlock(
        skuId: String,
        promotions: String,
        categoryCode: String,
    ): Outcome<WaterUnlockTicket>

    /** `machine/msg/sync` — one command-receipt poll for [WaterUnlockTicket.msgId]. */
    suspend fun machineReceipt(msgId: String): Outcome<MachineReceipt>

    /** `order/list` (page based). */
    suspend fun orders(page: Int, pageSize: Int): Outcome<OrderPage>

    suspend fun sessionSnapshot(skuId: String, categoryCode: String): Outcome<SessionSnapshot>
}

/** Errors that upstream returns as `{code, msg}` with `code != 0`. */
object OfficialErrors {
    const val UNPAID_ORDER_EXISTS = 2128

    fun map(code: Int, message: String?): AppError = when (code) {
        0 -> AppError.Unknown("上游返回成功码但响应为空")
        2128 -> AppError.Conflict(message ?: "存在未支付订单")
        401, 403, 4001 -> AppError.Unauthorized(message ?: "上游登录状态已失效")
        404 -> AppError.NotFound(message ?: "设备不存在")
        429 -> AppError.RateLimited(message ?: "请求过于频繁")
        else -> AppError.Server(code.coerceIn(400, 599).takeIf { it in 400..599 } ?: 502, "upstream_$code", message ?: "上游服务异常")
    }

    val NOT_CONFIGURED: AppError = AppError.InvalidInput("未配置上游签名密钥（appSecret）")
}
