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
        val status = when {
            face == null -> FaceStatus(FaceKind.NONE, "No face detected")
            face.boundingBox.width().toFloat() / imageWidth > 0.6f ->
                FaceStatus(FaceKind.CLOSE, "Too close to the camera, move away")
            abs(face.headEulerAngleY) > 15f ->
                FaceStatus(FaceKind.AWAY, "Not focused, ${abs(face.headEulerAngleY).roundToInt()}° away")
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

        _ui.update { it.copy(face = status, faceLandmarks = dots, handLandmarks = emptyList()) }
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
            if (handStreak >= 3) {
                handStreak = 0
                lastHandSeenMs = now
                _ui.update {
                    it.copy(
                        mode = Mode.HAND,
                        handLandmarks = drawn,
                        faceLandmarks = emptyList()
                    )
                }
            } else {
                // Still in face mode: show hand skeleton if a hand is visible
                _ui.update { it.copy(handLandmarks = drawn) }
            }
            return
        }

        if (hands.isEmpty()) {
            twoHandsActive = false
            pinchWas.fill(false)
            _ui.update { it.copy(handLandmarks = emptyList()) }
            if (now - lastHandSeenMs > 2000) {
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
            twoHandsActive = false
            val w = hands[0][0]
            targetX = 1f - w.x()
            targetY = w.y()
            targetScale = cur.scale
            targetRot = cur.rotation
        }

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

        // Faster follow (was 0.35) → less lag, still a bit smooth
        val k = 0.55f
        val newCube = CubeState(
            centerX = cur.centerX + (targetX - cur.centerX) * k,
            centerY = cur.centerY + (targetY - cur.centerY) * k,
            scale = cur.scale + (targetScale - cur.scale) * k,
            rotation = cur.rotation + (targetRot - cur.rotation) * k,
            shape = shape
        )
        _ui.update {
            it.copy(
                cube = newCube,
                handLandmarks = drawn,
                faceLandmarks = emptyList()
            )
        }
    }

    private fun isPinching(hand: List<NormalizedLandmark>): Boolean {
        val thumb = hand[4]
        val index = hand[8]
        return hypot(thumb.x() - index.x(), thumb.y() - index.y()) < 0.06f
    }
}