package dev.thirtymin.app

import android.Manifest
import android.app.AlarmManager
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    // Permission states: re-read on every resume, the user may come back from Settings.
    private var canOverlay by mutableStateOf(false)
    private var canAlarm by mutableStateOf(false)
    private var canNotify by mutableStateOf(false)
    private var batteryFree by mutableStateOf(false)
    private var canSeeUsage by mutableStateOf(false)
    private var schedule by mutableStateOf(SessionStore.DEFAULT_SCHEDULE)
    private var nightOn by mutableStateOf(false)
    private var nightDays by mutableStateOf(ALL_DAYS)
    private var pauseMedia by mutableStateOf(true)
    private var allowedApps by mutableStateOf(emptySet<String>())
    private var plan by mutableStateOf(emptyList<PlanRevision>())
    private var appTheme by mutableIntStateOf(UiModeManager.MODE_NIGHT_AUTO)
    private var sunPlace by mutableStateOf<Pair<Double, Double>?>(null)
    private var bedtime by mutableStateOf(SessionStore.DEFAULT_BEDTIME)
    private var showSetup by mutableStateOf(false)
    private var showTutorial by mutableStateOf(false)
    private var showWake by mutableStateOf(false)

    // Bumped on resume and on every SessionStore change (also from the service:
    // block start, exit, end), so Today re-reads it. Resume matters too: an app
    // left open overnight must not show yesterday's card on an early morning.
    private var refresh by mutableIntStateOf(0)

    // A field: SharedPreferences keeps listeners only weakly.
    private val storeListener = OnSharedPreferenceChangeListener { _, _ -> refresh++ }

    // Sticky for this visit: the alarm is fixed on resume, the warning stays readable.
    private var alarmWasLost by mutableStateOf(false)

    // Denied before (or "don't ask again"): the dialog no longer shows, so open Settings.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            canNotify = granted
            if (!granted) openAppSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        SessionStore(this).listen(storeListener)
        readPermissions()
        // First run, or a required permission was lost: start on the checklist.
        showSetup = !(canOverlay && canAlarm)
        // Once, right after setup (or on the first open after an update that added it).
        showTutorial = !SessionStore(this).tutorialSeen
        // First run only: pick the wake time before learning how blocks work.
        showWake = showTutorial
        setContent {
            ThirtyMinTheme {
                var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
                // Room runs the query off the main thread; the Flow re-emits on every write.
                val history = remember { HistoryDb.get(this@MainActivity).sessions().safeAll() }
                val rows by history.collectAsState(emptyList())
                BackHandler(enabled = showSetup) { showSetup = false }
                BackHandler(enabled = showWake && !showSetup) { showWake = false }
                BackHandler(
                    enabled = showTutorial && !showSetup && !showWake,
                    onBack = ::closeTutorial
                )
                val snackbar = remember { SnackbarHostState() }
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    snackbarHost = { SnackbarHost(snackbar) },
                    bottomBar = { if (!showSetup && !showTutorial) NavBar(tab) { tab = it } }
                ) { insets ->
                    // Pager pages fill the screen: outside the scrolling column.
                    if (showTutorial && !showSetup && !showWake) {
                        Box(Modifier.fillMaxSize().padding(insets)) {
                            TutorialScreen(
                                schedule,
                                allowedApps,
                                canSeeUsage,
                                { openAppSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) },
                                {
                                    if (!saveAllowedApps(it)) {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Couldn't save. Try again.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            ) {
                                closeTutorial()
                                tab = Tab.TODAY
                            }
                        }
                        return@Scaffold
                    }
                    // key: each destination gets its own scroll position, starting at the top.
                    key(showSetup, showWake, tab) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                // Today's sky band runs up behind the status bar itself.
                                // ponytail: drops side insets too; fine in portrait (they are 0).
                                .padding(
                                    if (!showSetup && !showWake && tab == Tab.TODAY) {
                                        PaddingValues(bottom = insets.calculateBottomPadding())
                                    } else {
                                        insets
                                    }
                                )
                                .verticalScroll(rememberScrollState())
                        ) {
                            when {
                                showSetup -> SetupScreen(permissions(), isSamsung()) {
                                    showSetup = false
                                    tab = Tab.TODAY
                                }

                                showWake -> WakeStep(schedule, ::saveSchedule) {
                                    showWake = false
                                }

                                tab == Tab.TODAY -> Today(rows) { tab = Tab.HISTORY }

                                // ponytail: "today" read on recomposition; a screen left open
                                // past midnight shows yesterday as today until it redraws.
                                tab == Tab.HISTORY -> HistoryScreen(
                                    rows.outcomeMap(),
                                    rows.frozenDays(),
                                    LocalDate.now(),
                                    ::dayOff
                                )

                                else -> SettingsScreen(
                                    schedule,
                                    ::saveSchedule,
                                    planOn(LocalDate.MAX, plan),
                                    planToday(),
                                    ::savePlan,
                                    nightOn,
                                    bedtime,
                                    ::saveNight,
                                    nightDays,
                                    ::saveNightDays,
                                    pauseMedia,
                                    ::savePauseMedia,
                                    allowedApps,
                                    ::saveAllowedApps,
                                    canSeeUsage,
                                    { openAppSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) },
                                    appTheme,
                                    ::saveTheme,
                                    sunPlace?.let { (lat, lon) ->
                                        sunTimes(LocalDate.now(), lat, lon, ZoneId.systemDefault())
                                    },
                                    zoneCityName(),
                                    setupSummary(),
                                    snackbar,
                                    onOpenSetup = { showSetup = true },
                                    onOpenTutorial = { showTutorial = true }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        readPermissions()
        val store = SessionStore(this)
        schedule = store.schedule
        nightOn = store.nightOn
        nightDays = store.nightDays
        pauseMedia = store.pauseMedia
        allowedApps = store.allowedApps
        plan = store.plan
        appTheme = store.theme
        sunPlace = zoneCity(this)
        // ponytail: checked on open only; an app left open over sunset switches on next open.
        applyTheme()
        bedtime = store.bedtime
        // Alarms vanish on force-stop and permission revoke: re-set on every open.
        Alarms.scheduleDaily(this)
        if (store.takeAlarmLost()) alarmWasLost = true
        refresh++
    }

    override fun onDestroy() {
        SessionStore(this).unlisten(storeListener)
        super.onDestroy()
    }

    private fun closeTutorial() {
        SessionStore(this).tutorialSeen = true
        showTutorial = false
    }

    private fun readPermissions() {
        canOverlay = Settings.canDrawOverlays(this)
        canAlarm = getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        // Runtime permission only since Android 13; before that notifications are on by default.
        canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        batteryFree =
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        canSeeUsage = hasUsageAccess(this)
    }

    private fun permissions() = listOf(
        Permission(
            R.drawable.ic_layers,
            "Display over other apps",
            "So the morning screen can appear.",
            canOverlay,
            required = true
        ) { openAppSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) },
        Permission(
            R.drawable.ic_alarm,
            "Exact alarms",
            "To know when your wake time comes.",
            canAlarm,
            required = true
        ) { openAppSettings(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) },
        Permission(
            R.drawable.ic_notifications,
            "Notifications",
            "Shows a quiet notice while a block runs.",
            canNotify,
            required = false
        ) { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
        Permission(
            R.drawable.ic_battery_full,
            "Unrestricted battery",
            "Keeps 30 Min awake overnight. Battery › Unrestricted.",
            batteryFree,
            required = false
            // App info page, not the direct exemption request: Play restricts that one.
        ) { openAppSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) },
        Permission(
            R.drawable.ic_smartphone,
            "Usage access",
            "Brings the block back as soon as you leave the phone app or an allowed app.",
            canSeeUsage,
            required = false,
            skippable = true
        ) { openAppSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
    )

    private fun setupSummary(): String {
        val missing = permissions().count { !it.granted && !it.skippable }
        return when (missing) {
            0 -> "All permissions ready"
            1 -> "1 permission needs attention"
            else -> "$missing permissions need attention"
        }
    }

    private fun isSamsung() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /** App-specific page when the action supports it, else the general one. */
    private fun openAppSettings(action: String) {
        val specific =
            Intent(action, Uri.parse("package:$packageName"))
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        try {
            startActivity(specific)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(action))
            } catch (e: ActivityNotFoundException) {
                // Some vendor builds remove settings pages: tell, do not crash.
                Toast.makeText(
                    this,
                    "Open this in your phone's Settings app",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    @Composable
    private fun Today(rows: List<SessionRecord>, openHistory: () -> Unit) {
        // SharedPreferences reads are in memory: cheap.
        val today = remember(refresh) {
            val store = SessionStore(this)
            val now = LocalDateTime.now()
            val date = now.toLocalDate()
            val start = store.startFor(date)
            val off = !morningDue(date, plan, store.picked(date))
            TodayState(
                start,
                waiting = store.lastStart != date && !off &&
                    !setupDaySkip(now, store.setupAt, start),
                canPick = canPickToday(date, store.lastStart, store.quitDay, store.blockRunning()),
                exited = store.quitDay == date,
                off = off,
                next = (1L..7L).map(date::plusDays).firstOrNull { morningActive(it, plan) }
            )
        }
        val screen by produceState<ScreenTime?>(null, refresh, rows, canSeeUsage) {
            value =
                withContext(Dispatchers.IO) { screenTime(this@MainActivity, rows, schedule.start) }
        }
        val now = LocalDateTime.now()
        HomeScreen(
            rows,
            now,
            schedule,
            today,
            openHistory,
            ::pickToday,
            bedtime.takeIf {
                nightOn && tonightEvening(now, bedtime, schedule.start).dayOfWeek in nightDays
            },
            ::dayOff,
            screen,
            { openAppSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) }.takeUnless { canSeeUsage }
        ) {
            if (alarmWasLost) LostAlarmCard { showSetup = true }
            // Test tools, not mornings: debug builds only (BuildConfig.DEBUG is a
            // compile-time false in release, so these are stripped there).
            if (BuildConfig.DEBUG) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canOverlay) {
                        OutlinedButton(onClick = ::startBlock) {
                            Text("Block $PROTOTYPE_MINUTES min")
                        }
                    }
                    if (canAlarm) {
                        OutlinedButton(onClick = ::scheduleTestAlarm) {
                            Text("Test alarm")
                        }
                    }
                }
            }
        }
    }

    private fun pickToday(start: LocalTime) {
        if (!Alarms.pickToday(this, start)) {
            Toast.makeText(this, "Today's block can't be changed now", Toast.LENGTH_SHORT).show()
        }
    }

    /** Null when saved, else the message the settings screen shows. */
    private fun saveSchedule(start: LocalTime, minutes: Int): String? = try {
        val s = userSchedule(start, minutes)
        if (Alarms.updateSchedule(this, s)) {
            schedule = s
            null
        } else {
            "Settings are locked during a block."
        }
    } catch (e: IllegalArgumentException) {
        e.message.orEmpty().replaceFirstChar(Char::uppercase) + "."
    }

    /** Night block on/off and bedtime: saved at once, bedtime alarm moved or cancelled. */
    private fun saveNight(on: Boolean, at: LocalTime): Boolean {
        if (!SessionStore(this).saveNight(on, at)) return false
        nightOn = on
        bedtime = at
        Alarms.scheduleDaily(this)
        return true
    }

    private fun saveNightDays(days: Set<DayOfWeek>): Boolean {
        if (!SessionStore(this).saveNightDays(days)) return false
        nightDays = days
        return true
    }

    private fun saveAllowedApps(pkgs: Set<String>): Boolean {
        if (!SessionStore(this).saveAllowedApps(pkgs)) return false
        allowedApps = pkgs
        return true
    }

    private fun savePauseMedia(on: Boolean): Boolean {
        if (!SessionStore(this).savePauseMedia(on)) return false
        pauseMedia = on
        return true
    }

    /** Morning switch and days. No alarm change: the daily alarm checks the plan when it fires. */
    private fun savePlan(on: Boolean, days: Set<DayOfWeek>): String? {
        val store = SessionStore(this)
        if (!store.revisePlan(on, days)) return "Couldn't save. Try again."
        plan = store.plan
        return null
    }

    /** No morning block planned on [day], by the plan in force then. */
    private fun dayOff(day: LocalDate) = !morningActive(day, plan)

    /**
     * Newest plan starts tomorrow: does today (as planned until then) have a
     * block? Null when nothing is waiting for tomorrow.
     */
    private fun planToday(): Boolean? {
        val today = LocalDate.now()
        if ((plan.lastOrNull()?.from ?: return null) <= today) return null
        return morningDue(today, plan, SessionStore(this).picked(today))
    }

    /**
     * Auto / Light / Dark. The system keeps this per app (also across reboots) and
     * applies it to resources and Configuration, so values-night and
     * isSystemInDarkTheme() follow it; the activity restarts to redraw.
     */
    private fun saveTheme(mode: Int) {
        SessionStore(this).theme = mode
        appTheme = mode
        applyTheme()
    }

    /** Auto = Morning or Night by the sun right now (time zone city); else the choice as is. */
    private fun applyTheme() {
        val store = SessionStore(this)
        val mode = if (store.theme != UiModeManager.MODE_NIGHT_AUTO) {
            store.theme
        } else {
            when (sunNight(this)) {
                true -> UiModeManager.MODE_NIGHT_YES
                false -> UiModeManager.MODE_NIGHT_NO
                null -> UiModeManager.MODE_NIGHT_AUTO
            }
        }
        // Only on change: each call can restart the activity.
        if (mode == appliedMode) return
        appliedMode = mode
        getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
    }

    private fun scheduleTestAlarm() {
        val ok = Alarms.scheduleDebug(this)
        Toast.makeText(
            this,
            if (ok) "Test alarm in 1 min. Lock the phone." else "Alarm denied",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun startBlock() {
        startForegroundService(
            Intent(
                this,
                BlockerService::class.java
            ).putExtra(BlockerService.EXTRA_MINUTES, PROTOTYPE_MINUTES)
        )
    }

    private companion object {
        // ponytail: fixed duration for device tests; real blocks use the saved schedule.
        const val PROTOTYPE_MINUTES = 3
    }
}

private enum class Tab(val label: String, @DrawableRes val icon: Int) {
    TODAY("Today", R.drawable.ic_wb_twilight),
    HISTORY("History", R.drawable.ic_calendar_month),
    SETTINGS("Settings", R.drawable.ic_tune)
}

@Composable
private fun NavBar(current: Tab, onSelect: (Tab) -> Unit) {
    val c = MaterialTheme.colorScheme
    NavigationBar(containerColor = c.surfaceContainerLow) {
        Tab.entries.forEach { t ->
            NavigationBarItem(
                selected = t == current,
                onClick = { onSelect(t) },
                icon = { Icon(painterResource(t.icon), contentDescription = null) },
                label = { Text(t.label) },
                colors =
                    NavigationBarItemDefaults.colors(
                        indicatorColor = c.primaryContainer,
                        selectedIconColor = c.onPrimaryContainer,
                        selectedTextColor = c.onSurface,
                        unselectedIconColor = c.onSurfaceVariant,
                        unselectedTextColor = c.onSurfaceVariant
                    )
            )
        }
    }
}

/** The phone force-stopped us: say so, since that silently skips mornings. */
@Composable
private fun LostAlarmCard(onOpenSetup: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraLarge, color = c.primaryContainer) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Your phone stopped 30 Min",
                style = MaterialTheme.typography.titleMedium,
                color = c.onPrimaryContainer
            )
            Text(
                "Tomorrow's block was missing, so it has been set again. " +
                    "To keep it from happening, check Phone setup.",
                style = MaterialTheme.typography.bodyMedium,
                color = c.onPrimaryContainer
            )
            Button(onClick = onOpenSetup) { Text("Open Phone setup") }
        }
    }
}

// Last mode given to UiModeManager in this process (-1 = none yet).
private var appliedMode = -1
