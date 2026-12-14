package com.xplore.multitab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun XplorePhoneStorageIcon(size: Dp = 28.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        // Back grey bevel body
        drawRoundRect(
            color = Color(0xFF39424E),
            topLeft = Offset(w * 0.22f, h * 0.06f),
            size = Size(w * 0.56f, h * 0.88f),
            cornerRadius = CornerRadius(w * 0.08f)
        )
        // Turquoise/cyan screen face (authentic X-plore device icon)
        drawRoundRect(
            color = Color(0xFF56C2E6),
            topLeft = Offset(w * 0.27f, h * 0.14f),
            size = Size(w * 0.46f, h * 0.62f),
            cornerRadius = CornerRadius(w * 0.04f)
        )
        // Warm highlight stripe
        drawRect(
            color = Color(0xFFB3EBF8),
            topLeft = Offset(w * 0.27f, h * 0.56f),
            size = Size(w * 0.46f, h * 0.16f)
        )
        // Home dot
        drawCircle(
            color = Color(0xFFE5B84B),
            radius = w * 0.05f,
            center = Offset(w * 0.50f, h * 0.85f)
        )
    }
}

@Composable
fun XploreZipBoxIcon(size: Dp = 30.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        // Blue archive folder base
        drawRoundRect(
            color = Color(0xFF2889E0),
            topLeft = Offset(w * 0.08f, h * 0.14f),
            size = Size(w * 0.36f, h * 0.16f),
            cornerRadius = CornerRadius(3f)
        )
        drawRoundRect(
            color = Color(0xFF42A8F5),
            topLeft = Offset(w * 0.08f, h * 0.24f),
            size = Size(w * 0.84f, h * 0.64f),
            cornerRadius = CornerRadius(5f)
        )
        // Silver zipper belt across center
        drawRect(
            color = Color(0xFFE2E8F0),
            topLeft = Offset(w * 0.08f, h * 0.44f),
            size = Size(w * 0.84f, h * 0.26f)
        )
        // Zipper teeth ticks
        var x = w * 0.14f
        while (x < w * 0.86f) {
            drawRect(color = Color(0xFF475569), topLeft = Offset(x, h * 0.48f), size = Size(w * 0.04f, h * 0.07f))
            drawRect(color = Color(0xFF475569), topLeft = Offset(x + w * 0.03f, h * 0.58f), size = Size(w * 0.04f, h * 0.07f))
            x += w * 0.11f
        }
        // Dark zipper pull clasp
        drawRoundRect(
            color = Color(0xFF334155),
            topLeft = Offset(w * 0.52f, h * 0.36f),
            size = Size(w * 0.16f, h * 0.38f),
            cornerRadius = CornerRadius(3f)
        )
    }
}

@Composable
fun XploreApkBugIcon(size: Dp = 30.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val green = Color(0xFF8CC63F)
        // Antennae
        drawLine(green, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.23f, h * 0.16f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
        drawLine(green, Offset(w * 0.66f, h * 0.34f), Offset(w * 0.77f, h * 0.16f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
        // Semi-circle Android dome head
        drawArc(
            color = green,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(w * 0.14f, h * 0.26f),
            size = Size(w * 0.72f, h * 0.82f)
        )
        drawRect(color = green, topLeft = Offset(w * 0.14f, h * 0.66f), size = Size(w * 0.72f, h * 0.18f))
        // White eyes
        drawCircle(Color.White, radius = w * 0.055f, center = Offset(w * 0.35f, h * 0.54f))
        drawCircle(Color.White, radius = w * 0.055f, center = Offset(w * 0.65f, h * 0.54f))
    }
}

@Composable
fun XploreThickCheckmark(checked: Boolean, size: Dp = 30.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.14f, h * 0.54f)
            lineTo(w * 0.38f, h * 0.78f)
            lineTo(w * 0.86f, h * 0.24f)
        }
        drawPath(
            path = path,
            color = if (checked) Color(0xFFF59E0B) else Color(0xFF33373D),
            style = Stroke(width = w * 0.22f, cap = StrokeCap.Butt, join = StrokeJoin.Miter)
        )
    }
}

