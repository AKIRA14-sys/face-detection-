package com.akira.aicamera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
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
 * Hand tracking always runs. Face detection runs only in FACE mode, throttled.
 */
class FrameAnalyzer(context: Context, private val vm: MainViewModel) : ImageAnalysis.Analyzer {

    private val faceDetector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .build()
    )

    // MediaPipe LIVE_STREAM and ML Kit are both async: never start a new call
    // while the previous one is still running (dropped frames beat crashes).
    @Volatile private var handInFlight = false
    @Volatile private var faceInFlight = false
    private var lastFaceMs = 0L

    private val handLandmarker: HandLandmarker? = try {
        HandLandmarker.createFromOptions(
            context,
            HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(2)
                .setMinHandDetectionConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result, _ ->
                    handInFlight = false
                    vm.onHands(result.landmarks())
                }
                .setErrorListener { error ->
                    handInFlight = false
                    Log.w(TAG, "Hand tracking error", error)
                    vm.onError("Hand tracking error: ${error.message}")
                }
                .build()
        )
    } catch (e: Exception) {
        Log.e(TAG, "Could not load hand model", e)
        vm.onError("Could not load hand model: ${e.message}")
        null
    }

    private var lastTimestampMs = 0L

    override fun analyze(imageProxy: ImageProxy) {
        val bitmap: Bitmap? = try {
            rotate(imageProxy.toBitmap(), imageProxy.imageInfo.rotationDegrees)
        } catch (e: Exception) {
            Log.w(TAG, "Frame conversion failed", e)
            null
        } finally {
            imageProxy.close()
        }
        val frame = bitmap ?: return

        val now = SystemClock.uptimeMillis()
        val timestamp = if (now > lastTimestampMs) now else lastTimestampMs + 1
        lastTimestampMs = timestamp

        // NOTE: `frame` is intentionally not recycled here — MediaPipe/ML Kit
        // still reference it asynchronously after these calls return.
        val landmarker = handLandmarker
        if (landmarker != null && !handInFlight) {
            handInFlight = true
            try {
                landmarker.detectAsync(BitmapImageBuilder(frame).build(), timestamp)
            } catch (e: Exception) {
                handInFlight = false
                Log.w(TAG, "detectAsync failed", e)
            }
        }

        // ML Kit face detection is expensive: run at most ~4x/sec, one call at a time.
        if (vm.ui.value.mode == Mode.FACE && !faceInFlight && now - lastFaceMs >= 250) {
            faceInFlight = true
            lastFaceMs = now
            faceDetector.process(InputImage.fromBitmap(frame, 0))
                .addOnSuccessListener { faces ->
                    faceInFlight = false
                    vm.onFaces(faces, frame.width, frame.height)
                }
                .addOnFailureListener { e ->
                    faceInFlight = false
                    Log.w(TAG, "Face detection failed", e)
                }
        }
    }

    fun close() {
        handLandmarker?.close()
        faceDetector.close()
    }

    private fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        src.recycle()
        return rotated
    }

    companion object {
        private const val TAG = "FrameAnalyzer"
    }
}
