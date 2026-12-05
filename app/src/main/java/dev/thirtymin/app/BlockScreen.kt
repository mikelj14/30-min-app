package dev.thirtymin.app

import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Compose needs a lifecycle and a saved-state registry from the view tree.
 * An Activity provides both; a Service window has neither, so this stands in.
 * RESUMED while the overlay exists, DESTROYED when the service ends.
 */
class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    fun attach(view: AbstractComposeView) {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.setParentCompositionContext(ownFrameRecomposer())
    }

    /**
     * Samsung (One UI, log tag BBA2) stops Choreographer frame callbacks for a
     * process it marks background: once MainActivity was shown and left, an
     * overlay added later in the same process froze until a touch or screen
     * off/on. Compose waits for those callbacks, so the countdown stopped.
     * View traversals still run, so drive composition and animations with our
     * own clock: a frame ~16 ms after anything awaits one, nothing while idle.
     */
    private fun ownFrameRecomposer(): Recomposer {
        val main = Handler(Looper.getMainLooper())
        lateinit var clock: BroadcastFrameClock
        clock = BroadcastFrameClock {
            main.postDelayed({ clock.sendFrame(System.nanoTime()) }, FRAME_MS)
        }
        val context = lifecycleScope.coroutineContext + clock
        val recomposer = Recomposer(context)
        lifecycleScope.launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        return recomposer
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}

/**
 * Design 1b; the running block is [DaybreakBlock]. All state lives in
 * [BlockerService]; this only draws it.
 * @param streak current streak before today, null while loading or unreadable.
 * @param freezes weekly freezes left before this block's exit, null while loading or unreadable.
 * @param night the night block: own words, and an exit that costs nothing.
 */
@Composable
fun BlockScreen(
    remainingMs: Long,
    totalMs: Long,
    streak: Int?,
    freezes: Int?,
    endedEarly: Boolean,
    completed: Boolean,
    night: Boolean,
    onExit: () -> Unit,
    onPhone: () -> Unit,
    allowed: List<AppEntry>,
    onApp: (String) -> Unit,
    onContinue: () -> Unit
) {
    if (!endedEarly && !completed) {
        DaybreakBlock(remainingMs, totalMs, streak, freezes, night, onExit, onPhone, allowed, onApp)
        return
    }
    val c = MaterialTheme.colorScheme

    // Surface sets the content color (onBackground); bare Text outside one is black.
    Surface(Modifier.fillMaxSize(), color = c.background) {
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
            if (endedEarly) {
                // On screen ~2 s (GOODBYE_MS): a glance, nothing to read. What the exit
                // cost is on the confirm card; the new-time pick is on Today.
                Text(
                    if (night) "Good night." else "Block ended.",
                    Modifier.align(Alignment.Center).padding(32.dp),
                    style = MaterialTheme.typography.titleLarge,
                    color = c.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                return@Box
            }
            if (completed) CompleteScreen(totalMs / 60_000, streak, onContinue)
        }
    }
}

/**
 * Daybreak design (redesign canvas A), in both Morning and Night: the sun rises, or at
 * night the moon sets,
 * as the block runs. Positions follow the 390 x 844 mock, scaled to the screen.
 */
