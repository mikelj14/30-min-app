package dev.thirtymin.app

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Persists the facts [phase] needs and the user's [Schedule], so they survive
 * process death, reboot and app updates.
 * Lives in /data/data/dev.thirtymin.app/shared_prefs/session.xml.
 */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver

    /** Day the last block started, or null if never. */
    val lastStart: LocalDate?
        get() = prefs.getLong(KEY_LAST_START, -1).takeIf { it >= 0 }?.let(LocalDate::ofEpochDay)

    /**
     * `elapsedRealtime` end of the running block, or null.
     * elapsedRealtime restarts at 0 on reboot, so a value from an earlier boot
     * is meaningless: ignore it (reboot ends the block, fail open).
     */
    val activeUntil: Long?
        get() =
            prefs
                .getLong(KEY_ACTIVE_UNTIL, -1)
                .takeIf { it >= 0 && prefs.getInt(KEY_BOOT, -1) == bootCount() }

    /**
     * commit = true: written to disk before returning (apply() is async and can be lost on kill).
     * Clears the exit day: the new block decides again whether today can be re-picked.
     */
    fun startBlock(today: LocalDate, until: Long) = prefs.edit(commit = true) {
        putLong(KEY_LAST_START, today.toEpochDay())
        putLong(KEY_ACTIVE_UNTIL, until)
        putInt(KEY_BOOT, bootCount())
        remove(KEY_QUIT_DAY)
    }

    /** Day of the last emergency exit, or null. Lets the user pick a new time that day. */
    val quitDay: LocalDate?
        get() = prefs.getLong(KEY_QUIT_DAY, -1).takeIf { it >= 0 }?.let(LocalDate::ofEpochDay)

    fun markQuit(day: LocalDate) = prefs.edit(commit = true) {
        putLong(KEY_QUIT_DAY, day.toEpochDay())
    }

    /**
     * Today's own start time, picked on the Today screen. Clears today's
     * last start, so [phase] is ARMED again from [start] on. Callers check
     * [canPickToday] first.
     */
    fun pickToday(today: LocalDate, start: LocalTime) = prefs.edit(commit = true) {
        putLong(KEY_PICK_DAY, today.toEpochDay())
        putInt(KEY_PICK_START, start.toSecondOfDay())
        if (lastStart == today) remove(KEY_LAST_START)
    }

    /** Did the user pick a start time for [day] on the Today screen? */
    fun picked(day: LocalDate): Boolean = prefs.getLong(KEY_PICK_DAY, -1) == day.toEpochDay()

    /** Start time for [day]: the picked one if picked for that day, else the daily one. */
    fun startFor(day: LocalDate): LocalTime = if (picked(day)) {
        LocalTime.ofSecondOfDay(prefs.getInt(KEY_PICK_START, 0).toLong())
    } else {
        schedule.start
    }

    /** The schedule that applies on [day]. */
    fun scheduleFor(day: LocalDate): Schedule = schedule.copy(start = startFor(day))

    /** commit: a kill right after an early exit must not leave the block "running" on disk. */
    fun endBlock() = prefs.edit(commit = true) { remove(KEY_ACTIVE_UNTIL) }

    /** Saved settings, or [DEFAULT_SCHEDULE] if never saved or unreadable (fail safe, not crash). */
    val schedule: Schedule
        get() =
            runCatching {
                // Old versions also saved a window end (window_end_sec); it is ignored.
                Schedule(
                    LocalTime.ofSecondOfDay(prefs.getInt(KEY_START, -1).toLong()),
                    prefs.getInt(KEY_MINUTES, -1)
                )
            }.getOrDefault(DEFAULT_SCHEDULE)

    /** True while a block runs (same test as [phase] ACTIVE). */
    fun blockRunning(): Boolean = activeUntil?.let { SystemClock.elapsedRealtime() < it } == true

    /** Boot the daily alarm was last set in, or null if never set (first run). */
    val alarmSetBoot: Int? get() = prefs.getInt(KEY_ALARM_BOOT, -1).takeIf { it >= 0 }

    /**
     * The first time ever also stores [setupAt]. Users who had the alarm set
     * before (an update) keep it null, so [setupDaySkip] never applies to them.
     */
    fun markAlarmSet() {
        if (alarmSetBoot == null) {
            prefs.edit { putString(KEY_SETUP_AT, LocalDateTime.now().toString()) }
        }
        if (alarmSetBoot != bootCount()) prefs.edit { putInt(KEY_ALARM_BOOT, bootCount()) }
    }

    /** When the daily alarm was first set (setup finished), or null for older installs. */
    val setupAt: LocalDateTime?
        get() = prefs.getString(KEY_SETUP_AT, null)?.let {
            runCatching { LocalDateTime.parse(it) }.getOrNull()
        }

    /** Set when a force-stop deleted the alarm; the app shows a warning once. */
    fun noteAlarmLost() = prefs.edit { putBoolean(KEY_ALARM_LOST, true) }

    fun takeAlarmLost(): Boolean {
        val lost = prefs.getBoolean(KEY_ALARM_LOST, false)
        if (lost) prefs.edit { remove(KEY_ALARM_LOST) }
        return lost
    }

    fun saveSchedule(s: Schedule) = prefs.edit(commit = true) {
        putInt(KEY_START, s.start.toSecondOfDay())
        putInt(KEY_MINUTES, s.minutes)
    }

    /** App theme: UiModeManager.MODE_NIGHT_AUTO / _NO / _YES. Shown in Settings. */
    var theme: Int
        get() = prefs.getInt(KEY_THEME, UiModeManager.MODE_NIGHT_AUTO)
        set(v) = prefs.edit(commit = true) { putInt(KEY_THEME, v) }

    /** Night block switch (Settings). Off by default: existing users see no change. */
    val nightOn: Boolean get() = prefs.getBoolean(KEY_NIGHT_ON, false)

    val bedtime: LocalTime
        get() = runCatching { LocalTime.ofSecondOfDay(prefs.getInt(KEY_BEDTIME, -1).toLong()) }
            .getOrDefault(DEFAULT_BEDTIME)

    /** Night switch and bedtime in one write. False if not written. */
    fun saveNight(on: Boolean, at: LocalTime): Boolean = write {
        putBoolean(KEY_NIGHT_ON, on)
        putInt(KEY_BEDTIME, at.toSecondOfDay())
    }

    /**
     * Synchronous write that reports failure (disk full, I/O error), so the
     * Settings screen never says "Saved" for a value that is not on disk.
     * KTX edit(commit = true) drops commit()'s result, hence the plain editor.
     */
    @SuppressLint("UseKtx")
    private fun write(changes: SharedPreferences.Editor.() -> Unit): Boolean =
        prefs.edit().apply(changes).commit()

    /** Night ([nightOf]) the last night block started in, or null. */
    val lastNight: LocalDate?
        get() = prefs.getLong(KEY_LAST_NIGHT, -1).takeIf { it >= 0 }?.let(LocalDate::ofEpochDay)

    /** commit: on disk before the overlay shows, so a kill cannot block twice in one night. */
    fun startNight(night: LocalDate) = prefs.edit(commit = true) {
        putLong(KEY_LAST_NIGHT, night.toEpochDay())
    }

    /**
     * Morning plan revisions, oldest first ([PlanRevision]). Empty, or
     * unreadable (logged): every day on, so a bad file can only show a miss,
     * never hide one.
     */
    val plan: List<PlanRevision>
        get() = runCatching { parsePlan(prefs.getString(KEY_PLAN, "").orEmpty()) }.getOrElse {
            Log.w("SessionStore", "morning plan unreadable, using every day", it)
            emptyList()
        }

    /**
     * New morning plan, from today if no block ran today and today's start
     * is still ahead, else from tomorrow ([revise]). False if not written.
     */
    fun revisePlan(on: Boolean, days: Set<DayOfWeek>): Boolean {
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val editable = todayEditable(now, startFor(today), lastStart == today)
        val log = revise(plan, today, editable, on, days)
        return write { putString(KEY_PLAN, formatPlan(log)) }
    }

    /** Evenings the night block runs on ([nightEvening]). Every day until changed. */
    val nightDays: Set<DayOfWeek>
        get() = daysOf(prefs.getInt(KEY_NIGHT_DAYS, ALL_DAYS.toMask()))

    /** False if not written. */
    fun saveNightDays(days: Set<DayOfWeek>): Boolean =
        write { putInt(KEY_NIGHT_DAYS, days.toMask()) }

    /** "Interrupt distractions": pause media and go Home at block start. On until changed. */
    val pauseMedia: Boolean get() = prefs.getBoolean(KEY_PAUSE_MEDIA, true)

    /** False if not written. */
    fun savePauseMedia(on: Boolean): Boolean = write { putBoolean(KEY_PAUSE_MEDIA, on) }

    /** Apps the block screen offers ([PassMode.APP]); package names. None until picked. */
    val allowedApps: Set<String>
        get() = prefs.getStringSet(KEY_ALLOWED_APPS, null)?.toSet().orEmpty()

    /** False if not written. */
    fun saveAllowedApps(pkgs: Set<String>): Boolean = write { putStringSet(KEY_ALLOWED_APPS, pkgs) }

    /** The how-it-works pages were seen (finished or skipped) once. */
    var tutorialSeen: Boolean
        get() = prefs.getBoolean(KEY_TUTORIAL_SEEN, false)
        set(v) = prefs.edit { putBoolean(KEY_TUTORIAL_SEEN, v) }

    /** [l] runs on the main thread after any value here changes, in this process. */
    fun listen(l: OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(l)

    fun unlisten(l: OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(l)

    fun bootCount() = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, 0)

    companion object {
        val DEFAULT_SCHEDULE = Schedule(LocalTime.of(6, 0), 30)
        val DEFAULT_BEDTIME: LocalTime = LocalTime.of(23, 0)
        private const val KEY_PLAN = "morning_plan"
        private const val KEY_NIGHT_DAYS = "night_days"
        private const val KEY_NIGHT_ON = "night_on"
        private const val KEY_PAUSE_MEDIA = "pause_media"
        private const val KEY_ALLOWED_APPS = "allowed_apps"
        private const val KEY_THEME = "theme"
        private const val KEY_BEDTIME = "bedtime_sec"
        private const val KEY_LAST_NIGHT = "last_night_epoch_day"
        private const val KEY_ALARM_BOOT = "alarm_set_boot"
        private const val KEY_ALARM_LOST = "alarm_lost"
        private const val KEY_SETUP_AT = "setup_at"
        private const val KEY_START = "window_start_sec"
        private const val KEY_QUIT_DAY = "quit_day"
        private const val KEY_PICK_DAY = "picked_day"
        private const val KEY_PICK_START = "picked_start_sec"
        private const val KEY_MINUTES = "block_minutes"
        private const val KEY_LAST_START = "last_start_epoch_day"
        private const val KEY_ACTIVE_UNTIL = "active_until_elapsed"
        private const val KEY_BOOT = "boot_count"
        private const val KEY_TUTORIAL_SEEN = "tutorial_seen"
    }
}
