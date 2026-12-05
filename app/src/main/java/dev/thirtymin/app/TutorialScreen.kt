package dev.thirtymin.app

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * How it works: one idea per page, each with a small working copy of the real
 * control, so the first morning is a rehearsal, not a surprise.
 * Shown once after setup; Settings › How it works reopens it.
 */
@Composable
fun TutorialScreen(
    schedule: Schedule,
    allowedApps: Set<String>,
    usageAccess: Boolean,
    onOpenUsageAccess: () -> Unit,
    onAllowedApps: (Set<String>) -> Unit,
    onDone: () -> Unit
) {
    val pages = 5
    val pager = rememberPagerState { pages }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages - 1
    val c = MaterialTheme.colorScheme

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Box(Modifier.fillMaxWidth().height(48.dp)) {
            if (!last) {
                TextButton(onClick = onDone, Modifier.align(Alignment.CenterEnd)) {
                    Text("Skip", color = c.onSurfaceVariant)
                }
            }
        }
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            when (page) {
                0 -> UnlockPage(schedule)
                1 -> CallsPage()
                2 -> AppsPage(allowedApps, usageAccess, onOpenUsageAccess, onAllowedApps)
                3 -> ExitPage()
                else -> StreakPage()
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            repeat(pages) { i ->
                val on = i == pager.currentPage
                val w by animateDpAsState(if (on) 20.dp else 6.dp, label = "dot")
                Box(
                    Modifier.size(w, 6.dp).background(
                        if (on) c.primary else c.outlineVariant,
                        CircleShape
                    )
                )
            }
        }
        Button(
            onClick = {
                if (last) {
                    onDone()
                } else {
                    scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                }
            },
            Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text(if (last) "Go to Today" else "Next", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Demo on top, words under it, then one line that answers what the user just did. */
@Composable
private fun Page(
    title: String,
    body: String,
    feedback: String,
    done: Boolean,
    demo: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val tint by animateColorAsState(if (done) c.tertiary else c.onSurfaceVariant, label = "tint")
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.heightIn(min = 240.dp), contentAlignment = Alignment.Center) { demo() }
        Spacer(Modifier.height(32.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = c.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        // Fixed height: the page does not jump when the line changes.
        AnimatedContent(
            feedback,
            Modifier.heightIn(min = 40.dp),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "feedback"
        ) {
            Text(
                it,
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** Tap the ring = the first unlock: it drains like a real block, then turns green. */
@Composable
private fun UnlockPage(s: Schedule) {
    val fmt = DateTimeFormatter.ofPattern(
        if (DateFormat.is24HourFormat(LocalContext.current)) "H:mm" else "h:mm a"
    )
    val start = s.start.format(fmt)
    val free = s.start.plusMinutes(s.minutes.toLong()).format(fmt)
    val left = remember { Animatable(1f) }
    // 0 locked, 1 running, 2 free
    var state by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    Page(
        "Your first unlock starts it",
        "From $start, your first unlock starts ${s.minutes} quiet minutes.",
        when (state) {
            0 -> "Tap the screen to unlock"
            1 -> "Blocked until $free"
            else -> "Free at $free. Tap to watch again"
        },
        done = state == 2
    ) {
        // A small copy of the real block screen: the same sky, the sun rising as it drains.
        Box(
            Modifier
                .size(width = 160.dp, height = 260.dp)
                .clip(RoundedCornerShape(28.dp))
                .clickable(enabled = state != 1, onClickLabel = "Unlock") {
                    scope.launch {
                        state = 1
                        left.snapTo(1f)
                        // ponytail: demo compresses the block to 3 s; real length shown in text.
                        left.animateTo(0f, tween(3_000, easing = LinearEasing))
                        state = 2
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Sky(if (state == 0) 0f else 1f - left.value, night = false, Modifier.fillMaxSize())
            val ink = Color.White
            Box(Modifier.padding(bottom = 60.dp), contentAlignment = Alignment.Center) {
                when (state) {
                    0 -> Icon(
                        painterResource(R.drawable.ic_lock),
                        "Locked phone",
                        Modifier.size(36.dp),
                        tint = ink
                    )

                    1 -> Text(
                        "${(left.value * s.minutes).toInt().coerceAtLeast(1)} min",
                        style = MaterialTheme.typography.headlineMedium,
                        color = ink
                    )

                    else -> Icon(
                        painterResource(R.drawable.ic_check),
                        "Block finished",
                        Modifier.size(40.dp),
                        tint = ink
                    )
                }
            }
        }
    }
}

/** The real phone button: a tap does nothing, a hold "opens the dialer". */
@Composable
private fun CallsPage() {
    val c = MaterialTheme.colorScheme
    // 0 untouched, 1 tapped, 2 held
    var state by remember { mutableIntStateOf(0) }
    val ring by animateColorAsState(
        if (state ==
            2
        ) {
            c.tertiary
        } else {
            c.outlineVariant
        },
        label = "ring"
    )
    Page(
        "Calls always get through",
        "Drag the phone out of its circle to call. Hang up and the block comes back.",
        when (state) {
            0 -> "Drag the phone and let go"
            1 -> "A tap does nothing. Drag it instead"
            else -> "Dialer opens. Your block keeps running"
        },
        done = state == 2
    ) {
        Surface(
            Modifier.size(160.dp),
            shape = CircleShape,
            color = c.surfaceContainerLow,
            border = BorderStroke(1.dp, ring)
        ) {
            Box(contentAlignment = Alignment.Center) {
                PhoneButton(onPhone = { state = 2 }, Modifier, onTap = {
                    if (state !=
                        2
                    ) {
                        state = 1
                    }
                })
            }
        }
    }
}

/**
 * Allowed apps: not a demo, the real choice. The row is the block screen's own
 * row; "Choose apps" opens the same picker as Settings.
 */
@Composable
private fun AppsPage(
    chosen: Set<String>,
    usageAccess: Boolean,
    onOpenUsageAccess: () -> Unit,
    onChange: (Set<String>) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    val apps by produceState(emptyList<AppEntry>(), chosen) {
        value = withContext(Dispatchers.IO) {
            runCatching { appEntries(context, chosen) }.getOrDefault(emptyList())
        }
    }
    Page(
        "Keep a few apps",
        "Pick apps you can still open during a block, like music or a podcast.",
        when {
            apps.isEmpty() -> "Optional. You can add them later in Settings"
            !usageAccess -> "Needs Usage access to work"
            apps.size > 3 -> "${apps.size} apps: open during a block"
            else -> "${apps.joinToString { it.label }}: open during a block"
        },
        done = apps.isNotEmpty() && usageAccess
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Four slots: the chosen apps first, the rest left empty.
                repeat(4) { i ->
                    val app = apps.getOrNull(i)
                    Box(
                        Modifier
                            .size(56.dp)
                            .border(
                                1.dp,
                                if (app ==
                                    null
                                ) {
                                    c.outlineVariant
                                } else {
                                    Color.Transparent
                                },
                                CircleShape
                            )
                            .then(
                                if (app == null) {
                                    Modifier
                                } else {
                                    Modifier.semantics {
                                        contentDescription = app.label
                                    }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) { if (app != null) AppIcon(app.pkg, 44.dp) }
                }
            }
            Spacer(Modifier.height(24.dp))
            FilledTonalButton(onClick = { picking = true }) {
                Text(if (apps.isEmpty()) "Choose apps" else "Change apps")
            }
        }
    }
    if (picking) {
        AllowedAppsSheet(
            chosen,
            usageAccess,
            onOpenUsageAccess,
            onChange = onChange,
            onDismiss = { picking = false }
        )
    }
}

/** The real exit control, practised: five taps, three seconds apart at most. */
@Composable
private fun ExitPage() {
    var taps by rememberExitTaps()
    val reached = taps >= EXIT_TAPS
    Page(
        "For real emergencies",
        "Five taps, then confirm. Your first exit each week keeps your streak.",
        when {
            reached -> "Frozen at 5, not lost. A confirm card asks first"
            taps > 0 -> "Keep going. A 3 second pause starts over"
            else -> "Try it here. Nothing ends"
        },
        done = reached
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            FrozenStreak(5, reached)
            Spacer(Modifier.height(24.dp))
            EmergencyExit(taps, onTap = { if (reached) taps = 0 else taps++ })
            Spacer(Modifier.height(8.dp))
            // Same height either way, so the button above does not move.
            TextButton(onClick = {
                taps = 0
            }, Modifier.alpha(if (reached) 1f else 0f), enabled = reached) {
                Text("Practise again", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The weekly freeze, shown: on the fifth tap a frost ring closes around the
 * streak, the number cools to ice blue and a snowflake spins in. Same ring and
 * flake as a frozen day in History, so the mark is familiar later.
 */
@Composable
private fun FrozenStreak(streak: Int, frozen: Boolean) {
    val c = MaterialTheme.colorScheme
    val frost = Frost
    val ring by animateFloatAsState(
        if (frozen) 1f else 0f,
        tween(if (frozen) 500 else 200),
        label = "ring"
    )
    // Back-out curve: the flake overshoots a little and settles, after the ring.
    val flake by animateFloatAsState(
        if (frozen) 1f else 0f,
        if (frozen) tween(600, delayMillis = 250, easing = BackOut) else tween(150),
        label = "flake"
    )
    val ink by animateColorAsState(
        if (frozen) frost else c.onSurface,
        tween(500, delayMillis = if (frozen) 150 else 0),
        label = "ink"
    )
    Box(
        Modifier
            .size(140.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = if (frozen) "Streak $streak, frozen" else "Streak $streak"
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer {
                    alpha = ring
                    scaleX = 0.7f + 0.3f * ring
                    scaleY = 0.7f + 0.3f * ring
                }
                .background(frost.copy(alpha = 0.12f), CircleShape)
                .border(1.5.dp, frost.copy(alpha = 0.6f), CircleShape)
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$streak", style = MaterialTheme.typography.displaySmall, color = ink)
            Text(
                "mornings",
                style = MaterialTheme.typography.labelMedium,
                color = c.onSurfaceVariant
            )
        }
        Surface(
            Modifier
                .align(Alignment.TopEnd)
                .size(36.dp)
                .graphicsLayer {
                    alpha = flake.coerceIn(0f, 1f)
                    scaleX = flake
                    scaleY = flake
                    rotationZ = (1f - flake) * -120f
                },
            shape = CircleShape,
            color = c.background,
            border = BorderStroke(1.dp, frost.copy(alpha = 0.6f))
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_ac_unit),
                    null,
                    Modifier.size(20.dp),
                    tint = frost
                )
            }
        }
    }
}

private val BackOut = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/** Tap the week: each finished morning lights a day and adds one. */
@Composable
private fun StreakPage() {
    val c = MaterialTheme.colorScheme
    var done by remember { mutableIntStateOf(0) }
    var missed by remember { mutableStateOf(false) }
    Page(
        "Mornings add up",
        "Each finished morning adds one. A missed morning starts over.",
        when {
            missed -> "Missed a day: the streak starts over"
            done == 0 -> "Tap the week to finish a morning"
            done < 6 -> "$done in a row"
            else -> "6 in a row. Tap once more to miss a day"
        },
        done = done > 0 && !missed
    ) {
        Column(
            Modifier.clickable(onClickLabel = "Finish a morning") {
                when {
                    missed -> {
                        missed = false
                        done = 0
                    }

                    done < 6 -> done++

                    else -> missed = true
                }
            }.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                AnimatedContent(if (missed) 0 else done, label = "streak") {
                    Text("$it", style = MaterialTheme.typography.displayLarge)
                }
                StreakFlame(
                    if (missed) 0 else done,
                    36.dp,
                    Modifier.padding(start = 4.dp, bottom = 12.dp),
                    keepSpace = true
                )
            }
            Text(
                if (missed || done != 1) "mornings" else "morning",
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(7) { i ->
                    Day(
                        when {
                            i < done -> DayMark.DONE
                            missed && i == done -> DayMark.MISSED
                            else -> DayMark.NONE
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun Day(mark: DayMark) {
    val c = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        when (mark) {
            DayMark.DONE -> c.tertiaryContainer
            else -> Color.Transparent
        },
        label = "day"
    )
    Box(
        Modifier
            .size(32.dp)
            .background(fill, CircleShape)
            .border(1.dp, if (mark == DayMark.MISSED) c.error else c.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (mark == DayMark.DONE) {
            Icon(
                painterResource(R.drawable.ic_check),
                null,
                Modifier.size(18.dp),
                tint = c.tertiary
            )
        }
    }
}
