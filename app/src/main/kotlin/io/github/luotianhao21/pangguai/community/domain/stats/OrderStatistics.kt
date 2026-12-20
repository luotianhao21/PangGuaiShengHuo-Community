package io.github.luotianhao21.pangguai.community.domain.stats

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.domain.order.Order
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/**
 * PangGuai bills in Beijing time, so month boundaries must be computed in
 * Asia/Shanghai regardless of the device time zone. Using the system default here would
 * silently shift the "本月" totals for anyone travelling or with a manual time zone.
 */
object ShanghaiCalendar {
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    fun yearMonthOf(epochMillis: Long): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(epochMillis).atZone(zone))

    fun startOfMonthMillis(month: YearMonth): Long =
        month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    fun startOfNextMonthMillis(month: YearMonth): Long =
        month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

/** Aggregated order figures for one calendar month. */
data class MonthlyOrderStats(
    val month: YearMonth,
    val orderCount: Int,
    val totalCents: Long,
    val refundedCount: Int = 0,
    val refundedCents: Long = 0L,
) {
    val total: Money get() = Money(totalCents)
    val refunded: Money get() = Money(refundedCents)
    val net: Money get() = Money(totalCents - refundedCents)

    companion object {
        fun empty(month: YearMonth): MonthlyOrderStats = MonthlyOrderStats(month, 0, 0L)
    }
}

object OrderStatistics {

    /**
     * Counts paid orders whose effective timestamp falls inside [month] (Asia/Shanghai).
     * Refunds are tracked separately instead of being netted into the spend figure, so the
     * card can show "订单数 / 总金额" without hiding refunds.
     */
    fun statsOf(orders: Iterable<Order>, month: YearMonth): MonthlyOrderStats {
        val start = ShanghaiCalendar.startOfMonthMillis(month)
        val end = ShanghaiCalendar.startOfNextMonthMillis(month)
        var count = 0
        var total = 0L
        var refundedCount = 0
        var refunded = 0L
        for (order in orders) {
            val time = order.effectiveTimeMillis
            if (time < start || time >= end) continue
            when {
                order.countsTowardsSpend -> {
                    count += 1
                    total += order.amount.cents
                }
                order.status == io.github.luotianhao21.pangguai.community.domain.order.OrderStatus.REFUNDED -> {
                    refundedCount += 1
                    refunded += order.amount.cents
                }
            }
        }
        return MonthlyOrderStats(month, count, total, refundedCount, refunded)
    }

    fun statsForCurrentMonth(orders: Iterable<Order>, nowMillis: Long): MonthlyOrderStats =
        statsOf(orders, ShanghaiCalendar.yearMonthOf(nowMillis))

    /** Most recent [months] buckets, newest first, always including the current month. */
    fun recentMonths(orders: Iterable<Order>, nowMillis: Long, months: Int = 6): List<MonthlyOrderStats> {
        require(months > 0) { "months must be positive" }
        val current = ShanghaiCalendar.yearMonthOf(nowMillis)
        val list = orders.toList()
        return (0 until months).map { offset -> statsOf(list, current.minusMonths(offset.toLong())) }
    }
}
