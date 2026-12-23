package app.reframe.camera.ui

import androidx.compose.foundation.Canvas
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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun FlashIcon(
    modifier: Modifier,
    color: Color,
    slashed: Boolean = false
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.56f, h * 0.12f)
            lineTo(w * 0.24f, h * 0.54f)
            lineTo(w * 0.50f, h * 0.54f)
            lineTo(w * 0.44f, h * 0.88f)
            lineTo(w * 0.76f, h * 0.46f)
            lineTo(w * 0.50f, h * 0.46f)
            close()
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        if (slashed) {
            drawLine(
                color = color,
                start = Offset(w * 0.18f, h * 0.18f),
                end = Offset(w * 0.82f, h * 0.82f),
                strokeWidth = w * 0.08f,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun ChevronIcon(modifier: Modifier, color: Color, down: Boolean) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (down) {
                moveTo(w * 0.24f, h * 0.38f)
                lineTo(w * 0.50f, h * 0.64f)
                lineTo(w * 0.76f, h * 0.38f)
            } else {
                moveTo(w * 0.24f, h * 0.62f)
                lineTo(w * 0.50f, h * 0.36f)
                lineTo(w * 0.76f, h * 0.62f)
            }
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

@Composable
fun FlipCameraIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.075f
        val rectTopLeft = Offset(w * 0.18f, h * 0.18f)
        val rectSize = Size(w * 0.64f, h * 0.64f)
        drawArc(
            color = color,
            startAngle = 210f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        drawArc(
            color = color,
            startAngle = 30f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = rectTopLeft,
            size = rectSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        // Top-right arrowhead
        val p1 = Path().apply {
            moveTo(w * 0.69f, h * 0.20f)
            lineTo(w * 0.80f, h * 0.31f)
            lineTo(w * 0.64f, h * 0.34f)
        }
        drawPath(p1, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Bottom-left arrowhead
        val p2 = Path().apply {
            moveTo(w * 0.31f, h * 0.80f)
            lineTo(w * 0.20f, h * 0.69f)
            lineTo(w * 0.36f, h * 0.66f)
        }
        drawPath(p2, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun GridIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.07f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.14f),
            size = Size(w * 0.72f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
            style = Stroke(width = s)
        )
        drawLine(color, Offset(w * 0.38f, h * 0.14f), Offset(w * 0.38f, h * 0.86f), s)
        drawLine(color, Offset(w * 0.62f, h * 0.14f), Offset(w * 0.62f, h * 0.86f), s)
        drawLine(color, Offset(w * 0.14f, h * 0.38f), Offset(w * 0.86f, h * 0.38f), s)
        drawLine(color, Offset(w * 0.14f, h * 0.62f), Offset(w * 0.86f, h * 0.62f), s)
    }
}

@Composable
fun SunIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val c = Offset(w / 2f, size.height / 2f)
        val r = w * 0.18f
        drawCircle(color = color, radius = r, center = c, style = Stroke(width = w * 0.075f))
        for (i in 0 until 8) {
            val angle = i * (PI / 4.0)
            val start = Offset(
                c.x + (cos(angle) * w * 0.28f).toFloat(),
                c.y + (sin(angle) * w * 0.28f).toFloat()
            )
            val end = Offset(
                c.x + (cos(angle) * w * 0.39f).toFloat(),
                c.y + (sin(angle) * w * 0.39f).toFloat()
            )
            drawLine(color, start, end, w * 0.075f, StrokeCap.Round)
        }
    }
}

@Composable
fun SettingsGearIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val cx = w / 2f
        val cy = size.height / 2f
        val s = w * 0.085f
        val teeth = 8
        val outerR = w * 0.41f
        val innerR = w * 0.305f
        val step = (2.0 * PI) / teeth
        val path = Path()
        for (i in 0 until teeth) {
            val a0 = i * step - step * 0.22
            val a1 = i * step - step * 0.12
            val a2 = i * step + step * 0.12
            val a3 = i * step + step * 0.22
            val a4 = i * step + step * 0.50
            val p0x = cx + (cos(a0) * innerR).toFloat()
            val p0y = cy + (sin(a0) * innerR).toFloat()
            val p1x = cx + (cos(a1) * outerR).toFloat()
            val p1y = cy + (sin(a1) * outerR).toFloat()
            val p2x = cx + (cos(a2) * outerR).toFloat()
            val p2y = cy + (sin(a2) * outerR).toFloat()
            val p3x = cx + (cos(a3) * innerR).toFloat()
            val p3y = cy + (sin(a3) * innerR).toFloat()
            val p4x = cx + (cos(a4) * innerR).toFloat()
            val p4y = cy + (sin(a4) * innerR).toFloat()
            if (i == 0) path.moveTo(p0x, p0y) else path.lineTo(p0x, p0y)
            path.lineTo(p1x, p1y)
            path.lineTo(p2x, p2y)
            path.lineTo(p3x, p3y)
            path.lineTo(p4x, p4y)
        }
        path.close()
        drawPath(path, color = color, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color = color, radius = w * 0.14f, center = Offset(cx, cy), style = Stroke(width = s))
    }
}

