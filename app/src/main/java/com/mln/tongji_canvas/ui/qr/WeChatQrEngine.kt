package com.mln.tongji_canvas.ui.qr

import android.content.Context
import androidx.camera.core.ImageProxy
import org.opencv.OpenCV
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import org.opencv.wechat_qrcode.WeChatQRCode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

data class QrCandidateBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val maxSpan: Float get() = maxOf(width, height)
    val centerX: Float get() = ((left + right) * 0.5f).coerceIn(0f, 1f)
    val centerY: Float get() = ((top + bottom) * 0.5f).coerceIn(0f, 1f)
}

data class QrFrameAnalysis(
    val decodedValues: List<String>,
    val candidate: QrCandidateBox?,
    val meanLuma: Float
)

/**
 * 隔离 OpenCV / WeChatQRCode 原生调用的二维码识别与候选框定位引擎。
 * 负责加载模型资产、读取 ImageProxy 灰度 Y 平面、方向矫正、解码及远距离候选框探测。
 */
class WeChatQrEngine {
    private val lock = Any()

    @Volatile
    var isReady: Boolean = false
        private set

    private var qrDecoder: WeChatQRCode? = null
    private var candidateNet: Net? = null
    private var yBuffer: ByteArray = ByteArray(0)

    fun initialize(context: Context): Result<Unit> = synchronized(lock) {
        if (isReady && qrDecoder != null) {
            return Result.success(Unit)
        }
        return runCatching {
            val loaded = OpenCV.initOpenCV()
            check(loaded) { "OpenCV 原生库加载失败" }

            val appContext = context.applicationContext
            val baseDir = appContext.noBackupFilesDir ?: appContext.filesDir
            val modelDir = File(baseDir, MODEL_STORAGE_DIR)
            if (!modelDir.exists() && !modelDir.mkdirs()) {
                error("无法创建模型目录: ${modelDir.absolutePath}")
            }

            val detectProto = ensureModelAsset(appContext, modelDir, DETECT_PROTOTXT)
            val detectModel = ensureModelAsset(appContext, modelDir, DETECT_CAFFEMODEL)
            val srProto = ensureModelAsset(appContext, modelDir, SR_PROTOTXT)
            val srModel = ensureModelAsset(appContext, modelDir, SR_CAFFEMODEL)

            qrDecoder = WeChatQRCode(
                detectProto.absolutePath,
                detectModel.absolutePath,
                srProto.absolutePath,
                srModel.absolutePath
            )
            // 候选框定位网络用于辅助自动放大与 ROI 对焦，加载失败不阻断主解码链路
            candidateNet = runCatching {
                Dnn.readNetFromCaffe(detectProto.absolutePath, detectModel.absolutePath)
                    .takeUnless { it.empty() }
            }.getOrNull()

            isReady = true
        }.onFailure {
            isReady = false
            qrDecoder = null
            candidateNet = null
        }
    }

    internal fun analyze(
        imageProxy: ImageProxy,
        runCandidateLocator: Boolean,
        crop: ScannerFrameCrop?
    ): QrFrameAnalysis = synchronized(lock) {
        val decoder = qrDecoder
        val width = imageProxy.width
        val height = imageProxy.height
        if (!isReady || decoder == null || width <= 0 || height <= 0 || imageProxy.planes.isEmpty()) {
            return QrFrameAnalysis(
                decodedValues = emptyList(),
                candidate = null,
                meanLuma = 128f
            )
        }

        val yBytes = extractYPlane(imageProxy)
        val meanLuma = sampleCenterMeanLuma(yBytes, width, height)
        val rotation = imageProxy.imageInfo.rotationDegrees

        val rawMat = Mat(height, width, CvType.CV_8UC1)
        var croppedMat: Mat? = null
        var rotatedMat: Mat? = null
        try {
            rawMat.put(0, 0, yBytes)
            val scanMat = if (crop == null) {
                rawMat
            } else {
                rawMat.submat(crop.top, crop.top + crop.height, crop.left, crop.left + crop.width)
                    .also { croppedMat = it }
            }
            val orientedMat = when (rotation) {
                90 -> Mat().also {
                    rotatedMat = it
                    Core.rotate(scanMat, it, Core.ROTATE_90_CLOCKWISE)
                }
                180 -> Mat().also {
                    rotatedMat = it
                    Core.rotate(scanMat, it, Core.ROTATE_180)
                }
                270 -> Mat().also {
                    rotatedMat = it
                    Core.rotate(scanMat, it, Core.ROTATE_90_COUNTERCLOCKWISE)
                }
                else -> scanMat
            }

            val decoded = decoder.detectAndDecode(orientedMat)
                .map { it.trim() }
                .filter { it.isNotEmpty() }

            val candidate = if (decoded.isEmpty() && runCandidateLocator) {
                locateBestCandidate(orientedMat)
            } else {
                null
            }

            return QrFrameAnalysis(
                decodedValues = decoded,
                candidate = candidate,
                meanLuma = meanLuma
            )
        } finally {
            rotatedMat?.release()
            croppedMat?.release()
            rawMat.release()
        }
    }

