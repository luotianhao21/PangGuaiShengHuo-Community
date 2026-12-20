package io.github.luotianhao21.pangguai.community.core.money

/**
 * Monetary amount stored as integer fen (1/100 CNY). Floating point is never used for
 * money anywhere in the app: every aggregate, comparison and persistence hop is a [Long].
 */
@JvmInline
value class Money(val cents: Long) : Comparable<Money> {

    val isZero: Boolean get() = cents == 0L
    val isNegative: Boolean get() = cents < 0L

    operator fun plus(other: Money): Money = Money(cents + other.cents)
    operator fun minus(other: Money): Money = Money(cents - other.cents)
    operator fun times(factor: Int): Money = Money(cents * factor)
    operator fun unaryMinus(): Money = Money(-cents)

    override fun compareTo(other: Money): Int = cents.compareTo(other.cents)

    /**
     * Renders `1234` as `"12.34"`. Digit-string based so even [Long.MIN_VALUE] formats
     * without overflow, and no locale-dependent separators leak into persistence or sync.
     */
    fun formatCny(): String {
        val text = cents.toString()
        val negative = text.startsWith('-')
        val digits = if (negative) text.substring(1) else text
        val padded = digits.padStart(3, '0')
        val yuan = padded.substring(0, padded.length - 2)
        val fen = padded.substring(padded.length - 2)
        return buildString {
            if (negative) append('-')
            append(yuan)
            append('.')
            append(fen)
        }
    }

    override fun toString(): String = formatCny()

    companion object {
        val ZERO: Money = Money(0)

        /** Parses user input such as `"12"`, `"12.3"`, `" 12.30 "`, `"-4.05"`. */
        fun parseYuan(raw: String?): Money? {
            if (raw == null) return null
            val trimmed = raw.trim().replace(",", "")
            if (trimmed.isEmpty()) return null
            val negative = trimmed.startsWith('-')
            val body = if (negative) trimmed.substring(1) else trimmed
            if (body.isEmpty()) return null
            val parts = body.split('.')
            if (parts.size > 2) return null
            val yuanPart = parts[0]
            if (yuanPart.isEmpty() || !yuanPart.all { it.isDigit() }) return null
            val fenPart = if (parts.size == 2) parts[1] else ""
            if (fenPart.length > 2 || !fenPart.all { it.isDigit() }) return null
            val paddedFen = fenPart.padEnd(2, '0')
            val yuanValue = yuanPart.toLongOrNull() ?: return null
            if (yuanValue > Long.MAX_VALUE / 100) return null
            val total = yuanValue * 100 + paddedFen.toLong()
            return Money(if (negative) -total else total)
        }
    }
}

/** Sums a stream of amounts without boxed accumulators. */
fun Iterable<Money>.sumMoney(): Money = Money(sumOf { it.cents })
