package com.mln.tongji_canvas.ui

import android.Manifest
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import android.view.Surface as AndroidSurface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.PermissionStatus
import com.google.accompanist.permissions.rememberPermissionState
import com.mln.tongji_canvas.data.SignInClient
import com.mln.tongji_canvas.ui.qr.QrScannerController
import com.mln.tongji_canvas.ui.qr.ScannerFrameCrop
import com.mln.tongji_canvas.ui.qr.ScannerStartupState
import com.mln.tongji_canvas.ui.qr.ScannerStartupStatus
import com.mln.tongji_canvas.ui.qr.WeChatQrEngine
import com.mln.tongji_canvas.ui.qr.rememberQrScannerController
import com.mln.tongji_canvas.ui.qr.unscaledPreviewCoordinate
import com.mln.tongji_canvas.ui.theme.CanvasPalette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.opencv.core.CvException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun EnhancedScannerScreen(
    onDetected: (String) -> Unit
) {
    val permissionState = rememberPermissionState(Manifest.permission.CAMERA)
    val scannerController = rememberQrScannerController(onDetected)

    LaunchedEffect(permissionState.status) {
        if (permissionState.status !is PermissionStatus.Granted) {
            permissionState.launchPermissionRequest()
        }
    }

    if (permissionState.status !is PermissionStatus.Granted) {
        CameraPermissionRationale(
            onRequest = { permissionState.launchPermissionRequest() }
        )
        return
    }

    WeChatScannerContent(scannerController = scannerController)
}

