package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.home.Folder
import io.github.luotianhao21.pangguai.community.domain.home.HomeEntryKind
import io.github.luotianhao21.pangguai.community.domain.home.HomeLayout
import io.github.luotianhao21.pangguai.community.domain.home.Placement
import io.github.luotianhao21.pangguai.community.domain.payment.AuthoritativeOrder
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentEvent
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentPhase
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentPolicy
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentResult
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentState
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentStateMachine
import io.github.luotianhao21.pangguai.community.domain.payment.UnavailableReason
import io.github.luotianhao21.pangguai.community.domain.qr.QrPayload
import io.github.luotianhao21.pangguai.community.domain.qr.QrPayloadParser
import io.github.luotianhao21.pangguai.community.domain.qr.QrScanEvent
import io.github.luotianhao21.pangguai.community.domain.qr.QrScanReducer
import io.github.luotianhao21.pangguai.community.domain.qr.QrScanState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** QR parsing/scanning, home layout and payment state machine. */
class DomainRulesTest {

    private val now = 1_766_232_000_000L

    // ---- QR -------------------------------------------------------------------------------

    @Test
    fun `official device stickers expose the scan field`() {
        val payload = QrPayloadParser.parse("https://h5.qiekj.com/x?NQT=NQT_VALUE")
        assertIs<QrPayload.OfficialScan>(payload)
        assertEquals("NQT", payload.field)
        assertEquals("NQT_VALUE", payload.value)

        val imei = QrPayloadParser.parse("IMEI=ABC123")
        assertIs<QrPayload.OfficialScan>(imei)
        assertEquals("IMEI", imei.field)

        val sn = QrPayloadParser.parse("SN=SN-001")
        assertIs<QrPayload.OfficialScan>(sn)
        assertEquals("SN", sn.field)
    }

    @Test
    fun `card numbers reverse every pair block`() {
        assertEquals("78563412", QrPayloadParser.reversePairBlocks("12345678"))
        assertEquals(null, QrPayloadParser.reversePairBlocks("1234567"), "odd length is rejected")

        val payload = QrPayloadParser.parse("https://h5.qiekj.com/x?qeykid=12345678")
        assertIs<QrPayload.CardNumber>(payload)
        assertEquals("78563412", payload.value)

        val bare = QrPayloadParser.parse("12345678")
        assertIs<QrPayload.CardNumber>(bare)
        assertEquals("78563412", bare.value)
    }

    @Test
    fun `community device codes and json still parse`() {
        val pg = QrPayloadParser.parse("PG:pangguai:DEV-1")
        assertIs<QrPayload.Device>(pg)
        assertEquals("pangguai", pg.vendorCode)
        assertEquals("DEV-1", pg.deviceNo)

        val json = QrPayloadParser.parse("""{"deviceNo":"DEV-2","vendorCode":"v"}""")
        assertIs<QrPayload.Device>(json)
        assertEquals("DEV-2", json.deviceNo)

        assertIs<QrPayload.Unsupported>(QrPayloadParser.parse(""))
        assertIs<QrPayload.WebLink>(QrPayloadParser.parse("https://example.invalid/page"))
    }

    @Test
    fun `scan reducer ignores duplicate frames while resolving`() {
        var state = QrScanReducer.reduce(QrScanState.Idle, QrScanEvent.Start)
        assertEquals(QrScanState.Scanning, state)

        state = QrScanReducer.reduce(state, QrScanEvent.FrameDetected("SN=1"))
        assertIs<QrScanState.Resolving>(state)

        val duplicate = QrScanReducer.reduce(state, QrScanEvent.FrameDetected("SN=2"))
        assertEquals(state, duplicate, "a second frame must not restart resolution")

        state = QrScanReducer.reduce(state, QrScanEvent.Resolved("pangguai:1"))
        assertIs<QrScanState.Resolved>(state)
        assertTrue(QrScanReducer.canRescan(state))

        val rejected = QrScanReducer.reduce(QrScanState.Scanning, QrScanEvent.FrameDetected(""))
        assertIs<QrScanState.Rejected>(rejected)
    }

    // ---- home layout ------------------------------------------------------------------------

    private fun folder(id: String, rank: Double, deleted: Boolean = false) =
        Folder("acc", id, "文件夹$id", "star", rank, deleted)

    private fun placement(id: String, folderUuid: String?, rank: Double, deleted: Boolean = false) =
        Placement(
            accountKey = "acc",
            uuid = id,
            folderUuid = folderUuid,
            deviceKey = "vendor:$id",
            rawName = "设备$id",
            note = null,
            deviceTypeToken = DeviceType.WASH_DRY.token,
            sortRank = rank,
            lastSeenAt = null,
            deleted = deleted,
        )

