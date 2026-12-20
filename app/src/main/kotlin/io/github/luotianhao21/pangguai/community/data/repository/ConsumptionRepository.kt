package io.github.luotianhao21.pangguai.community.data.repository

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.local.db.OrderEntity
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialGateway
import io.github.luotianhao21.pangguai.community.data.remote.official.SessionSnapshot
import io.github.luotianhao21.pangguai.community.domain.device.DeviceDetail
import io.github.luotianhao21.pangguai.community.domain.device.DeviceSnapshot
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.order.Order
import io.github.luotianhao21.pangguai.community.domain.order.OrderStatus
import io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentEvent
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentPolicy
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentResult
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentState
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentStateMachine
import io.github.luotianhao21.pangguai.community.domain.stats.MonthlyOrderStats
import io.github.luotianhao21.pangguai.community.domain.stats.OrderStatistics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/**
 * Device availability with a TTL, a global concurrency cap and single-flight refreshes.
 *
 * - TTL: a card never shows a stale "空闲" (see `DeviceSnapshot.isStale`).
 * - Concurrency: at most [maxConcurrentFetches] upstream calls at once, which keeps the whole
 *   grid from stampeding the gateway.
 * - Single-flight: two cards asking for the same device share one in-flight request.
 * - Lifecycle: [invalidateAll] is called when the app goes to the background.
 */
class DeviceStateCache(
    private val scope: CoroutineScope,
    private val time: TimeProvider,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    maxConcurrentFetches: Int = DEFAULT_MAX_CONCURRENT,
) {
    private val mutex = Mutex()
    private val semaphore = Semaphore(maxConcurrentFetches)
    private val inFlight = mutableMapOf<String, Deferred<Outcome<DeviceSnapshot>>>()
    private val cached = ConcurrentHashMap<String, DeviceSnapshot>()

    fun cached(deviceKey: String): DeviceSnapshot? = cached[deviceKey]

    suspend fun snapshot(
        deviceKey: String,
        force: Boolean = false,
        loader: suspend () -> Outcome<DeviceSnapshot>,
    ): Outcome<DeviceSnapshot> {
        val current = cached[deviceKey]
        if (!force && current != null && !current.isStale(time.nowMillis(), ttlMillis) && current.state != DeviceState.UNKNOWN) {
            return Outcome.success(current)
        }
        return mutex.withLock {
            inFlight[deviceKey]?.let { return@withLock it.await() }
            if (!force) {
                val recheck = cached[deviceKey]
                if (recheck != null && !recheck.isStale(time.nowMillis(), ttlMillis) && recheck.state != DeviceState.UNKNOWN) {
                    return@withLock Outcome.success(recheck)
                }
            }
            val deferred = scope.async(start = CoroutineStart.LAZY) {
                semaphore.withPermit { loader() }
            }
            inFlight[deviceKey] = deferred
            deferred.invokeOnCompletion {
                scope.launch { mutex.withLock { inFlight.remove(deviceKey) } }
            }
            val result = deferred.await()
            (result as? Outcome.Success)?.let { cached[deviceKey] = it.value }
            result
        }
    }

    fun invalidate(deviceKey: String) {
        cached.remove(deviceKey)
    }

    fun invalidateAll() = cached.clear()

    companion object {
        const val DEFAULT_TTL_MILLIS = 30_000L
        const val DEFAULT_MAX_CONCURRENT = 3
    }
}

/** Device detail + invocation, backed by the upstream gateway and the state cache. */
class DeviceRepository(
    private val gateway: OfficialGateway,
    private val cache: DeviceStateCache,
    private val time: TimeProvider,
) {

    suspend fun detail(goodsId: String, deviceKey: String, force: Boolean = false): Outcome<DeviceDetail> {
        val cachedDetail = runCatching {
            gateway.deviceDetail(goodsId, deviceKey)
        }.getOrElse { Outcome.failure(AppError.Unknown("读取设备详情失败", it)) }
        return when (cachedDetail) {
            is Outcome.Failure -> cachedDetail
            is Outcome.Success -> {
                val detail = cachedDetail.value
                cache.snapshot(deviceKey, force) { Outcome.success(detail.snapshot) }
                Outcome.success(detail.copy(snapshot = cache.cached(deviceKey) ?: detail.snapshot))
            }
        }
    }

    suspend fun refreshSnapshot(deviceKey: String, goodsId: String): Outcome<DeviceSnapshot> =
        cache.snapshot(deviceKey, force = true) {
            when (val detail = gateway.deviceDetail(goodsId, deviceKey)) {
                is Outcome.Failure -> detail
                is Outcome.Success -> Outcome.success(
                    detail.value.snapshot.copy(fetchedAtMillis = time.nowMillis()),
                )
            }
        }

    suspend fun session(skuId: String, categoryCode: String): Outcome<SessionSnapshot> =
        gateway.sessionSnapshot(skuId, categoryCode)
}

