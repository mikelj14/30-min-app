package dev.thirtymin.app

import dev.thirtymin.app.Outcome.COMPLETED
import dev.thirtymin.app.Outcome.QUIT
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.SATURDAY
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Morning plan log (days off, morning switch) and the logical night. */
class PlanTest {
    private val fri = LocalDate.of(2026, 12, 4) // a Friday
    private val six = LocalTime.of(6, 0)
    private val noFriSat = ALL_DAYS - FRIDAY - SATURDAY

    private fun rev(
        from: LocalDate,
        on: Boolean = true,
        days: Set<java.time.DayOfWeek> = ALL_DAYS
    ) = PlanRevision(from, on, days)

    // --- plan in force ---

    @Test fun beforeFirstRevisionEveryDayIsOn() {
        assertEquals(true, morningActive(fri, emptyList()))
        val log = listOf(rev(fri.plusDays(7), days = noFriSat))
        assertEquals(true, morningActive(fri, log))
        assertEquals(false, morningActive(fri.plusDays(7), log))
    }

    @Test fun switchOffMeansNoDayIsActive() {
        val log = listOf(rev(fri, on = false))
        assertEquals(false, morningActive(fri.plusDays(3), log))
    }

    @Test fun pickedTimeRunsOnOffDay() {
        val log = listOf(rev(fri, days = noFriSat))
        assertEquals(false, morningDue(fri, log, picked = false))
        assertEquals(true, morningDue(fri, log, picked = true))
    }

    // --- effective date ---

    @Test fun changeBeforeStartAppliesToday() =
        assertEquals(true, todayEditable(fri.atTime(5, 0), six, blockedToday = false))

    @Test fun changeAtOrAfterStartWaitsForTomorrow() {
        assertEquals(false, todayEditable(fri.atTime(6, 0), six, blockedToday = false))
        assertEquals(false, todayEditable(fri.atTime(10, 0), six, blockedToday = false))
    }

    @Test fun changeAfterTodaysBlockWaitsEvenBeforeStart() =
        // Picked an early block (04:30) today, done; 05:00 is before the 06:00 start.
        assertEquals(false, todayEditable(fri.atTime(5, 0), six, blockedToday = true))

    @Test fun pickedLaterStartKeepsTodayEditable() =
        assertEquals(true, todayEditable(fri.atTime(7, 0), LocalTime.of(9, 0), false))

    // --- revise ---

    @Test fun firstChangeAddsOneRevision() {
        assertEquals(
            listOf(rev(fri, days = noFriSat)),
            revise(emptyList(), fri, true, true, noFriSat)
        )
        assertEquals(
            listOf(rev(fri.plusDays(1), days = noFriSat)),
            revise(emptyList(), fri, false, true, noFriSat)
        )
    }

    @Test fun sameChangeTwiceIsIdempotent() {
        val once = revise(emptyList(), fri, false, true, noFriSat)
        assertEquals(once, revise(once, fri, false, true, noFriSat))
    }

    @Test fun changeThatChangesNothingIsNotAdded() =
        assertEquals(emptyList<PlanRevision>(), revise(emptyList(), fri, false, true, ALL_DAYS))

    @Test fun sameDayEditsLastWins() {
        val a = revise(emptyList(), fri, false, true, noFriSat)
        val b = revise(a, fri, false, false, noFriSat)
        assertEquals(listOf(rev(fri.plusDays(1), on = false, days = noFriSat)), b)
    }

    @Test fun undoingAPendingChangeLeavesNoRevision() {
        val a = revise(emptyList(), fri, false, false, ALL_DAYS)
        assertEquals(emptyList<PlanRevision>(), revise(a, fri, false, true, ALL_DAYS))
    }

    @Test fun revisionInForceIsNeverReplaced() {
        // Off since Monday; on Friday after the start, back on: added for Saturday.
        val log = listOf(rev(fri.minusDays(4), on = false))
        val after = revise(log, fri, false, true, ALL_DAYS)
        assertEquals(listOf(log[0], rev(fri.plusDays(1))), after)
    }

    @Test fun todaysRevisionReplacedOnlyWhileTodayEditable() {
        val log = listOf(rev(fri, days = noFriSat))
        // Still before the start, no block: today's revision may change.
        assertEquals(listOf(rev(fri, on = false)), revise(log, fri, true, false, ALL_DAYS))
        // After the start: today's revision stays, the change waits.
        assertEquals(
            listOf(log[0], rev(fri.plusDays(1), on = false)),
            revise(log, fri, false, false, ALL_DAYS)
        )
    }

    @Test fun atMostOneRevisionIsReplaced() {
        val log =
            listOf(
                rev(fri.minusDays(10), on = false),
                rev(fri.minusDays(3)),
                rev(fri.plusDays(1), days = noFriSat)
            )
        val after = revise(log, fri, false, false, ALL_DAYS)
        assertEquals(log.take(2) + rev(fri.plusDays(1), on = false), after)
    }

    @Test fun clockSetBackKeepsPastRevisionsAndOrder() {
        // Revision dated Friday was in force; the clock now says Thursday, after the start.
        val log = listOf(rev(fri.minusDays(7), on = false), rev(fri, days = noFriSat))
        val thu = fri.minusDays(1)
        val after = revise(log, thu, false, true, ALL_DAYS)
        // Friday's revision looks "not in force yet" (documented limit) and is replaced,
        // but nothing older goes, and the log stays in date order.
        assertEquals(listOf(log[0], rev(fri)), after)
        assertEquals(after, after.sortedBy { it.from })
    }

