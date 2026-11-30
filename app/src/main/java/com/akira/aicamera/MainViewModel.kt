package com.akira.aicamera

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mlkit.vision.face.Face
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

enum class Mode { FACE, HAND }
enum class FaceKind { NONE, FOCUSED, AWAY, CLOSE }
enum class ShapeType { CUBE, PYRAMID, OCTAHEDRON }

data class FaceStatus(val kind: FaceKind, val text: String)

data class CubeState(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val shape: ShapeType = ShapeType.CUBE
)

data class UiState(
    val mode: Mode = Mode.FACE,
    val face: FaceStatus = FaceStatus(FaceKind.NONE, "Starting camera..."),
    val cube: CubeState = CubeState(),
    val error: String? = null
)

class MainViewModel : ViewModel() {

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var handStreak = 0
    private var lastHandSeenMs = 0L
    private var lastShapeChangeMs = 0L
    private val pinchWas = BooleanArray(2)
    private var twoHandsActive = false
    private var baseDist = 0.1f
    private var baseAngle = 0f
    private var baseScale = 1f
    private var baseRotation = 0f

    @Synchronized
    fun onFaces(faces: List<Face>, imageWidth: Int) {
        if (_ui.value.mode != Mode.FACE) return
        val face = faces.maxByOrNull { it.boundingBox.width() }
        val status = when {
            face == null -> FaceStatus(FaceKind.NONE, "No face detected")
            face.boundingBox.width().toFloat() / imageWidth > 0.6f ->
                FaceStatus(FaceKind.CLOSE, "Too close to the camera, move away")
            abs(face.headEulerAngleY) > 15f ->
                FaceStatus(FaceKind.AWAY, "Not focused, ${abs(face.headEulerAngleY).roundToInt()}° away")
            else -> FaceStatus(FaceKind.FOCUSED, "Focused")
        }
        _ui.update { it.copy(face = status) }
    }

    @Synchronized
    fun onHands(hands: List<List<NormalizedLandmark>>) {
        val now = SystemClock.uptimeMillis()

        if (_ui.value.mode == Mode.FACE) {
            // Require 3 consecutive frames with a hand before switching
            handStreak = if (hands.isNotEmpty()) handStreak + 1 else 0
            if (handStreak >= 3) {
                handStreak = 0
                lastHandSeenMs = now
                _ui.update { it.copy(mode = Mode.HAND) }
            }
            return
        }

        if (hands.isEmpty()) {
            twoHandsActive = false
            pinchWas.fill(false)
            // Return to face mode after 2 seconds without a hand
            if (now - lastHandSeenMs > 2000) {
                _ui.update { it.copy(mode = Mode.FACE) }
            }
            return
        }

        lastHandSeenMs = now
        applyHands(hands, now)
    }

    @Synchronized
    fun onError(message: String) {
        _ui.update { it.copy(error = message) }
    }

    private fun applyHands(hands: List<List<NormalizedLandmark>>, now: Long) {
        val cur = _ui.value.cube
        val targetX: Float
        val targetY: Float
        val targetScale: Float
        val targetRot: Float

        if (hands.size >= 2) {
            // Two hands: midpoint moves, distance stretches, angle turns
            val a = hands[0][0]
            val b = hands[1][0]
            val ax = 1f - a.x()
            val ay = a.y()
            val bx = 1f - b.x()
            val by = b.y()
            val dx = bx - ax
            val dy = by - ay
            val dist = max(hypot(dx, dy), 0.01f)
            val angle = atan2(dy, dx)

            if (!twoHandsActive) {
                twoHandsActive = true
                baseDist = dist
                baseAngle = angle
                baseScale = cur.scale
                baseRotation = cur.rotation
            }

            targetScale = (baseScale * dist / baseDist).coerceIn(0.3f, 3f)
            val delta = atan2(sin(angle - baseAngle), cos(angle - baseAngle))
            targetRot = baseRotation + delta
            targetX = (ax + bx) / 2f
            targetY = (ay + by) / 2f
        } else {
            // One hand: wrist moves the cube
            twoHandsActive = false
            val w = hands[0][0]
            targetX = 1f - w.x()
            targetY = w.y()
            targetScale = cur.scale
            targetRot = cur.rotation
        }

        // Pinch on either hand cycles the shape (rising edge, with cooldown)
        var shape = cur.shape
        for (i in 0..1) {
            val pinch = i < hands.size && isPinching(hands[i])
            if (pinch && !pinchWas[i] && now - lastShapeChangeMs > 700) {
                val values = ShapeType.values()
                shape = values[(shape.ordinal + 1) % values.size]
                lastShapeChangeMs = now
            }
            pinchWas[i] = pinch
        }

        // Smooth toward targets to reduce tracking jitter
        val k = 0.35f
        val newCube = CubeState(
            centerX = cur.centerX + (targetX - cur.centerX) * k,
            centerY = cur.centerY + (targetY - cur.centerY) * k,
            scale = cur.scale + (targetScale - cur.scale) * k,
            rotation = cur.rotation + (targetRot - cur.rotation) * k,
            shape = shape
        )
        _ui.update { it.copy(cube = newCube) }
    }

    private fun isPinching(hand: List<NormalizedLandmark>): Boolean {
        val thumb = hand[4]
        val index = hand[8]
        return hypot(thumb.x() - index.x(), thumb.y() - index.y()) < 0.06f
    }
}
