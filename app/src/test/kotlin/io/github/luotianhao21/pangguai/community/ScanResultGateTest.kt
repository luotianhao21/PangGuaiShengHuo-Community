package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import io.github.luotianhao21.pangguai.community.ui.model.ScanResultGate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScanResultGateTest {
    @Test
    fun `album result is accepted even though picker set phase to Analyzing`() {
        assertTrue(ScanResultGate.accepts(ScanPhase.Analyzing, albumBusy = true))
    }

    @Test
    fun `subsequent camera frames are dropped while a result is being resolved`() {
        assertFalse(ScanResultGate.accepts(ScanPhase.Analyzing, albumBusy = false))
    }

    @Test
    fun `first live frame is accepted outside Analyzing`() {
        for (phase in listOf(ScanPhase.Scanning, ScanPhase.PermissionDenied, ScanPhase.NoResult)) {
            assertTrue(ScanResultGate.accepts(phase, albumBusy = false), phase.name)
        }
    }

    @Test
    fun `failed album decode leaves Analyzing instead of remaining busy forever`() {
        assertEquals(
            ScanPhase.NoResult,
            ScanResultGate.phaseAfterUnavailable(ScanPhase.Analyzing, albumBusy = true),
        )
    }

    @Test
    fun `camera init failure keeps its permission denied presentation`() {
        assertEquals(
            ScanPhase.PermissionDenied,
            ScanResultGate.phaseAfterUnavailable(ScanPhase.Scanning, albumBusy = false),
        )
        assertEquals(
            ScanPhase.PermissionDenied,
            ScanResultGate.phaseAfterUnavailable(ScanPhase.PermissionDenied, albumBusy = false),
        )
    }
}