    @Test fun clockSetBackBehindTwoRevisionsStaysSorted() {
        val log = listOf(rev(fri, on = false), rev(fri.plusDays(2), days = noFriSat))
        val after = revise(log, fri.minusDays(3), true, true, setOf(FRIDAY))
        assertEquals(log.take(1) + rev(fri.plusDays(1), days = setOf(FRIDAY)), after)
    }

    // --- streak with the plan ---

    private fun off(log: List<PlanRevision>): (LocalDate) -> Boolean = { !morningActive(it, log) }

    @Test fun vacationWeekStaysNeutralAfterSwitchingBackOn() {
        val start = fri.minusDays(14)
        val days = mutableMapOf<LocalDate, Outcome>()
        (0L..6L).forEach { days[start.plusDays(it)] = COMPLETED } // 7 done
        var log = revise(emptyList(), start.plusDays(6), false, false, ALL_DAYS) // off from day 7
        log = revise(log, start.plusDays(12), false, true, ALL_DAYS) // on again from day 13
        days[start.plusDays(13)] = COMPLETED
        days[start.plusDays(14)] = COMPLETED // today = fri
        assertEquals(9, currentStreak(days, fri, off(log)))
        assertEquals(DayMark.OFF, dayMark(start.plusDays(9), days, fri, emptySet(), off(log)))
    }

    @Test fun laterDayChangeDoesNotRewritePast() {
        // A Friday missed under the old plan stays missed after Fridays go off.
        val missedFri = fri.minusDays(7)
        val days = mapOf(missedFri.minusDays(1) to COMPLETED, missedFri.plusDays(1) to COMPLETED)
        val log = revise(emptyList(), fri, false, true, noFriSat)
        assertEquals(DayMark.MISSED, dayMark(missedFri, days, fri, emptySet(), off(log)))
    }

    @Test fun recordOnOffDayStillCounts() {
        val log = listOf(rev(fri.minusDays(30), days = noFriSat))
        val days = mapOf(fri.minusDays(1) to COMPLETED, fri to COMPLETED)
        assertEquals(2, currentStreak(days, fri, off(log)))
        assertEquals(0, currentStreak(mapOf(fri to QUIT), fri, off(log)))
    }

    // --- logical night ---

    private val half = LocalTime.of(0, 30)
    private val eleven = LocalTime.of(23, 0)

    @Test fun afterMidnightBedtimeBelongsToPreviousEvening() {
        val sat = fri.plusDays(1)
        assertEquals(fri, nightEvening(nightOf(sat.atTime(0, 45), half, six)!!, half, six))
        assertEquals(fri, nightEvening(nightOf(fri.atTime(23, 30), eleven, six)!!, eleven, six))
    }

    @Test fun fridayOffSkipsBothBedtimes() {
        val sat = fri.plusDays(1)
        assertEquals(false, nightArmed(fri.atTime(23, 30), eleven, six, null, noFriSat + SATURDAY))
        assertEquals(false, nightArmed(sat.atTime(0, 45), half, six, null, noFriSat + SATURDAY))
        // Saturday evening still blocks.
        assertEquals(true, nightArmed(sat.atTime(23, 30), eleven, six, null, noFriSat + SATURDAY))
        assertEquals(
            true,
            nightArmed(
                sat.plusDays(1).atTime(0, 45),
                half,
                six,
                null,
                noFriSat + SATURDAY
            )
        )
    }

    @Test fun reminderBeforeMidnightBedtimeIsSameEvening() {
        // Reminder at 00:15 Saturday for a 00:30 bedtime: Friday's night.
        val night = nightOf(fri.plusDays(1).atTime(0, 15).plusMinutes(15), half, six)!!
        assertEquals(FRIDAY, nightEvening(night, half, six).dayOfWeek)
        // Reminder at 23:45 Friday for 00:00: also Friday's night.
        val midnight = LocalTime.MIDNIGHT
        val n2 = nightOf(fri.atTime(23, 45).plusMinutes(15), midnight, six)!!
        assertEquals(fri, nightEvening(n2, midnight, six))
    }

    @Test fun tonightCardNamesTheEvening() {
        assertEquals(fri, tonightEvening(fri.atTime(10, 0), half, six))
        assertEquals(fri, tonightEvening(fri.plusDays(1).atTime(2, 0), half, six))
        assertEquals(fri, tonightEvening(fri.atTime(10, 0), eleven, six))
        assertEquals(fri, tonightEvening(fri.plusDays(1).atTime(2, 0), eleven, six))
    }

    @Test fun bedtimeAfterWakeUnchanged() {
        val seven = LocalTime.of(7, 0)
        assertEquals(fri, nightEvening(fri, eleven, seven))
    }

    @Test fun storedPlanRoundTrips() {
        val log = listOf(rev(fri, on = false), rev(fri.plusDays(3), days = noFriSat))
        assertEquals(log, parsePlan(formatPlan(log)))
        assertEquals(emptyList<PlanRevision>(), parsePlan(""))
    }

    @Test(expected = Exception::class)
    fun damagedPlanThrows() {
        parsePlan("20000,1")
    }

    @Test fun daysMaskRoundTrips() {
        assertEquals(noFriSat, daysOf(noFriSat.toMask()))
        assertEquals(127, ALL_DAYS.toMask())
    }
}
