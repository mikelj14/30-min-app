package dev.thirtymin.app

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionTest {
    private val six = LocalTime.of(6, 0)
    private val schedule = Schedule(six, 30)
    private val day = LocalDate.of(2026, 11, 18)

    private fun at(h: Int, m: Int = 0) = day.atTime(h, m)

    private fun phaseAt(
        now: LocalDateTime,
        lastStart: LocalDate? = null,
        activeUntil: Long? = null,
        nowElapsed: Long = 1_000
    ) = phase(now, nowElapsed, schedule, lastStart, activeUntil)

    @Test fun beforeWakeTimeIsIdle() = assertEquals(Phase.IDLE, phaseAt(at(5, 59)))

    @Test fun wakeTimeIsArmed() = assertEquals(Phase.ARMED, phaseAt(at(6)))

    @Test fun lateUnlockSameDayIsStillArmed() = assertEquals(Phase.ARMED, phaseAt(at(23, 59)))

    @Test fun blockedTodayIsDone() = assertEquals(Phase.DONE, phaseAt(at(7), lastStart = day))

    @Test fun yesterdaysBlockDoesNotCount() =
        assertEquals(Phase.ARMED, phaseAt(at(7), lastStart = day.minusDays(1)))

    @Test fun runningBlockIsActive() =
        assertEquals(Phase.ACTIVE, phaseAt(at(7), lastStart = day, activeUntil = 2_000))

    @Test fun expiredBlockIsNotActive() =
        assertEquals(Phase.DONE, phaseAt(at(7), lastStart = day, activeUntil = 1_000))

    @Test fun armedAndInUseBlocks() = assertEquals(
        ArmAction.BLOCK,
        armAction(Phase.ARMED, interactive = true, keyguardLocked = false)
    )

    @Test fun armedButScreenOffOrLockedWaits() {
        assertEquals(
            ArmAction.WAIT,
            armAction(Phase.ARMED, interactive = false, keyguardLocked = true)
        )
        assertEquals(
            ArmAction.WAIT,
            armAction(Phase.ARMED, interactive = true, keyguardLocked = true)
        )
        // Screen off but keyguard not yet engaged (lock delay): not "in use".
        assertEquals(
            ArmAction.WAIT,
            armAction(Phase.ARMED, interactive = false, keyguardLocked = false)
        )
    }

    @Test fun notArmedStopsEvenWhenInUse() = Phase.entries.filter { it != Phase.ARMED }.forEach {
        assertEquals(ArmAction.STOP, armAction(it, interactive = true, keyguardLocked = false))
    }

    @Test fun lateAlarmStillBlocks() {
        val p = phaseAt(at(9, 30)) // alarm delivered late (Doze): the day is still open
        assertEquals(ArmAction.BLOCK, armAction(p, interactive = true, keyguardLocked = false))
    }

    @Test fun nextAlarmUsesCalendarNotPlus24hAcrossDst() {
        // Europe/London springs forward 2026-03-29 01:00 -> 02:00: that day is 23h long.
        val london = ZoneId.of("Europe/London")
        val now = LocalDate.of(2026, 3, 28).atTime(6, 0).atZone(london)
        val next = nextAlarmAt(now, six, six)
        assertEquals(LocalDate.of(2026, 3, 29).atTime(6, 0), next.toLocalDateTime())
        assertEquals(Duration.ofHours(23), Duration.between(now, next))
    }

    @Test fun nextAlarmTodayWhenBeforeStart() = assertEquals(
        at(6),
        nextStart(at(5), six, six)
    )

    @Test fun nextAlarmTomorrowWhenAtOrPastStart() {
        assertEquals(at(6).plusDays(1), nextStart(at(6), six, six))
        assertEquals(at(6).plusDays(1), nextStart(at(23), six, six))
    }

    @Test fun nextAlarmUsesTimePickedForToday() {
        // Picked 09:00 today: alarm at 09:00, then back to the daily 06:00.
        val nine = LocalTime.of(9, 0)
        assertEquals(at(9), nextStart(at(7), nine, six))
        assertEquals(at(6).plusDays(1), nextStart(at(9), nine, six))
    }

    @Test fun pickTodayBeforeBlockOrAfterExitOnly() {
        assertEquals(true, canPickToday(day, lastStart = null, quitDay = null, running = false))
        assertEquals(true, canPickToday(day, day.minusDays(1), quitDay = null, running = false))
        // Exited today: may try again.
        assertEquals(true, canPickToday(day, lastStart = day, quitDay = day, running = false))
        // Finished today, or still running: no.
        assertEquals(false, canPickToday(day, lastStart = day, quitDay = null, running = false))
        assertEquals(false, canPickToday(day, lastStart = day, quitDay = day, running = true))
        // An exit on an earlier day does not reopen today.
        assertEquals(false, canPickToday(day, day, day.minusDays(1), running = false))
    }

    @Test fun userBlockLimits() {
        val s = LocalTime.of(6, 0)
        assertEquals(5, userSchedule(s, 5).minutes)
        assertEquals(120, userSchedule(s, 120).minutes)
        for (bad in listOf(0, 4, 121)) {
            val err = runCatching { userSchedule(s, bad) }.exceptionOrNull()
            assertEquals("minutes=$bad", "block must be 5-120 minutes", err?.message)
        }
    }

    private val dialer = setOf("com.dialer")
    private val allowed = setOf("com.spotify", "com.maps")
    private val phone = { usage: Usage, now: Long ->
        passReturns(PassMode.PHONE, false, usage, dialer, now, 30_000)
    }
    private val app = { usage: Usage, now: Long ->
        passReturns(PassMode.APP, false, usage, allowed, now, 10_000)
    }
    private fun front(pkg: String?) = Usage.Front(pkg)

    @Test fun passStaysHiddenDuringCall() {
        for (mode in PassMode.entries) {
            for (u in listOf(front("com.launcher"), Usage.Unavailable)) {
                assertEquals(false, passReturns(mode, true, u, allowed, 99_000, 30_000))
            }
        }
    }

    @Test fun passReturnsWhenUserLeavesDialer() = assertEquals(
        true,
        phone(front("com.launcher"), 1_000)
    )

    @Test fun passWaitsInDialerUntilTimeUp() {
        assertEquals(false, phone(front("com.dialer"), 29_999))
        assertEquals(true, phone(front("com.dialer"), 30_000))
    }

    @Test fun phonePassWithoutUsageAccessIsTimed() {
        for (u in listOf(Usage.Unavailable, front(null))) {
            assertEquals(false, phone(u, 1_000))
            assertEquals(true, phone(u, 30_000))
        }
    }

    @Test fun appPassWaitsForLaunchThenTimesOut() {
        assertEquals(false, app(front(null), 9_999))
        assertEquals(true, app(front(null), 10_000))
    }

    @Test fun appPassStaysWhileAllowedAppInFront() {
        assertEquals(false, app(front("com.spotify"), 10_000))
        assertEquals(false, app(front("com.maps"), 3_600_000)) // switched to another allowed app
    }

    @Test fun appPassReturnsWhenUserLeaves() {
        assertEquals(true, app(front("com.launcher"), 2_000))
        assertEquals(true, app(front("com.dialer"), 2_000))
    }

    @Test fun appPassReturnsWhenUsageAccessLost() = assertEquals(
        true,
        app(Usage.Unavailable, 1_000)
    )

    @Test fun alarmLostOnlyAfterForceStop() {
        assertEquals(true, alarmLost(true, setBoot = 61, boot = 61, pending = false))
        assertEquals(false, alarmLost(true, setBoot = 61, boot = 61, pending = true))
        assertEquals(false, alarmLost(true, setBoot = 61, boot = 62, pending = false)) // reboot
        // First run, then no permission:
        assertEquals(false, alarmLost(true, setBoot = null, boot = 61, pending = false))
        assertEquals(false, alarmLost(false, setBoot = 61, boot = 61, pending = false))
    }

    @Test fun setupDayAfterWakeTimeSkipsAutomaticBlock() {
        // Set up at 14:00, wake time 06:00: no automatic block that day (reboot at 18:00 too).
        assertEquals(true, setupDaySkip(at(18), setupAt = at(14), start = six))
        // Next day: normal.
        assertEquals(false, setupDaySkip(at(7).plusDays(1), setupAt = at(14), start = six))
    }

    @Test fun setupBeforeWakeTimeBlocksToday() =
        assertEquals(false, setupDaySkip(at(6), setupAt = at(5, 30), start = six))

    @Test fun setupDayLaterPickedTimeStillBlocks() =
        // Set up 14:00, picked 15:00 for today: the 15:00 alarm may block.
        assertEquals(false, setupDaySkip(at(15), setupAt = at(14), start = LocalTime.of(15, 0)))

    @Test fun existingUsersNeverSkip() =
        assertEquals(false, setupDaySkip(at(18), setupAt = null, start = six))

    private val eleven = LocalTime.of(23, 0)

    @Test fun nightRunsFromBedtimeToWake() {
        assertEquals(null, nightOf(at(22, 59), eleven, six))
        assertEquals(day, nightOf(at(23), eleven, six))
        assertEquals(day, nightOf(day.plusDays(1).atTime(5, 59), eleven, six))
        assertEquals(null, nightOf(day.plusDays(1).atTime(6, 0), eleven, six))
    }

    @Test fun bedtimeAfterMidnightIsSameDayNight() {
        val half = LocalTime.of(0, 30)
        assertEquals(day, nightOf(at(0, 30), half, six))
        assertEquals(null, nightOf(at(23), half, six))
    }

    @Test fun nightBlocksOncePerNight() {
        assertEquals(true, nightArmed(at(23, 30), eleven, six, day.minusDays(1)))
        assertEquals(false, nightArmed(day.plusDays(1).atTime(2, 0), eleven, six, day))
    }

    @Test fun nightBlockIsAnHourUnlessCutShort() {
        val morning = day.plusDays(1).atTime(6, 0)
        assertEquals(day.plusDays(1).atTime(0, 0), nightBlockEnd(at(23), morning, null))
        assertEquals(at(23, 20), nightBlockEnd(at(23), morning, at(23, 20)))
        assertEquals(day.plusDays(1).atTime(0, 0), nightBlockEnd(at(23), morning, at(22)))
        val early = day.plusDays(1).atTime(5, 30)
        assertEquals(day.plusDays(1).atTime(5, 59), nightBlockEnd(early, morning, null))
    }
}
