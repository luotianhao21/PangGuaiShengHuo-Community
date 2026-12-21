package io.github.luotianhao21.pangguai.community

import com.alipay.sdk.app.OpenAuthTask
import io.github.luotianhao21.pangguai.community.app.alipay.AlipaySdkResult
import io.github.luotianhao21.pangguai.community.app.alipay.AlipaySignResult
import io.github.luotianhao21.pangguai.community.app.alipay.FakeAlipayBridge
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.update.UpdateVerifier
import io.github.luotianhao21.pangguai.community.domain.payment.AlipayFollowUp
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentHandoffPolicy
import io.github.luotianhao21.pangguai.community.domain.payment.VerifiedOrderAction
import io.github.luotianhao21.pangguai.community.domain.device.MachineReceipt
import io.github.luotianhao21.pangguai.community.domain.device.WaterUnlockDefaults
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Alipay hand-off semantics and the APK verification rules. */
class AlipayAndUpdateTest {

    // ---- Alipay ---------------------------------------------------------------------------

    @Test
    fun `sdk result status is only a client hint`() {
        val success = AlipaySdkResult("9000", "raw", "处理成功")
        assertTrue(success.clientReportedSuccess)
        assertTrue(!AlipaySdkResult("6001", null, "用户取消").clientReportedSuccess)
        assertTrue(AlipaySdkResult("6001", null, "用户取消").clientCancelled)
        assertTrue(!AlipaySdkResult(null, null, null).clientReportedSuccess)
    }

    @Test
    fun `fake bridge records the hand-off payload and returns the configured outcome`() = runBlocking {
        val bridge = FakeAlipayBridge(
            nextPay = Outcome.success(AlipaySdkResult("9000", "ok", "成功")),
            nextSign = Outcome.success(AlipaySignResult(OpenAuthTask.OK, "signed", "ok")),
        )
        val paid = bridge.pay("alipay_sdk=orderInfo")
        assertIs<Outcome.Success<AlipaySdkResult>>(paid)
        assertEquals(listOf("alipay_sdk=orderInfo"), bridge.payCalls)

        val signed = bridge.signDeduct("app_id=1&sign=abc")
        assertIs<Outcome.Success<AlipaySignResult>>(signed)
        assertTrue(signed.value.succeeded)
        assertEquals(listOf("app_id=1&sign=abc"), bridge.signCalls)
    }

    @Test
    fun `signing result outside OK is not treated as signed`() {
        assertTrue(AlipaySignResult(OpenAuthTask.OK, null, null).succeeded)
        assertTrue(!AlipaySignResult(OpenAuthTask.SYS_ERR, null, "系统错误").succeeded)
        assertTrue(!AlipaySignResult(OpenAuthTask.NOT_INSTALLED, null, null).succeeded)
    }

    @Test
    fun `sdk success hint still requires authoritative server verification`() {
        assertEquals(AlipayFollowUp.VerifyWithServer, PaymentHandoffPolicy.afterSdkResult("9000"))
        assertEquals(AlipayFollowUp.VerifyWithServer, PaymentHandoffPolicy.afterSdkResult(" 9000 "))
        assertEquals(
            VerifiedOrderAction.ConfirmPaidAndStartDevice,
            PaymentHandoffPolicy.afterVerifiedOrder(paid = true),
        )
        assertEquals(
            VerifiedOrderAction.AwaitFurtherConfirmation,
            PaymentHandoffPolicy.afterVerifiedOrder(paid = false),
        )
    }

    @Test
    fun `explicit cancellation and rejection are not reported as confirmed or pending`() {
        assertEquals(AlipayFollowUp.Cancelled, PaymentHandoffPolicy.afterSdkResult("6001"))
        for (code in listOf("4000", "4001", "5000")) {
            assertEquals(AlipayFollowUp.Rejected, PaymentHandoffPolicy.afterSdkResult(code), code)
        }
    }

    @Test
    fun `processing network and unknown statuses remain uncertain and can only be resolved by the server`() {
        for (code in listOf("8000", "6000", "6004", "6002", "9999", "", null)) {
            assertEquals(AlipayFollowUp.Uncertain, PaymentHandoffPolicy.afterSdkResult(code), code.orEmpty())
        }
    }

