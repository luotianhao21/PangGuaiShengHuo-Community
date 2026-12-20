package io.github.luotianhao21.pangguai.community.domain.qr

/**
 * Result of reading a device QR / barcode.
 *
 * Two families are supported:
 *  - the official PangGuai stickers, which are parsed exactly like the official client
 *    (`docs/reverse/official/fixtures/qr-samples.txt`): take everything after the **first**
 *    `?`, split on `&`, split each pair at the first `=`, and do **no** URL decoding;
 *  - our own deep links (`PG:<vendor>:<serial>`) and JSON blobs, kept for the community build.
 */
sealed interface QrPayload {
    /** Official style `?NQT=…` / `?IMEI=…` / `?SN=…` sticker. */
    data class OfficialScan(
        val raw: String,
        val field: String,
        val value: String,
    ) : QrPayload

    /** Card number (`qeykid=` or a bare even-length digit string), already de-obfuscated. */
    data class CardNumber(
        val raw: String,
        val value: String,
    ) : QrPayload

    /** Our own `PG:<vendor>:<serial>` code. */
    data class Device(
        val raw: String,
        val vendorCode: String?,
        val deviceNo: String,
    ) : QrPayload

    /** Deep link that is not a device sticker; routing is left to the caller. */
    data class WebLink(
        val raw: String,
        val url: String,
        val params: Map<String, String> = emptyMap(),
    ) : QrPayload

    data class Unsupported(val raw: String, val reason: String) : QrPayload
}

/**
 * Pure QR parser. Never throws and never performs network access, so every branch is unit
 * tested in `QrPayloadParserTest`.
 */
object QrPayloadParser {
    private const val MAX_PAYLOAD_LENGTH = 2048
    private const val MIN_CARD_LENGTH = 8

    /** Field names the official client sends to `goods/scan/v2`. */
    val OFFICIAL_FIELDS = listOf("NQT", "IMEI", "SN")

    fun parse(rawInput: String?): QrPayload {
        val raw = rawInput?.trim().orEmpty()
        if (raw.isEmpty()) return QrPayload.Unsupported(raw, "二维码内容为空")
        if (raw.length > MAX_PAYLOAD_LENGTH) return QrPayload.Unsupported(raw, "二维码内容过长")

        parseOfficial(raw)?.let { return it }

        if (raw.startsWith("PG:", ignoreCase = true)) {
            val parts = raw.split(':')
            return if (parts.size >= 3 && parts[1].isNotBlank() && parts[2].isNotBlank()) {
                QrPayload.Device(raw, parts[1], parts[2])
            } else {
                QrPayload.Unsupported(raw, "设备码格式不正确")
            }
        }

        if (raw.startsWith('{')) {
            return runCatching {
                val element = kotlinx.serialization.json.Json.parseToJsonElement(raw)
                val obj = element as? kotlinx.serialization.json.JsonObject
                val deviceNo = obj?.entries
                    ?.firstOrNull { it.key.equals("deviceNo", true) || it.key.equals("sn", true) }
                    ?.value?.toString()?.trim('"')
                val vendor = obj?.entries?.firstOrNull { it.key.equals("vendorCode", true) }?.value?.toString()?.trim('"')
                if (!deviceNo.isNullOrBlank()) QrPayload.Device(raw, vendor, deviceNo) else null
            }.getOrNull() ?: QrPayload.Unsupported(raw, "JSON 中缺少设备编号")
        }

        if (raw.contains("://") || raw.startsWith("www.")) {
            val url = if (raw.startsWith("www.")) "https://$raw" else raw
            return QrPayload.WebLink(raw, url)
        }

        return QrPayload.Unsupported(raw, "无法识别的二维码")
    }

    /**
     * Official branch. Returns null when the payload does not match an official sticker so the
     * community fallbacks can run.
     */
    private fun parseOfficial(raw: String): QrPayload? {
        val queryIndex = raw.indexOf('?')
        val query = if (queryIndex >= 0) raw.substring(queryIndex + 1) else raw
        val pairs = query.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) null else pair.substring(0, eq).trim() to pair.substring(eq + 1)
        }.toMap()

        OFFICIAL_FIELDS.firstNotNullOfOrNull { field ->
            pairs[field]?.takeIf { it.isNotBlank() }?.let { QrPayload.OfficialScan(raw, field, it) }
        }?.let { return it }

        pairs["qeykid"]?.let { value ->
            reversePairBlocks(value)?.let { return QrPayload.CardNumber(raw, it) }
        }

        // Bare digit strings are treated as card numbers, exactly like the official scanner.
        if (raw.all { it.isDigit() }) {
            reversePairBlocks(raw)?.let { return QrPayload.CardNumber(raw, it) }
        }
        return null
    }

    /**
     * Official de-obfuscation: the printed card number is the input with every 2-character
     * block reversed. `12345678` → `78563412`. Requires an even length of at least 8.
     */
    fun reversePairBlocks(value: String): String? {
        if (value.length < MIN_CARD_LENGTH || value.length % 2 != 0) return null
        if (!value.all { it.isLetterOrDigit() }) return null
        return value.chunked(2).reversed().joinToString("")
    }
}

/** States of the scan screen; pure data so the reducer can be unit tested. */
sealed interface QrScanState {
    data object Idle : QrScanState
    data object Scanning : QrScanState
    data class Resolving(val payload: QrPayload) : QrScanState
    data class Resolved(val deviceKey: String) : QrScanState
    data class Rejected(val reason: String) : QrScanState
    data class Failed(val message: String, val retryable: Boolean) : QrScanState
}

sealed interface QrScanEvent {
    data object Start : QrScanEvent
    data class FrameDetected(val raw: String) : QrScanEvent
    data class Resolved(val deviceKey: String) : QrScanEvent
    data class ResolveFailed(val message: String, val retryable: Boolean) : QrScanEvent
    data object Reset : QrScanEvent
}

/**
 * Deterministic scan state machine. Duplicate camera frames are ignored while a code is being
 * resolved, which stops one physical sticker from firing several `goods/scan/v2` calls.
 */
object QrScanReducer {
    fun reduce(state: QrScanState, event: QrScanEvent): QrScanState = when (event) {
        QrScanEvent.Start -> if (state is QrScanState.Scanning) state else QrScanState.Scanning
        QrScanEvent.Reset -> QrScanState.Idle
        is QrScanEvent.FrameDetected -> when (state) {
            QrScanState.Idle, QrScanState.Scanning -> when (val payload = QrPayloadParser.parse(event.raw)) {
                is QrPayload.Unsupported -> QrScanState.Rejected(payload.reason)
                else -> QrScanState.Resolving(payload)
            }
            else -> state
        }
        is QrScanEvent.Resolved -> QrScanState.Resolved(event.deviceKey)
        is QrScanEvent.ResolveFailed -> QrScanState.Failed(event.message, event.retryable)
    }

    fun canRescan(state: QrScanState): Boolean =
        state is QrScanState.Rejected || state is QrScanState.Failed || state is QrScanState.Resolved
}