@Composable
fun BackArrowIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.085f
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.22f)
            lineTo(w * 0.20f, h * 0.50f)
            lineTo(w * 0.50f, h * 0.78f)
        }
        drawPath(path, color, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.82f, h * 0.50f), s, StrokeCap.Round)
    }
}

@Composable
fun InfoCircleIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.075f
        drawCircle(color, radius = w * 0.40f, center = Offset(w / 2f, h / 2f), style = Stroke(width = s))
        drawCircle(color, radius = w * 0.05f, center = Offset(w / 2f, h * 0.33f))
        drawLine(color, Offset(w / 2f, h * 0.47f), Offset(w / 2f, h * 0.69f), s, StrokeCap.Round)
    }
}

@Composable
fun ChevronRightIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.36f, h * 0.22f)
            lineTo(w * 0.66f, h * 0.50f)
            lineTo(w * 0.36f, h * 0.78f)
        }
        drawPath(path, color, style = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ResetIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.095f
        // Smooth counter-clockwise circular arrow ending at top-left
        drawArc(
            color = color,
            startAngle = -140f,
            sweepAngle = 280f,
            useCenter = false,
            topLeft = Offset(w * 0.18f, h * 0.18f),
            size = Size(w * 0.64f, h * 0.64f),
            style = Stroke(width = s, cap = StrokeCap.Round)
        )
        // Filled arrowhead pointing smoothly counter-clockwise along the arc tangent
        val head = Path().apply {
            moveTo(w * 0.19f, h * 0.12f)
            lineTo(w * 0.22f, h * 0.36f)
            lineTo(w * 0.42f, h * 0.26f)
            close()
        }
        drawPath(head, color = color)
    }
}

@Composable
fun FlashAutoIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.075f
        val path = Path().apply {
            moveTo(w * 0.44f, h * 0.12f)
            lineTo(w * 0.18f, h * 0.54f)
            lineTo(w * 0.40f, h * 0.54f)
            lineTo(w * 0.34f, h * 0.86f)
            lineTo(w * 0.60f, h * 0.46f)
            lineTo(w * 0.38f, h * 0.46f)
            close()
        }
        drawPath(path, color, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Crisp "A" badge on right side
        val aPath = Path().apply {
            moveTo(w * 0.62f, h * 0.84f)
            lineTo(w * 0.75f, h * 0.52f)
            lineTo(w * 0.88f, h * 0.84f)
        }
        drawPath(aPath, color, style = Stroke(width = s * 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.66f, h * 0.74f), Offset(w * 0.84f, h * 0.74f), s * 0.85f, StrokeCap.Round)
    }
}

@Composable
fun TorchIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.075f
        // Beams
        drawLine(color, Offset(w * 0.50f, h * 0.10f), Offset(w * 0.50f, h * 0.22f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.28f, h * 0.18f), Offset(w * 0.36f, h * 0.26f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.72f, h * 0.18f), Offset(w * 0.64f, h * 0.26f), s, StrokeCap.Round)
        // Head & handle
        val body = Path().apply {
            moveTo(w * 0.30f, h * 0.34f)
            lineTo(w * 0.70f, h * 0.34f)
            lineTo(w * 0.60f, h * 0.52f)
            lineTo(w * 0.60f, h * 0.86f)
            lineTo(w * 0.40f, h * 0.86f)
            lineTo(w * 0.40f, h * 0.52f)
            close()
        }
        drawPath(body, color, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun AspectIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.08f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.24f),
            size = Size(w * 0.76f, h * 0.52f),
            cornerRadius = CornerRadius(w * 0.08f, w * 0.08f),
            style = Stroke(width = s)
        )
        drawLine(color, Offset(w * 0.26f, h * 0.38f), Offset(w * 0.42f, h * 0.38f), s * 0.9f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.26f, h * 0.38f), Offset(w * 0.26f, h * 0.54f), s * 0.9f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.74f, h * 0.62f), Offset(w * 0.58f, h * 0.62f), s * 0.9f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.74f, h * 0.62f), Offset(w * 0.74f, h * 0.46f), s * 0.9f, StrokeCap.Round)
    }
}

@Composable
fun LevelIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.085f
        val cy = h * 0.50f
        drawLine(color, Offset(w * 0.10f, cy), Offset(w * 0.36f, cy), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.64f, cy), Offset(w * 0.90f, cy), s, StrokeCap.Round)
        drawCircle(color, radius = w * 0.11f, center = Offset(w * 0.50f, cy), style = Stroke(width = s))
    }
}