@Composable
private fun WeChatScannerContent(
    scannerController: QrScannerController
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val qrEngine = remember { WeChatQrEngine() }

    var startupState by remember { mutableStateOf(ScannerStartupState()) }
    val startupStatus = startupState.status

    var camera by remember { mutableStateOf<Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }

    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var minZoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoomRatio by remember { mutableFloatStateOf(1f) }
    var useSoftwareZoom by remember { mutableStateOf(false) }
    val softwareZoomRatio = remember { AtomicReference(1f) }

    var hasFlashUnit by remember { mutableStateOf(false) }
    var isTorchEnabled by remember { mutableStateOf(false) }
    var isLowLight by remember { mutableStateOf(false) }

    val isPausedRef = remember { AtomicBoolean(false) }
    isPausedRef.set(scannerController.isPaused)
    val lowLightRef = remember { AtomicBoolean(false) }

    val lastManualZoomMs = remember { AtomicLong(0L) }
    val lastAutoZoomMs = remember { AtomicLong(0L) }
    val lastLocatorMs = remember { AtomicLong(0L) }
    val lastFocusActionMs = remember { AtomicLong(0L) }
    val lastManualTapMs = remember { AtomicLong(0L) }
    val lastDecodedOrStartMs = remember { AtomicLong(SystemClock.uptimeMillis()) }
    val lastPinchEndMs = remember { AtomicLong(0L) }

    var refocusJob by remember { mutableStateOf<Job?>(null) }

    val emaLumaRef = remember { floatArrayOf(128f) }

    fun frameCenterY(): Float {
        if (previewSize.width <= 0 || previewSize.height <= 0) return 0f
        val minDim = minOf(previewSize.width, previewSize.height).toFloat()
        val frameSize = minDim * 0.65f
        val top = (previewSize.height - frameSize) / 2.2f
        return unscaledPreviewCoordinate(top + frameSize * 0.5f, previewSize.height, softwareZoomRatio.get())
    }

    fun triggerFocus(
        x: Float,
        y: Float,
        includeAe: Boolean,
        autoCancelSeconds: Long
    ) {
        val activeCamera = camera ?: return
        val pv = previewViewRef ?: return
        if (pv.width <= 0 || pv.height <= 0) return

        val clampedX = x.coerceIn(1f, (pv.width - 1).toFloat())
        val clampedY = y.coerceIn(1f, (pv.height - 1).toFloat())

        val factory = pv.meteringPointFactory
        val afPoint = factory.createPoint(clampedX, clampedY, 1f / 6f)
        val builder = FocusMeteringAction.Builder(afPoint, FocusMeteringAction.FLAG_AF)
        if (includeAe) {
            val aePoint = factory.createPoint(clampedX, clampedY, 1f / 4f)
            builder.addPoint(aePoint, FocusMeteringAction.FLAG_AE)
        }
        builder.setAutoCancelDuration(autoCancelSeconds, TimeUnit.SECONDS)

        lastFocusActionMs.set(SystemClock.uptimeMillis())
        activeCamera.cameraControl.startFocusAndMetering(builder.build())
    }

    fun schedulePostZoomRefocus(delayMs: Long = 220L) {
        refocusJob?.cancel()
        refocusJob = scope.launch {
            delay(delayMs)
            val pv = previewViewRef ?: return@launch
            if (pv.width > 0 && pv.height > 0 && !isPausedRef.get()) {
                triggerFocus(
                    x = pv.width * 0.5f,
                    y = frameCenterY().takeIf { it > 0f } ?: (pv.height * 0.5f),
                    includeAe = false,
                    autoCancelSeconds = 2L
                )
            }
        }
    }

    fun setZoom(ratio: Float) {
        val activeCamera = camera ?: return
        if (useSoftwareZoom) {
            softwareZoomRatio.set(ratio)
        } else {
            activeCamera.cameraControl.setZoomRatio(ratio)
        }
        zoomRatio = ratio
    }

    DisposableEffect(Unit) {
        var disposed = false
        analysisExecutor.execute {
            val initResult = qrEngine.initialize(context)
            mainExecutor.execute updateStartup@{
                if (disposed) return@updateStartup
                startupState = startupState.copy(
                    engine = initResult.fold(
                        onSuccess = { ScannerStartupStatus.Ready },
                        onFailure = { ScannerStartupStatus.Failed(it.message ?: "微信扫码引擎初始化失败") }
                    )
                )
            }
        }
        onDispose {
            disposed = true
            refocusJob?.cancel()
            analysisExecutor.execute { qrEngine.release() }
            analysisExecutor.shutdown()
        }
    }

    DisposableEffect(lifecycleOwner, previewViewRef, previewSize) {
        startupState = startupState.copy(camera = ScannerStartupStatus.Loading)
        val pv = previewViewRef ?: return@DisposableEffect onDispose {}
        if (previewSize.width <= 0 || previewSize.height <= 0) return@DisposableEffect onDispose {}
        softwareZoomRatio.set(1f)
        zoomRatio = 1f
        minZoomRatio = 1f
        maxZoomRatio = 1f
        useSoftwareZoom = false
        var disposed = false
        var boundProvider: ProcessCameraProvider? = null
        var boundCamera: Camera? = null
        var boundAnalysis: ImageAnalysis? = null
        val resultPending = AtomicBoolean(false)

        val zoomObserver = Observer<ZoomState> { state ->
            minZoomRatio = state.minZoomRatio
            maxZoomRatio = state.maxZoomRatio
            zoomRatio = state.zoomRatio
        }

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            if (disposed) return@addListener
            try {
                val provider = cameraProviderFuture.get()
                if (disposed) return@addListener

                val selector = CameraSelector.DEFAULT_BACK_CAMERA
                val zoomState = selector.filter(provider.availableCameraInfos).firstOrNull()?.zoomState?.value
                useSoftwareZoom = zoomState == null || zoomState.maxZoomRatio <= zoomState.minZoomRatio
                pv.implementationMode = if (useSoftwareZoom) {
                    PreviewView.ImplementationMode.COMPATIBLE
                } else {
                    PreviewView.ImplementationMode.PERFORMANCE
                }

                val preview = Preview.Builder().build().apply {
                    setSurfaceProvider(pv.surfaceProvider)
                }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            android.util.Size(1280, 720),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                var decodeFailureLogged = false
                analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                    try {
                        if (isPausedRef.get() || resultPending.get() || !qrEngine.isReady) {
                            return@setAnalyzer
                        }

                        val now = SystemClock.uptimeMillis()
                        val shouldRunLocator = (now - lastLocatorMs.get()) >= LOCATOR_INTERVAL_MS
                        if (shouldRunLocator) {
                            lastLocatorMs.set(now)
                        }

                        val frameZoom = softwareZoomRatio.get()
                        val crop = if (frameZoom > 1f) {
                            imageProxy.cropRect.let {
                                ScannerFrameCrop(it.left, it.top, it.width(), it.height()).zoomed(frameZoom)
                            }
                        } else {
                            null
                        }
                        val frame = try {
                            qrEngine.analyze(imageProxy, runCandidateLocator = shouldRunLocator, crop = crop)
                        } catch (error: CvException) {
                            if (!decodeFailureLogged) {
                                Log.w(SCANNER_LOG_TAG, "OpenCV could not analyze a scanner frame", error)
                                decodeFailureLogged = true
                            }
                            return@setAnalyzer
                        }
                        decodeFailureLogged = false
                        if (frameZoom != softwareZoomRatio.get()) return@setAnalyzer

                        val updatedEma = emaLumaRef[0] * 0.8f + frame.meanLuma * 0.2f
                        emaLumaRef[0] = updatedEma
                        val nextLowLight = when {
                            updatedEma < LOW_LIGHT_ENTER_LUMA -> true
                            updatedEma > LOW_LIGHT_EXIT_LUMA -> false
                            else -> lowLightRef.get()
                        }
                        if (lowLightRef.compareAndSet(!nextLowLight, nextLowLight)) {
                            mainExecutor.execute { isLowLight = nextLowLight }
                        }

                        if (frame.decodedValues.isNotEmpty()) {
                            resultPending.set(true)
                            val chosen = frame.decodedValues.firstOrNull { SignInClient.validTarget(it) }
                                ?: frame.decodedValues.first()
                            lastDecodedOrStartMs.set(now)
                            mainExecutor.execute {
                                try {
                                    if (!disposed &&
                                        lifecycleOwner.lifecycle.currentState == Lifecycle.State.RESUMED &&
                                        scannerController.handleDetected(chosen)
                                    ) {
                                        isPausedRef.set(true)
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                } finally {
                                    resultPending.set(false)
                                }
                            }
                            return@setAnalyzer
                        }

                        val candidate = frame.candidate
                        if (candidate != null) {
                            // The candidate is in the rotated image. CameraX's matrix uses the raw buffer.
                            val x = candidate.centerX
                            val y = candidate.centerY
                            val (bufferX, bufferY) = when (imageProxy.imageInfo.rotationDegrees) {
                                90 -> y to (1f - x)
                                180 -> (1f - x) to (1f - y)
                                270 -> (1f - y) to x
                                else -> x to y
                            }
                            val bufferToSensor = Matrix()
                            if (!imageProxy.imageInfo.sensorToBufferTransformMatrix.invert(bufferToSensor)) {
                                return@setAnalyzer
                            }
                            val center = floatArrayOf(
                                (crop?.left ?: 0) + bufferX * (crop?.width ?: imageProxy.width),
                                (crop?.top ?: 0) + bufferY * (crop?.height ?: imageProxy.height)
                            )
                            bufferToSensor.mapPoints(center)
                            mainExecutor.execute {
                                if (disposed || isPausedRef.get() || resultPending.get()) return@execute
                                if (frameZoom != softwareZoomRatio.get()) return@execute
                                val sensorToView = pv.sensorToViewTransform ?: return@execute
                                sensorToView.mapPoints(center)
                                val (viewX, viewY) = center
                                val left = unscaledPreviewCoordinate(0f, pv.width, frameZoom)
                                val top = unscaledPreviewCoordinate(0f, pv.height, frameZoom)
                                if (viewX !in left..<(pv.width - left) || viewY !in top..<(pv.height - top)) {
                                    return@execute
                                }
                                val uiNow = SystemClock.uptimeMillis()

                                if (uiNow - lastManualTapMs.get() >= MANUAL_TAP_PROTECT_MS &&
                                    uiNow - lastFocusActionMs.get() >= ROI_FOCUS_COOLDOWN_MS
                                ) {
                                    triggerFocus(
                                        x = viewX,
                                        y = viewY,
                                        includeAe = true,
                                        autoCancelSeconds = 3L
                                    )
                                }

                                val current = zoomRatio
                                val maxAutoZoom = MAX_AUTO_ZOOM.coerceIn(minZoomRatio, maxZoomRatio)
                                if (candidate.maxSpan < AUTO_ZOOM_SPAN_THRESHOLD &&
                                    current < maxAutoZoom &&
                                    uiNow - lastManualZoomMs.get() >= MANUAL_ZOOM_PROTECT_MS &&
                                    uiNow - lastAutoZoomMs.get() >= AUTO_ZOOM_COOLDOWN_MS
                                ) {
                                    val stepMultiplier = (TARGET_QR_SPAN / candidate.maxSpan).coerceIn(1.18f, 1.55f)
                                    val targetZoom = (current * stepMultiplier).coerceIn(minZoomRatio, maxAutoZoom)
                                    if (targetZoom - current >= 0.12f) {
                                        lastAutoZoomMs.set(uiNow)
                                        setZoom(targetZoom)
                                        schedulePostZoomRefocus(250L)
                                    }
                                }
                            }
                        } else if (now - lastManualTapMs.get() >= MANUAL_TAP_PROTECT_MS &&
                            now - lastFocusActionMs.get() >= AF_HEARTBEAT_COOLDOWN_MS &&
                            now - lastDecodedOrStartMs.get() >= AF_HEARTBEAT_IDLE_MS
                        ) {
                            mainExecutor.execute {
                                if (!disposed && !isPausedRef.get() && !resultPending.get() &&
                                    pv.width > 0 && pv.height > 0
                                ) {
                                    triggerFocus(
                                        x = pv.width * 0.5f,
                                        y = frameCenterY().takeIf { it > 0f } ?: (pv.height * 0.5f),
                                        includeAe = false,
                                        autoCancelSeconds = 2L
                                    )
                                }
                            }
                        }
                    } finally {
                        imageProxy.close()
                    }
                }

                provider.unbindAll()
                val cam = if (useSoftwareZoom) {
                    // Use the same sensor region for the preview and the analysis crop.
                    val viewPort = ViewPort.Builder(
                        Rational(previewSize.width, previewSize.height),
                        pv.display?.rotation ?: AndroidSurface.ROTATION_0
                    ).build()
                    val useCases = UseCaseGroup.Builder()
                        .setViewPort(viewPort)
                        .addUseCase(preview)
                        .addUseCase(analysis)
                        .build()
                    provider.bindToLifecycle(lifecycleOwner, selector, useCases)
                } else {
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                }

                boundProvider = provider
                boundCamera = cam
                boundAnalysis = analysis
                camera = cam
                hasFlashUnit = cam.cameraInfo.hasFlashUnit()
                if (useSoftwareZoom) {
                    maxZoomRatio = MAX_SOFTWARE_ZOOM
                } else {
                    cam.cameraInfo.zoomState.observeForever(zoomObserver)
                }
                startupState = startupState.copy(camera = ScannerStartupStatus.Ready)
            } catch (e: Exception) {
                startupState = startupState.copy(
                    camera = ScannerStartupStatus.Failed(e.message ?: "相机初始化失败")
                )
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            boundCamera?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
            if (isTorchEnabled) {
                runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            }
            boundAnalysis?.clearAnalyzer()
            boundProvider?.unbindAll()
            camera = null
        }
    }

    LaunchedEffect(isTorchEnabled, camera, hasFlashUnit) {
        val activeCamera = camera ?: return@LaunchedEffect
        if (!hasFlashUnit) {
            if (isTorchEnabled) isTorchEnabled = false
            return@LaunchedEffect
        }
        try {
            activeCamera.cameraControl.enableTorch(isTorchEnabled)
        } catch (_: Exception) {
            isTorchEnabled = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        previewViewRef = this
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { previewSize = it }
                    .graphicsLayer {
                        val ratio = if (useSoftwareZoom) zoomRatio else 1f
                        scaleX = ratio
                        scaleY = ratio
                    }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var isPinching = false
                        var zoomChanged = false
                        var requestedZoom = zoomRatio
                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) {
                                if (!isPinching) {
                                    isPinching = true
                                    requestedZoom = zoomRatio
                                }
                                lastManualZoomMs.set(SystemClock.uptimeMillis())
                                val zoomDelta = event.calculateZoom()
                                if (zoomDelta.isFinite()) {
                                    val target = (requestedZoom * zoomDelta).coerceIn(minZoomRatio, maxZoomRatio)
                                    if (target != requestedZoom) {
                                        requestedZoom = target
                                        setZoom(target)
                                        zoomChanged = true
                                    }
                                }
                                event.changes.forEach { it.consume() }
                            } else if (isPinching) {
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })

                        if (isPinching) {
                            lastPinchEndMs.set(SystemClock.uptimeMillis())
                            if (zoomChanged) {
                                schedulePostZoomRefocus(200L)
                            }
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { offset ->
                            val now = SystemClock.uptimeMillis()
                            if (now - lastPinchEndMs.get() < PINCH_TAP_GUARD_MS) return@detectTapGestures
                            if (now - lastManualTapMs.get() < MANUAL_TAP_DEBOUNCE_MS) return@detectTapGestures
                            lastManualTapMs.set(now)
                            val ratio = softwareZoomRatio.get()
                            triggerFocus(
                                x = unscaledPreviewCoordinate(offset.x, previewSize.width, ratio),
                                y = unscaledPreviewCoordinate(offset.y, previewSize.height, ratio),
                                includeAe = true,
                                autoCancelSeconds = 4L
                            )
                        }
                    )
                }
        )

        ScannerOverlay(
            modifier = Modifier.fillMaxSize(),
            paused = scannerController.isPaused
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 24.dp, start = 20.dp, end = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "对准签到二维码",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )

            when (startupStatus) {
                ScannerStartupStatus.Loading -> {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.55f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Text(
                                text = "正在初始化扫码引擎...",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }
                }
                is ScannerStartupStatus.Failed -> {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f)
                    ) {
                        Text(
                            text = startupStatus.message,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
                ScannerStartupStatus.Ready -> Unit
            }

            AnimatedVisibility(
                visible = isLowLight && !isTorchEnabled && hasFlashUnit &&
                    startupStatus == ScannerStartupStatus.Ready,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.Black.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, CanvasPalette.Warning.copy(alpha = 0.7f)),
                    modifier = Modifier.clickable { isTorchEnabled = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FlashlightOn,
                            contentDescription = null,
                            tint = CanvasPalette.Warning,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "光线较暗，轻触开启手电",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            scannerController.lastResult?.let { last ->
                AssistChip(
                    onClick = {},
                    enabled = false,
                    colors = AssistChipDefaults.assistChipColors(
                        disabledContainerColor = Color.Black.copy(alpha = 0.6f),
                        disabledLabelColor = Color.White,
                        disabledLeadingIconContentColor = Color.White
                    ),
                    label = {
                        Text(
                            text = last,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
                    }
                )
            }

            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 6.dp
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    OutlinedButton(
                        onClick = { isTorchEnabled = !isTorchEnabled },
                        enabled = hasFlashUnit,
                        border = if (isLowLight && !isTorchEnabled && hasFlashUnit) {
                            BorderStroke(1.5.dp, CanvasPalette.Warning)
                        } else {
                            null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (isTorchEnabled) {
                                Icons.Outlined.FlashlightOff
                            } else {
                                Icons.Outlined.FlashlightOn
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isTorchEnabled) "关闭手电" else "开启手电")
                    }

                    FilledTonalButton(
                        onClick = {
                            isPausedRef.set(false)
                            scannerController.resume()
                            isTorchEnabled = false
                            lastManualZoomMs.set(0L)
                            lastAutoZoomMs.set(0L)
                            lastDecodedOrStartMs.set(SystemClock.uptimeMillis())
                            setZoom(1f.coerceIn(minZoomRatio, maxZoomRatio))
                            schedulePostZoomRefocus(120L)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("重新扫描")
                    }
                }
            }
        }
    }
}

