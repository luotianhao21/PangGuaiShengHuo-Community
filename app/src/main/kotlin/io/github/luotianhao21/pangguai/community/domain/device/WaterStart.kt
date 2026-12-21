package io.github.luotianhao21.pangguai.community.domain.device

/** `goods/water/unlock` receipt. `msgId` is then polled through `machine/msg/sync`. */
data class WaterUnlockTicket(
    val msgId: String,
    val orderNo: String?,
)

/** One `machine/msg/sync` snapshot. Only `state=OK` (case-insensitive) or `code=05` is terminal OK. */
data class MachineReceipt(
    val state: String?,
    val code: String?,
) {
    val acknowledged: Boolean
        get() = state.equals("OK", ignoreCase = true) || code == "05"
}

/**
 * Official `AfterPayUseAct.unLock()` defaults for an empty promotion list and the ordinary
 * (unchecked) points switch. This is the water-start command payload, not an order discount
 * calculation: the server remains authoritative for what the command does.
 */
object WaterUnlockDefaults {
    val promotionsJson: String =
        """[{"promotionId":"0","promotionType":"-6","assetId":"0","oldPromotionId":"","orgId":"0"},""" +
            """{"promotionId":"0","promotionType":"-7","assetId":"0","oldPromotionId":"","orgId":"0"},""" +
            """{"promotionId":"0","promotionType":"-8","assetId":"0","oldPromotionId":"0","orgId":"0"}]"""
}
