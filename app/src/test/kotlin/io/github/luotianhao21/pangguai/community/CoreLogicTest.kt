package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp
import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.id.AccountKeys
import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.core.money.sumMoney
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.remark.DeviceNaming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure logic: HLC ordering, money arithmetic, remark precedence, classification. */
class CoreLogicTest {

    private class FakeTime(var now: Long) : TimeProvider {
        override fun nowMillis(): Long = now
    }

    // ---- HLC -----------------------------------------------------------------------------

    @Test
    fun `hlc is strictly increasing within the same millisecond`() {
        val time = FakeTime(1_000L)
        val clock = HybridLogicalClock("device-a", time)
        val first = clock.tick()
        val second = clock.tick()
        assertEquals(1_000L, first.physicalMillis)
        assertEquals(1_000L, second.physicalMillis)
        assertEquals(0, first.logical)
        assertEquals(1, second.logical)
        assertTrue(second > first)
    }

    @Test
    fun `hlc adopts the wall clock when it advances`() {
        val time = FakeTime(1_000L)
        val clock = HybridLogicalClock("device-a", time)
        clock.tick()
        time.now = 5_000L
        val next = clock.tick()
        assertEquals(5_000L, next.physicalMillis)
        assertEquals(0, next.logical)
    }

    @Test
    fun `observe keeps the local clock ahead of the remote one`() {
        val time = FakeTime(1_000L)
        val clock = HybridLogicalClock("device-a", time)
        val remote = HlcTimestamp(1_000L, 7, "device-b")
        val merged = clock.observe(remote)
        assertTrue(merged > remote, "merged=$merged remote=$remote")
        assertEquals(8, merged.logical)
    }

    @Test
    fun `device id breaks ties deterministically`() {
        val a = HlcTimestamp(1_000L, 0, "device-a")
        val b = HlcTimestamp(1_000L, 0, "device-b")
        assertTrue(a < b)
        assertEquals(-1, a.compareTo(b))
        assertEquals(1, b.compareTo(a))
    }

    @Test
    fun `hlc wire format round trips`() {
        val stamp = HlcTimestamp(1_766_232_000_000L, 3, "android-7f3c1a2b")
        val decoded = HlcTimestamp.decode(stamp.encode())
        assertEquals(stamp, decoded)
        assertNull(HlcTimestamp.decode("nonsense"))
        assertNull(HlcTimestamp.decode("1:2"))
    }

    // ---- money ---------------------------------------------------------------------------

    @Test
    fun `money formats and parses fen without floating point`() {
        assertEquals("12.34", Money(1234).formatCny())
        assertEquals("0.05", Money(5).formatCny())
        assertEquals("-0.05", Money(-5).formatCny())
        assertEquals("0.00", Money.ZERO.formatCny())
        assertEquals(Money(1230), Money.parseYuan("12.3"))
        assertEquals(Money(1230), Money.parseYuan(" 12.30 "))
        assertEquals(Money(-405), Money.parseYuan("-4.05"))
        assertNull(Money.parseYuan("12.345"))
        assertNull(Money.parseYuan("12.3.4"))
        assertNull(Money.parseYuan("abc"))
        assertNull(Money.parseYuan(""))
    }

    @Test
    fun `money sums without precision loss`() {
        val total = listOf(Money(10), Money(20), Money(5)).sumMoney()
        assertEquals(Money(35), total)
        assertEquals(Money(10), Money(30) - Money(20))
    }

    // ---- remark precedence ---------------------------------------------------------------

    @Test
    fun `remark wins over original name but original stays available`() {
        assertEquals("楼下洗衣机", DeviceNaming.displayName("3号洗烘机", "楼下洗衣机"))
        assertEquals("3号洗烘机", DeviceNaming.displayName("3号洗烘机", "   "))
        assertEquals("3号洗烘机", DeviceNaming.originalNameLabel("3号洗烘机", "楼下"))
        assertNull(DeviceNaming.originalNameLabel("3号洗烘机", null))
    }

    @Test
    fun `remark is normalised and truncated by code point`() {
        assertEquals("楼下 洗衣机", DeviceNaming.normalizeRemark("  楼下   洗衣机 "))
        val emoji = "🐱".repeat(40)
        val truncated = DeviceNaming.normalizeRemark(emoji)
        assertEquals(DeviceNaming.MAX_REMARK_LENGTH, truncated.codePointCount(0, truncated.length))
        assertTrue(truncated.codePoints().allMatch { it == 0x1F431 }, "truncation must not split surrogate pairs")
    }

    // ---- classification ------------------------------------------------------------------

    @Test
    fun `official category codes map to the four families`() {
        assertEquals(DeviceType.WASH_DRY, DeviceType.fromToken("washer"))
        assertEquals(DeviceType.WATER, DeviceType.fromToken("water"))
        assertEquals(DeviceType.SHOWER, DeviceType.fromToken("shower"))
        assertEquals(DeviceType.DRYER, DeviceType.fromToken("hairdryer"))
        assertEquals(DeviceType.WASH_DRY, DeviceType.fromToken("烘干机"))
        assertEquals(DeviceType.UNKNOWN, DeviceType.fromToken("spaceship"))
        assertEquals(DeviceType.UNKNOWN, DeviceType.fromToken(null))
    }

    @Test
    fun `device error codes map to the six states`() {
        assertEquals(DeviceState.IDLE, DeviceState.fromDeviceErrorCode(""))
        assertEquals(DeviceState.BUSY, DeviceState.fromDeviceErrorCode("2"))
        assertEquals(DeviceState.RESERVED, DeviceState.fromDeviceErrorCode("7"))
        assertEquals(DeviceState.OFFLINE, DeviceState.fromDeviceErrorCode("4204"))
        assertEquals(DeviceState.MAINTENANCE, DeviceState.fromDeviceErrorCode("4107"))
        assertEquals(DeviceState.MAINTENANCE, DeviceState.fromDeviceErrorCode("4111"))
        assertEquals(DeviceState.MAINTENANCE, DeviceState.fromDeviceErrorCode("4000"))
        assertEquals(DeviceState.MAINTENANCE, DeviceState.fromDeviceErrorCode("5023"))
        assertEquals(DeviceState.UNKNOWN, DeviceState.fromDeviceErrorCode("-100"))
        assertNull(DeviceState.fromDeviceErrorCode("9999"))
        assertEquals(DeviceState.BUSY, DeviceState.fromSession(status = null, workStatus = 2))
        assertEquals(DeviceState.IDLE, DeviceState.fromSession(status = 3, workStatus = null))
        assertEquals(DeviceState.MAINTENANCE, DeviceState.fromSession(status = 6, workStatus = null))
    }

    @Test
    fun `account keys are stable and do not leak the account id`() {
        val first = AccountKeys.of("upstream-uid-1")
        val second = AccountKeys.of("upstream-uid-1")
        assertEquals(first, second)
        assertEquals(32, first.length)
        assertFalse(first.contains("upstream"))
        assertFalse(first == AccountKeys.of("upstream-uid-2"))
    }
}
