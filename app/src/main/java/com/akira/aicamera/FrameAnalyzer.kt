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
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.gesturerecognizer.GestureRecognizer
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions

/** Synchronous MediaPipe video inference on CameraX's single analysis thread. */
class FrameAnalyzer(context: Context, private val vm: MainViewModel) : ImageAnalysis.Analyzer {
    private val faceDetector = FaceDetection.getClient(FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).build())
    private val gestureRecognizer = try {
        GestureRecognizer.createFromOptions(context, GestureRecognizer.GestureRecognizerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("gesture_recognizer.task").build())
            .setRunningMode(RunningMode.VIDEO).setNumHands(2).build())
    } catch (e: Exception) { vm.onError("Could not load gesture model: ${e.message}"); null }
    private val faceLandmarker = try {
        FaceLandmarker.createFromOptions(context, FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
            .setRunningMode(RunningMode.VIDEO).setNumFaces(1).build())
    } catch (e: Exception) { vm.onError("Could not load face mesh: ${e.message}"); null }

    @Volatile var frontCamera = true
    @Volatile private var closed = false
    @Volatile private var faceInFlight = false
    private var lastFaceMs = 0L
    private var lastFrameMs = 0L
    private var lastTimestamp = 0L
    private var fpsStart = 0L
    private var fpsFrames = 0

    override fun analyze(imageProxy: ImageProxy) {
        val now = SystemClock.uptimeMillis()
        if (closed || (vm.ui.value.batterySaver && now - lastFrameMs < 100)) {
            imageProxy.close(); return
        }
        lastFrameMs = now
        val start = SystemClock.elapsedRealtime()
        val frame = try {
            rotate(imageProxy.toBitmap(), imageProxy.imageInfo.rotationDegrees)
        } catch (e: Exception) {
            Log.w(TAG, "Frame conversion failed", e); null
        } finally { imageProxy.close() } ?: return
        val mirrored = frontCamera
        try {
            val timestamp = maxOf(now, lastTimestamp + 1)
            lastTimestamp = timestamp
            val mpImage = BitmapImageBuilder(frame).build()
            try {
                gestureRecognizer?.recognizeForVideo(mpImage, timestamp)?.let { result ->
                    val category = result.gestures().firstOrNull()?.firstOrNull()
                    vm.onHands(result.landmarks(), mirrored, category?.categoryName(), category?.score() ?: 0f, frame.width, frame.height)
                }
                if (vm.ui.value.mode == Mode.FACE && now - lastFaceMs >= 250) {
                    lastFaceMs = now
                    faceLandmarker?.detectForVideo(mpImage, timestamp)?.let { result ->
                        vm.onFaceMesh(result.faceLandmarks().firstOrNull().orEmpty(), mirrored, frame.width, frame.height)
                    }
                    // ML Kit works asynchronously, so give it its own bitmap and release it on completion.
                    if (!faceInFlight) {
                        val copy = frame.copy(Bitmap.Config.ARGB_8888, false)
                        if (copy != null) {
                            faceInFlight = true
                            try {
                                faceDetector.process(InputImage.fromBitmap(copy, 0))
                                    .addOnSuccessListener { faces -> if (!closed) vm.onFaces(faces, copy.width, copy.height) }
                                    .addOnFailureListener { Log.w(TAG, "Face detection failed", it) }
                                    .addOnCompleteListener { copy.recycle(); faceInFlight = false }
                            } catch (e: Exception) { copy.recycle(); faceInFlight = false; Log.w(TAG, "Face detection failed", e) }
                        }
                    }
                }
            } finally { mpImage.close() }
            fpsFrames++
            if (fpsStart == 0L) fpsStart = now
            if (now - fpsStart >= 1000) {
                vm.onPerformance(fpsFrames * 1000f / (now - fpsStart), SystemClock.elapsedRealtime() - start)
                fpsFrames = 0; fpsStart = now
            }
        } catch (e: Exception) {
            Log.w(TAG, "Inference failed", e)
            vm.onError("Detection error: ${e.message}")
        } finally { frame.recycle() }
    }

    /** Call on the analysis executor after clearing the analyzer. */
    fun close() { closed = true; gestureRecognizer?.close(); faceLandmarker?.close(); faceDetector.close() }

    private fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return src
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        if (rotated !== src) src.recycle()
        return rotated
    }
    companion object { private const val TAG = "FrameAnalyzer" }
}
