package io.github.luotianhao21.pangguai.community.app.alipay

import com.alipay.sdk.app.OpenAuthTask
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome

/**
 * Deterministic bridge for unit tests only (not shipped).
 *
 * Defaults to **unavailable** so a forgotten stub can never look like a successful payment.
 */
class FakeAlipayBridge(
    var nextPay: Outcome<AlipaySdkResult> = Outcome.failure(AppError.InvalidInput("夹具未配置支付结果")),
    var nextSign: Outcome<AlipaySignResult> = Outcome.success(AlipaySignResult(OpenAuthTask.OK, null, "ok")),
) : AlipayBridge {
    val payCalls = mutableListOf<String>()
    val signCalls = mutableListOf<String>()

    override val available: Boolean = true

    override suspend fun pay(orderInfo: String): Outcome<AlipaySdkResult> {
        payCalls += orderInfo
        return nextPay
    }

    override suspend fun signDeduct(signParams: String): Outcome<AlipaySignResult> {
        signCalls += signParams
        return nextSign
    }
}
