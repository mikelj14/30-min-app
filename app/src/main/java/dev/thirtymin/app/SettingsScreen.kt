package dev.thirtymin.app

import android.app.UiModeManager
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Design 1e. Every change saves at once through [onSave], which returns null
 * when stored, or a message (invalid input, or locked during a block); the
 * screen then keeps showing the unsaved value with the message under it.
 * Success shows a green "Saved" line: without a Save button, users need it.
 */
// Opt-in: custom Slider thumb/track slots are still experimental in Material 3.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    saved: Schedule,
    onSave: (LocalTime, Int) -> String?,
    plan: PlanRevision,
    planToday: Boolean?,
    onPlan: (Boolean, Set<DayOfWeek>) -> String?,
    nightOn: Boolean,
    bedtime: LocalTime,
    onNight: (Boolean, LocalTime) -> Boolean,
    nightDays: Set<DayOfWeek>,
    onNightDays: (Set<DayOfWeek>) -> Boolean,
    pauseMedia: Boolean,
    onPauseMedia: (Boolean) -> Boolean,
    allowedApps: Set<String>,
    onAllowedApps: (Set<String>) -> Boolean,
    usageAccess: Boolean,
    onOpenUsageAccess: () -> Unit,
    theme: Int,
    onTheme: (Int) -> Unit,
    sun: Pair<LocalTime, LocalTime>?,
    sunCity: String,
    setupSummary: String,
    onOpenSetup: () -> Unit,
    onOpenTutorial: () -> Unit
) {
    var start by remember(saved) { mutableStateOf(saved.start) }
    var minutes by remember(saved) { mutableFloatStateOf(saved.minutes.toFloat()) }
    var picking by remember { mutableStateOf(false) }
    var pickingBedtime by remember { mutableStateOf(false) }
    var pickingApps by remember { mutableStateOf(false) }
    // null = nothing to say yet; error = shown in the error color.
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val timeFormat = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm a")
    val report = { problem: String?, ok: String ->
        error = problem != null
        message = problem ?: ok
    }
    val save = {
        report(
            onSave(start, minutes.roundToInt()),
            "Saved. To change only today, use the Today screen."
        )
    }
    val saveNight = { on: Boolean, at: LocalTime ->
        report(if (onNight(on, at)) null else NOT_SAVED, "Saved.")
    }
    val savePlan = { on: Boolean, days: Set<DayOfWeek> -> report(onPlan(on, days), "Saved.") }

    Column(
        Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        Section("Morning block") {
            SwitchCard("Block after waking", plan.on) { savePlan(it, plan.days) }
            if (plan.on) {
                DayPicker(plan.days) { savePlan(true, it) }
                Hint(daysSummary(plan.days, "Morning block"))
            } else {
                Hint("Off: no morning block. Your streak waits until you turn it back on.")
            }
            // A change after today's start (or after today's block) waits for tomorrow.
            planToday?.let { blocks ->
                Hint(
                    "Starts tomorrow. Today: " +
                        if (blocks) "block from ${start.format(timeFormat)}." else "day off."
                )
            }
        }

        Section("Wake time") {
            TimeTile("From", start.format(timeFormat), Modifier.fillMaxWidth()) {
                picking = true
            }
            Hint(
                "The block starts at your first unlock from this time on. " +
                    "Before it, 30 Min stays quiet. Up early? Pick a time for today on Today."
            )
        }

        if (plan.on) {
            Section("Block length") {
                Card {
                    Column(
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 16.dp)
                    ) {
                        val m = minutes.roundToInt()
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                            Text(
                                formatMinutes(m),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.headlineLarge
                            )
                            Text(
                                "Unlock ${start.format(timeFormat)} → free " +
                                    start.plusMinutes(m.toLong()).format(timeFormat),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Slider(
                            value = minutes,
                            onValueChange = { minutes = it },
                            onValueChangeFinished = save,
                            valueRange = MINUTES_RANGE,
                            // 5-minute stops: 5, 10, ... 120 (steps = stops between the ends).
                            steps = (BLOCK_MINUTES.last - BLOCK_MINUTES.first) / 5 - 1,
                            thumb = { Thumb() },
                            track = {
                                Track(
                                    (minutes - BLOCK_MINUTES.first) /
                                        (BLOCK_MINUTES.last - BLOCK_MINUTES.first)
                                )
                            }
                        )
                        Row(Modifier.fillMaxWidth()) {
                            SmallLabel("${BLOCK_MINUTES.first} min", Modifier.weight(1f))
                            SmallLabel("${BLOCK_MINUTES.last} min")
                        }
                    }
                }
            }
        }

        Section("Night block") {
            SwitchCard("Block 1 hour at bedtime", nightOn) { saveNight(it, bedtime) }
            if (nightOn) {
                TimeTile("Bedtime", bedtime.format(timeFormat), Modifier.fillMaxWidth()) {
                    pickingBedtime = true
                }
                DayPicker(nightDays) {
                    report(if (onNightDays(it)) null else NOT_SAVED, "Saved.")
                }
                Hint(
                    daysSummary(nightDays, "Night block") +
                        ". Days refer to the evening you go to bed, even after midnight."
                )
            }
            Hint(
                "Your first unlock after bedtime blocks the phone for 1 hour. It ends sooner at " +
                    "your next alarm or before your wake time. A reminder comes 15 min before. " +
                    "Exiting is free: nights are not in your streak."
            )
        }

        Section("Block start") {
            SwitchCard("Interrupt distractions", pauseMedia) {
                report(if (onPauseMedia(it)) null else NOT_SAVED, "Saved.")
            }
            Hint(
                "Pause playing media and return to the home screen when a block starts. " +
                    "Skipped during a call."
            )
        }

        Section("Allowed apps") {
            val context = LocalContext.current
            val names by produceState("", allowedApps) {
                value = withContext(Dispatchers.IO) {
                    runCatching { appEntries(context, allowedApps).joinToString { it.label } }
                        .getOrDefault("")
                }
            }
            Card {
                LinkRow(
                    R.drawable.ic_smartphone,
                    "Allowed during a block",
                    when {
                        allowedApps.isEmpty() -> "None. Tap to choose apps"
                        !usageAccess -> "Needs Usage access"
                        else -> names.ifEmpty { "${allowedApps.size} apps" }
                    }
                ) { pickingApps = true }
            }
            Hint(
                "Open these from the block screen without ending the block or losing your " +
                    "streak. Leave them and the block comes back."
            )
        }

        Section("Appearance") {
            val modes = listOf(
                UiModeManager.MODE_NIGHT_AUTO to "Auto",
                UiModeManager.MODE_NIGHT_NO to "Morning",
                UiModeManager.MODE_NIGHT_YES to "Night"
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                modes.forEachIndexed { i, (mode, label) ->
                    SegmentedButton(
                        selected = theme == mode,
                        onClick = { onTheme(mode) },
                        shape = SegmentedButtonDefaults.itemShape(i, modes.size)
                    ) { Text(label) }
                }
            }
            when {
                theme != UiModeManager.MODE_NIGHT_AUTO -> {}

                sun != null -> {
                    val (rise, set) = sun
                    Hint(
                        "Auto: Morning from sunrise (${rise.format(timeFormat)}) to sunset " +
                            "(${set.format(timeFormat)}), Night after. Times for $sunCity, " +
                            "from your phone's time zone."
                    )
                }

                else -> Hint("Auto follows your phone: Morning in light mode, Night in dark mode.")
            }
        }

        message?.let {
            val c = MaterialTheme.colorScheme
            Text(
                it,
                Modifier.padding(horizontal = 4.dp),
                color = if (error) c.error else c.tertiary
            )
        }

        Section("This phone") {
            Card {
                Column {
                    LinkRow(R.drawable.ic_smartphone, "Phone setup", setupSummary, onOpenSetup)
                    HorizontalDivider(
                        Modifier.padding(horizontal = 20.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    LinkRow(
                        R.drawable.ic_lightbulb,
                        "How it works",
                        "Unlock, calls, exit and streaks, with practice",
                        onOpenTutorial
                    )
                    HorizontalDivider(
                        Modifier.padding(horizontal = 20.dp),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    Row(
                        Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_lock),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text("Private by design", style = MaterialTheme.typography.titleSmall)
                            Hint("No account. Your mornings never leave this phone.", inset = 0.dp)
                        }
                    }
                }
            }
        }
        // Friends quote this in bug reports (GitHub issue form asks for it).
        Hint("Version ${BuildConfig.VERSION_NAME}")
    }

    if (pickingApps) {
        AllowedAppsSheet(
            allowedApps,
            usageAccess,
            onOpenUsageAccess,
            onChange = { report(if (onAllowedApps(it)) null else NOT_SAVED, "Saved.") },
            onDismiss = { pickingApps = false }
        )
    }

    if (pickingBedtime) {
        TimeSheet(
            title = "Bedtime",
            initial = bedtime,
            is24h = is24h,
            onDismiss = { pickingBedtime = false },
            onPick = {
                pickingBedtime = false
                saveNight(true, it)
            }
        )
    }

    if (picking) {
        TimeSheet(
            title = "Wake time",
            initial = start,
            is24h = is24h,
            onDismiss = { picking = false },
            onPick = {
                start = it
                picking = false
                save()
            }
        )
    }
}

private const val NOT_SAVED = "Couldn't save. Try again."
private val MINUTES_RANGE = BLOCK_MINUTES.first.toFloat()..BLOCK_MINUTES.last.toFloat()

/** "Every day", "N days a week", plus a hint when only one day is left. */
private fun daysSummary(days: Set<DayOfWeek>, what: String): String = when (days.size) {
    7 -> "$what every day"
    1 -> "$what 1 day a week. To skip every day, turn the block off"
    else -> "$what ${days.size} days a week"
}

/** Title + switch on one card; the whole row toggles. */
@Composable
private fun SwitchCard(title: String, on: Boolean, onChange: (Boolean) -> Unit) = Card {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(on, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(on, onCheckedChange = null)
    }
}

/**
 * Mo..Su toggles, Monday first like the week strip and History. The last day
 * left cannot be turned off: the block's switch does that.
 */
@Composable
private fun DayPicker(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        DayOfWeek.entries.forEach { d ->
            val on = d in days
            val name = d.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .toggleable(on, enabled = !on || days.size > 1, role = Role.Checkbox) {
                        onChange(if (it) days + d else days - d)
                    }
                    .semantics { contentDescription = name },
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    Modifier.size(40.dp),
                    shape = CircleShape,
                    color = if (on) c.primary else c.surfaceContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            name.take(2),
                            Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelLarge,
                            color = if (on) c.onPrimary else c.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkRow(@DrawableRes icon: Int, title: String, hint: String, onClick: () -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .clickable(onClick = onClick)
        .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Icon(painterResource(icon), contentDescription = null, tint = tint)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Hint(hint, inset = 0.dp)
    }
    Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = tint)
}

/** Design 1e slider: 24 dp accent dot with a soft 6 dp halo. */
@Composable
private fun Thumb() {
    val c = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(36.dp)) {
        drawCircle(c.copy(alpha = 0.14f), radius = 18.dp.toPx())
        drawCircle(c, radius = 12.dp.toPx())
    }
}