    @Test
    fun `folders render before root devices and order is stable`() {
        val entries = HomeLayout.rootEntries(
            folders = listOf(folder("b", 2.0), folder("a", 1.0)),
            placements = listOf(placement("p2", null, 2.0), placement("p1", null, 1.0)),
        )
        assertEquals(listOf("a", "b", "p1", "p2"), entries.map { it.id })
        assertEquals(HomeEntryKind.FOLDER, entries.first().kind)
        assertEquals(HomeEntryKind.PLACEMENT, entries.last().kind)
    }

    @Test
    fun `placements of a deleted folder fall back to the root`() {
        val entries = HomeLayout.rootEntries(
            folders = listOf(folder("a", 1.0, deleted = true)),
            placements = listOf(placement("p1", "a", 1.0)),
        )
        assertEquals(listOf("p1"), entries.map { it.id })
        assertEquals(null, entries.first().placement?.folderUuid)
    }

    @Test
    fun `fractional ranks subdivide and signal when precision runs out`() {
        assertEquals(1.5, HomeLayout.rankBetween(1.0, 2.0))
        assertEquals(0.0, HomeLayout.rankBetween(null, 1.0))
        assertEquals(2.0, HomeLayout.rankBetween(1.0, null))
        val tiny = HomeLayout.rankBetween(1.0, 1.0 + 1e-12)
        assertEquals(null, tiny, "too small a gap must ask the caller to rebalance")
    }

    @Test
    fun `moving a placement appends it after its new siblings`() {
        val placements = listOf(placement("p1", null, 1.0), placement("p2", "f", 1.0))
        val moved = HomeLayout.movePlacement(placements, "p2", null)
        assertEquals(null, moved?.folderUuid)
        assertEquals(2.0, moved?.sortRank)
    }

    // ---- payment ----------------------------------------------------------------------------

    private val policy = PaymentPolicy(maxAttempts = 2)

    @Test
    fun `sdk success only moves to verifying until the server confirms`() {
        var state = PaymentState()
        state = PaymentStateMachine.reduce(
            state,
            PaymentEvent.RequestIssued(PaymentRequest.SignedOrderString("o1", "orderInfo")),
            now,
            policy,
        )
        assertEquals(PaymentPhase.AWAITING_USER, state.phase)

        state = PaymentStateMachine.reduce(
            state,
            PaymentEvent.Result(PaymentResult.Succeeded("o1")),
            now,
            policy,
        )
        assertEquals(PaymentPhase.VERIFYING, state.phase, "client callback is not proof of payment")

        state = PaymentStateMachine.reduce(
            state,
            PaymentEvent.Verified(AuthoritativeOrder("o1", paid = true, status = "paid", checkedAtMillis = now)),
            now,
            policy,
        )
        assertEquals(PaymentPhase.SUCCEEDED, state.phase)
        assertTrue(state.isTerminal)
    }

    @Test
    fun `unavailable request fails with the upstream reason`() {
        var state = PaymentState()
        state = PaymentStateMachine.reduce(
            state,
            PaymentEvent.RequestIssued(PaymentRequest.Unavailable("o2", UnavailableReason.NO_AGREEMENT)),
            now,
            policy,
        )
        assertEquals(PaymentPhase.FAILED, state.phase)
        assertEquals(UnavailableReason.NO_AGREEMENT.displayName, state.lastError)
    }

    @Test
    fun `late duplicate callbacks cannot resurrect a terminal payment`() {
        val succeeded = PaymentState(phase = PaymentPhase.SUCCEEDED, orderNo = "o3", attempts = 1, updatedAtMillis = now)
        val afterDuplicate = PaymentStateMachine.reduce(
            succeeded,
            PaymentEvent.Result(PaymentResult.Failed("o3", "6001", "cancelled")),
            now + 1_000,
            policy,
        )
        assertEquals(succeeded, afterDuplicate)
    }

    @Test
    fun `timeout while the user is in alipay verifies instead of failing`() {
        val awaiting = PaymentState(phase = PaymentPhase.AWAITING_USER, orderNo = "o4", updatedAtMillis = now)
        val afterTimeout = PaymentStateMachine.reduce(awaiting, PaymentEvent.Timeout, now + 1, policy)
        assertEquals(PaymentPhase.VERIFYING, afterTimeout.phase)
    }

    @Test
    fun `retry is bounded by the policy`() {
        val failed = PaymentState(phase = PaymentPhase.FAILED, orderNo = "o5", attempts = 2, updatedAtMillis = now)
        assertEquals(failed, PaymentStateMachine.reduce(failed, PaymentEvent.Retry, now, policy))
        val retryable = failed.copy(attempts = 1)
        assertEquals(PaymentPhase.PREPARING, PaymentStateMachine.reduce(retryable, PaymentEvent.Retry, now, policy).phase)
    }
}
