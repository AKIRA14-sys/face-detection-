package com.akira.aicamera

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope

/** MediaPipe hand: connections between the 21 landmarks (skeleton, not a filled palm). */
private val HAND_EDGES: List<Pair<Int, Int>> = listOf(
    // Thumb
    0 to 1, 1 to 2, 2 to 3, 3 to 4,
    // Index
    0 to 5, 5 to 6, 6 to 7, 7 to 8,
    // Middle
    0 to 9, 9 to 10, 10 to 11, 11 to 12,
    // Ring
    0 to 13, 13 to 14, 14 to 15, 15 to 16,
    // Pinky
    0 to 17, 17 to 18, 18 to 19, 19 to 20,
    // Light palm links (lines only)
    5 to 9, 9 to 13, 13 to 17
)

private val HOLO = Color(0xFF00E5FF)
private val HOLO_DIM = Color(0xFF00E5FF).copy(alpha = 0.35f)

@Composable
fun HoloOverlay(
    hands: List<List<HoloPoint>>,
    faceDots: List<HoloPoint>,
    imageWidth: Int,
    imageHeight: Int,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        // Map the upright analysis image into PreviewView's FILL_CENTER crop.
        val scale = maxOf(size.width / imageWidth.coerceAtLeast(1), size.height / imageHeight.coerceAtLeast(1))
        val drawnWidth = imageWidth * scale
        val drawnHeight = imageHeight * scale
        fun point(p: HoloPoint) = Offset((size.width - drawnWidth) / 2f + p.x * drawnWidth, (size.height - drawnHeight) / 2f + p.y * drawnHeight)
        // Full face landmark mesh (rendered as a point cloud).
        for (p in faceDots) {
            val c = point(p)
            drawCircle(color = HOLO_DIM, radius = 3f, center = c)
            drawCircle(color = HOLO, radius = 1.5f, center = c)
        }

        // Hand skeletons
        for (hand in hands) {
            if (hand.size < 21) continue
            drawHandSkeleton(hand.map(::point))
        }
    }
}

private fun DrawScope.drawHandSkeleton(pts: List<Offset>) {

    // Soft glow under the lines
    for ((a, b) in HAND_EDGES) {
        if (a >= pts.size || b >= pts.size) continue
        drawLine(
            color = HOLO_DIM,
            start = pts[a],
            end = pts[b],
            strokeWidth = 12f,
            cap = StrokeCap.Round
        )
    }
    // Bright core lines
    for ((a, b) in HAND_EDGES) {
        if (a >= pts.size || b >= pts.size) continue
        drawLine(
            color = HOLO,
            start = pts[a],
            end = pts[b],
            strokeWidth = 4f,
            cap = StrokeCap.Round
        )
    }
    // Joint dots
    for (p in pts) {
        drawCircle(color = HOLO_DIM, radius = 8f, center = p)
        drawCircle(color = HOLO, radius = 3.5f, center = p)
    }
}