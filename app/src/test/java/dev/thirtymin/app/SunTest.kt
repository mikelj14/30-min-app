package dev.thirtymin.app

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SunTest {
    private fun near(expected: String, actual: LocalTime) = assertTrue(
        "expected ~$expected, got $actual",
        Duration.between(LocalTime.parse(expected), actual).abs().toMinutes() <= 3
    )

    @Test
    fun jerusalemWinter() {
        // Published times for 2026-12-03: sunrise 06:20, sunset 16:36.
        val (rise, set) = sunTimes(
            LocalDate.of(2026, 12, 3),
            31.78,
            35.22,
            ZoneId.of("Asia/Jerusalem")
        )!!
        near("06:20", rise)
        near("16:36", set)
    }

    @Test
    fun londonSummer() {
        // Solstice, summer time: sunrise 04:43, sunset 21:21.
        val (rise, set) = sunTimes(
            LocalDate.of(2026, 6, 21),
            51.51,
            -0.13,
            ZoneId.of("Europe/London")
        )!!
        near("04:43", rise)
        near("21:21", set)
    }

    @Test
    fun polarNightHasNoSunset() {
        assertNull(
            sunTimes(LocalDate.of(2026, 12, 21), 78.2, 15.6, ZoneId.of("Arctic/Longyearbyen"))
        )
    }

    @Test
    fun nightBeforeSunriseAndAfterSunset() {
        val z = ZoneId.of("Asia/Jerusalem")
        fun at(t: String) = nightBySun(LocalDateTime.parse("2026-12-03T$t"), 31.78, 35.22, z)
        assertEquals(true, at("05:00"))
        assertEquals(false, at("12:00"))
        assertEquals(true, at("17:30"))
    }
}
