package com.mln.tongji_canvas.ui.qr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

internal sealed interface ScannerStartupStatus {
    data object Loading : ScannerStartupStatus
    data object Ready : ScannerStartupStatus
    data class Failed(val message: String) : ScannerStartupStatus
}

internal data class ScannerStartupState(
    val engine: ScannerStartupStatus = ScannerStartupStatus.Loading,
    val camera: ScannerStartupStatus = ScannerStartupStatus.Loading
) {
    val status: ScannerStartupStatus
        get() = when {
            camera is ScannerStartupStatus.Failed -> camera
            engine is ScannerStartupStatus.Failed -> engine
            camera == ScannerStartupStatus.Ready && engine == ScannerStartupStatus.Ready ->
                ScannerStartupStatus.Ready
            else -> ScannerStartupStatus.Loading
        }
}

internal data class ScannerFrameCrop(val left: Int, val top: Int, val width: Int, val height: Int) {
    fun zoomed(ratio: Float): ScannerFrameCrop {
        val zoomedWidth = (width / ratio).roundToInt().coerceAtLeast(1)
        val zoomedHeight = (height / ratio).roundToInt().coerceAtLeast(1)
        return ScannerFrameCrop(
            left = left + (width - zoomedWidth) / 2,
            top = top + (height - zoomedHeight) / 2,
            width = zoomedWidth,
            height = zoomedHeight
        )
    }
}

internal fun unscaledPreviewCoordinate(position: Float, length: Int, zoomRatio: Float): Float {
    val center = length * 0.5f
    return center + (position - center) / zoomRatio
}

class QrScannerController(
    private val onDetected: (String) -> Unit
) {
    var lastResult: String? by mutableStateOf(null)
        private set
    var isPaused: Boolean by mutableStateOf(false)
        private set
    var errorMessage: String? by mutableStateOf(null)
        private set

    fun handleDetected(result: String): Boolean {
        if (isPaused) return false
        isPaused = true
        lastResult = result
        onDetected(result)
        return true
    }

    fun simulate(result: String) {
        resume()
        handleDetected(result)
    }

    fun reportError(message: String?) {
        errorMessage = message
    }

    fun resume() {
        isPaused = false
    }

    fun pause() {
        isPaused = true
    }
}

@Composable
fun rememberQrScannerController(
    onDetected: (String) -> Unit
): QrScannerController {
    val latestOnDetected by rememberUpdatedState(onDetected)
    return remember {
        QrScannerController { value -> latestOnDetected(value) }
    }
}

