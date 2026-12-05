package dev.thirtymin.app

import dev.thirtymin.app.Outcome.COMPLETED
import dev.thirtymin.app.Outcome.QUIT
import dev.thirtymin.app.Outcome.SYSTEM
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class StreaksTest {
    private val today = LocalDate.of(2026, 11, 19)

    /** Outcomes listed oldest first, ending today. null = no record that day. */
    private fun days(vararg o: Outcome?): Map<LocalDate, Outcome> = o.withIndex()
        .filter { it.value != null }
        .associate { today.minusDays((o.size - 1 - it.index).toLong()) to it.value!! }

    @Test fun noHistoryIsZero() {
        assertEquals(0, currentStreak(emptyMap(), today))
        assertEquals(0, longestStreak(emptyMap()))
    }

    @Test fun completedDaysCount() =
        assertEquals(3, currentStreak(days(COMPLETED, COMPLETED, COMPLETED), today))

    @Test fun todayNotYetDoneKeepsStreak() =
        assertEquals(2, currentStreak(days(COMPLETED, COMPLETED, null), today))

    @Test fun quitTodayBreaks() = assertEquals(
        0,
        currentStreak(days(COMPLETED, COMPLETED, QUIT), today)
    )

    @Test fun missedDayBreaks() = assertEquals(
        1,
        currentStreak(days(COMPLETED, null, COMPLETED), today)
    )

    @Test fun systemDayIsNeutral() =
        assertEquals(2, currentStreak(days(COMPLETED, SYSTEM, COMPLETED), today))

    @Test fun runningBlockTodayIsNeutral() =
        assertEquals(2, currentStreak(days(COMPLETED, COMPLETED, SYSTEM), today))

    @Test fun longestFindsBestRun() = assertEquals(
        3,
        longestStreak(
            days(COMPLETED, COMPLETED, SYSTEM, COMPLETED, QUIT, COMPLETED, null, COMPLETED)
        )
    )

    @Test fun longestSurvivesMissedGapAtEnd() =
        assertEquals(2, longestStreak(days(COMPLETED, COMPLETED, null, null)))

    @Test fun dayMarks() {
        val d = days(COMPLETED, QUIT, SYSTEM, null, null) // 15th..19th, today pending
        fun mark(day: Int) = dayMark(LocalDate.of(2026, 11, day), d, today)
        assertEquals(DayMark.NONE, mark(14)) // before first record: untracked
        assertEquals(DayMark.DONE, mark(15))
        assertEquals(DayMark.MISSED, mark(16)) // quit
        assertEquals(DayMark.NONE, mark(17)) // system: neutral
        assertEquals(DayMark.MISSED, mark(18)) // no record, past
        assertEquals(DayMark.NONE, mark(19)) // today, pending
        assertEquals(DayMark.NONE, mark(20)) // future
    }

    @Test fun noHistoryMarksNothing() =
        assertEquals(DayMark.NONE, dayMark(today.minusDays(1), emptyMap(), today))

    @Test fun monthCountsOnlyTrackedDays() {
        val d = days(COMPLETED, QUIT, SYSTEM, null, COMPLETED) // 15th..19th
        assertEquals(
            MonthStats(done = 2, tracked = 4),
            monthStats(YearMonth.of(2026, 11), d, today)
        )
        assertEquals(MonthStats(0, 0), monthStats(YearMonth.of(2026, 10), d, today))
    }

    @Test fun homeStatsCountOnlyCompleted() {
        fun row(daysAgo: Long, minutes: Int, o: Outcome?) =
            SessionRecord(today.minusDays(daysAgo).toEpochDay(), 0, minutes, null, o)
        val rows = listOf(
            row(4, 30, COMPLETED),
            row(3, 30, QUIT),
            row(2, 45, COMPLETED),
            row(1, 30, null), // process died: neutral, not counted
            row(0, 20, COMPLETED)
        )
        assertEquals(
            HomeStats(streak = 2, longest = 2, mornings = 3, minutes = 95),
            homeStats(rows, today)
        )
    }

    // Weekly freeze. 2026-11-16 is a Monday; today (19th) a Thursday.
    private fun rec(day: Int, o: Outcome?, quits: Int = 0) =
        SessionRecord(LocalDate.of(2026, 11, day).toEpochDay(), 0, 30, null, o, quits)

    @Test fun firstExitInWeekFreezes() {
        val rows = listOf(rec(16, COMPLETED), rec(17, COMPLETED), rec(18, QUIT, 1))
        assertEquals(SYSTEM, rows.outcomeMap()[LocalDate.of(2026, 11, 18)])
        assertEquals(2, currentStreak(rows.outcomeMap(), today))
    }

    @Test fun blockAfterExitStillCounts() {
        val rows = listOf(rec(17, COMPLETED), rec(18, COMPLETED, quits = 1))
        assertEquals(2, currentStreak(rows.outcomeMap(), today))
    }

    @Test fun secondExitInWeekBreaks() {
        val rows = listOf(rec(16, COMPLETED), rec(17, QUIT, 1), rec(18, COMPLETED, quits = 1))
        assertEquals(QUIT, rows.outcomeMap()[LocalDate.of(2026, 11, 18)])
        assertEquals(0, currentStreak(rows.outcomeMap(), today))
    }

    @Test fun twoExitsSameDayBreak() {
        val rows = listOf(rec(17, COMPLETED), rec(18, QUIT, 2))
        assertEquals(0, currentStreak(rows.outcomeMap(), today))
    }

    @Test fun freezeResetsOnMonday() {
        // Exit Sunday the 15th (last week), exit Monday the 16th: both frozen.
        val rows =
            listOf(rec(14, COMPLETED), rec(15, QUIT, 1), rec(16, QUIT, 1), rec(17, COMPLETED))
        assertEquals(2, currentStreak(rows.outcomeMap(), LocalDate.of(2026, 11, 17)))
        assertEquals(0, freezesLeft(rows, today))
        assertEquals(1, freezesLeft(rows, LocalDate.of(2026, 11, 23)))
    }

    @Test fun exitTextMatchesFreezes() {
        assertEquals("", exitText(4, null, night = false).body)
        assertEquals("Use freeze", exitText(4, 1, night = false).end)
        assertEquals(true, exitText(4, 1, night = false).body.contains("streak stays"))
        assertEquals("Lose your 4-morning streak?", exitText(4, 0, night = false).title)
        assertEquals("Lose streak", exitText(4, 0, night = false).end)
        assertEquals("End block", exitText(0, 0, night = false).end)
        assertEquals("End tonight's block?", exitText(4, 0, night = true).title)
    }

    @Test fun frozenDayGetsFrostMarkAndStaysNeutralInMonth() {
        val rows = listOf(rec(16, COMPLETED), rec(17, QUIT, 1), rec(18, COMPLETED))
        val frozen = rows.frozenDays()
        assertEquals(setOf(LocalDate.of(2026, 11, 17)), frozen)
        assertEquals(
            DayMark.FROZEN,
            dayMark(LocalDate.of(2026, 11, 17), rows.outcomeMap(), today, frozen)
        )
        // 2 done, the frozen day neither done nor missed.
        assertEquals(
            MonthStats(2, 2),
            monthStats(YearMonth.of(2026, 11), rows.outcomeMap(), today, frozen)
        )
    }

    @Test fun notFrozenWhenBlockAfterExitFinishedOrFreezeUsedUp() {
        // 17th: exit, then a picked block finished = done. 18th: second exit = broken.
        val rows = listOf(rec(17, COMPLETED, quits = 1), rec(18, QUIT, 1))
        assertEquals(emptySet<LocalDate>(), rows.frozenDays())
    }

    // Days off (v0.5). Same day helper: oldest first, ending today.
    private fun offOn(vararg daysAgo: Long): (LocalDate) -> Boolean =
        { it in daysAgo.map(today::minusDays) }

    @Test fun offDayIsNeutral() =
        assertEquals(2, currentStreak(days(COMPLETED, null, COMPLETED, null), today, offOn(2)))

    @Test fun consecutiveOffDaysAreNeutral() = assertEquals(
        2,
        currentStreak(days(COMPLETED, null, null, null, COMPLETED, null), today, offOn(2, 3, 4))
    )

    @Test fun offDayNextToMissedStillBreaks() =
        assertEquals(1, currentStreak(days(COMPLETED, null, null, COMPLETED), today, offOn(1)))

    @Test fun offTodayDoesNotBreak() =
        assertEquals(1, currentStreak(days(COMPLETED, null), today, offOn(0)))

    @Test fun offDaysBeforeFirstRecordStop() =
        assertEquals(1, currentStreak(days(COMPLETED), today) { true })

    @Test fun longestSkipsOffDays() =
        assertEquals(3, longestStreak(days(COMPLETED, null, COMPLETED, COMPLETED, null), offOn(3)))

    @Test fun offDayMarks() {
        val d = days(COMPLETED, null, QUIT, null)
        val off = offOn(0, 1, 2)
        assertEquals(DayMark.OFF, dayMark(today.minusDays(2), d, today, emptySet(), off))
        assertEquals(DayMark.MISSED, dayMark(today.minusDays(1), d, today, emptySet(), off))
        assertEquals(DayMark.OFF, dayMark(today, d, today, emptySet(), off))
        assertEquals(DayMark.MISSED, dayMark(today.minusDays(3).plusDays(2), d, today))
    }

    @Test fun offDaysNotCountedInMonth() {
        val d = days(COMPLETED, null, COMPLETED)
        val off = offOn(1)
        assertEquals(MonthStats(2, 2), monthStats(YearMonth.from(today), d, today, emptySet(), off))
    }
}
