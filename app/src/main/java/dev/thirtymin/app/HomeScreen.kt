package dev.thirtymin.app

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/**
 * Design 1a. [top] holds cards that need attention (lost alarm) and debug
 * controls, shown under the date.
 * @param today what is set for today: [TodayState.start] applies only today.
 * @param onPickToday new start time for today's block.
 * @param bedtime tonight's night block, null when off (or tonight is not a night day).
 * @param off no morning block planned that day ([morningActive]).
 * @param screen screen time, null while loading or without usage access.
 * @param onUsageAccess opens usage access settings; null when already granted.
 */
@Composable
fun HomeScreen(
    rows: List<SessionRecord>,
    now: LocalDateTime,
    schedule: Schedule,
    today: TodayState,
    onOpenHistory: () -> Unit,
    onPickToday: (LocalTime) -> Unit,
    bedtime: LocalTime?,
    off: (LocalDate) -> Boolean,
    screen: ScreenTime?,
    onUsageAccess: (() -> Unit)?,
    top: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val date = now.toLocalDate()
    val stats = homeStats(rows, date, off)
    val days = rows.outcomeMap()
    val frozen = rows.frozenDays()
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val time = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm a")
    var picking by remember { mutableStateOf(false) }

    val todayRow = rows.firstOrNull { it.day == date.toEpochDay() }
    val kept = todayRow?.outcome == Outcome.COMPLETED && todayRow.endedAt != null
    Column(Modifier.padding(bottom = 24.dp)) {
        DawnBand(date, if (kept) "Morning kept" else "Good morning")
        Column(
            Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            top()

            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "${stats.streak}",
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontSize = 84.sp,
                            lineHeight = 84.sp,
                            letterSpacing = (-3).sp
                        ),
                        modifier = Modifier.alignByBaseline()
                    )
                    // Flame sits on the baseline, between the number and its words.
                    StreakFlame(
                        stats.streak,
                        36.dp,
                        Modifier.padding(start = 6.dp).alignBy { it.measuredHeight }
                    )
                    Text(
                        if (stats.streak == 1) "  sunrise in a row" else "  sunrises in a row",
                        style = MaterialTheme.typography.titleMedium,
                        color = c.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline()
                    )
                }
                WeekStrip(days, frozen, date, off, onOpenHistory)
            }

            if (kept) {
                InfoCard(
                    R.drawable.ic_check,
                    c.tertiary,
                    "Completed today",
                    "${clock(todayRow.startedAt, time)} – ${clock(todayRow.endedAt, time)} · " +
                        "${todayRow.plannedMinutes} min protected"
                )
            }
            val pick = if (today.canPick) ({ picking = true }) else null
            when {
                today.waiting -> InfoCard(
                    R.drawable.ic_wb_twilight,
                    c.primary,
                    "Today ${today.start.format(time)}",
                    "${schedule.minutes} min from your first unlock",
                    pick
                )

                today.exited && today.canPick -> InfoCard(
                    R.drawable.ic_alarm,
                    c.primary,
                    "Pick a new time for today",
                    "You ended today's block early. Pick a time to try again.",
                    pick
                )

                today.off && today.canPick -> InfoCard(
                    R.drawable.ic_wb_twilight,
                    c.primary,
                    if (today.next == null) "Morning block is off" else "Day off today",
                    "No block today, unless you pick a time.",
                    pick
                )

                today.next == null -> InfoCard(
                    R.drawable.ic_wb_twilight,
                    c.primary,
                    "Morning block is off",
                    "Turn it on in Settings."
                )

                // canPick here = setup day after the wake time: a block today only if picked.
                else -> InfoCard(
                    R.drawable.ic_wb_twilight,
                    c.primary,
                    "${dayName(today.next, date)} ${schedule.start.format(time)}",
                    "${schedule.minutes} min from your first unlock",
                    pick
                )
            }

            if (bedtime != null) {
                InfoCard(
                    R.drawable.ic_bedtime,
                    c.onSurface,
                    "Tonight ${bedtime.format(time)}",
                    "Night block, 1 hour"
                )
            }

            when {
                onUsageAccess != null -> InfoCard(
                    R.drawable.ic_smartphone,
                    c.primary,
                    "See your screen time",
                    "Allow usage access. It stays on your phone.",
                    onUsageAccess,
                    action = "Allow"
                )

                screen != null -> InfoCard(
                    R.drawable.ic_smartphone,
                    c.primary,
                    "Screen time today: ${protectedTime(screen.today)}",
                    offText(screen, time)
                )
            }

            // Before the first finished morning these would only be zeros.
            if (stats.mornings > 0) StatTiles(stats)
        }
    }

    if (picking) {
        TimeSheet(
            title = "Today's block",
            initial = today.start,
            is24h = is24h,
            onDismiss = { picking = false },
            nowFrom = now.toLocalTime(),
            onPick = {
                picking = false
                onPickToday(it)
            }
        )
    }
}

