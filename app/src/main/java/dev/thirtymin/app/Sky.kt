package dev.thirtymin.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import java.util.Random

// Daybreak block backdrop (redesign canvas A). Drawn in a 390 x 844 design space,
// scaled to the screen. The sun rises / the moon sets as the block runs: it IS the clock.
private const val W = 390f
private const val H = 844f

private val Dawn = Brush.verticalGradient(
    0f to Color(0xFF16234A),
    0.38f to Color(0xFF3B4B86),
    0.66f to Color(0xFFC9798A),
    0.8f to Color(0xFFF6A97A),
    1f to Color(0xFFFBD0A2)
)
private val Night = Brush.verticalGradient(
    0f to Color(0xFF050A1C),
    0.55f to Color(0xFF0D1834),
    1f to Color(0xFF1C2A52)
)

/** [done]: share of the block already over, 0..1. Smoothed across each 1 s tick. */
@Composable
fun Sky(done: Float, night: Boolean, modifier: Modifier) {
    val p = animateFloatAsState(
        done.coerceIn(0f, 1f),
        tween(1_000, easing = LinearEasing),
        label = "sky"
    )
    val stars = remember {
        val r = Random(7)
        // Above and below the text band (design y 280..600; the night lines end near 570
        // on a 891 dp screen): no star reads as a speck on a letter. Below 700 = behind the hill.
        List(40) {
            floatArrayOf(
                r.nextFloat() * W,
                if (it < 28) r.nextFloat() * 280f else 600f + r.nextFloat() * 100f,
                0.4f + r.nextFloat() * 1.2f,
                0.2f + r.nextFloat() * 0.6f
            )
        }
    }
    Canvas(modifier) {
        val sx = size.width / W
        val sy = size.height / H
        // Read inside the draw lambda: each frame redraws, no recomposition.
        val t = p.value
        if (night) {
            drawRect(Night)
            stars.forEach { (x, y, r, a) ->
                drawCircle(Color.White.copy(alpha = a), r * sx, Offset(x * sx, y * sy))
            }
            val moon = Offset((70f + t * 250f) * sx, (130f + t * 130f) * sy)
            crescent(moon, 34f * sx)
            hill(sx, sy, far = false, Color(0xFF050913))
        } else {
            drawRect(Dawn)
            // From behind the hills to just under the text block.
            val sun = Offset(W / 2 * sx, (720f - t * 220f) * sy)
            drawCircle(Color(0xFFFFE6C4).copy(alpha = 0.35f), 58f * sx, sun)
            drawCircle(Color(0xFFFFF1DC), 40f * sx, sun)
            hill(sx, sy, far = true, Color(0xFF7E5C6A)) // solid: the sun must rise from behind it
            hill(sx, sy, far = false, Color(0xFF1A1633))
        }
    }
}

/** The app's moon: a crescent of radius [r], lit side lower left. Night block + Today band. */
fun DrawScope.crescent(center: Offset, r: Float, color: Color = Color(0xFFE8ECF7)) {
    val k = r / 34f
    drawPath(
        Path().apply {
            op(
                Path().apply { addOval(circle(center, r)) },
                Path().apply { addOval(circle(center + Offset(14f * k, -8f * k), 30f * k)) },
                PathOperation.Difference
            )
        },
        color
    )
}

private fun circle(c: Offset, r: Float) = androidx.compose.ui.geometry.Rect(c, r)

/** Rolling hill line, filled to the bottom. [far] = the paler ridge behind. */
private fun DrawScope.hill(sx: Float, sy: Float, far: Boolean, color: Color) {
    val path = Path().apply {
        moveTo(0f, (if (far) 690f else 730f) * sy)
        if (far) {
            cubicTo(90 * sx, 660 * sy, 160 * sx, 676 * sy, 230 * sx, 664 * sy)
            cubicTo(300 * sx, 652 * sy, 350 * sx, 668 * sy, W * sx, 660 * sy)
        } else {
            cubicTo(80 * sx, 712 * sy, 170 * sx, 730 * sy, 250 * sx, 716 * sy)
            cubicTo(320 * sx, 704 * sy, 360 * sx, 716 * sy, W * sx, 712 * sy)
        }
        lineTo(W * sx, size.height)
        lineTo(0f, size.height)
        close()
    }
    drawPath(path, color)
}