@Composable
fun XploreBluePaneArrow(pointLeft: Boolean, size: Dp = 34.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            if (pointLeft) {
                moveTo(w * 0.90f, h * 0.34f)
                lineTo(w * 0.44f, h * 0.34f)
                lineTo(w * 0.44f, h * 0.14f)
                lineTo(w * 0.08f, h * 0.50f)
                lineTo(w * 0.44f, h * 0.86f)
                lineTo(w * 0.44f, h * 0.66f)
                lineTo(w * 0.90f, h * 0.66f)
                close()
            } else {
                moveTo(w * 0.10f, h * 0.34f)
                lineTo(w * 0.56f, h * 0.34f)
                lineTo(w * 0.56f, h * 0.14f)
                lineTo(w * 0.92f, h * 0.50f)
                lineTo(w * 0.56f, h * 0.86f)
                lineTo(w * 0.56f, h * 0.66f)
                lineTo(w * 0.10f, h * 0.66f)
                close()
            }
        }
        drawPath(path, color = Color(0xFF2162E6))
    }
}

@Composable
fun XploreColorfulActionIcon(kind: String, size: Dp = 28.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        when (kind) {
            "info" -> {
                val p = Path()
                val pts = 16
                for (i in 0 until pts) {
                    val r = if (i % 2 == 0) w * 0.46f else w * 0.37f
                    val a = (i * 2.0 * PI / pts).toFloat()
                    val x = w * 0.5f + cos(a) * r
                    val y = h * 0.5f + sin(a) * r
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                drawPath(p, Color(0xFF29B6F6))
                drawCircle(Color.White, radius = w * 0.06f, center = Offset(w * 0.5f, h * 0.30f))
                drawRect(Color.White, topLeft = Offset(w * 0.44f, h * 0.42f), size = Size(w * 0.12f, h * 0.30f))
            }
            "up" -> {
                val p = Path().apply {
                    moveTo(w * 0.16f, h * 0.84f)
                    quadraticTo(w * 0.16f, h * 0.36f, w * 0.56f, h * 0.36f)
                    lineTo(w * 0.56f, h * 0.14f)
                    lineTo(w * 0.90f, h * 0.48f)
                    lineTo(w * 0.56f, h * 0.80f)
                    lineTo(w * 0.56f, h * 0.58f)
                    quadraticTo(w * 0.36f, h * 0.58f, w * 0.32f, h * 0.84f)
                    close()
                }
                drawPath(p, Color(0xFF66BB6A))
            }
            "diskmap" -> {
                val oval = Size(w * 0.82f, h * 0.82f)
                val tl = Offset(w * 0.09f, h * 0.09f)
                drawArc(Color(0xFF42A5F5), 0f, 110f, true, tl, oval)
                drawArc(Color(0xFFEC407A), 110f, 80f, true, tl, oval)
                drawArc(Color(0xFFFFCA28), 190f, 95f, true, tl, oval)
                drawArc(Color(0xFF66BB6A), 285f, 75f, true, tl, oval)
            }
            "rename" -> {
                drawRoundRect(Color(0xFF1E88E5), Offset(w * 0.10f, h * 0.14f), Size(w * 0.80f, h * 0.72f), CornerRadius(5f))
                val p = Path().apply {
                    moveTo(w * 0.26f, h * 0.72f)
                    lineTo(w * 0.68f, h * 0.28f)
                    lineTo(w * 0.78f, h * 0.38f)
                    lineTo(w * 0.36f, h * 0.80f)
                    close()
                }
                drawPath(p, Color(0xFFE3F2FD))
            }
            "copy" -> {
                drawRoundRect(Color(0xFF78909C), Offset(w * 0.10f, h * 0.12f), Size(w * 0.54f, h * 0.62f), CornerRadius(4f))
                drawRoundRect(Color(0xFFB0BEC5), Offset(w * 0.34f, h * 0.26f), Size(w * 0.54f, h * 0.62f), CornerRadius(4f))
                drawCircle(Color(0xFF66BB6A), radius = w * 0.16f, center = Offset(w * 0.76f, h * 0.74f))
            }
            "clipboard" -> {
                drawRoundRect(Color(0xFFD4A34C), Offset(w * 0.16f, h * 0.18f), Size(w * 0.68f, h * 0.74f), CornerRadius(5f))
                drawRoundRect(Color(0xFFFFF8E1), Offset(w * 0.26f, h * 0.30f), Size(w * 0.48f, h * 0.52f), CornerRadius(3f))
                drawRoundRect(Color(0xFF5D4037), Offset(w * 0.34f, h * 0.08f), Size(w * 0.32f, h * 0.16f), CornerRadius(4f))
            }
            "zip" -> {
                drawRoundRect(Color(0xFF8D6E63), Offset(w * 0.12f, h * 0.24f), Size(w * 0.76f, h * 0.64f), CornerRadius(4f))
                drawRect(Color(0xFFD7CCC8), Offset(w * 0.44f, h * 0.24f), Size(w * 0.12f, h * 0.64f))
                drawCircle(Color(0xFF66BB6A), radius = w * 0.16f, center = Offset(w * 0.76f, h * 0.72f))
            }
            "delete" -> {
                drawRoundRect(Color(0xFFC62828), Offset(w * 0.18f, h * 0.12f), Size(w * 0.64f, h * 0.14f), CornerRadius(3f))
                drawRoundRect(Color(0xFFE53935), Offset(w * 0.24f, h * 0.28f), Size(w * 0.52f, h * 0.62f), CornerRadius(4f))
            }
            "newfolder" -> {
                drawRoundRect(Color(0xFFD49A2A), Offset(w * 0.08f, h * 0.18f), Size(w * 0.38f, h * 0.16f), CornerRadius(3f))
                drawRoundRect(Color(0xFFFBC02D), Offset(w * 0.08f, h * 0.28f), Size(w * 0.82f, h * 0.56f), CornerRadius(4f))
                drawCircle(Color(0xFFD32F2F), radius = w * 0.18f, center = Offset(w * 0.78f, h * 0.74f))
                drawRect(Color.White, Offset(w * 0.68f, h * 0.71f), Size(w * 0.20f, h * 0.06f))
                drawRect(Color.White, Offset(w * 0.75f, h * 0.64f), Size(w * 0.06f, h * 0.20f))
            }
            "wifi" -> {
                val c = Color(0xFF29B6F6)
                drawArc(c, 215f, 110f, false, Offset(w * 0.06f, h * 0.22f), Size(w * 0.88f, h * 0.88f), style = Stroke(w * 0.11f, cap = StrokeCap.Round))
                drawArc(c, 215f, 110f, false, Offset(w * 0.22f, h * 0.38f), Size(w * 0.56f, h * 0.56f), style = Stroke(w * 0.11f, cap = StrokeCap.Round))
                drawCircle(c, radius = w * 0.09f, center = Offset(w * 0.50f, h * 0.78f))
            }
            "ftp" -> {
                drawRoundRect(Color(0xFF7E57C2), Offset(w * 0.10f, h * 0.26f), Size(w * 0.62f, h * 0.56f), CornerRadius(5f))
                drawArc(Color(0xFF76FF03), 210f, 120f, false, Offset(w * 0.42f, h * 0.10f), Size(w * 0.48f, h * 0.48f), style = Stroke(w * 0.09f, cap = StrokeCap.Round))
            }
            "newtxt" -> {
                drawRoundRect(Color(0xFF90A4AE), Offset(w * 0.18f, h * 0.10f), Size(w * 0.62f, h * 0.78f), CornerRadius(4f))
                drawCircle(Color(0xFFD32F2F), radius = w * 0.18f, center = Offset(w * 0.76f, h * 0.74f))
                drawRect(Color.White, Offset(w * 0.66f, h * 0.71f), Size(w * 0.20f, h * 0.06f))
                drawRect(Color.White, Offset(w * 0.73f, h * 0.64f), Size(w * 0.06f, h * 0.20f))
            }
            else -> {
                drawCircle(Color(0xFF29B6F6), radius = w * 0.34f, center = Offset(w * 0.5f, h * 0.5f))
            }
        }
    }
}
