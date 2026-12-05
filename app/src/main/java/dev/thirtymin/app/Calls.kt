package dev.thirtymin.app

import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * A short buzz straight from the vibrator. System touch haptics stay silent
 * when the phone's touch vibration is off, and the exit count must be felt
 * half awake. [strong]: the last step (fifth exit tap, call reached).
 */
@Composable
fun rememberBuzz(): (strong: Boolean) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        { strong: Boolean ->
            if (vibrator?.hasVibrator() == true) {
                vibrator.vibrate(
                    VibrationEffect.createPredefined(
                        if (strong) HEAVY else CLICK
                    )
                )
            }
        }
    }
}

private const val HEAVY = VibrationEffect.EFFECT_HEAVY_CLICK
private const val CLICK = VibrationEffect.EFFECT_CLICK

/** How far the phone has to be dragged before letting go calls. */
private val REACH = 64.dp

/**
 * Drag the phone out of its circle and let go to open the dialer. A tap or a
 * brush cannot hide the block; a tap only nudges the button to show it moves.
 * A dashed ring shows how far to go and firms up once far enough.
 * TalkBack users activate it with a double tap.
 */
@Composable
fun DragToCall(
    ink: Color,
    tint: Color,
    onPhone: () -> Unit,
    modifier: Modifier = Modifier,
    onTap: () -> Unit = {}
) {
    val buzz = rememberBuzz()
    val scope = rememberCoroutineScope()
    val reach = with(LocalDensity.current) { REACH.toPx() }
    var pos by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    val far = pos.getDistance() >= reach
    val back = {
        scope.launch {
            Animatable(pos, Offset.VectorConverter).animateTo(Offset.Zero, spring()) { pos = value }
        }
    }
    Box(
        modifier
            .size(48.dp)
            .drawBehind {
                if (dragging) {
                    drawCircle(
                        ink.copy(alpha = if (far) 0.7f else 0.3f),
                        radius = reach,
                        style = Stroke(
                            width = (if (far) 2 else 1).dp.toPx(),
                            pathEffect = if (far) {
                                null
                            } else {
                                PathEffect.dashPathEffect(
                                    floatArrayOf(12f, 10f)
                                )
                            }
                        )
                    )
                }
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = "Phone. Drag out of the circle to make a call."
                onClick("Call") {
                    onPhone()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures {
                    onTap()
                    // Nudge sideways and spring back: the button moves, so drag it.
                    scope.launch {
                        val a = Animatable(Offset.Zero, Offset.VectorConverter)
                        a.animateTo(Offset(-12.dp.toPx(), 0f)) { pos = value }
                        a.animateTo(Offset.Zero, spring()) { pos = value }
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = {
                        dragging = false
                        if (pos.getDistance() >= reach) {
                            pos = Offset.Zero
                            onPhone()
                        } else {
                            back()
                        }
                    },
                    onDragCancel = {
                        dragging = false
                        back()
                    }
                ) { change, drag ->
                    change.consume()
                    val wasFar = pos.getDistance() >= reach
                    pos += drag
                    if (!wasFar && pos.getDistance() >= reach) buzz(true)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .offset { IntOffset(pos.x.roundToInt(), pos.y.roundToInt()) }
                .size(48.dp)
                .border(1.dp, ink.copy(alpha = if (dragging) 0.8f else 0.45f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(painterResource(R.drawable.ic_call), null, Modifier.size(22.dp), tint = tint)
        }
    }
}
