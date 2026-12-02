package dev.thirtymin.app

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

// Pure session logic: no Android imports, so it runs in plain JVM unit tests.
// Android code feeds in the clock and stored values and acts on the answer.

/**
 * User settings: the wake time and the block length. The first unlock at or
 * after [start] starts the block, until the end of that day.
 */
data class Schedule(val start: LocalTime, val minutes: Int) {
    init {
        require(minutes > 0) { "minutes must be positive" }
    }
}

/** Block lengths a user may pick. Debug and prototype blocks are shorter and skip this. */
val BLOCK_MINUTES = 5..120

/**
 * Settings screen input -> [Schedule]. Throws IllegalArgumentException whose
 * message the screen shows as is.
 */
fun userSchedule(start: LocalTime, minutes: Int): Schedule {
    require(minutes in BLOCK_MINUTES) {
        "block must be ${BLOCK_MINUTES.first}-${BLOCK_MINUTES.last} minutes"
    }
    return Schedule(start, minutes)
}

enum class Phase { IDLE, ARMED, ACTIVE, DONE }

/**
 * Where we are, derived from facts instead of stored as a mutable state.
 * Deriving means no transition can be forgotten or left half-written.
 *
 * @param lastStart day the last block started (manual or automatic), or null.
 * @param activeUntil `elapsedRealtime` end of the current block, or null.
 * @param nowElapsed current `elapsedRealtime`. Monotonic, so wall-clock
 *   changes cannot shorten or extend a block.
 */
fun phase(
    now: LocalDateTime,
    nowElapsed: Long,
    schedule: Schedule,
    lastStart: LocalDate?,
    activeUntil: Long?
): Phase = when {
    activeUntil != null && nowElapsed < activeUntil -> Phase.ACTIVE
    lastStart == now.toLocalDate() -> Phase.DONE
    now.toLocalTime() >= schedule.start -> Phase.ARMED
    else -> Phase.IDLE
}

/**
 * May the user pick a new block time for today? Before today's block, or
 * after an emergency exit ended it ([quitDay] = today). Never while a block
 * runs, and never after today's block finished.
 */
fun canPickToday(
    today: LocalDate,
    lastStart: LocalDate?,
    quitDay: LocalDate?,
    running: Boolean
): Boolean = !running && (lastStart != today || quitDay == today)

/**
 * Setup day: was the app first set up at or after today's [start]? Then no
 * automatic block today (permission granted, reboot, update): a new user
 * must not be blocked in the middle of setup, nor later that day. Their
 * first block is tomorrow, or today if they pick a time themselves.
 * [setupAt] null = set up before this rule existed (existing user): never skip.
 */
fun setupDaySkip(now: LocalDateTime, setupAt: LocalDateTime?, start: LocalTime): Boolean =
    setupAt != null && setupAt.toLocalDate() == now.toLocalDate() && setupAt.toLocalTime() >= start

enum class ArmAction { BLOCK, WAIT, STOP }

/**
 * Armed service saw the alarm, a screen-on or an unlock: what now?
 * Only ARMED can block, so alarms before the start time and duplicates
 * (already blocked today, even before a process restart) both STOP.
 * "In use" = screen on AND past the lock screen.
 */
fun armAction(phase: Phase, interactive: Boolean, keyguardLocked: Boolean): ArmAction = when {
    phase != Phase.ARMED -> ArmAction.STOP
    interactive && !keyguardLocked -> ArmAction.BLOCK
    else -> ArmAction.WAIT
}

/**
 * When to fire the next alarm: today's start if still ahead, else tomorrow's.
 * [todayStart] is today's own time when the user picked one, else the daily one.
 */
fun nextStart(now: LocalDateTime, todayStart: LocalTime, daily: LocalTime): LocalDateTime {
    val today = now.toLocalDate().atTime(todayStart)
    return if (now < today) today else now.toLocalDate().plusDays(1).atTime(daily)
}

/**
 * [nextStart] pinned to a time zone. Calendar math, not +24h, so a
 * DST change still fires at 06:00 local. A start inside a DST gap
 * (e.g. 02:30 on spring-forward night) moves forward by the gap length.
 */
fun nextAlarmAt(now: ZonedDateTime, todayStart: LocalTime, daily: LocalTime): ZonedDateTime =
    nextStart(now.toLocalDateTime(), todayStart, daily).atZone(now.zone)

/**
 * During a phone pass: should the block come back now?
 * A live call always keeps it hidden. Otherwise it returns as soon as an app
 * other than the phone app is in front ([front] null = unknown, e.g. no Usage
 * Access), or when the pass time runs out.
 */
fun passReturns(
    inCall: Boolean,
    front: String?,
    phoneApps: Set<String>,
    nowElapsed: Long,
    endsAt: Long
): Boolean = when {
    inCall -> false
    front != null && front !in phoneApps -> true
    else -> nowElapsed >= endsAt
}

/**
 * About to set the daily alarm: was the previous one lost to a force-stop?
 * Missing alarm + same boot it was set in = force-stopped (a reboot also wipes
 * alarms, but changes the boot count). Never on first run ([setBoot] null) or
 * without the permission (the checklist shows that).
 */
fun alarmLost(canSchedule: Boolean, setBoot: Int?, boot: Int, pending: Boolean): Boolean =
    canSchedule && setBoot == boot && !pending
