package io.github.luotianhao21.pangguai.community.domain.order

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType

/**
 * Order lifecycle.
 *
 * Numeric codes come from `docs/reverse/official/fixtures/order-status-codes.json`:
 * `0` 未支付, `1` 已失效, `2` 已支付（使用中）, `3` 已完成, `4` 退款中, `5` 已退款.
 * Only `2`/`3` count towards the monthly spend; `4`/`5` are subtracted as refunds.
 */
enum class OrderStatus(val countsTowardsSpend: Boolean, val label: String) {
    CREATED(false, "未支付"),
    CLOSED(false, "已失效"),
    PAID(true, "已支付"),
    COMPLETED(true, "已完成"),
    REFUNDING(false, "退款中"),
    REFUNDED(false, "已退款"),
    UNKNOWN(false, "未知"),
    ;

    val isRefund: Boolean get() = this == REFUNDING || this == REFUNDED

    companion object {
        /** Official numeric `orderStatus`. */
        fun fromOfficialCode(code: String?): OrderStatus = when (code?.trim()) {
            "0" -> CREATED
            "1" -> CLOSED
            "2" -> PAID
            "3" -> COMPLETED
            "4" -> REFUNDING
            "5" -> REFUNDED
            else -> UNKNOWN
        }

        /** Tolerant resolver for fixture/community payloads that use words. */
        fun fromWire(raw: String?): OrderStatus {
            if (raw.isNullOrBlank()) return UNKNOWN
            val normalized = raw.trim().lowercase().replace('-', '_').replace(' ', '_')
            fromOfficialCode(normalized).takeIf { it != UNKNOWN }?.let { return it }
            return when (normalized) {
                "created", "init", "unpaid", "wait_pay" -> CREATED
                "paying", "pending", "in_progress" -> CREATED
                "paid", "success", "in_use" -> PAID
                "finished", "done", "complete", "completed" -> COMPLETED
                "refunding", "refund_apply" -> REFUNDING
                "refunded", "refund_success" -> REFUNDED
                "closed", "cancelled", "canceled", "expired", "timeout" -> CLOSED
                else -> UNKNOWN
            }
        }
    }
}

/**
 * A single order. [amount] is what the user actually paid (`payPrice`, fen). [refundedAmount] is
 * the amount already returned, so a refunded order can be netted out of monthly totals without
 * guessing.
 */
data class Order(
    val orderId: String,
    val orderNo: String? = null,
    val deviceKey: String? = null,
    val deviceName: String = "",
    val deviceType: DeviceType = DeviceType.UNKNOWN,
    val amount: Money,
    val refundedAmount: Money = Money.ZERO,
    val status: OrderStatus,
    val createdAtMillis: Long,
    val paidAtMillis: Long? = null,
    val channel: String? = null,
    val tradeNo: String? = null,
) {
    /** Timestamp used for calendar bucketing. */
    val effectiveTimeMillis: Long get() = paidAtMillis ?: createdAtMillis

    val countsTowardsSpend: Boolean get() = status.countsTowardsSpend

    /** Net contribution to the monthly total (negative for refunds). */
    val netAmount: Money get() = if (status.isRefund) -refundedAmount else amount
}

/**
 * One page of orders. The upstream API is page-number based (`page`, `pageSize`, `total`), so
 * [page] is carried explicitly and [nextCursor] stays null for upstream pages.
 */
data class OrderPage(
    val items: List<Order>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
) {
    val hasMore: Boolean get() = page * pageSize < total
    val nextPage: Int? get() = if (hasMore) page + 1 else null
}