@Composable
private fun ScannerOverlay(
    modifier: Modifier,
    paused: Boolean
) {
    val transition = rememberInfiniteTransition(label = "scan_line")
    val lineProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "line_progress"
    )
    val progress = if (paused) 0.5f else lineProgress
    val frameStrokeColor = Color.White.copy(alpha = 0.42f)
    val cornerAccentColor = MaterialTheme.colorScheme.primary
    val scanLineColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)

    Canvas(
        modifier = modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
        drawRect(color = Color.Black.copy(alpha = 0.45f))

        val frameSize = size.minDimension * 0.65f
        val cornerRadiusPx = 28.dp.toPx()
        val left = (size.width - frameSize) / 2f
        val top = (size.height - frameSize) / 2.2f
        val right = left + frameSize
        val bottom = top + frameSize

        // 取景框内部完全镂空，避免暗色遮罩降低二维码对比度
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
            blendMode = BlendMode.Clear
        )

        drawRoundRect(
            color = frameStrokeColor,
            topLeft = Offset(left, top),
            size = Size(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
            style = Stroke(width = 1.5.dp.toPx())
        )

        val bracketLen = 26.dp.toPx()
        val bracketStroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
        val cornerPath = Path().apply {
            moveTo(left, top + bracketLen)
            lineTo(left, top + cornerRadiusPx * 0.45f)
            quadraticTo(left, top, left + cornerRadiusPx * 0.45f, top)
            lineTo(left + bracketLen, top)

            moveTo(right - bracketLen, top)
            lineTo(right - cornerRadiusPx * 0.45f, top)
            quadraticTo(right, top, right, top + cornerRadiusPx * 0.45f)
            lineTo(right, top + bracketLen)

            moveTo(left, bottom - bracketLen)
            lineTo(left, bottom - cornerRadiusPx * 0.45f)
            quadraticTo(left, bottom, left + cornerRadiusPx * 0.45f, bottom)
            lineTo(left + bracketLen, bottom)

            moveTo(right - bracketLen, bottom)
            lineTo(right - cornerRadiusPx * 0.45f, bottom)
            quadraticTo(right, bottom, right, bottom - cornerRadiusPx * 0.45f)
            lineTo(right, bottom - bracketLen)
        }
        drawPath(path = cornerPath, color = cornerAccentColor, style = bracketStroke)

        val scanMargin = 20.dp.toPx()
        val lineY = top + scanMargin + (frameSize - scanMargin * 2f) * progress
        drawLine(
            color = scanLineColor,
            start = Offset(left + 16.dp.toPx(), lineY),
            end = Offset(right - 16.dp.toPx(), lineY),
            strokeWidth = 3.dp.toPx(),
            cap = StrokeCap.Round
        )

    }
}