/** Longest, completed, time protected. IntrinsicSize.Min: both top tiles as tall as the taller. */
@Composable
private fun StatTiles(stats: HomeStats) {
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatTile("${stats.longest}", "Longest streak", Modifier.weight(1f).fillMaxHeight())
        StatTile("${stats.mornings}", "Mornings completed", Modifier.weight(1f).fillMaxHeight())
    }
    StatTile(protectedTime(stats.minutes), "Time protected", Modifier.fillMaxWidth())
}

/**
 * Daybreak header (mock A-Today): a strip of dawn sky, sun up, date and title over it.
 * Night: deep dawn, coral sun, white text. Morning: pale dawn, amber sun, theme text.
 */
@Composable
private fun DawnBand(date: LocalDate, title: String) {
    val c = MaterialTheme.colorScheme
    val night = LocalDaybreak.current
    val ground = c.background
    val sun = Color(0xFFE9A23B)
    val sky = if (night) NightBand else MorningBand
    val ink = if (night) Color.White else c.onSurface
    // Status bar area in the sky's top color: no strip of page color above the band.
    Spacer(
        Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
            .background(if (night) NightTop else MorningTop)
    )
    Box(Modifier.fillMaxWidth().height(236.dp)) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(sky)
            val sx = size.width / 390f
            val sy = size.height / 236f
            if (night) {
                // Night look: the moon and a few stars instead of the sun.
                BAND_STARS.forEach { (x, y, r) ->
                    drawCircle(Color.White.copy(alpha = 0.5f), r * sx, Offset(x * sx, y * sy))
                }
                val moon = Offset(300f * sx, 92f * sy)
                drawCircle(Color(0xFFE8ECF7).copy(alpha = 0.08f), 44f * sx, moon)
                crescent(moon, 28f * sx)
            } else {
                val center = Offset(296f * sx, 150f * sy)
                drawCircle(sun.copy(alpha = 0.15f), 46f * sx, center)
                drawCircle(sun, 30f * sx, center)
            }
            // The hill line is the screen's own ground: the band runs into the page.
            drawPath(
                Path().apply {
                    moveTo(0f, 176f * sy)
                    cubicTo(90 * sx, 160 * sy, 170 * sx, 172 * sy, 250 * sx, 164 * sy)
                    cubicTo(320 * sx, 156 * sy, 360 * sx, 166 * sy, size.width, 162 * sy)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                },
                ground
            )
        }
        Column(Modifier.padding(start = 24.dp, top = 24.dp)) {
            Text(
                date.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")),
                style = MaterialTheme.typography.bodyMedium,
                color = if (night) ink.copy(alpha = 0.8f) else c.onSurfaceVariant
            )
            Text(title, style = MaterialTheme.typography.headlineLarge, color = ink)
        }
    }
}

private val NightTop = Color(0xFF16234A)
private val MorningTop = Color(0xFFDCE6F7)
private val NightBand = Brush.verticalGradient(
    0f to NightTop,
    0.7f to Color(0xFF2A3566),
    1f to Color(0xFF3B4B86)
)

// x, y (390 x 236 design units, clear of the date and title at the left), radius.
private val BAND_STARS = listOf(
    floatArrayOf(232f, 30f, 1.2f),
    floatArrayOf(360f, 40f, 1f),
    floatArrayOf(250f, 112f, 0.9f),
    floatArrayOf(352f, 140f, 1.3f),
    floatArrayOf(200f, 70f, 0.8f),
    floatArrayOf(375f, 96f, 0.9f)
)
private val MorningBand = Brush.verticalGradient(
    0f to MorningTop,
    0.78f to Color(0xFFF7DCCB),
    1f to Color(0xFFFBE7D6)
)

