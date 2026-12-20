package io.github.luotianhao21.pangguai.community.core.time

/**
 * Injectable wall clock. Everything that needs "now" depends on this instead of
 * calling [System.currentTimeMillis] directly so the pure logic stays testable.
 */
fun interface TimeProvider {
    fun nowMillis(): Long

    companion object {
        /**
         * Wall clock. Named [Wall] rather than `System` on purpose: a companion property called
         * `System` shadows `java.lang.System` inside the companion and makes every
         * `System.currentTimeMillis()` call resolve to the property instead.
         */
        val Wall: TimeProvider = TimeProvider { java.lang.System.currentTimeMillis() }
    }
}

/** Monotonic source for cache TTL bookkeeping; unaffected by wall-clock jumps. */
fun interface ElapsedProvider {
    fun elapsedMillis(): Long
}
