package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.app.canToggleTorch
import io.github.luotianhao21.pangguai.community.data.local.secure.maskPhone
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentPhase
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentPolicy
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentState
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentStateMachine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regressions from the code-audit final report (masking, expiry, no-camera torch). */
class SafetyRegressionTest {

    @Test
    fun `phone masking never leaves a short number unmasked`() {
        assertEquals("138****8000", maskPhone("13800138000"))
        // With a country code the first three digits are the code, not the operator prefix.
        assertEquals("861****8000", maskPhone("+86 138 0013 8000"))
        // 7 digits: keep two on each side, mask the middle (the old code inserted instead).
        assertEquals("12***67", maskPhone("1234567"))
        assertEquals("12***56", maskPhone("123456"))
        assertEquals("12***45", maskPhone("12345"))
        assertNull(maskPhone("1234"))
        assertNull(maskPhone(null))
        assertNull(maskPhone("no digits here"))
    }

    @Test
    fun `verifying payments expire instead of hanging forever`() {
        val policy = PaymentPolicy(awaitingUserTimeoutMillis = 60_000L)
        val verifying = PaymentState(
            phase = PaymentPhase.VERIFYING,
            orderNo = "o1",
            updatedAtMillis = 1_000L,
        )
        assertTrue(PaymentStateMachine.isExpired(verifying, nowMillis = 62_000L, policy = policy))
        assertFalse(PaymentStateMachine.isExpired(verifying, nowMillis = 30_000L, policy = policy))
        val succeeded = verifying.copy(phase = PaymentPhase.SUCCEEDED)
        assertFalse(PaymentStateMachine.isExpired(succeeded, nowMillis = 999_000L, policy = policy))
    }

    @Test
    fun `torch is only toggled on a bound camera that has one`() {
        assertTrue(canToggleTorch(bound = true, hasTorch = true))
        assertFalse(canToggleTorch(bound = true, hasTorch = false))
        assertFalse(canToggleTorch(bound = false, hasTorch = true))
        assertFalse(canToggleTorch(bound = false, hasTorch = false))
    }
}
