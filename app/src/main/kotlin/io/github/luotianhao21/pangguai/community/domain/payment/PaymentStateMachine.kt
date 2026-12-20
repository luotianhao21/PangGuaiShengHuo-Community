package io.github.luotianhao21.pangguai.community.domain.payment

/**
 * Phases of a single payment attempt. The machine is deliberately strict: a "success" from
 * the Alipay client only moves the flow into [VERIFYING]; only an authoritative order
 * snapshot can produce [SUCCEEDED].
 */
enum class PaymentPhase {
    IDLE,
    PREPARING,
    AWAITING_USER,
    VERIFYING,
    SUCCEEDED,
    CANCELLED,
    FAILED,
    EXPIRED,
    ;

    val isTerminal: Boolean
        get() = this == SUCCEEDED || this == CANCELLED || this == FAILED || this == EXPIRED
}

data class PaymentState(
    val phase: PaymentPhase = PaymentPhase.IDLE,
    val orderNo: String? = null,
    val attempts: Int = 0,
    val lastError: String? = null,
    val lastResult: PaymentResult? = null,
    val updatedAtMillis: Long = 0L,
) {
    val isTerminal: Boolean get() = phase.isTerminal
}

data class PaymentPolicy(
    val maxAttempts: Int = 3,
    val awaitingUserTimeoutMillis: Long = 15 * 60 * 1000L,
    val verifyRetryDelayMillis: Long = 2_000L,
    val verifyMaxAttempts: Int = 5,
)

sealed interface PaymentEvent {
    data class Prepare(val orderNo: String) : PaymentEvent
    data class RequestIssued(val request: PaymentRequest) : PaymentEvent
    data class Result(val result: PaymentResult) : PaymentEvent
    data class Verified(val order: AuthoritativeOrder) : PaymentEvent
    data class VerifyFailed(val error: String, val retryable: Boolean = true) : PaymentEvent
    data object Timeout : PaymentEvent
    data object Retry : PaymentEvent
    data object Reset : PaymentEvent
    data object Cancel : PaymentEvent
}

/**
 * Deterministic reducer. Every branch is idempotent with respect to already terminal
 * states: a late duplicate callback cannot resurrect a finished payment.
 */
object PaymentStateMachine {

