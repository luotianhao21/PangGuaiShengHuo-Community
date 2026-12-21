package io.github.luotianhao21.pangguai.community.domain.payment

/**
 * What the client may do after receiving an Alipay SDK status.
 *
 * None of these outcomes confirms payment. [VerifyWithServer] only allows asking the upstream
 * payment-status endpoint; an authoritative "paid" is still required before starting a device.
 */
enum class AlipayFollowUp {
    VerifyWithServer,
    Cancelled,
    Rejected,
    Uncertain,
}

/**
 * Alipay SDK status meanings used by the hand-off. The official client only treats `9000` as a
 * success hint and routes everything else to its failure UI. We retain the distinctions needed
 * to avoid claiming that an uncertain request did not happen.
 */
object PaymentHandoffPolicy {
    fun afterSdkResult(resultStatus: String?): AlipayFollowUp = when (resultStatus?.trim()) {
        "9000" -> AlipayFollowUp.VerifyWithServer
        "6001" -> AlipayFollowUp.Cancelled
        "4000", "4001", "5000" -> AlipayFollowUp.Rejected
        "8000", "6000", "6004", "6002" -> AlipayFollowUp.Uncertain
        else -> AlipayFollowUp.Uncertain
    }

    /**
     * A successful Boolean status query from `order/pay_status`. Both the first verification
     * poll and the explicit retry use this decision; neither may show paid without starting the
     * confirmed device flow, and unpaid never starts anything.
     */
    fun afterVerifiedOrder(paid: Boolean): VerifiedOrderAction =
        if (paid) VerifiedOrderAction.ConfirmPaidAndStartDevice else VerifiedOrderAction.AwaitFurtherConfirmation
}

enum class VerifiedOrderAction {
    ConfirmPaidAndStartDevice,
    AwaitFurtherConfirmation,
}
