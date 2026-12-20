package io.github.luotianhao21.pangguai.community.domain.device

/**
 * Normalised availability of a device.
 *
 * The official client does not have a single "state" field: availability is derived from
 * `deviceErrorCode` on the detail call (`docs/reverse/official/03-device-detail-status-invoke.md`
 * §2) and, for water/shower sessions, from `status`/`workStatus` (§3). Both sources are folded
 * into this closed set so the cards and the invocation gate agree.
 */
enum class DeviceState(val displayName: String, val usable: Boolean) {
    IDLE("空闲", true),
    BUSY("使用中", false),
    RESERVED("已预约", false),
    OFFLINE("离线", false),
    MAINTENANCE("维护中", false),
    UNKNOWN("状态未知", false),
    ;

    companion object {
        /** `deviceErrorCode` → state, per the reverse-engineering table. */
        private val deviceErrorCodes: Map<String, DeviceState> = mapOf(
            "" to IDLE,
            "0" to IDLE,
            "2" to BUSY,
            "7" to RESERVED,
            "4204" to OFFLINE,
            "4107" to MAINTENANCE,
            "4111" to MAINTENANCE,
            "4000" to MAINTENANCE,
            "5023" to MAINTENANCE,
            "-100" to UNKNOWN,
        )

        private val textualStates: Map<String, DeviceState> = buildMap {
            put("idle", IDLE)
            put("free", IDLE)
            put("available", IDLE)
            put("busy", BUSY)
            put("using", BUSY)
            put("in_use", BUSY)
            put("reserved", RESERVED)
            put("booked", RESERVED)
            put("offline", OFFLINE)
            put("maintenance", MAINTENANCE)
            put("fault", MAINTENANCE)
            put("空闲", IDLE)
            put("使用中", BUSY)
            put("已预约", RESERVED)
            put("离线", OFFLINE)
            put("维护中", MAINTENANCE)
        }

        private val numericStates: Map<Int, DeviceState> = mapOf(
            0 to IDLE,
            1 to BUSY,
            2 to RESERVED,
            3 to OFFLINE,
            4 to MAINTENANCE,
        )

        /**
         * Maps the official `deviceErrorCode`. Returns null when the code is not part of the
         * documented set so the caller can decide how to degrade (the official app falls back
         * to a fault screen with `设备故障`).
         */
        fun fromDeviceErrorCode(code: String?): DeviceState? {
            if (code == null) return null
            val normalized = code.trim()
            return deviceErrorCodes[normalized]
        }

        /**
         * Session polling: `status ∈ {3,5}` means finished, `6` means device fault, anything
         * else is still running; `workStatus` 2/3 means a session is already running.
         */
        fun fromSession(status: Int?, workStatus: Int?): DeviceState? {
            when (workStatus) {
                2, 3 -> return BUSY
                else -> Unit
            }
            return when (status) {
                3, 5 -> IDLE
                6 -> MAINTENANCE
                null -> null
                else -> BUSY
            }
        }

        /** Generic resolver used by fixtures and by future gateway responses. */
        fun resolve(
            text: String? = null,
            code: Int? = null,
            remainingSeconds: Long? = null,
        ): DeviceState {
            val fromText = text?.trim()?.lowercase()?.let { raw ->
                textualStates[raw] ?: textualStates[raw.replace('-', '_').replace(' ', '_')]
            }
            val fromCode = code?.let { numericStates[it] }
            val resolved = fromText ?: fromCode ?: fromDeviceErrorCode(text)
            if (resolved != null) return resolved
            return if ((remainingSeconds ?: 0L) > 0L) BUSY else UNKNOWN
        }
    }
}
