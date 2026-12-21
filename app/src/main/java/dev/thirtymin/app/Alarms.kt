package dev.thirtymin.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import androidx.core.net.toUri
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Exact alarm at the start time -> [AlarmReceiver] -> [BlockerService] armed.
 * The debug alarm carries its own schedule in the Intent extras; the daily
 * one reads today's schedule from [SessionStore] when it fires.
 */
object Alarms {
    const val ACTION_DAILY = "dev.thirtymin.app.ALARM_DAILY"
    const val ACTION_DEBUG = "dev.thirtymin.app.ALARM_DEBUG"
    const val ACTION_NIGHT = "dev.thirtymin.app.ALARM_NIGHT"
    const val ACTION_NIGHT_SOON = "dev.thirtymin.app.ALARM_NIGHT_SOON"

    /** The night reminder comes this long before bedtime. */
    const val NIGHT_WARN_MINUTES = 15L
    private const val TAG = "Alarms"

    fun scheduleDaily(context: Context): Boolean {
        val store = SessionStore(context)
        // Check before re-setting. Every path lands here, including the
        // BOOT_COMPLETED that Android 15+ sends when a force-stopped app restarts.
        val canSet = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        if (alarmLost(canSet, store.alarmSetBoot, store.bootCount(), dailyPending(context))) {
            Log.w(TAG, "daily alarm was lost (force-stop?)")
            store.noteAlarmLost()
        }
        val s = store.schedule
        val now = ZonedDateTime.now()
        val at = nextAlarmAt(now, store.startFor(now.toLocalDate()), s.start)
        val ok = set(context, ACTION_DAILY, s, at)
        if (ok) store.markAlarmSet()
        scheduleNight(context, store)
        return ok
    }

    /** Bedtime alarm, or none when the night block is off. Rides on every [scheduleDaily]. */
    private fun scheduleNight(context: Context, store: SessionStore) {
        if (!store.nightOn) {
            for (action in listOf(ACTION_NIGHT, ACTION_NIGHT_SOON)) {
                nightIntent(context, action, PendingIntent.FLAG_NO_CREATE)?.let {
                    context.getSystemService(AlarmManager::class.java).cancel(it)
                    it.cancel()
                }
            }
            return
        }
        val bed = store.bedtime
        val now = ZonedDateTime.now()
        set(context, ACTION_NIGHT, Schedule(bed, NIGHT_MINUTES), nextAlarmAt(now, bed, bed))
        // LocalTime wraps: bedtime 00:05 warns at 23:55 the evening before.
        val warn = bed.minusMinutes(NIGHT_WARN_MINUTES)
        set(context, ACTION_NIGHT_SOON, Schedule(bed, NIGHT_MINUTES), nextAlarmAt(now, warn, warn))
    }

