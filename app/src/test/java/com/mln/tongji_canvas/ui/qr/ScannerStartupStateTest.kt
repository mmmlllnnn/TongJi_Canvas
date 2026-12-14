package com.mln.tongji_canvas.ui.qr

import org.junit.Assert.assertEquals
import org.junit.Test

class ScannerStartupStateTest {
    @Test
    fun engineSuccessDoesNotHideCameraFailure() {
        val failure = ScannerStartupStatus.Failed("Camera binding failed")
        val state = ScannerStartupState(camera = failure)

        assertEquals(failure, state.status)
        assertEquals(failure, state.copy(engine = ScannerStartupStatus.Ready).status)
    }

    @Test
    fun cameraSuccessDoesNotHideEngineFailure() {
        val failure = ScannerStartupStatus.Failed("Engine initialization failed")
        val state = ScannerStartupState(engine = failure)

        assertEquals(failure, state.status)
        assertEquals(failure, state.copy(camera = ScannerStartupStatus.Ready).status)
    }

    @Test
    fun scannerIsReadyOnlyAfterBothComponentsInitialize() {
        val state = ScannerStartupState()
        val engineReady = state.copy(engine = ScannerStartupStatus.Ready)
        val cameraReady = state.copy(camera = ScannerStartupStatus.Ready)

        assertEquals(ScannerStartupStatus.Loading, state.status)
        assertEquals(ScannerStartupStatus.Loading, engineReady.status)
        assertEquals(ScannerStartupStatus.Loading, cameraReady.status)
        assertEquals(ScannerStartupStatus.Ready, engineReady.copy(camera = ScannerStartupStatus.Ready).status)
    }
}