    fun release() = synchronized(lock) {
        isReady = false
        qrDecoder = null
        candidateNet = null
        yBuffer = ByteArray(0)
    }

    private fun locateBestCandidate(orientedGray: Mat): QrCandidateBox? {
        val net = candidateNet ?: return null
        val imgW = orientedGray.cols()
        val imgH = orientedGray.rows()
        if (imgW <= 20 || imgH <= 20) return null

        val targetArea = 400f * 400f
        val scale = min(1f, sqrt(targetArea / (imgW.toFloat() * imgH.toFloat())))
        val detectW = (imgW * scale).toInt().coerceAtLeast(32)
        val detectH = (imgH * scale).toInt().coerceAtLeast(32)

        val resized = Mat()
        var blob: Mat? = null
        var prob: Mat? = null
        var reshaped: Mat? = null
        return try {
            val detectSize = Size(detectW.toDouble(), detectH.toDouble())
            Imgproc.resize(orientedGray, resized, detectSize, 0.0, 0.0, Imgproc.INTER_CUBIC)
            blob = Dnn.blobFromImage(
                resized,
                1.0 / 255.0,
                detectSize,
                Scalar(0.0),
                false,
                false
            )
            net.setInput(blob, "data")
            prob = net.forward("detection_output")
            if (prob.empty() || prob.dims() < 4 || prob.size(2) <= 0 || prob.size(3) < 7) {
                return null
            }

            val count = prob.size(2)
            reshaped = prob.reshape(1, count)
            val rowValues = FloatArray(7)
            var bestBox: QrCandidateBox? = null
            var bestScore = Float.NEGATIVE_INFINITY

            for (row in 0 until count) {
                reshaped.get(row, 0, rowValues)
                val classId = rowValues[1]
                val confidence = rowValues[2]
                if (classId != 1f || !confidence.isFinite() || confidence < MIN_CANDIDATE_CONFIDENCE) {
                    continue
                }

                val rawX0 = rowValues[3]
                val rawY0 = rowValues[4]
                val rawX1 = rowValues[5]
                val rawY1 = rowValues[6]
                if (!rawX0.isFinite() || !rawY0.isFinite() || !rawX1.isFinite() || !rawY1.isFinite()) {
                    continue
                }

                val left = minOf(rawX0, rawX1).coerceIn(0f, 1f)
                val right = maxOf(rawX0, rawX1).coerceIn(0f, 1f)
                val top = minOf(rawY0, rawY1).coerceIn(0f, 1f)
                val bottom = maxOf(rawY0, rawY1).coerceIn(0f, 1f)
                val boxW = right - left
                val boxH = bottom - top
                val maxSpan = maxOf(boxW, boxH)
                if (boxW <= 0f || boxH <= 0f || maxSpan < MIN_CANDIDATE_SPAN) {
                    continue
                }

                val aspect = boxW / boxH
                if (aspect !in 0.4f..2.5f) {
                    continue
                }

                val cx = (left + right) * 0.5f
                val cy = (top + bottom) * 0.5f
                val distFromCenter = hypot(cx - 0.5f, cy - 0.5f)
                val score = confidence - 0.15f * distFromCenter
                if (score > bestScore) {
                    bestScore = score
                    bestBox = QrCandidateBox(left, top, right, bottom, confidence)
                }
            }
            bestBox
        } catch (_: Throwable) {
            null
        } finally {
            reshaped?.release()
            prob?.release()
            blob?.release()
            resized.release()
        }
    }

