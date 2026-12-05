package dev.thirtymin.app

import java.time.DayOfWeek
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

/** Phone button (dial, 30 s) or an allowed app (launch, then no limit). */
enum class PassMode { PHONE, APP }

/** What Usage access says about the front app during a pass. */
sealed interface Usage {
    /** Access off, or the query failed: the front app is unknown. */
    data object Unavailable : Usage

    /** Last app resumed since the pass began; null = none yet. */
    data class Front(val pkg: String?) : Usage
}

/**
 * During a pass: should the block come back now? A live call always keeps it
 * hidden. Any app outside [apps] in front brings it back. An allowed app
 * ([PassMode.APP]) in front keeps it hidden with no time limit (block expiry
 * still ends everything); without Usage access an APP pass cannot be
 * watched, so it ends at once. Otherwise the pass runs until [endsAt].
 */
fun passReturns(
    mode: PassMode,
    inCall: Boolean,
    usage: Usage,
    apps: Set<String>,
    nowElapsed: Long,
    endsAt: Long
): Boolean {
    if (inCall) return false
    val front = when (usage) {
        Usage.Unavailable -> return mode == PassMode.APP || nowElapsed >= endsAt
        is Usage.Front -> usage.pkg
    }
    return when {
        front != null && front !in apps -> true
        mode == PassMode.APP && front != null -> false
        else -> nowElapsed >= endsAt
    }
}

/**
 * About to set the daily alarm: was the previous one lost to a force-stop?
 * Missing alarm + same boot it was set in = force-stopped (a reboot also wipes
 * alarms, but changes the boot count). Never on first run ([setBoot] null) or
 * without the permission (the checklist shows that).
 */
fun alarmLost(canSchedule: Boolean, setBoot: Int?, boot: Int, pending: Boolean): Boolean =
    canSchedule && setBoot == boot && !pending

/** Night block length: the first unlock after bedtime starts one hour. */
const val NIGHT_MINUTES = 60

/**
 * The night [now] falls in, named by the date bedtime was on, or null outside
 * any night. A night runs from [bedtime] to the next [wake] time after it.
 */
fun nightOf(now: LocalDateTime, bedtime: LocalTime, wake: LocalTime): LocalDate? {
    val started = now.toLocalTime() >= bedtime
    val day = if (started) now.toLocalDate() else now.toLocalDate().minusDays(1)
    val start = day.atTime(bedtime)
    val end = day.atTime(wake).let { if (it <= start) it.plusDays(1) else it }
    return day.takeIf { now < end }
}

/**
 * The evening a night belongs to, as users name it: a bedtime before the wake
 * time (00:30, wake 06:00) is still the previous evening's night. [night] is
 * a [nightOf] date. Day pickers for the night use this date.
 */
fun nightEvening(night: LocalDate, bedtime: LocalTime, wake: LocalTime): LocalDate =
    if (bedtime < wake) night.minusDays(1) else night

/**
 * Evening of the night the Today screen calls "tonight": the night running
 * now, else the next one.
 */
fun tonightEvening(now: LocalDateTime, bedtime: LocalTime, wake: LocalTime): LocalDate {
    val night = nightOf(now, bedtime, wake)
        ?: nightOf(nextStart(now, bedtime, bedtime), bedtime, wake)!!
    return nightEvening(night, bedtime, wake)
}

/**
 * Night block may start: inside a night that has not had its block yet, on an
 * evening in [days].
 */
fun nightArmed(
    now: LocalDateTime,
    bedtime: LocalTime,
    wake: LocalTime,
    lastNight: LocalDate?,
    days: Set<DayOfWeek> = ALL_DAYS
): Boolean = nightOf(now, bedtime, wake).let {
    it != null && it != lastNight && nightEvening(it, bedtime, wake).dayOfWeek in days
}

val ALL_DAYS: Set<DayOfWeek> = DayOfWeek.entries.toSet()

/** Days as 7 bits, Monday = bit 0. For SharedPreferences. */
fun Set<DayOfWeek>.toMask(): Int = sumOf { 1 shl (it.value - 1) }

fun daysOf(mask: Int): Set<DayOfWeek> =
    DayOfWeek.entries.filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()