@Composable
private fun CameraPermissionRationale(
    onRequest: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        shape = RoundedCornerShape(32.dp),
        tonalElevation = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Outlined.QrCodeScanner,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text("需要相机权限以扫描签到二维码", style = MaterialTheme.typography.titleMedium)
            Text(
                "请授予相机使用权限，以便快速识别签到码。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onRequest) {
                Text("授予权限")
            }
        }
    }
}

private const val SCANNER_LOG_TAG = "EnhancedScannerScreen"
private const val MAX_AUTO_ZOOM = 5.0f
private const val MAX_SOFTWARE_ZOOM = 3.0f
private const val AUTO_ZOOM_SPAN_THRESHOLD = 0.24f
private const val TARGET_QR_SPAN = 0.34f
private const val LOCATOR_INTERVAL_MS = 400L
private const val MANUAL_ZOOM_PROTECT_MS = 4000L
private const val AUTO_ZOOM_COOLDOWN_MS = 600L
private const val MANUAL_TAP_PROTECT_MS = 2500L
private const val MANUAL_TAP_DEBOUNCE_MS = 300L
private const val ROI_FOCUS_COOLDOWN_MS = 1500L
private const val AF_HEARTBEAT_COOLDOWN_MS = 2800L
private const val AF_HEARTBEAT_IDLE_MS = 2500L
private const val PINCH_TAP_GUARD_MS = 350L
private const val LOW_LIGHT_ENTER_LUMA = 42f
private const val LOW_LIGHT_EXIT_LUMA = 65f
