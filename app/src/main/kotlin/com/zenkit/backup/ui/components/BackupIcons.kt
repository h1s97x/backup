package com.zenkit.backup.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.LocalContentColor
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

/**
 * 手写 Canvas 图标（24dp 网格、圆头描边），沿用 ZenKit clock / flashlight 的做法：
 * 不引入 material-icons 扩展包，颜色统一由 tint 控制。
 */
private fun strokeOf(u: Float) = Stroke(width = 1.9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** 备份：向上箭头 + 收纳托盘。 */
@Composable
fun BackupGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawLine(tint, p(12f, 13.5f), p(12f, 4.2f), sw, StrokeCap.Round)
        val arrow = Path().apply {
            moveTo(8.4f * u, 7.8f * u)
            lineTo(12f * u, 4.2f * u)
            lineTo(15.6f * u, 7.8f * u)
        }
        drawPath(arrow, tint, style = stroke)
        val tray = Path().apply {
            moveTo(4f * u, 14.2f * u)
            lineTo(4f * u, 17.6f * u)
            quadraticBezierTo(4f * u, 20f * u, 6.4f * u, 20f * u)
            lineTo(17.6f * u, 20f * u)
            quadraticBezierTo(20f * u, 20f * u, 20f * u, 17.6f * u)
            lineTo(20f * u, 14.2f * u)
        }
        drawPath(tray, tint, style = stroke)
    }
}

/** 恢复：向下箭头 + 托盘。 */
@Composable
fun RestoreGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawLine(tint, p(12f, 4.2f), p(12f, 13.5f), sw, StrokeCap.Round)
        val arrow = Path().apply {
            moveTo(8.4f * u, 9.9f * u)
            lineTo(12f * u, 13.5f * u)
            lineTo(15.6f * u, 9.9f * u)
        }
        drawPath(arrow, tint, style = stroke)
        val tray = Path().apply {
            moveTo(4f * u, 14.2f * u)
            lineTo(4f * u, 17.6f * u)
            quadraticBezierTo(4f * u, 20f * u, 6.4f * u, 20f * u)
            lineTo(17.6f * u, 20f * u)
            quadraticBezierTo(20f * u, 20f * u, 20f * u, 17.6f * u)
            lineTo(20f * u, 14.2f * u)
        }
        drawPath(tray, tint, style = stroke)
    }
}

/** 历史：时钟。 */
@Composable
fun HistoryGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawCircle(tint, radius = 8.4f * u, center = p(12f, 12f), style = Stroke(sw))
        drawLine(tint, p(12f, 7.4f), p(12f, 12f), sw, StrokeCap.Round)
        drawLine(tint, p(12f, 12f), p(15.4f, 14f), sw, StrokeCap.Round)
    }
}

/** 设置：三条滑杆。 */
@Composable
fun SlidersGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawLine(tint, p(3.5f, 6.5f), p(7.2f, 6.5f), sw, StrokeCap.Round)
        drawLine(tint, p(12.4f, 6.5f), p(20.5f, 6.5f), sw, StrokeCap.Round)
        drawCircle(tint, radius = 2.5f * u, center = p(9.8f, 6.5f), style = Stroke(sw))

        drawLine(tint, p(3.5f, 12f), p(12.2f, 12f), sw, StrokeCap.Round)
        drawLine(tint, p(17.4f, 12f), p(20.5f, 12f), sw, StrokeCap.Round)
        drawCircle(tint, radius = 2.5f * u, center = p(14.8f, 12f), style = Stroke(sw))

        drawLine(tint, p(3.5f, 17.5f), p(6.4f, 17.5f), sw, StrokeCap.Round)
        drawLine(tint, p(11.6f, 17.5f), p(20.5f, 17.5f), sw, StrokeCap.Round)
        drawCircle(tint, radius = 2.5f * u, center = p(9f, 17.5f), style = Stroke(sw))
    }
}

/** 权限与安全：带对勾的盾牌。 */
@Composable
fun ShieldGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        val shield = Path().apply {
            moveTo(12f * u, 3.1f * u)
            lineTo(19f * u, 5.8f * u)
            lineTo(19f * u, 11.2f * u)
            cubicTo(19f * u, 15.8f * u, 16.2f * u, 19.2f * u, 12f * u, 20.9f * u)
            cubicTo(7.8f * u, 19.2f * u, 5f * u, 15.8f * u, 5f * u, 11.2f * u)
            lineTo(5f * u, 5.8f * u)
            close()
        }
        drawPath(shield, tint, style = stroke)
        val check = Path().apply {
            moveTo(9f * u, 11.9f * u)
            lineTo(11.2f * u, 14.1f * u)
            lineTo(15.3f * u, 9.6f * u)
        }
        drawPath(check, tint, style = stroke)
    }
}

