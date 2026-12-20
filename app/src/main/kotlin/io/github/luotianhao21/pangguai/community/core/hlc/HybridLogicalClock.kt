package io.github.luotianhao21.pangguai.community.core.hlc

import io.github.luotianhao21.pangguai.community.core.time.TimeProvider

/**
 * Hybrid logical clock timestamp: a physical component (wall clock, milliseconds since
 * the epoch), a logical counter that keeps causality inside the same millisecond, and the
 * device id used as the final, deterministic tie-breaker.
 *
 * Ordering is total: `(physicalMillis, logical, deviceId)`. Two devices that produce a
 * timestamp in the same millisecond therefore still have a stable, agreed order, which is
 * what makes last-writer-wins conflict resolution convergent across the whole fleet.
 */
data class HlcTimestamp(
    val physicalMillis: Long,
    val logical: Int,
    val deviceId: String,
) : Comparable<HlcTimestamp> {

    override fun compareTo(other: HlcTimestamp): Int {
        val byPhysical = physicalMillis.compareTo(other.physicalMillis)
        if (byPhysical != 0) return byPhysical
        val byLogical = logical.compareTo(other.logical)
        if (byLogical != 0) return byLogical
        return deviceId.compareTo(other.deviceId)
    }

    /** Wire form `physical:logical:deviceId`. Device ids never contain a colon. */
    fun encode(): String = "$physicalMillis:$logical:$deviceId"

    companion object {
        val MIN: HlcTimestamp = HlcTimestamp(Long.MIN_VALUE, 0, "")

        fun decode(value: String?): HlcTimestamp? {
            if (value.isNullOrBlank()) return null
            val parts = value.split(':', limit = 3)
            if (parts.size != 3) return null
            val physical = parts[0].toLongOrNull() ?: return null
            val logical = parts[1].toIntOrNull() ?: return null
            if (physical < 0 || logical < 0) return null
            return HlcTimestamp(physical, logical, parts[2])
        }
    }
}

/**
 * Kulkarni-style HLC. [tick] produces a locally generated timestamp, [observe] merges a
 * remote one (used on receive, and when adopting server-returned timestamps).
 *
 * Thread-safe: the clock is shared between the UI, the sync worker and the repository.
 */
class HybridLogicalClock(
    private val deviceId: String,
    private val time: TimeProvider,
    initial: HlcTimestamp? = null,
) {
    private val lock = Any()
    private var last: HlcTimestamp? = initial
    private var offsetMillis: Long = 0L

    /** Wall clock currently used by the clock (local time plus any server correction). */
    fun currentWall(): Long = time.nowMillis() + offsetMillis

    fun tick(): HlcTimestamp = synchronized(lock) {
        val wall = time.nowMillis() + offsetMillis
        val previous = last
        val next = when {
            previous == null -> HlcTimestamp(wall, 0, deviceId)
            wall > previous.physicalMillis -> HlcTimestamp(wall, 0, deviceId)
            else -> HlcTimestamp(previous.physicalMillis, previous.logical + 1, deviceId)
        }
        last = next
        next
    }

    /**
     * Merges a remote timestamp and returns the local timestamp that follows it, so the
     * local clock stays strictly greater than anything already observed.
     */
    fun observe(remote: HlcTimestamp): HlcTimestamp = synchronized(lock) {
        val wall = time.nowMillis() + offsetMillis
        val previous = last
        val maxPhysical = maxOf(wall, previous?.physicalMillis ?: Long.MIN_VALUE, remote.physicalMillis)
        val logical = when {
            previous != null && maxPhysical == previous.physicalMillis && maxPhysical == remote.physicalMillis ->
                maxOf(previous.logical, remote.logical) + 1
            previous != null && maxPhysical == previous.physicalMillis -> previous.logical + 1
            maxPhysical == remote.physicalMillis -> remote.logical + 1
            else -> 0
        }
        val next = HlcTimestamp(maxPhysical, logical, deviceId)
        last = next
        next
    }

    fun snapshot(): HlcTimestamp? = synchronized(lock) { last }

    /**
     * Applies a one-off server-time correction for `422 clock_skew`. The offset is clamped to the
     * server's own allowance (so a bogus response cannot move the clock arbitrarily), and the last
     * emitted timestamp is lifted to at least the server time so the next push is accepted.
     *
     * @return the applied offset in milliseconds (positive = local clock was behind).
     */
    fun applyServerTime(serverTimeMs: Long, maxFutureOffsetMs: Long): Long = synchronized(lock) {
        val nowLocal = time.nowMillis()
        val bound = maxFutureOffsetMs.coerceIn(MIN_CORRECTION_BOUND_MS, MAX_CORRECTION_BOUND_MS)
        val applied = (serverTimeMs - nowLocal).coerceIn(-bound, bound)
        offsetMillis = applied
        val floor = maxOf(serverTimeMs, last?.physicalMillis ?: Long.MIN_VALUE)
        if ((last?.physicalMillis ?: Long.MIN_VALUE) < floor) {
            last = HlcTimestamp(floor, 0, deviceId)
        }
        applied
    }

    private companion object {
        const val MIN_CORRECTION_BOUND_MS = 60_000L
        const val MAX_CORRECTION_BOUND_MS = 7L * 24 * 60 * 60 * 1000
    }
}