@Composable
fun GuideFrameIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.08f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.18f),
            size = Size(w * 0.72f, h * 0.64f),
            cornerRadius = CornerRadius(w * 0.06f, w * 0.06f),
            style = Stroke(width = s * 0.75f)
        )
        drawLine(color, Offset(w * 0.14f, h * 0.36f), Offset(w * 0.86f, h * 0.36f), s * 0.9f)
        drawLine(color, Offset(w * 0.14f, h * 0.64f), Offset(w * 0.86f, h * 0.64f), s * 0.9f)
    }
}

@Composable
fun MotionIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.08f
        drawCircle(color, radius = w * 0.16f, center = Offset(w * 0.62f, h * 0.50f), style = Stroke(width = s))
        drawLine(color, Offset(w * 0.14f, h * 0.36f), Offset(w * 0.34f, h * 0.36f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.10f, h * 0.50f), Offset(w * 0.36f, h * 0.50f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.64f), Offset(w * 0.34f, h * 0.64f), s, StrokeCap.Round)
    }
}

@Composable
fun FormatIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.08f
        val doc = Path().apply {
            moveTo(w * 0.24f, h * 0.14f)
            lineTo(w * 0.60f, h * 0.14f)
            lineTo(w * 0.78f, h * 0.32f)
            lineTo(w * 0.78f, h * 0.86f)
            lineTo(w * 0.24f, h * 0.86f)
            close()
        }
        drawPath(doc, color, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.58f, h * 0.14f), Offset(w * 0.58f, h * 0.34f), s * 0.85f)
        drawLine(color, Offset(w * 0.58f, h * 0.34f), Offset(w * 0.78f, h * 0.34f), s * 0.85f)
    }
}

@Composable
fun ExposureBadgeIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.08f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.16f, h * 0.16f),
            size = Size(w * 0.68f, h * 0.68f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = Stroke(width = s)
        )
        drawLine(color, Offset(w * 0.26f, h * 0.74f), Offset(w * 0.74f, h * 0.26f), s * 0.9f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.28f, h * 0.36f), Offset(w * 0.46f, h * 0.36f), s * 0.85f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.37f, h * 0.27f), Offset(w * 0.37f, h * 0.45f), s * 0.85f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.54f, h * 0.64f), Offset(w * 0.72f, h * 0.64f), s * 0.85f, StrokeCap.Round)
    }
}

@Composable
fun LookIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.075f
        drawCircle(color, radius = w * 0.21f, center = Offset(w * 0.50f, h * 0.34f), style = Stroke(width = s))
        drawCircle(color, radius = w * 0.21f, center = Offset(w * 0.34f, h * 0.63f), style = Stroke(width = s))
        drawCircle(color, radius = w * 0.21f, center = Offset(w * 0.66f, h * 0.63f), style = Stroke(width = s))
    }
}

@Composable
fun PeakingIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.085f
        // Corner focus brackets
        drawLine(color, Offset(w * 0.14f, h * 0.34f), Offset(w * 0.14f, h * 0.14f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.14f), Offset(w * 0.34f, h * 0.14f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.66f, h * 0.14f), Offset(w * 0.86f, h * 0.14f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.86f, h * 0.14f), Offset(w * 0.86f, h * 0.34f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.66f), Offset(w * 0.14f, h * 0.86f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.86f), Offset(w * 0.34f, h * 0.86f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.66f, h * 0.86f), Offset(w * 0.86f, h * 0.86f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.86f, h * 0.86f), Offset(w * 0.86f, h * 0.66f), s, StrokeCap.Round)
        // Sharp peak waveform inside
        val peak = Path().apply {
            moveTo(w * 0.24f, h * 0.62f)
            lineTo(w * 0.38f, h * 0.62f)
            lineTo(w * 0.50f, h * 0.28f)
            lineTo(w * 0.62f, h * 0.62f)
            lineTo(w * 0.76f, h * 0.62f)
        }
        drawPath(peak, color, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ClippingIcon(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = w * 0.08f
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.14f, h * 0.18f),
            size = Size(w * 0.72f, h * 0.64f),
            cornerRadius = CornerRadius(w * 0.09f, w * 0.09f),
            style = Stroke(width = s)
        )
        // Diagonal zebra stripes across viewfinder frame
        drawLine(color, Offset(w * 0.20f, h * 0.50f), Offset(w * 0.48f, h * 0.20f), s * 0.85f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.24f, h * 0.78f), Offset(w * 0.76f, h * 0.22f), s * 0.85f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.52f, h * 0.80f), Offset(w * 0.80f, h * 0.50f), s * 0.85f, StrokeCap.Round)
    }
}