/** 仅盾牌轮廓（用于占位头部插画）。 */
@Composable
fun ShieldPlainGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, strokeScale: Float = 1.9f) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = strokeScale * u
        val shield = Path().apply {
            moveTo(12f * u, 3.1f * u)
            lineTo(19f * u, 5.8f * u)
            lineTo(19f * u, 11.2f * u)
            cubicTo(19f * u, 15.8f * u, 16.2f * u, 19.2f * u, 12f * u, 20.9f * u)
            cubicTo(7.8f * u, 19.2f * u, 5f * u, 15.8f * u, 5f * u, 11.2f * u)
            lineTo(5f * u, 5.8f * u)
            close()
        }
        drawPath(shield, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ContactsGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawCircle(tint, radius = 3.2f * u, center = p(12f, 8.2f), style = Stroke(sw))
        val body = Path().apply {
            moveTo(5.2f * u, 19.6f * u)
            cubicTo(5.2f * u, 15.8f * u, 8.2f * u, 13.6f * u, 12f * u, 13.6f * u)
            cubicTo(15.8f * u, 13.6f * u, 18.8f * u, 15.8f * u, 18.8f * u, 19.6f * u)
        }
        drawPath(body, tint, style = stroke)
    }
}

@Composable
fun SmsGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = strokeOf(u)
        val bubble = Path().apply {
            moveTo(4.5f * u, 6.2f * u)
            quadraticBezierTo(4.5f * u, 4.2f * u, 6.5f * u, 4.2f * u)
            lineTo(17.5f * u, 4.2f * u)
            quadraticBezierTo(19.5f * u, 4.2f * u, 19.5f * u, 6.2f * u)
            lineTo(19.5f * u, 13.6f * u)
            quadraticBezierTo(19.5f * u, 15.6f * u, 17.5f * u, 15.6f * u)
            lineTo(11.4f * u, 15.6f * u)
            lineTo(7.2f * u, 19.4f * u)
            lineTo(7.2f * u, 15.6f * u)
            lineTo(6.5f * u, 15.6f * u)
            quadraticBezierTo(4.5f * u, 15.6f * u, 4.5f * u, 13.6f * u)
            close()
        }
        drawPath(bubble, tint, style = stroke)
        for (x in listOf(8.6f, 12f, 15.4f)) {
            drawCircle(tint, radius = 1.05f * u, center = Offset(x * u, 9.9f * u))
        }
    }
}

@Composable
fun CallGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = strokeOf(u)
        val handset = Path().apply {
            moveTo(6.2f * u, 5.0f * u)
            cubicTo(8.0f * u, 3.8f * u, 10.0f * u, 5.2f * u, 9.4f * u, 7.2f * u)
            lineTo(8.5f * u, 9.0f * u)
            cubicTo(9.5f * u, 11.2f * u, 11.3f * u, 13.0f * u, 13.5f * u, 14.0f * u)
            lineTo(15.3f * u, 13.1f * u)
            cubicTo(17.3f * u, 12.5f * u, 18.7f * u, 14.5f * u, 17.5f * u, 16.3f * u)
            cubicTo(16.3f * u, 18.0f * u, 13.6f * u, 18.2f * u, 10.6f * u, 16.2f * u)
            cubicTo(7.6f * u, 14.2f * u, 5.2f * u, 10.8f * u, 4.9f * u, 7.8f * u)
            cubicTo(4.8f * u, 6.7f * u, 5.4f * u, 5.5f * u, 6.2f * u, 5.0f * u)
            close()
        }
        drawPath(handset, tint, style = stroke)
    }
}

@Composable
fun CalendarGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawRoundRect(
            color = tint,
            topLeft = p(4f, 5.6f),
            size = Size(16f * u, 14.8f * u),
            cornerRadius = CornerRadius(3f * u, 3f * u),
            style = stroke,
        )
        drawLine(tint, p(4.4f, 10.2f), p(19.6f, 10.2f), sw, StrokeCap.Round)
        drawLine(tint, p(8f, 3.6f), p(8f, 6.8f), sw, StrokeCap.Round)
        drawLine(tint, p(16f, 3.6f), p(16f, 6.8f), sw, StrokeCap.Round)
        for (x in listOf(8.6f, 12f, 15.4f)) {
            drawCircle(tint, radius = 1f * u, center = Offset(x * u, 13.6f * u))
        }
        drawCircle(tint, radius = 1f * u, center = Offset(8.6f * u, 16.8f * u))
        drawCircle(tint, radius = 1f * u, center = Offset(12f * u, 16.8f * u))
    }
}