/**
 * Today, as stored by [SessionStore].
 * @param start today's start time (picked for today, or the daily one).
 * @param waiting today's block has not started yet and will start on its own.
 * @param canPick a new time for today may be picked (see [canPickToday]).
 * @param exited today's block was ended with the emergency exit.
 * @param off no morning block planned today (day off or block off), none picked.
 * @param next next day after today with a morning block, null if none this week.
 */
data class TodayState(
    val start: LocalTime,
    val waiting: Boolean,
    val canPick: Boolean,
    val exited: Boolean,
    val off: Boolean,
    val next: LocalDate?
)

/** "Tomorrow", else the weekday name ("Monday"). */
@Composable
private fun dayName(day: LocalDate, today: LocalDate): String = if (day == today.plusDays(1)) {
    "Tomorrow"
} else {
    day.dayOfWeek.getDisplayName(TextStyle.FULL, LocalConfiguration.current.locales[0])
}

/**
 * Monday to Sunday of this week: green = done, snowflake = frozen, small dot =
 * day off, ring = today, outline = still to come.
 */
@Composable
private fun WeekStrip(
    days: Map<LocalDate, Outcome>,
    frozen: Set<LocalDate>,
    today: LocalDate,
    off: (LocalDate) -> Boolean,
    onClick: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val monday = today.minusDays(today.dayOfWeek.value - 1L)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { contentDescription = "This week. Opens History." }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        DayOfWeek.entries.forEachIndexed { i, dow ->
            val date = monday.plusDays(i.toLong())
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    dow.getDisplayName(TextStyle.NARROW, LocalConfiguration.current.locales[0]),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.onSurfaceVariant
                )
                val mark = dayMark(date, days, today, frozen, off)
                Box(Modifier.padding(top = 6.dp).size(16.dp), contentAlignment = Alignment.Center) {
                    DayDot(date, mark, today)
                    if (mark == DayMark.FROZEN) {
                        Icon(
                            painterResource(R.drawable.ic_ac_unit),
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = Frost
                        )
                    }
                }
            }
        }
    }
}

/** The week strip's 16 dp dot for one day (a frozen day draws only the today ring). */
@Composable
private fun DayDot(date: LocalDate, mark: DayMark, today: LocalDate) {
    val c = MaterialTheme.colorScheme
    Canvas(Modifier.size(16.dp)) {
        val r = 6.dp.toPx()
        when {
            mark == DayMark.FROZEN -> Unit

            mark == DayMark.DONE -> drawCircle(c.tertiary, r)

            mark == DayMark.OFF -> drawCircle(c.outlineVariant, 2.5.dp.toPx())

            date >= today -> drawCircle(
                c.outlineVariant,
                r,
                style = Stroke(1.5.dp.toPx())
            )

            else -> drawCircle(c.surfaceContainerHigh, r) // past, not done
        }
        if (date == today) {
            drawCircle(c.primary, r + 2.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        }
    }
}

/** [onClick] non-null: the card opens the time picker and shows a "Change" hint. */
@Composable
private fun InfoCard(
    icon: Int,
    tint: androidx.compose.ui.graphics.Color,
    title: String,
    body: String,
    onClick: (() -> Unit)? = null,
    action: String = "Change"
) {
    val c = MaterialTheme.colorScheme
    Surface(
        Modifier.then(
            if (onClick !=
                null
            ) {
                Modifier.clickable(role = Role.Button, onClick = onClick)
            } else {
                Modifier
            }
        ),
        shape = MaterialTheme.shapes.large,
        color = c.surfaceContainer
    ) {
        Row(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = tint)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            }
            if (onClick != null) {
                Text(action, style = MaterialTheme.typography.labelLarge, color = c.primary)
            }
        }
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large, color = c.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Start)
            Text(label, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
}

private fun clock(epochMs: Long, f: DateTimeFormatter): String =
    LocalTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneId.systemDefault()).format(f)

/** Time off the phone since waking, or a hint before the first unlock. */
fun offText(s: ScreenTime, time: DateTimeFormatter): String = if (s.woke == null || s.off == null) {
    "Your time off the phone shows here after you wake up."
} else {
    "Off your phone: ${protectedTime(s.off)} since you woke at ${clock(s.woke, time)}."
}

/** 1935 -> "32 h 15 min", 45 -> "45 min". */
fun protectedTime(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}
