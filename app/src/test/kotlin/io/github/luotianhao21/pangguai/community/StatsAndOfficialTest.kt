package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.FixtureOfficialGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialConfig
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialSigner
import io.github.luotianhao21.pangguai.community.data.remote.official.PayChannel
import io.github.luotianhao21.pangguai.community.data.remote.official.ScannedDevice
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.order.Order
import io.github.luotianhao21.pangguai.community.domain.order.OrderStatus
import io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.stats.OrderStatistics
import io.github.luotianhao21.pangguai.community.domain.stats.ShanghaiCalendar
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Monthly statistics in Asia/Shanghai and the upstream contract details (signing, codes). */
class StatsAndOfficialTest {

    // ---- month bucketing --------------------------------------------------------------------

    private fun order(
        id: String,
        amountCents: Long,
        status: OrderStatus,
        paidAtMillis: Long,
        refundedCents: Long = 0L,
    ) = Order(
        orderId = id,
        amount = Money(amountCents),
        refundedAmount = Money(refundedCents),
        status = status,
        createdAtMillis = paidAtMillis - 1_000,
        paidAtMillis = paidAtMillis,
    )

    @Test
    fun `month boundary follows Beijing time not the device zone`() {
        // 2026-03-31T16:00:00Z == 2026-04-01 00:00 Asia/Shanghai
        val boundary = 1_774_972_800_000L
        assertEquals(YearMonth.of(2026, 4), ShanghaiCalendar.yearMonthOf(boundary))
        assertEquals(YearMonth.of(2026, 3), ShanghaiCalendar.yearMonthOf(boundary - 1))
    }

    @Test
    fun `monthly stats count paid and completed orders and net out refunds`() {
        val april = 1_774_972_800_000L + 3_600_000L
        val march = april - 86_400_000L * 40
        val orders = listOf(
            order("a", 650, OrderStatus.PAID, april),
            order("b", 350, OrderStatus.COMPLETED, april + 1_000),
            order("c", 1_000, OrderStatus.REFUNDED, april + 2_000, refundedCents = 1_000),
            order("d", 999, OrderStatus.CREATED, april + 3_000),
            order("e", 500, OrderStatus.CLOSED, april + 4_000),
            order("f", 200, OrderStatus.PAID, march),
        )
        val stats = OrderStatistics.statsOf(orders, YearMonth.of(2026, 4))
        assertEquals(2, stats.orderCount, "only paid/completed count")
        assertEquals(1_000L, stats.totalCents)
        assertEquals(1, stats.refundedCount)
        assertEquals(1_000L, stats.refundedCents)
        assertEquals(0L, stats.net.cents)
    }

    @Test
    fun `recent months always include the current month first`() {
        val now = 1_774_972_800_000L
        val buckets = OrderStatistics.recentMonths(emptyList(), now, months = 3)
        assertEquals(3, buckets.size)
        assertEquals(YearMonth.of(2026, 4), buckets.first().month)
        assertEquals(YearMonth.of(2026, 2), buckets.last().month)
    }

    // ---- upstream contract -------------------------------------------------------------------

    @Test
    fun `signature input matches the official interceptor layout`() {
        val input = OfficialSigner.signInput(
            secret = "SECRET",
            versionName = "1.152.0",
            timestampMillis = 1_766_232_000_000L,
            token = "TOKEN",
            encodedPath = "goods/normal/details",
        )
        assertEquals(
            "appSecret=SECRET&channel=android_app&timestamp=1766232000000&token=TOKEN" +
                "&version=1.152.0&/goods/normal/details",
            input,
        )
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, OfficialSigner.sign("SECRET", "1.152.0", 1_766_232_000_000L, "TOKEN", "goods/normal/details"))
    }

    @Test
    fun `risk signature includes the location fields in the documented order`() {
        val input = OfficialSigner.orderRiskSignInput(
            secret = "RISK",
            categoryCode = "08",
            imei = "IMEI",
            lat = "1.0",
            lng = "2.0",
            timestampMillis = 42L,
            token = "TOKEN",
            versionName = "1.152.0",
            encodedPath = "/goods/shower/unlock",
        )
        assertEquals(
            "appSecret=RISK&categoryCode=08&channel=android_app&imei=IMEI&lat=1.0&lng=2.0" +
                "&timestamp=42&token=TOKEN&version=1.152.0&/goods/shower/unlock",
            input,
        )
    }

    @Test
    fun `category and order codes follow the official tables`() {
        assertEquals(DeviceType.WASH_DRY, ScannedDevice.typeOf("00"))
        assertEquals(DeviceType.WASH_DRY, ScannedDevice.typeOf("02"))
        assertEquals(DeviceType.DRYER, ScannedDevice.typeOf("03"))
        assertEquals(DeviceType.WATER, ScannedDevice.typeOf("04"))
        assertEquals(DeviceType.SHOWER, ScannedDevice.typeOf("08"))

        assertEquals(OrderStatus.CREATED, OrderStatus.fromOfficialCode("0"))
        assertEquals(OrderStatus.CLOSED, OrderStatus.fromOfficialCode("1"))
        assertEquals(OrderStatus.PAID, OrderStatus.fromOfficialCode("2"))
        assertEquals(OrderStatus.COMPLETED, OrderStatus.fromOfficialCode("3"))
        assertEquals(OrderStatus.REFUNDING, OrderStatus.fromOfficialCode("4"))
        assertEquals(OrderStatus.REFUNDED, OrderStatus.fromOfficialCode("5"))
        assertTrue(OrderStatus.COMPLETED.countsTowardsSpend)
        assertTrue(!OrderStatus.CREATED.countsTowardsSpend)
    }

    @Test
    fun `fixture gateway never fakes a payment`() = runBlocking {
        val gateway = FixtureOfficialGateway(
            config = OfficialConfig(installId = "android-test"),
            time = TimeProvider { 1_766_232_000_000L },
        )
        assertTrue(!gateway.isConfigured)
        val payment = gateway.requestPayment("order-1", PayChannel.ALIPAY)
        assertIs<Outcome.Success<PaymentRequest>>(payment)
        assertIs<PaymentRequest.Unavailable>(payment.value)

        val verified = gateway.verifyOrder("order-1", PayChannel.ALIPAY)
        assertIs<Outcome.Success<AuthoritativeOrder>>(verified)
        assertTrue(!verified.value.paid)
    }
}