@Composable
fun MediaGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawRoundRect(
            color = tint,
            topLeft = p(3.2f, 5.2f),
            size = Size(17.6f * u, 13.6f * u),
            cornerRadius = CornerRadius(3f * u, 3f * u),
            style = stroke,
        )
        drawCircle(tint, radius = 1.6f * u, center = p(8.2f, 9.8f), style = stroke)
        val ridge = Path().apply {
            moveTo(4.8f * u, 16.8f * u)
            lineTo(9.6f * u, 12.0f * u)
            lineTo(12.8f * u, 15.2f * u)
            lineTo(15.4f * u, 12.8f * u)
            lineTo(19.2f * u, 16.8f * u)
        }
        drawPath(ridge, tint, style = stroke)
    }
}

@Composable
fun CheckGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 2.2f * u
        val check = Path().apply {
            moveTo(5f * u, 12.5f * u)
            lineTo(10f * u, 17.5f * u)
            lineTo(19f * u, 7f * u)
        }
        drawPath(check, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun CheckCircleGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        drawCircle(tint, radius = 9.2f * u, center = Offset(12f * u, 12f * u), style = Stroke(1.9f * u))
        val check = Path().apply {
            moveTo(7.8f * u, 12.2f * u)
            lineTo(10.8f * u, 15.2f * u)
            lineTo(16.4f * u, 9.2f * u)
        }
        drawPath(check, tint, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun WarningGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        val triangle = Path().apply {
            moveTo(12f * u, 4f * u)
            lineTo(20.4f * u, 19f * u)
            lineTo(3.6f * u, 19f * u)
            close()
        }
        drawPath(triangle, tint, style = stroke)
        drawLine(tint, p(12f, 9.4f), p(12f, 13.8f), sw, StrokeCap.Round)
        drawCircle(tint, radius = 1.05f * u, center = p(12f, 16.4f))
    }
}

@Composable
fun FileGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        val file = Path().apply {
            moveTo(7f * u, 3.5f * u)
            lineTo(14f * u, 3.5f * u)
            lineTo(18f * u, 7.5f * u)
            lineTo(18f * u, 19f * u)
            quadraticBezierTo(18f * u, 20.5f * u, 16.5f * u, 20.5f * u)
            lineTo(7f * u, 20.5f * u)
            quadraticBezierTo(5.5f * u, 20.5f * u, 5.5f * u, 19f * u)
            lineTo(5.5f * u, 5f * u)
            quadraticBezierTo(5.5f * u, 3.5f * u, 7f * u, 3.5f * u)
            close()
        }
        drawPath(file, tint, style = stroke)
        drawLine(tint, p(14f, 3.5f), p(14f, 7.5f), sw, StrokeCap.Round)
        drawLine(tint, p(14f, 7.5f), p(18f, 7.5f), sw, StrokeCap.Round)
        drawLine(tint, p(8.6f, 12.4f), p(15f, 12.4f), sw, StrokeCap.Round)
        drawLine(tint, p(8.6f, 16f), p(13f, 16f), sw, StrokeCap.Round)
    }
}

@Composable
fun LockGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        val stroke = strokeOf(u)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawRoundRect(
            color = tint,
            topLeft = p(5.5f, 10.5f),
            size = Size(13f * u, 9.6f * u),
            cornerRadius = CornerRadius(2.4f * u, 2.4f * u),
            style = stroke,
        )
        val shackle = Path().apply {
            moveTo(8.5f * u, 10.5f * u)
            lineTo(8.5f * u, 8.2f * u)
            cubicTo(8.5f * u, 4.2f * u, 15.5f * u, 4.2f * u, 15.5f * u, 8.2f * u)
            lineTo(15.5f * u, 10.5f * u)
        }
        drawPath(shackle, tint, style = stroke)
        drawCircle(tint, radius = 1.3f * u, center = p(12f, 15.2f))
    }
}

@Composable
fun RefreshGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 1.9f * u
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        drawArc(
            color = tint,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = p(4.2f, 4.2f),
            size = Size(15.6f * u, 15.6f * u),
            style = Stroke(sw, cap = StrokeCap.Round),
        )
        val head = Path().apply {
            moveTo(17.6f * u, 3.2f * u)
            lineTo(18.4f * u, 7.8f * u)
            lineTo(13.9f * u, 6.6f * u)
        }
        drawPath(head, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ChevronRightGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 2f * u
        val path = Path().apply {
            moveTo(9.5f * u, 5.5f * u)
            lineTo(16f * u, 12f * u)
            lineTo(9.5f * u, 18.5f * u)
        }
        drawPath(path, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun BackGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 2f * u
        val path = Path().apply {
            moveTo(14.5f * u, 5f * u)
            lineTo(7.5f * u, 12f * u)
            lineTo(14.5f * u, 19f * u)
        }
        drawPath(path, tint, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun CloseGlyph(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val sw = 2f * u
        drawLine(tint, Offset(6f * u, 6f * u), Offset(18f * u, 18f * u), sw, StrokeCap.Round)
        drawLine(tint, Offset(18f * u, 6f * u), Offset(6f * u, 18f * u), sw, StrokeCap.Round)
    }
}
