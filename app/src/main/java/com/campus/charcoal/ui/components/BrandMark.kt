package com.campus.charcoal.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.campus.charcoal.ui.theme.CharcoalTheme

@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val accent = CharcoalTheme.colors.accent
    val onSurface = MaterialTheme.colorScheme.onBackground

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height

        val p1 = Offset(w * 0.22f, h * 0.26f)
        val p2 = Offset(w * 0.80f, h * 0.36f)
        val p3 = Offset(w * 0.50f, h * 0.78f)

        val strokeWidth = w * 0.065f
        val nodeRadius = w * 0.095f

        drawLine(
            color = accent.copy(alpha = 0.85f),
            start = p1,
            end = p2,
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = accent.copy(alpha = 0.55f),
            start = p2,
            end = p3,
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )
        drawLine(
            color = accent.copy(alpha = 0.55f),
            start = p3,
            end = p1,
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round
        )

        drawCircle(color = onSurface, radius = nodeRadius, center = p1)
        drawCircle(color = accent, radius = nodeRadius * 1.15f, center = p2)
        drawCircle(color = onSurface, radius = nodeRadius, center = p3)
    }
}

@Composable
fun MeshRingGlyph(
    modifier: Modifier = Modifier,
    size: Dp = 18.dp
) {
    val accent = CharcoalTheme.colors.accent
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), join = StrokeJoin.Round)
        drawCircle(
            color = accent.copy(alpha = 0.3f),
            radius = this.size.minDimension * 0.45f,
            style = stroke
        )
        drawCircle(
            color = accent,
            radius = this.size.minDimension * 0.18f
        )
    }
}