/**
 * One change of the morning plan: from [from] on, the morning block is [on]
 * and runs on [days]. The log of these (oldest first) is what makes off days
 * neutral in the streak: a day is judged by the plan that was in force on it,
 * never by today's settings.
 */
data class PlanRevision(val from: LocalDate, val on: Boolean, val days: Set<DayOfWeek>)

/** Before the first revision (every install before v0.5): on, every day. */
private val EVERY_DAY = PlanRevision(LocalDate.MIN, true, ALL_DAYS)

/** Plan in force on [day]: the last revision dated on or before it. */
fun planOn(day: LocalDate, log: List<PlanRevision>): PlanRevision =
    log.lastOrNull { it.from <= day } ?: EVERY_DAY

/** Does the plan in force on [day] block that morning? */
fun morningActive(day: LocalDate, log: List<PlanRevision>): Boolean =
    planOn(day, log).let { it.on && day.dayOfWeek in it.days }

/**
 * May a plan change still apply today? Only before today's start time and
 * before any block today; otherwise it starts tomorrow, so a change can never
 * turn a missed or exited morning into a day off.
 */
fun todayEditable(now: LocalDateTime, todayStart: LocalTime, blockedToday: Boolean): Boolean =
    !blockedToday && now.toLocalTime() < todayStart

/**
 * [log] with a new plan ([on], [days]) from today if [editable], else from
 * tomorrow. Only the last revision can be replaced, and only while it is not
 * in force yet (dated after [today], or today while still [editable]). A
 * revision that changes nothing is not added. Same input twice = same log.
 * ponytail: a phone clock set back past a revision's date makes that revision
 * look "not in force yet", so it can be replaced; no guard beyond that.
 */
fun revise(
    log: List<PlanRevision>,
    today: LocalDate,
    editable: Boolean,
    on: Boolean,
    days: Set<DayOfWeek>
): List<PlanRevision> {
    val from = if (editable) today else today.plusDays(1)
    val last = log.lastOrNull()
    val pending = last != null && (last.from > today || (last.from == today && editable))
    val kept = if (pending) log.dropLast(1) else log
    // Clock set back: stay after every kept revision, so the log stays in date order.
    val prev = kept.lastOrNull()
    val at = if (prev != null && prev.from >= from) prev.from.plusDays(1) else from
    val inForce = planOn(at, kept)
    return if (inForce.on == on && inForce.days == days) kept else kept + PlanRevision(at, on, days)
}

/** Stored form: "epochDay,on,mask;..." (on = 1 or 0). */
fun formatPlan(log: List<PlanRevision>): String = log.joinToString(";") {
    "${it.from.toEpochDay()},${if (it.on) 1 else 0},${it.days.toMask()}"
}

/** Reverse of [formatPlan]. Throws on a damaged string; the caller falls back to every day. */
fun parsePlan(text: String): List<PlanRevision> = text.split(';').filter { it.isNotEmpty() }.map {
    val (day, on, mask) = it.split(',')
    require(on == "0" || on == "1") { "bad switch: $it" }
    PlanRevision(LocalDate.ofEpochDay(day.toLong()), on == "1", daysOf(mask.toInt()))
}.sortedBy { it.from }

/**
 * Should the morning block run on [day]? A time the user picked for that day
 * always runs; otherwise the plan in force decides.
 */
fun morningDue(day: LocalDate, log: List<PlanRevision>, picked: Boolean): Boolean =
    picked || morningActive(day, log)

/**
 * End of a night block started [now]: one hour, cut short by the user's next
 * alarm clock ([alarm], null = none) and by the next [morning] alarm. Ends a
 * minute before the morning, so the morning alarm never meets a running night
 * block (it would be dropped, and today's morning lost).
 */
fun nightBlockEnd(
    now: LocalDateTime,
    morning: LocalDateTime,
    alarm: LocalDateTime?
): LocalDateTime {
    val hourLater = now.plusMinutes(NIGHT_MINUTES.toLong())
    val alarmAhead = alarm?.takeIf { it > now }
    return listOfNotNull(hourLater, morning.minusMinutes(1), alarmAhead).min()
}