@Composable
private fun DaybreakBlock(
    remainingMs: Long,
    totalMs: Long,
    streak: Int?,
    freezes: Int?,
    night: Boolean,
    onExit: () -> Unit,
    onPhone: () -> Unit,
    allowed: List<AppEntry>,
    onApp: (String) -> Unit
) {
    var taps by rememberExitTaps()
    val clock = DateFormat.getTimeFormat(LocalContext.current)
    // Anchored once per block: recomputing each tick could flicker a minute at the boundary.
    val startMs = remember(totalMs) { System.currentTimeMillis() - (totalMs - remainingMs) }
    val started = clock.format(Date(startMs))
    val free = clock.format(Date(startMs + totalMs))
    val ink = if (night) Color(0xFFE9EEFA) else Color.White

    BoxWithConstraints(Modifier.fillMaxSize()) {
        fun y(design: Int) = maxHeight * (design / 844f)
        Sky(1f - remainingMs.toFloat() / totalMs, night, Modifier.fillMaxSize())
        CompositionLocalProvider(LocalContentColor provides ink) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(
                    start = 24.dp,
                    end = 24.dp,
                    top = 12.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "$started · " + if (night) "night block" else "${totalMs / 60_000} min block",
                    Modifier.weight(1f).alpha(if (night) 0.7f else 0.8f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                DaybreakPhone(ink, onPhone)
            }

            Column(
                Modifier.fillMaxWidth().padding(top = y(if (night) 300 else 150)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    if (night) "Good night" else "Good morning",
                    Modifier.alpha(if (night) 0.85f else 0.9f),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium
                )
                // Round up: never show 0:00 while still blocked.
                val s = (remainingMs + 999) / 1_000
                Text(
                    "%d:%02d".format(s / 60, s % 60),
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontSize = 96.sp,
                        lineHeight = 96.sp,
                        letterSpacing = (-3).sp
                    )
                )
                Text(
                    if (night) "the moon sets at $free" else "until your phone is yours, at $free",
                    Modifier.alpha(if (night) 0.65f else 0.75f),
                    fontSize = 15.sp
                )
            }

            Text(
                if (night) {
                    "Put the phone down.\nTomorrow can wait until tomorrow."
                } else {
                    "The sun is still coming up.\nNothing out there needs you yet."
                },
                Modifier
                    .fillMaxWidth()
                    .padding(start = 40.dp, end = 40.dp, top = y(if (night) 520 else 400))
                    .alpha(if (night) 0.8f else 1f),
                fontSize = 17.sp,
                lineHeight = 25.sp,
                fontWeight = if (night) FontWeight.Normal else FontWeight.Medium,
                textAlign = TextAlign.Center
            )

            Column(
                Modifier.align(
                    Alignment.BottomCenter
                ).navigationBarsPadding().padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (allowed.isNotEmpty()) AllowedRow(allowed, onApp)
                Box(
                    Modifier
                        .height(48.dp)
                        .border(1.dp, ink.copy(alpha = if (night) 0.3f else 0.4f), CircleShape)
                        .clip(CircleShape)
                        .clickable { if (taps < EXIT_TAPS) taps++ }
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Emergency exit", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    when {
                        taps in 1 until EXIT_TAPS -> "Tap ${EXIT_TAPS - taps} more"
                        night -> "Free at night: no streak lost"
                        else -> "Tap $EXIT_TAPS times"
                    },
                    Modifier.alpha(if (night) 0.55f else 0.6f),
                    fontSize = 13.sp
                )
            }
        }

        if (taps >= EXIT_TAPS) {
            ExitConfirm(
                exitText(streak, freezes, night),
                onEnd = onExit,
                onKeep = { taps = 0 }
            )
        }
    }
}

/**
 * Allowed apps, one fixed-height row that scrolls sideways: never pushes the
 * exit or the phone button off screen, however many apps are chosen.
 */
@Composable
private fun AllowedRow(apps: List<AppEntry>, onApp: (String) -> Unit) = LazyRow(
    Modifier.height(76.dp),
    contentPadding = PaddingValues(horizontal = 24.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp)
) {
    items(apps, key = { it.pkg }) { app ->
        Column(
            Modifier
                .width(64.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = "Open ${app.label}") { onApp(app.pkg) }
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AppIcon(app.pkg, 40.dp)
            Text(
                app.label,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Daybreak phone pass: outlined circle, long press only (a stray tap cannot hide the block). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DaybreakPhone(ink: Color, onPhone: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .border(1.dp, ink.copy(alpha = 0.45f), CircleShape)
            .clip(CircleShape)
            .combinedClickable(onClick = {}, onLongClick = onPhone)
            .semantics { contentDescription = "Phone. Touch and hold to make a call." },
        contentAlignment = Alignment.Center
    ) {
        Icon(painterResource(R.drawable.ic_call), null, Modifier.size(22.dp), tint = ink)
    }
}

/** The exit card: a straight question, one line of why, an end button that names the cost. */
data class ExitText(val title: String, val body: String, val end: String)

/**
 * What an exit does to the streak. Unknown (still loading or unreadable) =
 * plain question, no guess. Night exits are not counted.
 */
fun exitText(streak: Int?, freezes: Int?, night: Boolean): ExitText {
    val has = streak != null && streak > 0
    return when {
        night -> ExitText(
            "End tonight's block?",
            "Nights don't count. Your streak is safe.",
            "End block"
        )

        freezes == null -> ExitText("End this morning's block?", "", "End block")

        freezes < 1 && has -> ExitText(
            "Lose your $streak-morning streak?",
            "You already used this week's freeze.",
            "Lose streak"
        )

        freezes < 1 -> ExitText(
            "End this morning's block?",
            "This week's freeze is already used.",
            "End block"
        )

        has -> ExitText(
            "Use your freeze?",
            "Your $streak-morning streak stays. You can pick a new time after.",
            "Use freeze"
        )

        else -> ExitText(
            "Use your freeze?",
            "One freeze a week. You can pick a new time after.",
            "Use freeze"
        )
    }
}

/** Design 1c: green ring fills, check fades in, streak +1, Continue. */
@Composable
private fun CompleteScreen(minutes: Long, streak: Int?, onContinue: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true } // starts the fill and the fade below
    val fill by animateFloatAsState(if (shown) 1f else 0f, tween(1_400), label = "fill")
    val check by animateFloatAsState(if (fill == 1f) 1f else 0f, tween(400), label = "check")

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(contentAlignment = Alignment.Center) {
            CountdownRing(fill, 184.dp, c.tertiary, animate = false)
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(64.dp).alpha(check),
                tint = c.tertiary
            )
        }
        Spacer(Modifier.height(32.dp))
        Text("Morning protected", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "You gave the first $minutes minutes of today to yourself.",
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(32.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Streak before today + this morning. Unknown (read failed) = tile left out.
            if (streak != null) Tile("${streak + 1}", "+1", "Streak", Modifier.weight(1f))
            Tile("$minutes", "min", "Protected today", Modifier.weight(1f))
        }
        Spacer(Modifier.height(32.dp))
        Button(onClick = onContinue, Modifier.fillMaxWidth()) { Text("Continue") }
    }
}

@Composable
private fun Tile(value: String, suffix: String, label: String, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(value, style = MaterialTheme.typography.headlineLarge)
                Text(
                    suffix,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (suffix == "+1") c.tertiary else c.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
        }
    }
}

