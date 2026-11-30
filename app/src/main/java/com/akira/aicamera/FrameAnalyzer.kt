package com.akira.aicamera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions

/**
 * Runs on a background thread for every camera frame.
 * Hand tracking always runs. Face detection runs only in FACE mode.
 */
class FrameAnalyzer(context: Context, private val vm: MainViewModel) : ImageAnalysis.Analyzer {

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .build()
    )

    private val handLandmarker: HandLandmarker? = try {
        HandLandmarker.createFromOptions(
            context,
            HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result, _ -> vm.onHands(result.landmarks()) }
                .setErrorListener { error -> vm.onError("Hand tracking error: ${error.message}") }
                .build()
        )
    } catch (e: Exception) {
        vm.onError("Could not load hand model: ${e.message}")
        null
    }

    private var lastTimestampMs = 0L

    override fun analyze(imageProxy: ImageProxy) {
        val bitmap: Bitmap? = try {
            // CameraX ImageProxy.toBitmap() (interface default method).
            // Output format is set to RGBA_8888 in CameraScreen.
            rotate(imageProxy.toBitmap(), imageProxy.imageInfo.rotationDegrees)
        } catch (e: Exception) {
            null
        } finally {
            imageProxy.close()
        }
        val frame = bitmap ?: return

        // MediaPipe LIVE_STREAM requires strictly increasing timestamps
        val now = if (SystemClock.uptimeMillis() > lastTimestampMs) SystemClock.uptimeMillis() else lastTimestampMs + 1
        lastTimestampMs = now

        handLandmarker?.detectAsync(BitmapImageBuilder(frame).build(), now)

        if (vm.ui.value.mode == Mode.FACE) {
            faceDetector.process(InputImage.fromBitmap(frame, 0))
                .addOnSuccessListener { faces -> vm.onFaces(faces, frame.width) }
        }
    }

    fun close() {
        handLandmarker?.close()
        faceDetector.close()
    }

    private fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }
}