package io.github.luotianhao21.pangguai.community.domain.payment

import io.github.luotianhao21.pangguai.community.core.money.Money

/**
 * What the gateway asks the client to hand to Alipay.
 *
 * The official build signs the order server-side (`orderInfo` string) while the community
 * build redirects to a cashier URL and, for bound accounts, uses an agreement (免密) auth
 * call. All three shapes are modelled explicitly; [Unavailable] exists so the UI can show a
 * real reason instead of a generic failure.
 */
sealed interface PaymentRequest {
    val orderNo: String

    /** Raw `orderInfo` string produced by the server-side Alipay SDK; passed through verbatim. */
    data class SignedOrderString(
        override val orderNo: String,
        val orderInfo: String,
        val channel: String = CHANNEL_ALIPAY_APP,
    ) : PaymentRequest

    /** Cashier / H5 redirect used by the community build. */
    data class Redirect(
        override val orderNo: String,
        val url: String,
        val channel: String = CHANNEL_ALIPAY_H5,
    ) : PaymentRequest

    /** 免密支付: the server exchanges the agreement and returns the calls to make. */
    data class AgreementAuth(
        override val orderNo: String,
        val agreementNo: String,
        val params: Map<String, String>,
        val channel: String = CHANNEL_ALIPAY_AGREEMENT,
    ) : PaymentRequest

    data class Unavailable(
        override val orderNo: String,
        val reason: UnavailableReason,
        val detail: String? = null,
    ) : PaymentRequest

    companion object {
        const val CHANNEL_ALIPAY_APP = "alipay_app"
        const val CHANNEL_ALIPAY_H5 = "alipay_h5"
        const val CHANNEL_ALIPAY_AGREEMENT = "alipay_agreement"
    }
}

enum class UnavailableReason(val displayName: String) {
    NO_AGREEMENT("尚未开通免密支付"),
    ACCOUNT_FROZEN("账户状态异常"),
    BELOW_MIN_AMOUNT("金额低于免密门槛"),
    GATEWAY_DOWN("支付通道暂不可用"),
    UNSUPPORTED_DEVICE("该设备不支持在线支付"),
    NEED_MANUAL_LOGIN("需要在支付宝内重新授权"),
    UNKNOWN("暂时无法发起支付"),
}

/** Outcome reported by the Alipay SDK / deep link handler. */
sealed interface PaymentResult {
    val orderNo: String?

    data class Succeeded(
        override val orderNo: String,
        val tradeNo: String? = null,
        val paid: Money? = null,
    ) : PaymentResult

    data class Cancelled(override val orderNo: String?) : PaymentResult

    data class Failed(
        override val orderNo: String?,
        val code: String? = null,
        val message: String? = null,
    ) : PaymentResult

    /** SDK returned without a verdict (user backgrounded the app, network dropped). */
    data class Pending(override val orderNo: String?, val message: String? = null) : PaymentResult

    data object Unknown : PaymentResult {
        override val orderNo: String? = null
    }
}

/**
 * Server-side truth about an order. The client must never trust [PaymentResult.Succeeded]
 * alone: an order is only considered paid once this snapshot says so.
 */
data class AuthoritativeOrder(
    val orderNo: String,
    val paid: Boolean,
    /** Internal normalized placeholder from Boolean `order/pay_status`; never present it as raw upstream text. */
    val status: String,
    val amount: Money? = null,
    val tradeNo: String? = null,
    val paidAtMillis: Long? = null,
    val checkedAtMillis: Long,
)