    @Test
    fun `device command receipt is acknowledged only by OK ignoring case or code 05`() {
        assertTrue(MachineReceipt("ok", null).acknowledged)
        assertTrue(MachineReceipt("OK", "anything").acknowledged)
        assertTrue(MachineReceipt("OPENING", "05").acknowledged)
        assertTrue(!MachineReceipt("WAIT", "00").acknowledged)
        assertTrue(!MachineReceipt(null, null).acknowledged)
    }

    @Test
    fun `water unlock defaults mirror the official empty-promotion list and unchecked switch`() {
        assertEquals(
            """[{"promotionId":"0","promotionType":"-6","assetId":"0","oldPromotionId":"","orgId":"0"},""" +
                """{"promotionId":"0","promotionType":"-7","assetId":"0","oldPromotionId":"","orgId":"0"},""" +
                """{"promotionId":"0","promotionType":"-8","assetId":"0","oldPromotionId":"0","orgId":"0"}]""",
            WaterUnlockDefaults.promotionsJson,
        )
    }

    // ---- update verification ---------------------------------------------------------------

    @Test
    fun `artifact size and digest must both match`() {
        val sha = UpdateVerifier.sha256("hello".toByteArray())
        assertIs<Outcome.Success<Unit>>(UpdateVerifier.verifyArtifact(5, sha, 5, sha.uppercase()))
        assertIs<Outcome.Failure>(UpdateVerifier.verifyArtifact(4, sha, 5, sha))
        assertIs<Outcome.Failure>(UpdateVerifier.verifyArtifact(5, "deadbeef", 5, sha))
        assertIs<Outcome.Failure>(UpdateVerifier.verifyArtifact(5, sha, 5, ""))
        assertIs<Outcome.Failure>(UpdateVerifier.verifyArtifact(5, sha, 0, sha))
    }

    @Test
    fun `sha256 matches the known vector`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            UpdateVerifier.sha256(ByteArray(0)),
        )
    }

    @Test
    fun `package identity rejects wrong package, downgrade and foreign signer`() {
        val installed = setOf("cert-a")
        assertIs<Outcome.Success<Unit>>(
            UpdateVerifier.verifyPackageIdentity(
                installedPackageName = "io.github.pangguai.community",
                installedVersionCode = 1,
                installedSignerSha256 = installed,
                archivePackageName = "io.github.pangguai.community",
                archiveVersionCode = 2,
                archiveSignerSha256 = setOf("cert-a"),
            ),
        )
        assertIs<Outcome.Failure>(
            UpdateVerifier.verifyPackageIdentity(
                installedPackageName = "io.github.pangguai.community",
                installedVersionCode = 1,
                installedSignerSha256 = installed,
                archivePackageName = "com.evil.clone",
                archiveVersionCode = 2,
                archiveSignerSha256 = setOf("cert-a"),
            ),
        )
        assertIs<Outcome.Failure>(
            UpdateVerifier.verifyPackageIdentity(
                installedPackageName = "io.github.pangguai.community",
                installedVersionCode = 5,
                installedSignerSha256 = installed,
                archivePackageName = "io.github.pangguai.community",
                archiveVersionCode = 4,
                archiveSignerSha256 = setOf("cert-a"),
            ),
        )
        assertIs<Outcome.Failure>(
            UpdateVerifier.verifyPackageIdentity(
                installedPackageName = "io.github.pangguai.community",
                installedVersionCode = 1,
                installedSignerSha256 = installed,
                archivePackageName = "io.github.pangguai.community",
                archiveVersionCode = 2,
                archiveSignerSha256 = setOf("cert-b"),
            ),
        )
        assertIs<Outcome.Failure>(
            UpdateVerifier.verifyPackageIdentity(
                installedPackageName = "io.github.pangguai.community",
                installedVersionCode = 1,
                installedSignerSha256 = installed,
                archivePackageName = null,
                archiveVersionCode = 2,
                archiveSignerSha256 = setOf("cert-a"),
            ),
        )
    }
}