    fun reduce(
        state: PaymentState,
        event: PaymentEvent,
        nowMillis: Long,
        policy: PaymentPolicy = PaymentPolicy(),
    ): PaymentState {
        if (event is PaymentEvent.Reset) return PaymentState(updatedAtMillis = nowMillis)
        if (state.isTerminal) {
            // Only an explicit retry may leave a failed/cancelled/expired flow.
            return when (event) {
                is PaymentEvent.Retry -> if (canRetry(state, policy)) {
                    PaymentState(
                        phase = PaymentPhase.PREPARING,
                        orderNo = state.orderNo,
                        attempts = state.attempts + 1,
                        lastError = null,
                        lastResult = null,
                        updatedAtMillis = nowMillis,
                    )
                } else {
                    state
                }
                else -> state
            }
        }

        return when (event) {
            is PaymentEvent.Prepare -> PaymentState(
                phase = PaymentPhase.PREPARING,
                orderNo = event.orderNo,
                attempts = state.attempts,
                updatedAtMillis = nowMillis,
            )

            is PaymentEvent.RequestIssued -> when (val request = event.request) {
                is PaymentRequest.Unavailable -> PaymentState(
                    phase = PaymentPhase.FAILED,
                    orderNo = request.orderNo,
                    attempts = state.attempts,
                    lastError = request.detail ?: request.reason.displayName,
                    updatedAtMillis = nowMillis,
                )
                else -> PaymentState(
                    phase = PaymentPhase.AWAITING_USER,
                    orderNo = request.orderNo,
                    attempts = state.attempts,
                    lastError = null,
                    updatedAtMillis = nowMillis,
                )
            }

            is PaymentEvent.Result -> when (val result = event.result) {
                is PaymentResult.Succeeded -> PaymentState(
                    phase = PaymentPhase.VERIFYING,
                    orderNo = result.orderNo,
                    attempts = state.attempts,
                    lastResult = result,
                    updatedAtMillis = nowMillis,
                )
                is PaymentResult.Cancelled -> PaymentState(
                    phase = PaymentPhase.CANCELLED,
                    orderNo = result.orderNo ?: state.orderNo,
                    attempts = state.attempts,
                    lastResult = result,
                    updatedAtMillis = nowMillis,
                )
                is PaymentResult.Failed -> PaymentState(
                    phase = PaymentPhase.FAILED,
                    orderNo = result.orderNo ?: state.orderNo,
                    attempts = state.attempts,
                    lastError = result.message ?: result.code,
                    lastResult = result,
                    updatedAtMillis = nowMillis,
                )
                is PaymentResult.Pending -> PaymentState(
                    phase = PaymentPhase.VERIFYING,
                    orderNo = result.orderNo ?: state.orderNo,
                    attempts = state.attempts,
                    lastResult = result,
                    updatedAtMillis = nowMillis,
                )
                PaymentResult.Unknown -> PaymentState(
                    phase = PaymentPhase.VERIFYING,
                    orderNo = state.orderNo,
                    attempts = state.attempts,
                    lastResult = PaymentResult.Unknown,
                    updatedAtMillis = nowMillis,
                )
            }

            is PaymentEvent.Verified -> if (event.order.paid) {
                PaymentState(
                    phase = PaymentPhase.SUCCEEDED,
                    orderNo = event.order.orderNo,
                    attempts = state.attempts,
                    lastResult = state.lastResult,
                    updatedAtMillis = nowMillis,
                )
            } else {
                PaymentState(
                    phase = PaymentPhase.FAILED,
                    orderNo = event.order.orderNo,
                    attempts = state.attempts,
                    lastError = "订单未支付（${event.order.status}）",
                    lastResult = state.lastResult,
                    updatedAtMillis = nowMillis,
                )
            }

            is PaymentEvent.VerifyFailed -> PaymentState(
                phase = if (event.retryable && state.attempts < policy.maxAttempts) {
                    PaymentPhase.VERIFYING
                } else {
                    PaymentPhase.FAILED
                },
                orderNo = state.orderNo,
                attempts = state.attempts,
                lastError = event.error,
                lastResult = state.lastResult,
                updatedAtMillis = nowMillis,
            )

            PaymentEvent.Timeout -> when (state.phase) {
                // A timeout while the user is in Alipay means "unknown", not "failed":
                // go verify instead of telling the user it failed.
                PaymentPhase.AWAITING_USER, PaymentPhase.VERIFYING -> PaymentState(
                    phase = PaymentPhase.VERIFYING,
                    orderNo = state.orderNo,
                    attempts = state.attempts,
                    lastError = null,
                    updatedAtMillis = nowMillis,
                )
                PaymentPhase.PREPARING -> PaymentState(
                    phase = PaymentPhase.EXPIRED,
                    orderNo = state.orderNo,
                    attempts = state.attempts,
                    lastError = "支付准备超时",
                    updatedAtMillis = nowMillis,
                )
                else -> state
            }

            PaymentEvent.Retry -> PaymentState(phase = PaymentPhase.PREPARING, orderNo = state.orderNo, attempts = state.attempts + 1, updatedAtMillis = nowMillis)
            PaymentEvent.Cancel -> PaymentState(phase = PaymentPhase.CANCELLED, orderNo = state.orderNo, attempts = state.attempts, updatedAtMillis = nowMillis)
            // Handled by the early return above; kept so the `when` stays exhaustive.
            PaymentEvent.Reset -> PaymentState(updatedAtMillis = nowMillis)
        }
    }

    /** Retries are only meaningful for failures that can plausibly succeed again. */
    fun canRetry(state: PaymentState, policy: PaymentPolicy = PaymentPolicy()): Boolean =
        state.attempts < policy.maxAttempts && state.phase != PaymentPhase.SUCCEEDED

    /**
     * Orders that stayed in a non-terminal phase past their deadline must not be shown as
     * "paying" forever.
     */
    fun isExpired(state: PaymentState, nowMillis: Long, policy: PaymentPolicy = PaymentPolicy()): Boolean =
        !state.isTerminal &&
            (
                state.phase == PaymentPhase.AWAITING_USER ||
                    state.phase == PaymentPhase.PREPARING ||
                    state.phase == PaymentPhase.VERIFYING
                ) &&
            nowMillis - state.updatedAtMillis >= policy.awaitingUserTimeoutMillis
}
