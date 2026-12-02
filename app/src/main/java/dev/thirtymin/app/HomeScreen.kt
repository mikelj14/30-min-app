package dev.thirtymin.app

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
 */
@Composable
fun HomeScreen(
    rows: List<SessionRecord>,
    now: LocalDateTime,
    schedule: Schedule,
    today: TodayState,
    onOpenHistory: () -> Unit,
    onPickToday: (LocalTime) -> Unit,
    top: @Composable () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val date = now.toLocalDate()
    val stats = homeStats(rows, date)
    val days = rows.outcomeMap()
    val frozen = rows.frozenDays()
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val time = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm a")
    var picking by remember { mutableStateOf(false) }

    Column(
        Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Column {
            Text("30-Min", style = MaterialTheme.typography.titleMedium)
            Text(
                date.format(DateTimeFormatter.ofPattern("EEEE, d MMM")),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant
            )
        }
        top()

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Morning streak",
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant
            )
            Row {
                Text(
                    "${stats.streak}",
                    style = MaterialTheme.typography.displayLarge,
                    modifier = Modifier.alignByBaseline()
                )
                Text(
                    if (stats.streak == 1) " morning" else " mornings",
                    fontSize = 22.sp,
                    modifier = Modifier.alignByBaseline()
                )
            }
            WeekStrip(days, frozen, date, onOpenHistory)
        }

        val todayRow = rows.firstOrNull { it.day == date.toEpochDay() }
        if (todayRow?.outcome == Outcome.COMPLETED && todayRow.endedAt != null) {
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
                "First unlock from ${today.start.format(time)} · ${schedule.minutes} min",
                pick
            )

            today.exited && today.canPick -> InfoCard(
                R.drawable.ic_alarm,
                c.primary,
                "Pick a new time for today",
                "You ended today's block early. Pick a time to try again.",
                pick
            )

            // canPick here = setup day after the wake time: a block today only if picked.
            else -> InfoCard(
                R.drawable.ic_wb_twilight,
                c.primary,
                "Tomorrow ${schedule.start.format(time)}",
                "First unlock from ${schedule.start.format(time)} · ${schedule.minutes} min" +
                    if (today.canPick) ". Want one today? Tap Change." else "",
                pick
            )
        }

        // IntrinsicSize.Min + fillMaxHeight: both tiles as tall as the taller one.
        Row(
            Modifier.height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatTile("${stats.longest}", "Longest streak", Modifier.weight(1f).fillMaxHeight())
            StatTile("${stats.mornings}", "Mornings completed", Modifier.weight(1f).fillMaxHeight())
        }
        StatTile(protectedTime(stats.minutes), "Time protected", Modifier.fillMaxWidth())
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

/**
 * Today, as stored by [SessionStore].
 * @param start today's start time (picked for today, or the daily one).
 * @param waiting today's block has not started yet and will start on its own.
 * @param canPick a new time for today may be picked (see [canPickToday]).
 * @param exited today's block was ended with the emergency exit.
 */
data class TodayState(
    val start: LocalTime,
    val waiting: Boolean,
    val canPick: Boolean,
    val exited: Boolean
)

/**
 * Monday to Sunday of this week: green = done, snowflake = frozen, ring = today,
 * outline = still to come.
 */
@Composable
private fun WeekStrip(
    days: Map<LocalDate, Outcome>,
    frozen: Set<LocalDate>,
    today: LocalDate,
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
                val mark = dayMark(date, days, today, frozen)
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
    onClick: (() -> Unit)? = null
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
                Text("Change", style = MaterialTheme.typography.labelLarge, color = c.primary)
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

/** 1935 -> "32 h 15 min", 45 -> "45 min". */
fun protectedTime(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}
