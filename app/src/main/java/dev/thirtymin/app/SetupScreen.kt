package dev.thirtymin.app

import android.os.Build
import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * One checklist row. [required]: the block cannot work without it.
 * [skippable]: a nice-to-have, labelled "Not mandatory" and never nagged about.
 */
class Permission(
    @DrawableRes val icon: Int,
    val title: String,
    val description: String,
    val granted: Boolean,
    val required: Boolean,
    val skippable: Boolean = false,
    val allow: () -> Unit
)

/**
 * Design 1f. States are read by the activity on every resume, so returning
 * from a system settings page updates the rows. "Start" unlocks once the
 * required permissions are in; the others make blocks more reliable.
 */
@Composable
fun SetupScreen(perms: List<Permission>, samsung: Boolean, onDone: () -> Unit) {
    val needed = perms.filter { it.required }
    val missing = needed.count { !it.granted }
    Column(
        Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Let's make mornings quiet", style = MaterialTheme.typography.headlineMedium)
            Text(
                "30 Min needs a few permissions to cover the screen at the right moment. " +
                    "Nothing leaves your phone.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // The bar tracks only what Start waits for.
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LinearProgressIndicator(
                progress = { (needed.size - missing) / needed.size.toFloat() },
                modifier = Modifier.weight(1f).height(4.dp),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                drawStopIndicator = {}
            )
            Text(
                if (missing ==
                    0
                ) {
                    "Ready to start"
                } else {
                    "${needed.size - missing} of ${needed.size} needed"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Group("Needed to start", needed)
        Group("Makes blocks reliable", perms.filter { !it.required })
        // Android 13+ locks some settings for apps installed from a downloaded
        // APK ("restricted settings") until the user unlocks them in App info.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !perms.all { it.granted }) {
            Details("Switch greyed out?") {
                Text(
                    "Open Settings › Apps › 30 Min, tap ⋮, choose Allow restricted settings, " +
                        "then try again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (samsung) SamsungCard()
        Button(
            onClick = onDone,
            enabled = missing == 0,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            colors =
                ButtonDefaults.buttonColors(
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
        ) {
            Text(
                when (missing) {
                    0 -> "Start my mornings"
                    1 -> "Allow 1 more to start"
                    else -> "Allow $missing more to start"
                },
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}

@Composable
private fun Group(title: String, perms: List<Permission>) {
    if (perms.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            Modifier.padding(start = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(Modifier.padding(vertical = 4.dp)) { perms.forEach { Row(it) } }
        }
    }
}

/** A one-line question that opens its answer: help stays one tap away, not on screen. */
@Composable
fun Details(title: String, content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClickLabel = if (open) "Hide" else "Show") { open = !open }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = c.onSurfaceVariant
            )
            val turn by animateFloatAsState(if (open) 90f else 0f, label = "chevron")
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                Modifier.rotate(turn),
                tint = c.onSurfaceVariant
            )
        }
        AnimatedVisibility(open) {
            Box(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) { content() }
        }
    }
}

@Composable
private fun Row(p: Permission) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(painterResource(p.icon), contentDescription = null, tint = c.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleSmall)
            Text(
                p.description,
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant
            )
        }
        if (p.granted) {
            Surface(Modifier.size(40.dp), shape = CircleShape, color = c.tertiaryContainer) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = "Allowed",
                        tint = c.tertiary
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = p.allow,
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = c.primaryContainer,
                        contentColor = c.onPrimaryContainer
                    )
            ) { Text("Allow") }
        }
    }
}

/**
 * No API can check these Samsung settings, so this only explains them. Folded
 * by default, but its heading always shows on a Samsung phone.
 */
@Composable
private fun SamsungCard() {
    val c = MaterialTheme.colorScheme
    val strong = SpanStyle(color = c.onSurface, fontWeight = FontWeight.SemiBold)
    val steps = listOf(
        buildAnnotatedString {
            append("Settings › Battery › Background usage limits: add 30 Min to ")
            withStyle(strong) { append("Never sleeping apps") }
            append(".")
        },
        buildAnnotatedString {
            append("Power saving: turn off ")
            withStyle(strong) { append("Limit apps and Home screen") }
            append(".")
        },
        buildAnnotatedString {
            append("Sleep mode, if you use it: don't let it ")
            withStyle(strong) { append("pause 30 Min") }
            append(".")
        }
    )
    Details("On a Samsung? 3 settings to check") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Samsung can stop 30 Min overnight, and then no block starts.",
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant
            )
            steps.forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "${i + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.primary
                    )
                    Text(
                        step,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * First run only, after the permissions: the one choice the whole app hangs on.
 * Same controls as Settings; Continue saves through the same path.
 */
@Composable
fun WakeStep(saved: Schedule, onSave: (LocalTime, Int) -> String?, onDone: () -> Unit) {
    var start by rememberSaveable { mutableStateOf(saved.start) }
    var minutes by rememberSaveable { mutableFloatStateOf(saved.minutes.toFloat()) }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val is24h = DateFormat.is24HourFormat(LocalContext.current)
    val timeFormat = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h:mm a")
    Column(
        Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text("When does your morning start?", style = MaterialTheme.typography.headlineMedium)
        TimeTile("Earliest wake-up", start.format(timeFormat), Modifier.fillMaxWidth()) {
            picking = true
        }
        LengthCard(minutes, start, timeFormat, { minutes = it }, {})
        Text(
            "Pick a time before you ever wake. Your first unlock after it starts the " +
                "block. You can change both later in Settings.",
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        error?.let {
            Text(it, Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.error)
        }
        Button(
            onClick = {
                error = onSave(start, minutes.roundToInt())
                if (error == null) onDone()
            },
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) { Text("Continue", style = MaterialTheme.typography.titleMedium) }
    }
    if (picking) {
        TimeSheet(
            title = "Earliest wake-up",
            initial = start,
            is24h = is24h,
            onDismiss = { picking = false },
            onPick = {
                start = it
                picking = false
            }
        )
    }
}
