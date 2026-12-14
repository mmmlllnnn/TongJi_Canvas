package com.mln.tongji_canvas.ui.qr

import org.junit.Assert.assertEquals
import org.junit.Test

class ScannerZoomTest {
    @Test
    fun softwareZoomCropsAroundTheCenterOfTheVisibleRegion() {
        val visibleRegion = ScannerFrameCrop(left = 0, top = 72, width = 1280, height = 576)
        assertEquals(
            ScannerFrameCrop(left = 320, top = 216, width = 640, height = 288),
            visibleRegion.zoomed(2f)
        )
    }

    @Test
    fun softwareZoomMapsTapCoordinatesBackIntoTheUnscaledPreview() {
        assertEquals(270f, unscaledPreviewCoordinate(position = 0f, length = 1080, zoomRatio = 2f))
        assertEquals(810f, unscaledPreviewCoordinate(position = 1080f, length = 1080, zoomRatio = 2f))
    }
}
