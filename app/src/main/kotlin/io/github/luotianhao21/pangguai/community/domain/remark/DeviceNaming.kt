package io.github.luotianhao21.pangguai.community.domain.remark

/**
 * Remark / original-name precedence.
 *
 * Product rule: once a remark is set it becomes the device name everywhere, but the
 * original name is never destroyed — the remark sheet shows it read-only.
 */
object DeviceNaming {
    const val MAX_REMARK_LENGTH = 24

    /**
     * Normalises a user-provided remark: trims, collapses inner whitespace, removes control
     * characters and truncates by code point (so an emoji is never cut in half).
     */
    fun normalizeRemark(raw: String?): String {
        if (raw == null) return ""
        val stripped = raw.filterNot { it.isISOControl() && it != '\n' }.replace('\n', ' ')
        val collapsed = stripped.trim().replace(Regex("\\s{2,}"), " ")
        if (collapsed.codePointCount(0, collapsed.length) <= MAX_REMARK_LENGTH) return collapsed
        val end = collapsed.offsetByCodePoints(0, MAX_REMARK_LENGTH)
        return collapsed.substring(0, end).trim()
    }

    /** Name shown on cards: remark when present, otherwise the machine's original name. */
    fun displayName(originalName: String, remark: String?): String {
        val normalized = normalizeRemark(remark)
        return normalized.ifBlank { originalName.ifBlank { "未命名设备" } }
    }

    /** True when the remark is actually overriding the original name. */
    fun hasRemark(remark: String?): Boolean = normalizeRemark(remark).isNotBlank()

    /**
     * The read-only original name shown inside the remark editor. Null when there is nothing
     * extra to show (no remark), which keeps the UI honest about ordering.
     */
    fun originalNameLabel(originalName: String, remark: String?): String? =
        if (hasRemark(remark)) originalName.ifBlank { null } else null
}
