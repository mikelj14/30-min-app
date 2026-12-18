package dev.thirtymin.app

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.CountDownTimer
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.annotation.RawRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service that covers the screen with a countdown overlay and
 * removes it when time is up. Fails open: any error removes the block.
 */
class BlockerService : Service() {
    private var overlay: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())

    // Pass state (overlay hidden while the user dials, talks, or uses an allowed app).
    private var passMode = PassMode.PHONE
    private var passSince = 0L // wall clock ms, for usage events
    private var passEndsAt = 0L // elapsedRealtime
    private var passApps = emptySet<String>()

    // Front-app cache for the incremental usage query ([usage]), reset per pass.
    private var passFront: String? = null
    private var frontAt = 0L // wall clock ms of passFront's resume event
    private var lastQuery = 0L // wall clock ms
    private var timer: CountDownTimer? = null

    // Compose overlay state: the service owns it, BlockScreen only draws it.
    private var overlayOwner: OverlayOwner? = null
    private var totalMs = 1L
    private var remainingMs by mutableLongStateOf(0L)
    private var streak by mutableStateOf<Int?>(null)
    private var freezes by mutableStateOf<Int?>(null)
    private var endedEarly by mutableStateOf(false)
    private var completed by mutableStateOf(false)

    // Allowed apps on the block screen, fixed at block start (settings changes wait for
    // the next block). Empty without Usage access: an app pass could not be watched.
    private var allowed by mutableStateOf(emptyList<AppEntry>())

    // History (Room). Day fixed at block start, so a midnight or zone change
    // mid-block still closes the right row. Outcome is written the moment it is
    // decided (see close); never written = process died = SYSTEM.
    private var historyDay: LocalDate? = null
    private var endedAs: Outcome? = null

    override fun onBind(intent: Intent?): IBinder? = null

    // Set while armed: the schedule we are waiting with, and the screen/unlock listener.
    // night: armed for (or showing) the night block; schedule.start is then the bedtime.
    private var schedule: Schedule? = null
    private var night = false
    private var wakeReceiver: BroadcastReceiver? = null

    // End-of-day timeout. Listener alarm: lives only in this process, so no
    // PendingIntent and nothing left behind once the service is gone.
    private val dayEnd = AlarmManager.OnAlarmListener {
        Log.i(TAG, "day over, armed=${overlay == null}")
        if (overlay == null) stopSelf() // a running block finishes on its own timer
    }

    // "Display over other apps" revoked mid-session: the system hides the overlay
    // but keeps us alive, so end cleanly instead of lingering as an empty FGS.
    // Called on a binder thread; hop to main, where all service state lives.
    private val overlayPermissionWatcher = AppOpsManager.OnOpChangedListener { _, _ ->
        mainExecutor.execute {
            if (!Settings.canDrawOverlays(this)) {
                Log.i(TAG, "overlay permission revoked")
                if (overlay != null) close(Outcome.QUIT) // user turned the block off
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(AppOpsManager::class.java).startWatchingMode(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
            packageName,
            overlayPermissionWatcher
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (overlay != null) return START_NOT_STICKY // already blocking

        val arming = intent?.action == ACTION_ARM
        // ponytail: last ARM wins; a morning still armed at bedtime (never used today) is dropped.
        night = arming && intent.getBooleanExtra(EXTRA_NIGHT, false)
        // Must run within seconds of startForegroundService, even if we stop right after.
        startForeground(
            NOTIFICATION_ID,
            notification(
                when {
                    night -> "Night block: your next unlock starts it"
                    arming -> "Waiting for you to wake up"
                    else -> "Phone blocked"
                }
            ),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        )
        // No permission, no block: stop before anything marks today as spent.
        if (!Settings.canDrawOverlays(this)) {
            Log.i(TAG, "no overlay permission, not starting")
            return stop()
        }
        if (arming) {
            val s = intent.schedule() ?: return stop()
            schedule = s
            listenForWake()
            // Morning: armed until midnight. Night: until the next wake time.
            val now = LocalDateTime.now()
            val wake = SessionStore(this).schedule.start
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay()
            stopAt(if (night) nextStart(now, wake, wake) else midnight)
            evaluate() // already unlocked and in use -> block now
        } else {
            startBlocking(intent?.getIntExtra(EXTRA_MINUTES, 1) ?: 1)
        }
        // Process killed = block ends. Do not restart (fail open).
        return START_NOT_STICKY
    }

    private fun stop(): Int {
        stopSelf()
        return START_NOT_STICKY
    }

    /** Screen-on covers phones without a lock screen; USER_PRESENT fires after unlock. */
    private fun listenForWake() {
        if (wakeReceiver != null) return // second ARM (e.g. debug + daily): one listener is enough
        val r =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = evaluate(intent.action)
            }
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // EXPORTED: USER_PRESENT comes from SystemUI (its own uid), which NOT_EXPORTED
        // silently drops. Safe: both actions are protected broadcasts only the system can
        // send, and evaluate() re-reads the real lock state anyway.
        ContextCompat.registerReceiver(this, r, filter, ContextCompat.RECEIVER_EXPORTED)
        wakeReceiver = r
    }

    /**
     * Explicit timeout so the service ends at [end] (midnight, or wake time for
     * the night) even if no screen or unlock broadcast ever arrives (the block
     * can start any time until then). Exact listener alarms need no PendingIntent;
     * we only get here after an exact alarm fired, so the permission is held.
     * ponytail: plain setExact is deferred while the phone is in Doze; then the
     * service ends at the next maintenance window or SCREEN_ON (evaluate -> STOP),
     * which nobody can see happen late because the screen is off.
     */
    private fun stopAt(end: LocalDateTime) {
        val left = Duration.between(LocalDateTime.now(), end)
        val am = getSystemService(AlarmManager::class.java)
        am.cancel(dayEnd) // a second ARM replaces the timeout
        try {
            am.setExact(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + left.toMillis().coerceAtLeast(0),
                "thirtymin:day-end",
                dayEnd,
                null
            )
        } catch (e: SecurityException) {
            // Permission revoked since the alarm fired: broadcasts still end us via evaluate().
            Log.w(TAG, "no day-end timeout", e)
        }
    }

    /**
     * Re-derive the phase from stored facts on every event, so a block that
     * already ran today (even in an earlier process) is never started twice,
     * and a day that has ended just stops the service.
     */
    private fun evaluate(event: String? = "arm") {
        if (overlay != null) return
        val s = schedule ?: return
        val store = SessionStore(this)
        val now = LocalDateTime.now()
        val p =
            if (night) {
                // Live settings, not the ARM's copy: switched off or bedtime moved
                // since arming must not block with the old values.
                val on = store.nightOn
                val bed = store.bedtime
                val wake = store.schedule.start
                if (on && nightArmed(now, bed, wake, store.lastNight, store.nightDays)) {
                    Phase.ARMED
                } else {
                    Phase.DONE
                }
            } else {
                phase(now, SystemClock.elapsedRealtime(), s, store.lastStart, store.activeUntil)
            }
        val interactive = getSystemService(PowerManager::class.java).isInteractive
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val action = armAction(p, interactive, locked)
        Log.i(TAG, "event=$event phase=$p interactive=$interactive locked=$locked action=$action")
        when (action) {
            ArmAction.BLOCK -> if (night) startNight(store.bedtime) else startBlocking(s.minutes)
            ArmAction.WAIT -> Unit
            ArmAction.STOP -> stopSelf()
        }
    }

    private fun startBlocking(minutes: Int) {
        getSystemService(
            NotificationManager::class.java
        ).notify(NOTIFICATION_ID, notification("Phone blocked"))
        // Persist first, synchronously: once the overlay is up, today is already on
        // disk, so a crash or kill cannot lead to a second block today. If the
        // overlay then fails, today is spent with no block (fail open).
        val today = LocalDate.now()
        SessionStore(this).startBlock(today, SystemClock.elapsedRealtime() + minutes * 60_000L)
        // Automatic blocks only (schedule set while armed); the manual prototype
        // block is not a morning, and blocks shorter than a user could pick
        // (debug tests) stay out of history. Async: never delays the overlay below.
        if (schedule != null && minutes >= BLOCK_MINUTES.first) {
            historyDay = today
            val row = SessionRecord(today.toEpochDay(), System.currentTimeMillis(), minutes)
            // New row, or a new block after an exit today: reopen that row.
            HistoryDb.record(this) {
                start(row)
                restart(row.day, row.startedAt, minutes)
            }
        }
        try {
            showOverlay(minutes * 60_000L)
        } catch (e: RuntimeException) {
            // Permission revoked or window rejected: fail open, never trap the user.
            Log.e(TAG, "overlay failed", e)
            stopSelf()
        }
    }

    /**
     * Night block: an hour from now, cut short at the user's next alarm clock
     * and before the morning ([nightBlockEnd]). Not in history, no streak.
     */
    private fun startNight(bedtime: LocalTime) {
        val store = SessionStore(this)
        val now = LocalDateTime.now()
        val tonight = nightOf(now, bedtime, store.schedule.start) ?: return stopSelf()
        // Alarm clocks of any app (setAlarmClock), e.g. the user's clock app. Not ours.
        val alarm =
            getSystemService(AlarmManager::class.java).nextAlarmClock?.let {
                LocalDateTime.ofInstant(
                    Instant.ofEpochMilli(it.triggerTime),
                    ZoneId.systemDefault()
                )
            }
        val morning = nextStart(now, store.startFor(now.toLocalDate()), store.schedule.start)
        val ms = Duration.between(now, nightBlockEnd(now, morning, alarm)).toMillis()
        if (ms < 1_000) return stopSelf() // morning about to start
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, notification("Phone blocked for the night"))
        store.startNight(tonight) // persist first, like startBlocking
        try {
            showOverlay(ms)
        } catch (e: RuntimeException) {
            Log.e(TAG, "overlay failed", e) // fail open
            stopSelf()
        }
    }

    private fun showOverlay(durationMs: Long) {
        totalMs = durationMs
        remainingMs = durationMs
        val owner = OverlayOwner().also { overlayOwner = it }
        val view =
            ComposeView(this).apply {
                // Keep the composition while detached during a phone pass.
                setViewCompositionStrategy(
                    ViewCompositionStrategy.DisposeOnLifecycleDestroyed(owner)
                )
                val daybreak = daybreakFor(this@BlockerService)
                setContent {
                    ThirtyMinTheme(daybreak) {
                        BlockScreen(
                            remainingMs,
                            totalMs,
                            streak,
                            freezes,
                            endedEarly,
                            completed,
                            night,
                            ::exitEarly,
                            ::openDialer,
                            allowed,
                            ::openApp,
                            onContinue = ::stopSelf
                        )
                    }
                }
            }
        owner.attach(view)
        if (!night) loadStreak(owner)
        loadAllowed(owner)
        val params =
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // Focusable + touchable (no NOT_* flags): swallows touches and back key.
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE
            ).apply {
                // Default fits the window between the bars, so the app behind showed in
                // the strips. Full screen: the sky runs under the bars (content pads itself).
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        getSystemService(WindowManager::class.java).addView(view, params)
        overlay = view
        overlayParams = params
        // Here, not in the pass re-adds: once per block, so music started during a pass plays on.
        if (SessionStore(this).pauseMedia) quietPhone(view)

        timer =
            object : CountDownTimer(durationMs, 1_000) {
                override fun onTick(left: Long) {
                    remainingMs = left
                }

                override fun onFinish() = complete()
            }.start()
    }

    /**
     * "Interrupt distractions", best effort: pause the playing media session
     * now, and once the overlay window has focus (visible, so Android 15+
     * lets us start an activity) send the app behind it to Home. Skipped in a
     * call. Failures are logged; the block is already up either way.
     */
    private fun quietPhone(view: View) {
        val audio = getSystemService(AudioManager::class.java)
        if (audio.mode in CALL_MODES) return
        runCatching {
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                audio.dispatchMediaKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PAUSE))
            }
        }.onFailure { Log.w(TAG, "media pause failed", it) }
        view.viewTreeObserver.addOnWindowFocusChangeListener(
            object : ViewTreeObserver.OnWindowFocusChangeListener {
                override fun onWindowFocusChanged(hasFocus: Boolean) {
                    if (!hasFocus) return
                    view.viewTreeObserver.removeOnWindowFocusChangeListener(this)
                    if (overlay !== view || endedAs != null || !view.isAttachedToWindow) return
                    try {
                        startActivity(
                            Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_HOME)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        Log.i(TAG, "home started")
                    } catch (e: RuntimeException) {
                        Log.w(TAG, "home start failed", e)
                    }
                }
            }
        )
    }

    /**
     * Streak and freezes left, for the exit warning. Read in the background;
     * failure = no number shown.
     */
    private fun loadStreak(owner: OverlayOwner) = owner.lifecycleScope.launch {
        runCatching {
            val rows = HistoryDb.get(this@BlockerService).sessions().safeAll().first()
            val plan = SessionStore(this@BlockerService).plan
            streak = currentStreak(rows.outcomeMap(), LocalDate.now()) { !morningActive(it, plan) }
            freezes = freezesLeft(rows, LocalDate.now())
        }
    }

    /** Allowed apps still installed and launchable, off the main thread. Failure = none. */
    private fun loadAllowed(owner: OverlayOwner) = owner.lifecycleScope.launch {
        allowed = withContext(Dispatchers.IO) {
            runCatching {
                if (!hasUsageAccess(this@BlockerService)) return@runCatching emptyList()
                appEntries(this@BlockerService, SessionStore(this@BlockerService).allowedApps)
            }.getOrDefault(emptyList())
        }
    }

    /** Confirmed in the exit card: say goodbye briefly, then end (fail open). */
    private fun exitEarly() {
        if (endedAs != null) return
        close(Outcome.QUIT)
        endedEarly = true
        // Freeze used (morning, a freeze was left): the streak survives, say so.
        if (!night && (freezes ?: 0) > 0) playSound(this, R.raw.freeze)
        handler.postDelayed({ stopSelf() }, GOODBYE_MS)
    }

    /**
     * Timer done: record it, then show design 1c until Continue or
     * [COMPLETE_MS]. During a phone pass (overlay detached) just end, so no
     * screen pops up over the call.
     */
    private fun complete() {
        close(Outcome.COMPLETED)
        // Night: no complete screen, the phone just comes back (likely asleep anyway).
        if (night || overlay?.isAttachedToWindow != true) {
            stopSelf()
            return
        }
        completed = true
        playSound(this, R.raw.success)
        handler.postDelayed({ stopSelf() }, COMPLETE_MS)
    }

    /** First decided outcome wins; written at once so a later kill cannot lose it. */
    private fun close(outcome: Outcome) {
        if (endedAs != null) return
        endedAs = outcome
        val day = historyDay ?: return // manual or short block: not recorded
        // Lets the user pick a new time for today on the Today screen. Only a
        // recorded morning: a debug block must not reopen a finished day.
        if (outcome == Outcome.QUIT) SessionStore(this).markQuit(day)
        val at = System.currentTimeMillis()
        HistoryDb.record(this) { finish(day.toEpochDay(), outcome, at) }
    }

    /** Phone button: the dialer, for [PHONE_PASS_MS] (a live call extends it). */
    private fun openDialer() {
        val telecom = getSystemService(TelecomManager::class.java)
        startPass(
            Intent(Intent.ACTION_DIAL),
            PassMode.PHONE,
            PHONE_PASS_MS,
            setOfNotNull(telecom.defaultDialerPackage, telecom.systemDialerPackage)
        )
    }

    /** Allowed app tapped: open it; the block stays away while an allowed app is in front. */
    private fun openApp(pkg: String) {
        val launch = packageManager.getLaunchIntentForPackage(pkg) ?: return // uninstalled
        val apps = allowed.map { it.pkg }.toSet() + helperPackages(this)
        startPass(launch, PassMode.APP, APP_LAUNCH_MS, apps)
    }

    /**
     * Hide the block while [intent]'s app is used; the countdown keeps running.
     * Launch first, while our overlay is still visible: that visible overlay is
     * what exempts us from background activity start limits.
     */
    private fun startPass(intent: Intent, mode: PassMode, ms: Long, apps: Set<String>) {
        val root = overlay ?: return
        if (!root.isAttachedToWindow || endedAs != null) return
        // Before the launch: the app's "resumed" usage event must fall after this.
        passSince = System.currentTimeMillis()
        passFront = null
        frontAt = passSince
        lastQuery = passSince
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) {
            Log.w(TAG, "$mode pass: launch failed", e) // block stays up
            return
        }
        getSystemService(WindowManager::class.java).removeView(root)
        passMode = mode
        passApps = apps
        passEndsAt = SystemClock.elapsedRealtime() + ms
        Log.i(TAG, "$mode pass started")
        handler.postDelayed(passTick, PASS_POLL_MS)
    }

    // ponytail: unlimited passes; cap them if users abuse the call icon.
    private val passTick = Runnable { checkPass() }

    /** Polled each second during a pass: bring the block back, or keep waiting. */
    private fun checkPass() {
        val root = overlay ?: return
        val now = SystemClock.elapsedRealtime()
        // Calls (and VoIP) set the audio mode; reading it needs no permission.
        val inCall = getSystemService(AudioManager::class.java).mode in CALL_MODES
        if (inCall) passEndsAt = maxOf(passEndsAt, now + CALL_GRACE_MS)
        val usage = usage()
        if (!passReturns(passMode, inCall, usage, passApps, now, passEndsAt)) {
            handler.postDelayed(passTick, PASS_POLL_MS)
            return
        }
        try {
            getSystemService(WindowManager::class.java).addView(root, overlayParams)
            Log.i(TAG, "$passMode pass over, $usage")
        } catch (e: RuntimeException) {
            Log.e(TAG, "overlay failed", e) // fail open
            stopSelf()
        }
    }

    /**
     * Front app since the pass began, read incrementally: each poll asks only
     * for events since the last one (2 s overlap; repeats are harmless), and
     * an empty answer keeps the cached app. Usage access off or a failed
     * query = [Usage.Unavailable]. Wall clock set back: start over from 5 s
     * ago, so an app pass then usually returns the block (fails toward it).
     */
    private fun usage(): Usage = try {
        if (!hasUsageAccess(this)) {
            passFront = null
            Usage.Unavailable
        } else {
            val now = System.currentTimeMillis()
            if (now < lastQuery) {
                passFront = null
                passSince = now - CLOCK_BACK_MS
                frontAt = passSince
                lastQuery = passSince
            }
            val events = getSystemService(UsageStatsManager::class.java)
                .queryEvents(maxOf(passSince, lastQuery - QUERY_OVERLAP_MS), now)
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED && e.timeStamp >= frontAt) {
                    passFront = e.packageName
                    frontAt = e.timeStamp
                }
            }
            lastQuery = now
            Usage.Front(passFront)
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "usage query failed", e)
        passFront = null
        Usage.Unavailable
    }

    private fun notification(title: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Active block", NotificationManager.IMPORTANCE_LOW)
        )
        return Notification
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(title)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        getSystemService(AppOpsManager::class.java).stopWatchingMode(overlayPermissionWatcher)
        timer?.cancel()
        wakeReceiver?.let(::unregisterReceiver)
        wakeReceiver = null
        getSystemService(AlarmManager::class.java).cancel(dayEnd)
        handler.removeCallbacksAndMessages(null)
        // Not attached during a phone pass; removeView would throw.
        overlay?.takeIf { it.isAttachedToWindow }?.let {
            getSystemService(WindowManager::class.java).removeView(it)
        }
        overlay = null
        overlayOwner?.destroy() // disposes the composition, cancels the streak read
        SessionStore(this).endBlock()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_NIGHT = "night"
        const val ACTION_ARM = "dev.thirtymin.app.ARM"
        private const val GOODBYE_MS = 2_000L

        // Complete screen closes itself, so it can never hold the phone.
        private const val COMPLETE_MS = 60_000L

        // Time to dial before the overlay returns; a live call keeps extending it.
        private const val PHONE_PASS_MS = 30_000L
        private const val PASS_POLL_MS = 1_000L

        // App pass: time for the allowed app to come to the front, else the block returns.
        private const val APP_LAUNCH_MS = 10_000L
        private const val QUERY_OVERLAP_MS = 2_000L
        private const val CLOCK_BACK_MS = 5_000L

        // After a call ends the block returns within this, even inside the dialer.
        private const val CALL_GRACE_MS = 5_000L
        private val CALL_MODES =
            setOf(
                AudioManager.MODE_RINGTONE,
                AudioManager.MODE_IN_CALL,
                AudioManager.MODE_IN_COMMUNICATION
            )
        private const val TAG = "BlockerService"
        private const val CHANNEL_ID = "block"
        private const val NOTIFICATION_ID = 1
    }
}

// Held here so the garbage collector cannot cut a sound off after the service stops.
private var sound: MediaPlayer? = null

/**
 * One short app sound on the notification stream: silent when the phone is on
 * silent or vibrate, and follows the notification volume. Fails quietly.
 */
fun playSound(context: Context, @RawRes res: Int) {
    sound?.release()
    sound = MediaPlayer.create(
        context.applicationContext,
        res,
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build(),
        AudioManager.AUDIO_SESSION_ID_GENERATE
    )?.apply {
        setOnCompletionListener {
            it.release()
            if (sound === it) sound = null
        }
        start()
    }
}