    /**
     * "Night block in 15 min" notification. Tap opens the app; it removes
     * itself at bedtime. Without the notification permission the system drops it.
     */
    fun notifyNightSoon(context: Context) {
        val store = SessionStore(context)
        if (!store.nightOn) return
        // The night starting at bedtime, a few minutes from now: is its evening on?
        val bed = store.bedtime
        val wake = store.schedule.start
        val night = nightOf(LocalDateTime.now().plusMinutes(NIGHT_WARN_MINUTES), bed, wake)
        if (night == null || nightEvening(night, bed, wake).dayOfWeek !in store.nightDays) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        // A channel's sound is fixed once created: the chime got a new channel id.
        nm.deleteNotificationChannel(OLD_NIGHT_CHANNEL)
        nm.createNotificationChannel(
            NotificationChannel(
                NIGHT_CHANNEL,
                "Night block reminder",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                setSound(
                    "android.resource://${context.packageName}/${R.raw.night_chime}".toUri(),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
        )
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE
            )
        // Same 24-hour choice as the Settings screen, not the locale's default.
        val pattern = if (DateFormat.is24HourFormat(context)) "H:mm" else "h:mm a"
        val time = bed.format(DateTimeFormatter.ofPattern(pattern))
        nm.notify(
            NIGHT_NOTIFICATION_ID,
            Notification.Builder(context, NIGHT_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("Night block at $time")
                .setContentText("After $time, your first unlock locks the phone for 1 hour.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(NIGHT_WARN_MINUTES * 60_000)
                .build()
        )
    }

    private fun nightIntent(context: Context, action: String, flag: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            requestCode(action),
            Intent(context, AlarmReceiver::class.java).setAction(action),
            flag or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * Start [BlockerService] waiting for the night's first unlock, if the
     * night block is on and tonight has not had one yet ([nightArmed]).
     */
    fun armNightIfDue(context: Context, why: String?) {
        val store = SessionStore(context)
        if (!store.nightOn) return
        val bed = store.bedtime
        val wake = store.schedule.start
        if (!nightArmed(LocalDateTime.now(), bed, wake, store.lastNight, store.nightDays)) {
            Log.i(TAG, "$why: night ignored")
            return
        }
        Log.i(TAG, "$why: arming night")
        try {
            context.startForegroundService(
                Intent(context, BlockerService::class.java)
                    .setAction(BlockerService.ACTION_ARM)
                    .putExtra(BlockerService.EXTRA_NIGHT, true)
                    .putSchedule(Schedule(bed, NIGHT_MINUTES))
            )
        } catch (e: IllegalStateException) {
            Log.w(TAG, "could not arm night", e) // fail open
        }
    }

    /**
     * Is the daily alarm still registered? A force-stop (Samsung power saving,
     * Sleep mode, or Settings) cancels every PendingIntent of the app, so this
     * turns false. ponytail: also true for a fired-but-not-rescheduled alarm;
     * fine, AlarmReceiver reschedules before anything else.
     */
    fun dailyPending(context: Context): Boolean = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AlarmReceiver::class.java).setAction(ACTION_DAILY),
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
    ) != null

    /**
     * Save new settings and move the daily alarm. Refused (false) during a
     * block. A time picked for today (Today screen) still wins today.
     */
    fun updateSchedule(context: Context, s: Schedule): Boolean {
        val store = SessionStore(context)
        if (store.blockRunning()) return false
        store.saveSchedule(s)
        scheduleDaily(context) // same PendingIntent identity: replaces the old alarm
        return true
    }

    /**
     * Today screen: start today's block at [start] instead (before today's
     * block, or after an emergency exit). A time already passed arms at once,
     * so the next unlock (or the open app, right now) starts the block.
     * False when not allowed now (see [canPickToday]).
     */
    fun pickToday(context: Context, start: LocalTime): Boolean {
        val store = SessionStore(context)
        val today = LocalDate.now()
        if (!canPickToday(today, store.lastStart, store.quitDay, store.blockRunning())) return false
        store.pickToday(today, start)
        scheduleDaily(context) // a later time today: the alarm moves there
        // App in front: starting a foreground service is allowed.
        val due = LocalTime.now() >= start
        if (due) armIfDue(context, store.scheduleFor(today), "pick", byUser = true)
        return true
    }

    /**
     * Start [BlockerService] waiting for the unlock, if [phase] says ARMED.
     * Stale (delivered before the start or already blocked today) or a
     * running block (never restart or interrupt it): stay quiet. Also quiet
     * on the setup day ([setupDaySkip]), unless [byUser] picked the time.
     */
    fun armIfDue(context: Context, schedule: Schedule, why: String?, byUser: Boolean = false) {
        val store = SessionStore(context)
        val now = LocalDateTime.now()
        if (!byUser && setupDaySkip(now, store.setupAt, schedule.start)) {
            Log.i(TAG, "$why: ignored, setup day")
            return
        }
        val p =
            phase(
                now,
                SystemClock.elapsedRealtime(),
                schedule,
                store.lastStart,
                store.activeUntil
            )
        if (p != Phase.ARMED) {
            Log.i(TAG, "$why: ignored, phase=$p")
            return
        }
        // Day off or morning block off (plan in force today), unless a time was picked.
        val today = now.toLocalDate()
        if (!byUser && !morningDue(today, store.plan, store.picked(today))) {
            Log.i(TAG, "$why: ignored, day off")
            return
        }
        Log.i(TAG, "$why: arming")
        try {
            // Background FGS start is allowed right after an exact alarm and
            // after each RESCHEDULE_ACTIONS broadcast (documented exemptions).
            context.startForegroundService(
                Intent(context, BlockerService::class.java)
                    .setAction(BlockerService.ACTION_ARM)
                    .putSchedule(schedule)
            )
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: fail open, no block today.
            Log.w(TAG, "could not arm", e)
        }
    }

    /**
     * Debug builds only: a start time 1 minute from now, with a 5-minute
     * block: the shortest block that is recorded in history.
     */
    fun scheduleDebug(context: Context): Boolean {
        val at = ZonedDateTime.now().plusMinutes(1).withNano(0)
        return set(context, ACTION_DEBUG, Schedule(at.toLocalTime(), BLOCK_MINUTES.first), at)
    }

    private fun requestCode(action: String) = when (action) {
        ACTION_DEBUG -> 1
        ACTION_NIGHT -> 2
        ACTION_NIGHT_SOON -> 3
        else -> 0
    }

    private const val NIGHT_CHANNEL = "night_chime"
    private const val OLD_NIGHT_CHANNEL = "night_soon" // before the chime; deleted
    private const val NIGHT_NOTIFICATION_ID = 2 // BlockerService uses 1

    /** Returns false (fail open, no auto block) when exact alarms are not allowed. */
    private fun set(
        context: Context,
        action: String,
        schedule: Schedule,
        at: ZonedDateTime
    ): Boolean {
        val am = context.getSystemService(AlarmManager::class.java)
        if (!am.canScheduleExactAlarms()) return false
        // Identity = action + requestCode (extras are ignored by PendingIntent matching),
        // so the debug alarm never replaces or cancels the daily one.
        val pi =
            PendingIntent.getBroadcast(
                context,
                requestCode(action),
                Intent(context, AlarmReceiver::class.java).setAction(action).putSchedule(schedule),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        return try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pi)
            Log.i(TAG, "$action set for $at")
            true
        } catch (e: SecurityException) {
            // Permission revoked between the check and the call.
            Log.w(TAG, "exact alarm denied", e)
            false
        }
    }
}

private const val EXTRA_START = "window_start_sec"
private const val EXTRA_BLOCK_MINUTES = "block_minutes"

fun Intent.putSchedule(s: Schedule): Intent = putExtra(EXTRA_START, s.start.toSecondOfDay())
    .putExtra(EXTRA_BLOCK_MINUTES, s.minutes)

/** Null if extras are missing or invalid; callers then do nothing (fail open). */
fun Intent.schedule(): Schedule? = runCatching {
    Schedule(
        LocalTime.ofSecondOfDay(getIntExtra(EXTRA_START, -1).toLong()),
        getIntExtra(EXTRA_BLOCK_MINUTES, -1)
    )
}.getOrNull()

/**
 * One receiver for our own alarms and for the system events that wipe or
 * shift them (reboot, app update, clock/zone change, permission granted).
 * Every path is idempotent: scheduleDaily replaces the one daily alarm
 * (same PendingIntent identity), and arming re-derives phase() from disk,
 * so repeats, or events during a running block, change nothing.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val reschedule = action in RESCHEDULE_ACTIONS
        // Not one of ours: do nothing.
        val ours =
            setOf(
                Alarms.ACTION_DAILY,
                Alarms.ACTION_DEBUG,
                Alarms.ACTION_NIGHT,
                Alarms.ACTION_NIGHT_SOON
            )
        if (!reschedule && action !in ours) return
        // Re-arm the next daily alarm first, so a failure below cannot skip
        // future days. Re-checks the exact alarm permission each time.
        if (action != Alarms.ACTION_DEBUG) Alarms.scheduleDaily(context)
        // Clock set by hand: move the alarms only. Arming now judges "today" by the
        // new clock, so setting it back a day re-ran that day's morning block and an
        // exit there used the week's freeze. A block already armed keeps waiting.
        if (action == Intent.ACTION_TIME_CHANGED) {
            Log.i("Alarms", "$action: alarms moved, nothing armed")
            return
        }
        // Night alarm, or a reboot/update in the night: arm the night block.
        // ponytail: a reschedule event can arm morning and night at once (23:00-midnight,
        // morning never used); the later ARM, the night, wins.
        if (action == Alarms.ACTION_NIGHT) return Alarms.armNightIfDue(context, action)
        if (action == Alarms.ACTION_NIGHT_SOON) return Alarms.notifyNightSoon(context)
        // Daily alarm and system events: today's schedule, read now, so a
        // time picked for today is used. Debug alarm: the one it carries.
        val schedule =
            if (intent.action == Alarms.ACTION_DEBUG) {
                intent.schedule() ?: return
            } else {
                SessionStore(context).scheduleFor(LocalDate.now())
            }
        Alarms.armIfDue(context, schedule, intent.action)
        if (reschedule) Alarms.armNightIfDue(context, action)
    }

    private companion object {
        val RESCHEDULE_ACTIONS =
            setOf(
                Intent.ACTION_BOOT_COMPLETED, // alarms are wiped by reboot
                Intent.ACTION_MY_PACKAGE_REPLACED, // app updated
                Intent.ACTION_TIMEZONE_CHANGED, // RTC alarm is an absolute instant: 06:00 moved
                Intent.ACTION_TIME_CHANGED, // TIME_SET, clock set by hand: alarms only
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED // granted
            )
    }
}
