package com.darthwolf.rhythm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*

val BALLS = listOf("Glass", "Neon", "Beach", "Fire", "Ice", "Galaxy", "Soccer", "Wolf eye")

fun DrawScope.drawBall(style: String, at: Offset, r: Float, time: Float) {
    fun shine(vararg colors: Color) = drawCircle(Brush.radialGradient(colors.toList(), Offset(at.x - r / 3, at.y - r / 3), r * 1.5f), r, at)
    fun dot(x: Float, y: Float, size: Float, color: Color) = drawCircle(color, size * r, Offset(at.x + x * r, at.y + y * r))
    drawCircle(Cyan.copy(alpha = .25f), r * 1.35f, at)
    when (style) {
        "Neon" -> drawCircle(Pink, r, at, style = Stroke(r * .25f))
        "Beach" -> { val colors = listOf(Cyan, Color.White, Pink, Color.Yellow)
            for (i in 0 until 8) drawArc(colors[i % 4], i * 45f + time * 120f, 45f, true, Offset(at.x - r, at.y - r), Size(r * 2, r * 2)) }
        "Fire" -> shine(Color(0xFFFFF7A8), Color(0xFFFF7A00), Color(0xFFB80000))
        "Ice" -> shine(Color.White, Color(0xFF9BE7FF), Color(0xFF1565C0))
        "Galaxy" -> { shine(Color(0xFFD58CFF), Color(0xFF3B1A8F), Color(0xFF050018)); dot(.3f, .2f, .07f, Color.White); dot(-.4f, .4f, .05f, Color.White); dot(.1f, -.5f, .06f, Color.White) }
        "Soccer" -> { dot(0f, 0f, 1f, Color.White); dot(0f, 0f, .32f, Color.Black); dot(.75f, 0f, .2f, Color.Black); dot(-.75f, 0f, .2f, Color.Black); dot(0f, .75f, .2f, Color.Black); dot(0f, -.75f, .2f, Color.Black) }
        "Wolf eye" -> { dot(0f, 0f, 1f, Color(0xFF04102B)); dot(0f, 0f, .7f, Cyan); drawOval(Color.Black, Offset(at.x - r * .14f, at.y - r * .55f), Size(r * .28f, r * 1.1f)); dot(-.25f, -.3f, .12f, Color.White) }
        else -> shine(Color.White, Color(0xFFBDEBFF), Cyan)
    }
}
