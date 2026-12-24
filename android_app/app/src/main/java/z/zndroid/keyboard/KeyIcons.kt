package z.zndroid.keyboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

// Both icons are drawn on a 24 x 24 grid.

private val shiftArrow = polygon(
    12f to 3f, 21f to 12f, 16f to 12f, 16f to 18f,
    8f to 18f, 8f to 12f, 3f to 12f,
)

private val enterArrow = polygon(
    3f to 13f, 10f to 6f, 10f to 11f, 17f to 11f, 17f to 4f,
    21f to 4f, 21f to 15f, 10f to 15f, 10f to 20f,
)

private fun polygon(vararg points: Pair<Float, Float>) = Path().apply {
    moveTo(points[0].first, points[0].second)
    for ((x, y) in points.drop(1)) lineTo(x, y)
    close()
}

@Composable
internal fun ShiftIcon(shift: Shift) {
    val color = if (shift == Shift.Off) Color(0xFF3C4043) else Color(0xFF1A73E8)
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            drawPath(shiftArrow, color)
            if (shift == Shift.CapsLock) drawRect(color, Offset(8f, 20f), Size(8f, 2.5f))
        }
    }
}

@Composable
internal fun EnterIcon() {
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            drawPath(enterArrow, Color(0xFF3C4043))
        }
    }
}
