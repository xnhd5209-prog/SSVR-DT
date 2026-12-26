package com.ssvrdt.app.hand

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot

data class HandState(
    val detected: Boolean = false,
    val landmarks: List<Pair<Float, Float>> = emptyList(), // Normalized [0..1] screen space
    val isPinching: Boolean = false,
    val pinchX: Float = 0.5f,
    val pinchY: Float = 0.5f,
    val palmSpan: Float = 0.1f,
    val handAngleRad: Float = 0f
)

class HandTrackingManager(
    context: Context,
    private val onResult: (HandState) -> Unit
) {
    private var handLandmarker: HandLandmarker? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val isProcessing = AtomicBoolean(false)
    @Volatile
    var isReady: Boolean = false
        private set

    init {
        executor.execute {
            try {
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath("hand_landmarker.task")
                    .build()

                val options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.55f)
                    .setMinHandPresenceConfidence(0.55f)
                    .setMinTrackingConfidence(0.55f)
                    .setRunningMode(RunningMode.IMAGE)
                    .build()

                handLandmarker = HandLandmarker.createFromOptions(context, options)
                isReady = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize MediaPipe HandLandmarker", e)
                isReady = false
            }
        }
    }

    fun processArCameraImage(image: Image, rotationDegrees: Int) {
        if (!isReady || !isProcessing.compareAndSet(false, true)) {
            image.close()
            return
        }

        // Convert YUV_420_888 to NV21 byte array immediately before closing Image
        val nv21: ByteArray
        val width = image.width
        val height = image.height
        try {
            nv21 = yuv420ToNv21(image)
        } catch (e: Exception) {
            image.close()
            isProcessing.set(false)
            return
        }
        image.close()

        executor.execute {
            try {
                val yuvImage = YuvImage(nv21, ImageFormat.NV21, width, height, null)
                val out = ByteArrayOutputStream()
                // Downscale slightly via JPEG quality for fast CPU inference
                yuvImage.compressToJpeg(Rect(0, 0, width, height), 75, out)
                val bytes = out.toByteArray()
                var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null && rotationDegrees != 0) {
                    val m = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
                    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
                    if (rotated != bitmap) bitmap.recycle()
                    bitmap = rotated
                }

                if (bitmap != null) {
                    val mpImage = BitmapImageBuilder(bitmap).build()
                    val result = handLandmarker?.detect(mpImage)
                    bitmap.recycle()
                    parseAndEmit(result)
                } else {
                    onResult(HandState(detected = false))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Hand detection error", e)
            } finally {
                isProcessing.set(false)
            }
        }
    }

    private fun parseAndEmit(result: HandLandmarkerResult?) {
        val hands = result?.landmarks()
        if (hands.isNullOrEmpty()) {
            onResult(HandState(detected = false))
            return
        }

        val lm = hands[0]
        val pts = lm.map { Pair(it.x(), it.y()) }

        // Thumb tip (#4) and Index tip (#8)
        val thumb = lm[4]
        val index = lm[8]
        val wrist = lm[0]
        val middleMcp = lm[9]
        val pinkyMcp = lm[17]

        val pinchDist = hypot(thumb.x() - index.x(), thumb.y() - index.y())
        val palmRef = hypot(wrist.x() - middleMcp.x(), wrist.y() - middleMcp.y()).coerceAtLeast(0.05f)
        val isPinching = (pinchDist / palmRef) < 0.42f

        val pinchX = (thumb.x() + index.x()) * 0.5f
        val pinchY = (thumb.y() + index.y()) * 0.5f
        val palmSpan = hypot(lm[5].x() - pinkyMcp.x(), lm[5].y() - pinkyMcp.y())
        val angle = kotlin.math.atan2(
            (middleMcp.y() - wrist.y()).toDouble(),
            (middleMcp.x() - wrist.x()).toDouble()
        ).toFloat()

        onResult(
            HandState(
                detected = true,
                landmarks = pts,
                isPinching = isPinching,
                pinchX = pinchX,
                pinchY = pinchY,
                palmSpan = palmSpan,
                handAngleRad = angle
            )
        )
    }

    private fun yuv420ToNv21(image: Image): ByteArray {
        val width = image.width
        val height = image.height
        val ySize = width * height
        val uvSize = width * height / 4
        val nv21 = ByteArray(ySize + uvSize * 2)

        val yBuffer = image.planes[0].buffer
        val uBuffer = image.planes[1].buffer
        val vBuffer = image.planes[2].buffer

        var rowStride = image.planes[0].rowStride
        var pos = 0
        if (rowStride == width) {
            yBuffer.get(nv21, 0, ySize)
            pos += ySize
        } else {
            val row = ByteArray(rowStride)
            for (r in 0 until height) {
                yBuffer.position(r * rowStride)
                yBuffer.get(row, 0, width)
                System.arraycopy(row, 0, nv21, pos, width)
                pos += width
            }
        }

        rowStride = image.planes[2].rowStride
        val pixelStride = image.planes[2].pixelStride
        val uvHeight = height / 2
        val uvWidth = width / 2

        for (r in 0 until uvHeight) {
            for (c in 0 until uvWidth) {
                val vuIndex = r * rowStride + c * pixelStride
                nv21[pos++] = vBuffer.get(vuIndex)
                nv21[pos++] = uBuffer.get(vuIndex)
            }
        }
        return nv21
    }

    fun close() {
        isReady = false
        executor.execute {
            handLandmarker?.close()
            handLandmarker = null
        }
        executor.shutdown()
    }

    companion object {
        private const val TAG = "HandTrackingManager"
    }
}
