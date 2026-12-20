package io.github.luotianhao21.pangguai.community.app.alipay

import android.app.Activity
import com.alipay.sdk.app.OpenAuthTask
import com.alipay.sdk.app.PayTask
import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Raw `PayTask.payV2` result. `resultStatus=9000` is only a client hint, never proof of payment. */
data class AlipaySdkResult(
    val resultStatus: String?,
    val result: String?,
    val memo: String?,
) {
    /** 9000 = the Alipay app reported success; the server still decides. */
    val clientReportedSuccess: Boolean get() = resultStatus == "9000"

    val clientCancelled: Boolean get() = resultStatus == "6001"
}

/** `OpenAuthTask` (Deduct signing) result. */
data class AlipaySignResult(
    val code: Int,
    val result: String?,
    val message: String?,
) {
    val succeeded: Boolean get() = code == OpenAuthTask.OK
}

/**
 * Injectable Alipay hand-off. Implementations must never fabricate success: the returned status is
 * the SDK's own report, and callers still have to verify with the server.
 */
interface AlipayBridge {
    val available: Boolean

    suspend fun pay(orderInfo: String): Outcome<AlipaySdkResult>

    suspend fun signDeduct(signParams: String): Outcome<AlipaySignResult>
}

/**
 * Real SDK bridge. `PayTask`/`OpenAuthTask` are created with the Activity supplied by
 * [activityProvider] (MainActivity attaches itself to the host); the calls themselves run on the
 * IO dispatcher, and nothing outside this class keeps the Activity.
 */
class AlipaySdkBridge(
    private val activityProvider: () -> Activity?,
    private val sdkVersionProbe: () -> String? = {
        runCatching { activityProvider()?.let { PayTask(it).version } }.getOrNull()
    },
) : AlipayBridge {

    override val available: Boolean get() = activityProvider() != null

    override suspend fun pay(orderInfo: String): Outcome<AlipaySdkResult> {
        if (orderInfo.isBlank()) return Outcome.failure(AppError.InvalidInput("支付串为空，无法拉起支付宝"))
        val activity = activityProvider()
            ?: return Outcome.failure(AppError.InvalidInput("界面不可用，无法拉起支付宝"))
        return withContext(Dispatchers.IO) {
            runCatching {
                val result = PayTask(activity).payV2(orderInfo, true).orEmpty()
                AlipaySdkResult(
                    resultStatus = result["resultStatus"],
                    result = result["result"],
                    memo = result["memo"],
                )
            }.fold(
                onSuccess = { Outcome.success(it) },
                onFailure = { error ->
                    PgLogger.w("alipay", "payV2 failed: ${error.javaClass.simpleName}")
                    Outcome.failure(AppError.Unknown("支付宝调用失败：${error.message ?: error.javaClass.simpleName}", error))
                },
            )
        }
    }

    override suspend fun signDeduct(signParams: String): Outcome<AlipaySignResult> {
        if (signParams.isBlank()) return Outcome.failure(AppError.InvalidInput("签约参数为空"))
        val activity = activityProvider()
            ?: return Outcome.failure(AppError.InvalidInput("界面不可用，无法拉起支付宝签约"))
        val result = withTimeoutOrNull(SIGN_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Outcome<AlipaySignResult>> { continuation ->
                    runCatching {
                        OpenAuthTask(activity).execute(
                            APP_ID_PLACEHOLDER,
                            OpenAuthTask.BizType.Deduct,
                            mapOf("sign_params" to signParams),
                            { code: Int, message: String?, bundle: android.os.Bundle? ->
                                val detail = bundle?.getString("result") ?: message
                                if (continuation.isActive) {
                                    continuation.resume(
                                        Outcome.success(AlipaySignResult(code, detail, message)),
                                    )
                                }
                            },
                            true,
                        )
                    }.onFailure { error ->
                        if (continuation.isActive) {
                            continuation.resume(
                                Outcome.failure(
                                    AppError.Unknown("支付宝签约调用失败：${error.message ?: "未知错误"}", error),
                                ),
                            )
                        }
                    }
                }
            }
        }
        return result ?: Outcome.failure(AppError.Timeout("支付宝签约超时，请稍后重试"))
    }

    private companion object {
        /** The SDK ignores this for the Deduct flow; the signed params carry the real request. */
        const val APP_ID_PLACEHOLDER = "__pangguai__"
        const val SIGN_TIMEOUT_MS = 5 * 60 * 1000L
    }
}
