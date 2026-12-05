package dev.thirtymin.app

import java.time.LocalDate
import java.time.YearMonth

// Pure streak logic, like Session.kt: plain JVM, no Android imports (SessionRecord is a
// plain data class; its Room annotations do nothing outside Room).

/**
 * How a day's block ended.
 * COMPLETED: timer ran out. QUIT: user's own choice (emergency exit, overlay
 * revoke). SYSTEM: nothing was written, so the process died (reboot,
 * force-stop, Samsung kill): not the user's fault.
 * Room stores these by name: never rename or remove one (old rows would fail
 * to load). Add new ones only with a schema version bump.
 */
enum class Outcome { COMPLETED, QUIT, SYSTEM }

/**
 * Streak counting rules (user decisions, phase 5.5):
 * COMPLETED adds one; SYSTEM is neutral (skipped, never breaks);
 * QUIT or a day with no record breaks it, unless the morning plan had that
 * day [off] (v0.5): then it is neutral too. A record always wins over the plan.
 * Emergency exits get a weekly freeze first: see [outcomeMap].
 */
private fun step(outcome: Outcome?, off: Boolean): Int? = when (outcome) {
    Outcome.COMPLETED -> 1
    Outcome.SYSTEM -> 0
    Outcome.QUIT -> null
    null -> if (off) 0 else null
}

/**
 * Streak ending today. Today with no record yet does not break it (the
 * morning may still come), so the streak runs through yesterday until then.
 * A running block has no outcome yet and reads as SYSTEM: neutral, same effect.
 */
// ponytail: "today pending" lasts all day, also after the wake time; a
// missed today shows as broken only tomorrow. Pass the schedule if that matters.
fun currentStreak(
    days: Map<LocalDate, Outcome>,
    today: LocalDate,
    off: (LocalDate) -> Boolean = { false }
): Int {
    var day = if (today in days) today else today.minusDays(1)
    var streak = 0
    // Days before the first record have no plan worth walking: stop there.
    val first = days.keys.minOrNull() ?: return 0
    while (day >= first) {
        streak += step(days[day], off(day)) ?: return streak
        day = day.minusDays(1)
    }
    return streak
}

/** Longest run ever, same rules as [currentStreak]. */
fun longestStreak(days: Map<LocalDate, Outcome>, off: (LocalDate) -> Boolean = { false }): Int {
    val first = days.keys.minOrNull() ?: return 0
    val last = days.keys.max()
    var best = 0
    var run = 0
    var day = first
    while (day <= last) {
        val s = step(days[day], off(day))
        run = if (s == null) 0 else run + s
        best = maxOf(best, run)
        day = day.plusDays(1)
    }
    return best
}

/**
 * How the History calendar draws a day. FROZEN = an exit the weekly freeze
 * covered. OFF = no block planned that day. NONE = no shape (neutral,
 * pending, untracked or future).
 */
enum class DayMark { DONE, MISSED, FROZEN, OFF, NONE }

/**
 * Same rules as the streak: SYSTEM is neutral, QUIT or a past day without a
 * record is missed. Days before the first record are not tracked, so a new
 * user does not see weeks of misses.
 */
fun dayMark(
    date: LocalDate,
    days: Map<LocalDate, Outcome>,
    today: LocalDate,
    frozen: Set<LocalDate> = emptySet(),
    off: (LocalDate) -> Boolean = { false }
): DayMark {
    val first = days.keys.minOrNull() ?: return DayMark.NONE
    if (date < first || date > today) return DayMark.NONE
    if (date in frozen) return DayMark.FROZEN
    return when (days[date]) {
        Outcome.COMPLETED -> DayMark.DONE

        Outcome.SYSTEM -> DayMark.NONE

        Outcome.QUIT -> DayMark.MISSED

        null -> when {
            off(date) -> DayMark.OFF
            date == today -> DayMark.NONE
            else -> DayMark.MISSED
        }
    }
}

/** "[done] of [tracked] mornings this month"; tracked = done + missed (frozen days are neutral). */
data class MonthStats(val done: Int, val tracked: Int)

fun monthStats(
    month: YearMonth,
    days: Map<LocalDate, Outcome>,
    today: LocalDate,
    frozen: Set<LocalDate> = emptySet(),
    off: (LocalDate) -> Boolean = { false }
): MonthStats {
    val marks =
        (1..month.lengthOfMonth()).map { dayMark(month.atDay(it), days, today, frozen, off) }
    val done = marks.count { it == DayMark.DONE }
    return MonthStats(done, done + marks.count { it == DayMark.MISSED })
}

/** Emergency exits per week (Monday to Sunday) that freeze the streak instead of breaking it. */
const val FREEZES_PER_WEEK = 1

/** Monday of [day]'s week. */
fun weekStart(day: LocalDate): LocalDate = day.minusDays(day.dayOfWeek.value - 1L)

/**
 * day -> outcome as the streak counts it. A row without an outcome is SYSTEM
 * (running, or the process died). Exits ([SessionRecord.quits]) are counted
 * per week in day order: while within [FREEZES_PER_WEEK] the day is frozen
 * (SYSTEM, neutral), or COMPLETED if a block picked after the exit finished.
 * The exit past the weekly freeze breaks the streak (QUIT), even if a later
 * block that day finished.
 */
fun List<SessionRecord>.outcomeMap(): Map<LocalDate, Outcome> {
    val used = mutableMapOf<LocalDate, Int>()
    return sortedBy { it.day }.associate { r ->
        val date = LocalDate.ofEpochDay(r.day)
        val outcome = r.outcome ?: Outcome.SYSTEM
        if (r.quits == 0) return@associate date to outcome
        val total = used.merge(weekStart(date), r.quits, Int::plus)!!
        date to when {
            total > FREEZES_PER_WEEK -> Outcome.QUIT
            outcome == Outcome.COMPLETED -> Outcome.COMPLETED
            else -> Outcome.SYSTEM // frozen
        }
    }
}

/**
 * Days an exit was covered by the weekly freeze and no later block finished:
 * the streak skipped them (a finished block after the exit shows as done).
 */
fun List<SessionRecord>.frozenDays(): Set<LocalDate> {
    val outcomes = outcomeMap()
    return filter { it.quits > 0 }
        .map { LocalDate.ofEpochDay(it.day) }
        .filter { outcomes[it] == Outcome.SYSTEM }
        .toSet()
}

/** Freezes still free in [today]'s week; 0 = the next exit breaks the streak. */
fun freezesLeft(records: List<SessionRecord>, today: LocalDate): Int {
    val week = weekStart(today)
    val used = records.filter { weekStart(LocalDate.ofEpochDay(it.day)) == week }.sumOf { it.quits }
    return (FREEZES_PER_WEEK - used).coerceAtLeast(0)
}

/** Home screen (design 1a) numbers. [minutes] = planned minutes of completed mornings. */
data class HomeStats(val streak: Int, val longest: Int, val mornings: Int, val minutes: Int)

fun homeStats(
    records: List<SessionRecord>,
    today: LocalDate,
    off: (LocalDate) -> Boolean = { false }
): HomeStats {
    val days = records.outcomeMap()
    val done = records.filter { it.outcome == Outcome.COMPLETED }
    return HomeStats(
        currentStreak(days, today, off),
        longestStreak(days, off),
        done.size,
        done.sumOf {
            it.plannedMinutes
        }
    )
}
