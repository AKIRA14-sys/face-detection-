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
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        // Face landmark dots
        for (p in faceDots) {
            val c = Offset(p.x * size.width, p.y * size.height)
            drawCircle(color = HOLO_DIM, radius = 10f, center = c)
            drawCircle(color = HOLO, radius = 4f, center = c)
        }

        // Hand skeletons
        for (hand in hands) {
            if (hand.size < 21) continue
            drawHandSkeleton(hand)
        }
    }
}

private fun DrawScope.drawHandSkeleton(hand: List<HoloPoint>) {
    val pts = hand.map { Offset(it.x * size.width, it.y * size.height) }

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