/** Thin 4 dp track, 8 dp accent fill up to [fraction]. */
@Composable
private fun Track(fraction: Float) {
    val c = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val y = size.height / 2
        drawLine(track, Offset(0f, y), Offset(size.width, y), 4.dp.toPx(), StrokeCap.Round)
        drawLine(c, Offset(0f, y), Offset(size.width * fraction, y), 8.dp.toPx(), StrokeCap.Round)
    }
}

/** 45 -> "45 min", 60 -> "1 h", 90 -> "1 h 30 min". */
fun formatMinutes(m: Int): String = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    else -> "${m / 60} h ${m % 60} min"
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            title,
            Modifier.padding(start = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        content()
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) = Surface(
    Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainer,
    content = content
)

@Composable
private fun TimeTile(label: String, time: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Hint(label)
            Text(time, style = MaterialTheme.typography.headlineLarge)
        }
    }
}

@Composable
private fun Hint(text: String, inset: Dp = 4.dp) = Text(
    text,
    Modifier.padding(horizontal = inset),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
private fun SmallLabel(text: String, modifier: Modifier = Modifier) = Text(
    text,
    modifier,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.outline
)

/**
 * Bottom sheet with hour and minute wheels. Minutes move in 5-minute steps:
 * a wake time never needs more, and big targets beat an exact dial.
 * [nowFrom]: a picked time at or before it is labelled "Start now" (Today screen).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeSheet(
    title: String,
    initial: LocalTime,
    is24h: Boolean,
    onDismiss: () -> Unit,
    nowFrom: LocalTime? = null,
    onPick: (LocalTime) -> Unit
) {
    var hour by remember { mutableIntStateOf(initial.hour) }
    var step by remember { mutableIntStateOf(initial.minute / 5) }
    val picked = LocalTime.of(hour, step * 5)
    val hourFormat = DateTimeFormatter.ofPattern(if (is24h) "HH" else "h a")
    val fullFormat = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm a")
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Box(contentAlignment = Alignment.Center) {
                // Selection band behind the middle row of both wheels.
                Surface(
                    Modifier.fillMaxWidth().height(WHEEL_ROW),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                ) {}
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Wheel(24, initial.hour, {
                        LocalTime.of(it, 0).format(hourFormat)
                    }, "Hour", Modifier.weight(1f)) {
                        hour = it
                    }
                    Text(":", style = MaterialTheme.typography.headlineLarge)
                    Wheel(12, initial.minute / 5, {
                        "%02d".format(it * 5)
                    }, "Minute", Modifier.weight(1f)) {
                        step = it
                    }
                }
            }
            Button(
                onClick = { onPick(picked) },
                Modifier.fillMaxWidth().height(56.dp)
            ) {
                Text(
                    if (nowFrom != null && picked <= nowFrom) {
                        "Start now"
                    } else {
                        "Set ${picked.format(fullFormat)}"
                    },
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

private val WHEEL_ROW = 56.dp

/** Snapping vertical list; the row in the middle is the value. */
@Composable
private fun Wheel(
    count: Int,
    initial: Int,
    label: (Int) -> String,
    name: String,
    modifier: Modifier,
    onSelect: (Int) -> Unit
) {
    val state = rememberLazyListState(initial)
    val selected by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index
                ?: initial
        }
    }
    LaunchedEffect(selected) { onSelect(selected) }
    LazyColumn(
        modifier.height(WHEEL_ROW * 5).semantics {
            contentDescription = "$name, ${label(selected)}"
        },
        state = state,
        contentPadding = PaddingValues(vertical = WHEEL_ROW * 2),
        flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        items(count) { i ->
            val distance = abs(i - selected)
            Box(Modifier.height(WHEEL_ROW).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    label(i),
                    style = MaterialTheme.typography.headlineLarge,
                    color = if (distance == 0) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.outline.copy(
                            alpha = if (distance ==
                                1
                            ) {
                                1f
                            } else {
                                0.45f
                            }
                        )
                    }
                )
            }
        }
    }
}