    private fun extractYPlane(imageProxy: ImageProxy): ByteArray {
        val width = imageProxy.width
        val height = imageProxy.height
        val needed = width * height
        if (yBuffer.size != needed) {
            yBuffer = ByteArray(needed)
        }

        val yPlane = imageProxy.planes[0]
        val dup = yPlane.buffer.duplicate().apply { rewind() }
        val limit = dup.limit()
        val rowStride = yPlane.rowStride
        val pixelStride = yPlane.pixelStride

        if (pixelStride == 1 && rowStride == width) {
            val toRead = min(needed, dup.remaining())
            dup.get(yBuffer, 0, toRead)
            if (toRead < needed) {
                yBuffer.fill(0, toRead, needed)
            }
            return yBuffer
        }

        if (pixelStride == 1 && rowStride > width) {
            for (row in 0 until height) {
                val srcPos = row * rowStride
                val dstPos = row * width
                if (srcPos >= limit) {
                    yBuffer.fill(0, dstPos, needed)
                    break
                }
                dup.position(srcPos)
                val rowLen = min(width, dup.remaining())
                dup.get(yBuffer, dstPos, rowLen)
                if (rowLen < width) {
                    yBuffer.fill(0, dstPos + rowLen, dstPos + width)
                }
            }
            return yBuffer
        }

        for (row in 0 until height) {
            val rowStart = row * rowStride
            val dstRow = row * width
            for (col in 0 until width) {
                val srcIdx = rowStart + col * pixelStride
                yBuffer[dstRow + col] = if (srcIdx < limit) dup.get(srcIdx) else 0
            }
        }
        return yBuffer
    }

    private fun sampleCenterMeanLuma(yData: ByteArray, width: Int, height: Int): Float {
        val startX = width / 4
        val endX = (width * 3) / 4
        val startY = height / 4
        val endY = (height * 3) / 4
        var sum = 0L
        var count = 0
        var y = startY
        while (y < endY) {
            val rowOffset = y * width
            var x = startX
            while (x < endX) {
                sum += (yData[rowOffset + x].toInt() and 0xFF)
                count++
                x += LUMA_SAMPLE_STEP
            }
            y += LUMA_SAMPLE_STEP
        }
        return if (count > 0) sum.toFloat() / count else 128f
    }

    private fun ensureModelAsset(context: Context, modelDir: File, fileName: String): File {
        val target = File(modelDir, fileName)
        if (target.exists() && target.length() > 0L) {
            return target
        }
        val tmpFile = File(modelDir, "$fileName.tmp")
        if (tmpFile.exists()) {
            tmpFile.delete()
        }
        context.assets.open("$ASSET_MODELS_DIR/$fileName").use { input ->
            FileOutputStream(tmpFile).use { output ->
                input.copyTo(output, bufferSize = 8192)
                output.fd.sync()
            }
        }
        if (target.exists() && !target.delete()) {
            error("无法替换旧模型文件: ${target.absolutePath}")
        }
        if (!tmpFile.renameTo(target)) {
            tmpFile.copyTo(target, overwrite = true)
            tmpFile.delete()
        }
        return target
    }

    private companion object {
        const val MODEL_STORAGE_DIR = "wechat_qrcode_models"
        const val ASSET_MODELS_DIR = "models"
        const val DETECT_PROTOTXT = "detect.prototxt"
        const val DETECT_CAFFEMODEL = "detect.caffemodel"
        const val SR_PROTOTXT = "sr.prototxt"
        const val SR_CAFFEMODEL = "sr.caffemodel"
        const val MIN_CANDIDATE_CONFIDENCE = 0.45f
        const val MIN_CANDIDATE_SPAN = 0.02f
        const val LUMA_SAMPLE_STEP = 16
    }
}
