package io.github.luotianhao21.pangguai.community.domain.device

import io.github.luotianhao21.pangguai.community.core.money.Money

/**
 * Identity of a physical device.
 *
 * [deviceKey] is what the community sync feed stores (`docs/contracts/sync.md` §2.2): a
 * vendor-scoped, colon-separated key that satisfies `^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$`.
 */
data class DeviceIdentity(
    val vendorCode: String,
    val deviceNo: String,
) {
    val deviceKey: String get() = "$vendorCode:$deviceNo"

    init {
        require(vendorCode.isNotBlank()) { "vendorCode must not be blank" }
        require(deviceNo.isNotBlank()) { "deviceNo must not be blank" }
    }

    companion object {
        /**
         * Parses a previously stored key. Falls back to the whole value as the serial when the
         * key has no vendor prefix, so hand-typed device keys still work.
         */
        fun fromDeviceKey(deviceKey: String, defaultVendor: String = "pangguai"): DeviceIdentity {
            val trimmed = deviceKey.trim()
            val separator = trimmed.indexOfFirst { it == ':' }
            return if (separator > 0 && separator < trimmed.length - 1) {
                DeviceIdentity(trimmed.substring(0, separator), trimmed.substring(separator + 1))
            } else {
                DeviceIdentity(defaultVendor, trimmed)
            }
        }
    }
}

/**
 * Point-in-time availability. Snapshots expire — a card must not keep showing "空闲" just
 * because the last successful fetch was minutes ago.
 */
data class DeviceSnapshot(
    val state: DeviceState,
    val remainingSeconds: Long? = null,
    val fetchedAtMillis: Long,
    val busyUntilMillis: Long? = null,
) {
    fun isStale(nowMillis: Long, ttlMillis: Long): Boolean = nowMillis - fetchedAtMillis >= ttlMillis

    fun remainingSecondsAt(nowMillis: Long): Long? {
        val until = busyUntilMillis ?: return remainingSeconds
        return ((until - nowMillis) / 1000L).coerceAtLeast(0L)
    }

    companion object {
        fun unknown(nowMillis: Long): DeviceSnapshot = DeviceSnapshot(DeviceState.UNKNOWN, null, nowMillis)
    }
}

/** Everything the invocation page needs after a QR scan. */
data class DeviceDetail(
    val identity: DeviceIdentity,
    val originalName: String,
    val type: DeviceType,
    val deviceTypeToken: String = type.token,
    val locationText: String? = null,
    val snapshot: DeviceSnapshot,
    val pricePerMinute: Money? = null,
    val minimumMinutes: Int? = null,
    val paymentRequired: Boolean = true,
    val supportedCommands: List<DeviceCommand> = listOf(DeviceCommand.START, DeviceCommand.STOP),
)

enum class DeviceCommand(val wireValue: String) {
    START("start"),
    STOP("stop"),
    PAUSE("pause"),
    QUERY("query"),
}

/**
 * Result of asking the gateway to operate a device. [orderNo] joins to the order and payment
 * tables; [authoritativeSnapshot] lets the cache be updated without a second round trip.
 */
data class InvocationReceipt(
    val invocationId: String,
    val orderId: String? = null,
    val orderNo: String? = null,
    val acceptedAtMillis: Long,
    val authoritativeSnapshot: DeviceSnapshot? = null,
)
