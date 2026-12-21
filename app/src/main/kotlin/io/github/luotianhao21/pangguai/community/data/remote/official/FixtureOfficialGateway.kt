package io.github.luotianhao21.pangguai.community.data.remote.official

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.domain.device.DeviceDetail
import io.github.luotianhao21.pangguai.community.domain.device.DeviceIdentity
import io.github.luotianhao21.pangguai.community.domain.device.DeviceSnapshot
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.order.Order
import io.github.luotianhao21.pangguai.community.domain.order.OrderPage
import io.github.luotianhao21.pangguai.community.domain.order.OrderStatus
import io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.payment.UnavailableReason

/**
 * Fixture gateway: the adapter used until a real upstream account + secrets are wired in.
 *
 * It returns deterministic sample data so screens and unit tests can run offline, but it never
 * fabricates a payment: `requestPayment` reports [UnavailableReason.GATEWAY_DOWN] unless the
 * caller explicitly opts into fixture payments, and `verifyOrder` always answers "not paid"
 * unless a fixture payment was actually issued.
 */
class FixtureOfficialGateway(
    override val config: OfficialConfig,
    private val time: TimeProvider = TimeProvider.Wall,
    private val allowFixturePayments: Boolean = false,
) : OfficialGateway {

    private val devices = linkedMapOf<String, DeviceDetail>()
    private val orders = mutableListOf<Order>()

    override suspend fun scan(
        rawPayload: String,
        scanField: String,
        scanValue: String,
    ): Outcome<ScannedDevice> {
        val categoryCode = "00"
        val type = ScannedDevice.typeOf(categoryCode)
        val goodsId = "fixture-goods-$scanValue"
        val deviceKey = "pangguai:$scanValue"
        rememberFixtureDevice(goodsId, deviceKey, type, "示例洗烘机 $scanValue")
        return Outcome.success(
            ScannedDevice(
                goodsId = goodsId,
                deviceKey = deviceKey,
                rawName = "示例洗烘机 $scanValue",
                categoryCode = categoryCode,
                type = type,
            ),
        )
    }

    override suspend fun deviceDetail(goodsId: String, deviceKey: String): Outcome<DeviceDetail> {
        val existing = devices[goodsId]
        if (existing != null) return Outcome.success(existing)
        val identity = DeviceIdentity.fromDeviceKey(deviceKey)
        val detail = DeviceDetail(
            identity = identity,
            originalName = "示例设备 ${identity.deviceNo}",
            type = DeviceType.WASH_DRY,
            deviceTypeToken = DeviceType.WASH_DRY.token,
            snapshot = DeviceSnapshot(DeviceState.IDLE, null, time.nowMillis()),
            pricePerMinute = Money(50),
            minimumMinutes = 10,
        )
        devices[goodsId] = detail
        return Outcome.success(detail)
    }

    override suspend fun agreementSigned(): Outcome<Boolean> = Outcome.success(false)

    override suspend fun precheckLoginCaptcha(phone: String): Outcome<Boolean> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun verifyLoginCaptcha(phone: String, captchaVerifyParam: String): Outcome<Boolean> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun sendLoginSmsCode(phone: String): Outcome<Unit> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun loginWithCode(phone: String, verify: String): Outcome<UpstreamAccount> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun skus(goodsId: String): Outcome<List<ServiceSku>> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun createTrade(request: TradeRequest): Outcome<CreatedTrade> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun agreementSignUrl(): Outcome<String> =
        Outcome.failure(OfficialErrors.NOT_CONFIGURED)

    override suspend fun requestPayment(orderNo: String, payType: Int): Outcome<PaymentRequest> =
        if (allowFixturePayments) {
            Outcome.success(
                PaymentRequest.SignedOrderString(
                    orderNo = orderNo,
                    orderInfo = "fixture_order_info_$orderNo",
                ),
            )
        } else {
            Outcome.success(
                PaymentRequest.Unavailable(
                    orderNo = orderNo,
                    reason = UnavailableReason.GATEWAY_DOWN,
                    detail = "当前为本地夹具网关，未接入真实支付通道",
                ),
            )
        }

    override suspend fun verifyOrder(orderNo: String, payType: Int): Outcome<AuthoritativeOrder> =
        Outcome.success(
            AuthoritativeOrder(
                orderNo = orderNo,
                paid = false,
                status = "unpaid",
                checkedAtMillis = time.nowMillis(),
            ),
        )

    override suspend fun waterUnlock(
        skuId: String,
        promotions: String,
        categoryCode: String,
    ): Outcome<io.github.luotianhao21.pangguai.community.domain.device.WaterUnlockTicket> =
        Outcome.failure(AppError.InvalidInput("当前为离线夹具，未发送饮水机启动命令"))

    override suspend fun machineReceipt(
        msgId: String,
    ): Outcome<io.github.luotianhao21.pangguai.community.domain.device.MachineReceipt> =
        Outcome.failure(AppError.InvalidInput("当前为离线夹具，没有设备回执"))

    override suspend fun orders(page: Int, pageSize: Int): Outcome<OrderPage> {
        if (orders.isEmpty()) seedOrders()
        val from = ((page - 1) * pageSize).coerceAtLeast(0)
        val items = orders.drop(from).take(pageSize)
        return Outcome.success(OrderPage(items = items, page = page, pageSize = pageSize, total = orders.size))
    }

    override suspend fun sessionSnapshot(
        skuId: String,
        categoryCode: String,
    ): Outcome<SessionSnapshot> = Outcome.success(
        SessionSnapshot(
            state = DeviceState.IDLE,
            remainingSeconds = null,
            amount = Money.ZERO,
            statusCode = 3,
            workStatusCode = 1,
        ),
    )

    private fun rememberFixtureDevice(goodsId: String, deviceKey: String, type: DeviceType, name: String) {
        devices[goodsId] = DeviceDetail(
            identity = DeviceIdentity.fromDeviceKey(deviceKey),
            originalName = name,
            type = type,
            deviceTypeToken = type.token,
            snapshot = DeviceSnapshot(DeviceState.IDLE, null, time.nowMillis()),
            pricePerMinute = Money(50),
            minimumMinutes = 10,
        )
    }

    private fun seedOrders() {
        val now = time.nowMillis()
        orders += Order(
            orderId = "fixture-order-1",
            orderNo = "fixture-1",
            deviceKey = "pangguai:fixture-01",
            deviceName = "示例洗烘机 01",
            deviceType = DeviceType.WASH_DRY,
            amount = Money(650),
            status = OrderStatus.COMPLETED,
            createdAtMillis = now - 86_400_000L,
            paidAtMillis = now - 86_000_000L,
        )
        orders += Order(
            orderId = "fixture-order-2",
            orderNo = "fixture-2",
            deviceKey = "pangguai:fixture-02",
            deviceName = "示例饮水机 02",
            deviceType = DeviceType.WATER,
            amount = Money(120),
            status = OrderStatus.PAID,
            createdAtMillis = now - 3_600_000L,
            paidAtMillis = now - 3_500_000L,
        )
    }
}

/** Guard for callers that want to assert "no fake network success" in tests. */
fun OfficialGateway.requireConfigured(): Outcome<Unit> =
    if (isConfigured) Outcome.success(Unit) else Outcome.failure(AppError.InvalidInput("未配置上游签名密钥（appSecret）"))
