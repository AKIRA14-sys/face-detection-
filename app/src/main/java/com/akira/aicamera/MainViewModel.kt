package com.akira.aicamera

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark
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

/** One point on screen, normalized 0..1 (x already mirrored for front camera). */
data class HoloPoint(val x: Float, val y: Float)

data class CubeState(
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
    val shape: ShapeType = ShapeType.CUBE
)

data class UiState(
    val mode: Mode = Mode.FACE,
    /** When true, the app auto-switches FACE ⇄ HAND based on what it sees. */
    val autoMode: Boolean = true,
    val face: FaceStatus = FaceStatus(FaceKind.NONE, "Starting camera..."),
    val cube: CubeState = CubeState(),
    /** Hand skeletons: each hand is a list of 21 points (MediaPipe order). */
    val handLandmarks: List<List<HoloPoint>> = emptyList(),
    /** Face landmark dots for the holographic overlay. */
    val faceLandmarks: List<HoloPoint> = emptyList(),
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
    fun onFaces(faces: List<Face>, imageWidth: Int, imageHeight: Int) {
        if (_ui.value.mode != Mode.FACE) return
        val face = faces.maxByOrNull { it.boundingBox.width() }
        val yaw = face?.headEulerAngleY ?: 0f
        val yawDeg = if (yaw.isNaN()) 0f else abs(yaw)
        val status = when {
            face == null -> FaceStatus(FaceKind.NONE, "No face detected")
            imageWidth > 0 && face.boundingBox.width().toFloat() / imageWidth > 0.6f ->
                FaceStatus(FaceKind.CLOSE, "Too close to the camera, move away")
            yawDeg > 15f ->
                FaceStatus(FaceKind.AWAY, "Not focused, ${yawDeg.roundToInt()}° away")
            else -> FaceStatus(FaceKind.FOCUSED, "Focused")
        }

        // Build cyan-style face dots (mirrored for front camera)
        val dots = mutableListOf<HoloPoint>()
        if (face != null && imageWidth > 0 && imageHeight > 0) {
            val ids = listOf(
                FaceLandmark.LEFT_EYE,
                FaceLandmark.RIGHT_EYE,
                FaceLandmark.NOSE_BASE,
                FaceLandmark.MOUTH_LEFT,
                FaceLandmark.MOUTH_RIGHT,
                FaceLandmark.LEFT_CHEEK,
                FaceLandmark.RIGHT_CHEEK,
                FaceLandmark.LEFT_EAR,
                FaceLandmark.RIGHT_EAR
            )
            for (id in ids) {
                val lm = face.getLandmark(id) ?: continue
                val x = 1f - (lm.position.x / imageWidth)
                val y = lm.position.y / imageHeight
                dots.add(HoloPoint(x, y))
            }
        }

        // NOTE: do not wipe handLandmarks here — that made the hand skeleton flicker
        // in FACE mode, since face callbacks arrive more often than hand callbacks.
        _ui.update { it.copy(face = status, faceLandmarks = dots, error = null) }
    }

    @Synchronized
    fun onHands(hands: List<List<NormalizedLandmark>>) {
        val now = SystemClock.uptimeMillis()

        // Convert to screen points (mirror X for front camera)
        val drawn = hands.map { hand ->
            hand.map { lm -> HoloPoint(1f - lm.x(), lm.y()) }
        }

        if (_ui.value.mode == Mode.FACE) {
            handStreak = if (hands.isNotEmpty()) handStreak + 1 else 0
            if (handStreak >= 3 && _ui.value.autoMode) {
                handStreak = 0
                lastHandSeenMs = now
                _ui.update {
                    it.copy(
                        mode = Mode.HAND,
                        handLandmarks = drawn,
                        faceLandmarks = emptyList(),
                        error = null
                    )
                }
            } else {
                // Still in face mode: show hand skeleton if a hand is visible
                _ui.update { it.copy(handLandmarks = drawn, error = null) }
            }
            return
        }

        if (hands.isEmpty()) {
            twoHandsActive = false
            pinchWas.fill(false)
            _ui.update { it.copy(handLandmarks = emptyList(), error = null) }
            if (_ui.value.autoMode && now - lastHandSeenMs > 2000) {
                _ui.update { it.copy(mode = Mode.FACE) }
            }
            return
        }

        lastHandSeenMs = now
        applyHands(hands, drawn, now)
    }

    @Synchronized
    fun onError(message: String) {
        _ui.update { it.copy(error = message) }
    }

    @Synchronized
    fun clearError() {
        _ui.update { it.copy(error = null) }
    }

    /** Locks the app into [mode] and turns off auto-switching. */
    @Synchronized
    fun setMode(mode: Mode) {
        handStreak = 0
        twoHandsActive = false
        pinchWas.fill(false)
        _ui.update { it.copy(mode = mode, autoMode = false) }
    }

    /** Re-enables automatic FACE ⇄ HAND switching. */
    @Synchronized
    fun setAutoMode(enabled: Boolean) {
        _ui.update { it.copy(autoMode = enabled) }
    }

    private fun applyHands(
        hands: List<List<NormalizedLandmark>>,
        drawn: List<List<HoloPoint>>,
        now: Long
    ) {
        val cur = _ui.value.cube
        val targetX: Float
        val targetY: Float
        val targetScale: Float
        val targetRot: Float

        if (hands.size >= 2) {
            val a = palmCenter(hands[0])
            val b = palmCenter(hands[1])
            val ax = 1f - a.first
            val ay = a.second
            val bx = 1f - b.first
            val by = b.second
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
            twoHandsActive = false
            val w = palmCenter(hands[0])
            targetX = 1f - w.first
            targetY = w.second
            targetScale = cur.scale
            targetRot = cur.rotation
        }

        var shape = cur.shape
        for (i in 0..1) {
            val pinch = i < hands.size && isPinching(hands[i])
            if (pinch && !pinchWas[i] && now - lastShapeChangeMs > 700) {
                val values = ShapeType.entries
                shape = values[(shape.ordinal + 1) % values.size]
                lastShapeChangeMs = now
            }
            pinchWas[i] = pinch
        }

        // Faster follow (was 0.35) → less lag, still a bit smooth
        val k = 0.55f
        val newCube = CubeState(
            centerX = cur.centerX + (targetX - cur.centerX) * k,
            centerY = cur.centerY + (targetY - cur.centerY) * k,
            scale = cur.scale + (targetScale - cur.scale) * k,
            rotation = lerpAngle(cur.rotation, targetRot, k),
            shape = shape
        )
        _ui.update {
            it.copy(
                cube = newCube,
                handLandmarks = drawn,
                faceLandmarks = emptyList(),
                error = null
            )
        }
    }

    /** Palm centre = average of wrist + finger bases (much steadier than the wrist alone). */
    private fun palmCenter(hand: List<NormalizedLandmark>): Pair<Float, Float> {
        val idx = intArrayOf(0, 5, 9, 13, 17)
        var x = 0f
        var y = 0f
        for (i in idx) {
            x += hand[i].x()
            y += hand[i].y()
        }
        return (x / idx.size) to (y / idx.size)
    }

    /** Interpolates between two angles taking the shortest way around (avoids π → −π spin). */
    private fun lerpAngle(from: Float, to: Float, t: Float): Float {
        val d = atan2(sin(to - from), cos(to - from))
        return from + d * t
    }

    private fun isPinching(hand: List<NormalizedLandmark>): Boolean {
        if (hand.size < 21) return false
        val thumb = hand[4]
        val index = hand[8]
        val pinchDist = hypot(thumb.x() - index.x(), thumb.y() - index.y())
        // Scale by hand size so the gesture works near and far from the camera.
        val handSize = hypot(hand[9].x() - hand[0].x(), hand[9].y() - hand[0].y())
        return pinchDist < max(handSize, 0.02f) * 0.4f
    }
}