/**
 * Order cache + statistics. The upstream API is page-number based; pages are cached in Room so
 * the 订单 tab renders offline and the monthly figures stay available without a network round
 * trip.
 */
class OrderRepository(
    private val database: PangGuaiDatabase,
    private val gateway: OfficialGateway,
    private val time: TimeProvider,
) {
    private val orderDao = database.orderDao()

    fun observeOrders(accountKey: String): Flow<List<Order>> =
        orderDao.observeOrders(accountKey).map { list -> list.map { it.toDomain() } }

    suspend fun refresh(accountKey: String, pageSize: Int = 20, maxPages: Int = 5): Outcome<Int> {
        var fetched = 0
        var page = 1
        while (page <= maxPages) {
            when (val result = gateway.orders(page, pageSize)) {
                is Outcome.Failure -> return if (fetched > 0) Outcome.success(fetched) else result
                is Outcome.Success -> {
                    val orders = result.value.items
                    if (orders.isEmpty()) return Outcome.success(fetched)
                    orderDao.upsertAll(orders.map { it.toEntity(accountKey) })
                    fetched += orders.size
                    if (!result.value.hasMore) return Outcome.success(fetched)
                    page += 1
                }
            }
        }
        return Outcome.success(fetched)
    }

    suspend fun monthlyStats(accountKey: String, nowMillis: Long = time.nowMillis()): MonthlyOrderStats {
        val orders = orderDao.all(accountKey).map { it.toDomain() }
        return OrderStatistics.statsForCurrentMonth(orders, nowMillis)
    }

    suspend fun recent(accountKey: String, limit: Int = 20): List<Order> =
        orderDao.recent(accountKey, limit).map { it.toDomain() }

    private fun Order.toEntity(accountKey: String): OrderEntity = OrderEntity(
        accountKey = accountKey,
        orderId = orderId,
        orderNo = orderNo,
        deviceKey = deviceKey,
        deviceName = deviceName,
        deviceType = deviceType.token,
        amountCents = amount.cents,
        status = status.name,
        createdAtMillis = createdAtMillis,
        paidAtMillis = paidAtMillis,
        effectiveTimeMillis = effectiveTimeMillis,
        channel = channel,
        tradeNo = tradeNo,
        updatedAtMillis = time.nowMillis(),
    )

    private fun OrderEntity.toDomain(): Order = Order(
        orderId = orderId,
        orderNo = orderNo,
        deviceKey = deviceKey,
        deviceName = deviceName,
        deviceType = io.github.luotianhao21.pangguai.community.domain.device.DeviceType.fromToken(deviceType),
        amount = Money(amountCents),
        status = runCatching { OrderStatus.valueOf(status) }.getOrDefault(OrderStatus.UNKNOWN),
        createdAtMillis = createdAtMillis,
        paidAtMillis = paidAtMillis,
        channel = channel,
        tradeNo = tradeNo,
    )
}

/**
 * Payment orchestration.
 *
 * The client never treats an Alipay callback as proof of payment: `PayTask` only moves the flow
 * into "verifying", and only `order/pay_status` decides success (`docs/reverse/official/05`).
 */
class PaymentRepository(
    private val gateway: OfficialGateway,
    private val time: TimeProvider,
    private val policy: PaymentPolicy = PaymentPolicy(),
) {
    private val _state = MutableStateFlow(PaymentState())
    val state: StateFlow<PaymentState> = _state.asStateFlow()

    fun reduce(event: PaymentEvent) {
        _state.value = PaymentStateMachine.reduce(_state.value, event, time.nowMillis(), policy)
    }

    /** `prePay` for an existing order. Returns the request the UI must hand to the Alipay SDK. */
    suspend fun requestPayment(orderNo: String, payType: Int): Outcome<PaymentRequest> {
        reduce(PaymentEvent.Prepare(orderNo))
        val result = when (val outcome = gateway.requestPayment(orderNo, payType)) {
            is Outcome.Failure -> outcome
            is Outcome.Success -> Outcome.success(outcome.value)
        }
        when (result) {
            is Outcome.Failure -> reduce(PaymentEvent.VerifyFailed(result.error.message, retryable = result.error.isRetryable))
            is Outcome.Success -> reduce(PaymentEvent.RequestIssued(result.value))
        }
        return result
    }

    /** Called with the raw SDK result; success still goes through server verification. */
    suspend fun onAlipayResult(orderNo: String, payType: Int, result: PaymentResult): Outcome<AuthoritativeOrder> {
        reduce(PaymentEvent.Result(result))
        return verify(orderNo, payType)
    }

    suspend fun verify(orderNo: String, payType: Int): Outcome<AuthoritativeOrder> {
        val outcome = gateway.verifyOrder(orderNo, payType)
        when (outcome) {
            is Outcome.Failure -> reduce(PaymentEvent.VerifyFailed(outcome.error.message, outcome.error.isRetryable))
            is Outcome.Success -> reduce(PaymentEvent.Verified(outcome.value))
        }
        return outcome
    }

    fun reset() = reduce(PaymentEvent.Reset)
}
