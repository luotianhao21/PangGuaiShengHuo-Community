package io.github.luotianhao21.pangguai.community.domain.device

/**
 * The four device families PangGuai exposes.
 *
 * [token] is the value that travels over the wire and is persisted verbatim (`docs/contracts/
 * sync.md` §2.2). Unknown tokens are preserved by the storage layer, so a future device
 * family degrades to [UNKNOWN] on screen instead of being rewritten to something wrong.
 */
enum class DeviceType(
    val displayName: String,
    val iconKey: String,
    val token: String,
    val supportsRemainingTime: Boolean,
) {
    /** 洗烘一体机 — the official feed calls it `washer`. */
    WASH_DRY("洗烘机", "wash_dry", "washer", true),

    /** 饮水机. */
    WATER("饮水机", "water", "water", true),

    /** 淋浴. */
    SHOWER("淋浴", "shower", "shower", true),

    /** 吹风机 — canonical token `hairdryer`. */
    DRYER("吹风机", "dryer", "hairdryer", true),

    UNKNOWN("未知设备", "unknown", "unknown", false),
    ;

    val isKnown: Boolean get() = this != UNKNOWN

    companion object {
        /** Exact tokens (lowercased) that unambiguously identify a family. */
        private val tokens: Map<String, DeviceType> = buildMap {
            put("washer", WASH_DRY)
            put("wash", WASH_DRY)
            put("wash_dry", WASH_DRY)
            put("washdry", WASH_DRY)
            put("washing", WASH_DRY)
            put("xyj", WASH_DRY)
            // Upstream also reports dry-only machines as `dryer`; they share the drum icon.
            put("dryer", WASH_DRY)
            put("烘干", WASH_DRY)
            put("洗烘", WASH_DRY)
            put("洗衣机", WASH_DRY)
            put("water", WATER)
            put("water_dispenser", WATER)
            put("waterdispenser", WATER)
            put("ysj", WATER)
            put("饮水", WATER)
            put("饮水机", WATER)
            put("shower", SHOWER)
            put("bath", SHOWER)
            put("ly", SHOWER)
            put("淋浴", SHOWER)
            put("hairdryer", DRYER)
            put("hair_dryer", DRYER)
            put("blower", DRYER)
            put("cfj", DRYER)
            put("吹风", DRYER)
            put("吹风机", DRYER)
        }

        fun fromToken(token: String?): DeviceType {
            if (token.isNullOrBlank()) return UNKNOWN
            val normalized = token.trim().lowercase()
            tokens[normalized]?.let { return it }
            return when {
                normalized.startsWith("washer") || normalized.contains("wash") ||
                    normalized.contains("洗烘") || normalized.contains("烘干") -> WASH_DRY
                normalized.startsWith("water") || normalized.contains("饮水") -> WATER
                normalized.startsWith("shower") || normalized.contains("淋浴") -> SHOWER
                normalized.startsWith("hairdryer") || normalized.contains("吹风") -> DRYER
                else -> UNKNOWN
            }
        }

        /** Alias kept for callers that classify an unspecified "raw" upstream value. */
        fun classify(raw: String?): DeviceType = fromToken(raw)

        fun fromIconKey(iconKey: String?): DeviceType =
            entries.firstOrNull { it.iconKey == iconKey } ?: UNKNOWN
    }
}
