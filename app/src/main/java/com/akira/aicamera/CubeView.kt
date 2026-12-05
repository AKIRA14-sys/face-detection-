package com.akira.aicamera

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private data class Vec3(val x: Float, val y: Float, val z: Float)

private class Geometry(val vertices: List<Vec3>, val edges: List<Pair<Int, Int>>)

private fun geometryFor(type: ShapeType): Geometry = when (type) {
    ShapeType.CUBE -> {
        val v = (0 until 8).map { i ->
            Vec3(
                if ((i and 1) != 0) 1f else -1f,
                if ((i and 2) != 0) 1f else -1f,
                if ((i and 4) != 0) 1f else -1f
            )
        }
        val e = mutableListOf<Pair<Int, Int>>()
        for (i in 0 until 8) for (j in i + 1 until 8) {
            if ((i xor j).countOneBits() == 1) e.add(i to j)
        }
        Geometry(v, e)
    }
    ShapeType.PYRAMID -> Geometry(
        vertices = listOf(
            Vec3(-1f, 1f, -1f), Vec3(1f, 1f, -1f), Vec3(1f, 1f, 1f), Vec3(-1f, 1f, 1f),
            Vec3(0f, -1.4f, 0f)
        ),
        edges = listOf(0 to 1, 1 to 2, 2 to 3, 3 to 0, 0 to 4, 1 to 4, 2 to 4, 3 to 4)
    )
    ShapeType.OCTAHEDRON -> {
        val v = listOf(
            Vec3(1.3f, 0f, 0f), Vec3(-1.3f, 0f, 0f),
            Vec3(0f, 1.3f, 0f), Vec3(0f, -1.3f, 0f),
            Vec3(0f, 0f, 1.3f), Vec3(0f, 0f, -1.3f)
        )
        val e = mutableListOf<Pair<Int, Int>>()
        // Vertices 2k and 2k+1 are opposite, so skip those pairs
        for (i in 0 until 6) for (j in i + 1 until 6) {
            if (i / 2 != j / 2) e.add(i to j)
        }
        Geometry(v, e)
    }
}

/** Rotates a point (yaw around Y, roll around Z, pitch around X) and applies perspective. */
private fun project(v: Vec3, yaw: Float, roll: Float, pitch: Float): Offset {
    val x1 = v.x * cos(yaw) + v.z * sin(yaw)
    val z1 = -v.x * sin(yaw) + v.z * cos(yaw)
    val y1 = v.y

    val x2 = x1 * cos(roll) - y1 * sin(roll)
    val y2 = x1 * sin(roll) + y1 * cos(roll)
    val z2 = z1

    val y3 = y2 * cos(pitch) - z2 * sin(pitch)
    val z3 = y2 * sin(pitch) + z2 * cos(pitch)

    val k = 3.5f / (3.5f + z3)
    return Offset(x2 * k, y3 * k)
}

@Composable
fun CubeView(state: CubeState, imageWidth: Int, imageHeight: Int, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "spin")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * PI.toFloat(),
        animationSpec = infiniteRepeatable(tween(durationMillis = 12000, easing = LinearEasing)),
        label = "spin"
    )
    val geometry = remember(state.shape) { geometryFor(state.shape) }
    val color = Color(0xFF00E5FF)

    Canvas(modifier = modifier) {
        val scale = maxOf(size.width / imageWidth.coerceAtLeast(1), size.height / imageHeight.coerceAtLeast(1))
        val w = imageWidth * scale
        val h = imageHeight * scale
        val cx = (size.width - w) / 2f + state.centerX * w
        val cy = (size.height - h) / 2f + state.centerY * h
        val unit = min(size.width, size.height) * 0.2f * state.scale

        val points = geometry.vertices.map { project(it, spin, state.rotation, 0.45f) }

        geometry.edges.forEach { (a, b) ->
            drawLine(
                color = color,
                start = Offset(cx + points[a].x * unit, cy + points[a].y * unit),
                end = Offset(cx + points[b].x * unit, cy + points[b].y * unit),
                strokeWidth = 6f
            )
        }
        for (p in points) {
            drawCircle(
                color = color,
                radius = 5f,
                center = Offset(cx + p.x * unit, cy + p.y * unit)
            )
        }
    }
}