/**
 * Drawn inside the overlay: a Compose AlertDialog opens its own window,
 * which a service overlay has no token for.
 */
@Composable
private fun ExitConfirm(text: ExitText, onEnd: () -> Unit, onKeep: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(c.scrim.copy(alpha = 0.6f))
            // Swallow taps, so buttons under the card cannot be pressed through it.
            .clickable(interactionSource = null, indication = null) {},
        contentAlignment = Alignment.Center
    ) {
        Surface(
            Modifier.padding(24.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = c.surfaceContainerHigh
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(text.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    listOf(text.body, "Need to call? Hold the phone button.")
                        .filter { it.isNotEmpty() }.joinToString("\n"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onEnd) { Text(text.end, color = c.onSurfaceVariant) }
                    Button(onClick = onKeep) { Text("Keep going") }
                }
            }
        }
    }
}

/** Long press only, so a stray tap cannot hide the block. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneButton(onPhone: () -> Unit, modifier: Modifier, onTap: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier
            .combinedClickable(onClick = onTap, onLongClick = onPhone)
            .semantics { contentDescription = "Phone. Touch and hold to make a call." }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(painterResource(R.drawable.ic_call), null, Modifier.size(28.dp), tint = c.tertiary)
        Text("Hold", style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
    }
}

/**
 * Track plus an arc from 12 o'clock, sweep = [fraction] of a full circle,
 * animated linearly over each 1 s tick so it moves smoothly.
 */
@Composable
fun CountdownRing(
    fraction: Float,
    size: Dp,
    color: Color = MaterialTheme.colorScheme.primary,
    // false: the caller already animates fraction.
    animate: Boolean = true
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val smooth = animateFloatAsState(
        fraction.coerceIn(0f, 1f),
        tween(1_000, easing = LinearEasing),
        label = "ring"
    )
    Canvas(Modifier.size(size)) {
        // Read inside the draw lambda: each animation frame only redraws the
        // canvas instead of recomposing this function.
        val p = if (animate) smooth.value else fraction
        val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(
            track,
            style = Stroke(4.dp.toPx()),
            radius =
                this.size.minDimension / 2 - 2.dp.toPx()
        )
        val inset = 2.dp.toPx()
        drawArc(
            color,
            -90f,
            360f * p,
            false,
            topLeft = Offset(inset, inset),
            size = Size(
                this.size.width - inset * 2,
                this.size.height - inset * 2
            ),
            style = stroke
        )
    }
}

const val EXIT_TAPS = 5

/** Tap count for [EmergencyExit]; taps must come within 3 s of each other, or it starts over. */
@Composable
fun rememberExitTaps(): MutableIntState {
    val taps = remember { mutableIntStateOf(0) }
    LaunchedEffect(taps.intValue) {
        if (taps.intValue in 1 until EXIT_TAPS) {
            delay(3_000)
            taps.intValue = 0
        }
    }
    return taps
}

/**
 * Outlined pill so it reads as a real button, kept quiet (no amber: not an action
 * we want). Dots fill per tap; the label counts down. Shared with the tutorial.
 */
@Composable
fun EmergencyExit(taps: Int, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            // Space kept while hidden, so the button does not jump on the first tap.
            Modifier.alpha(if (taps > 0) 1f else 0f),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            repeat(EXIT_TAPS) { i ->
                Box(
                    Modifier.size(6.dp).background(
                        if (i < taps) c.onSurface else c.outlineVariant,
                        CircleShape
                    )
                )
            }
        }
        OutlinedButton(
            onClick = onTap,
            border = BorderStroke(1.dp, if (taps > 0) c.onSurfaceVariant else c.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.onSurface),
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp)
        ) {
            Text(
                if (taps == 0 ||
                    taps >= EXIT_TAPS
                ) {
                    "Emergency exit"
                } else {
                    "Tap ${EXIT_TAPS - taps} more"
                },
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}
