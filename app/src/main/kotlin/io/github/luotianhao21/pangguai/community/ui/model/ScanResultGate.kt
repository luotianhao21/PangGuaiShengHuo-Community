package io.github.luotianhao21.pangguai.community.ui.model

/**
 * Admission for camera/album decode results. While one camera frame is being resolved further
 * frames are dropped. An album result is different: the picker is launched in [ScanPhase.Analyzing]
 * with `albumBusy=true`, so that single result is the one the UI is waiting for.
 */
object ScanResultGate {
    fun accepts(phase: ScanPhase, albumBusy: Boolean): Boolean =
        phase != ScanPhase.Analyzing || albumBusy

    /** A failed camera never leaves an album pick behind in `Analyzing`. */
    fun phaseAfterUnavailable(phase: ScanPhase, albumBusy: Boolean): ScanPhase = when {
        phase == ScanPhase.Analyzing && albumBusy -> ScanPhase.NoResult
        phase == ScanPhase.Scanning -> ScanPhase.PermissionDenied
        else -> phase
    }
}
