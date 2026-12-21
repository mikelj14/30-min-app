package dev.thirtymin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenTimeTest {
    private val home = setOf("launcher")

    @Test
    fun countsAppsNotHomeAndStopsAtScreenOff() {
        val ev = listOf(
            Ev(10, "chrome", Kind.FRONT),
            Ev(30, "chrome", Kind.BACK),
            Ev(30, "launcher", Kind.FRONT),
            Ev(50, "maps", Kind.FRONT),
            Ev(70, "", Kind.SCREEN_OFF)
        )
        assertEquals(20 + 20L, foregroundMs(ev, 0, 100, home))
    }

    @Test
    fun clampsToRangeAndKeepsAppOpenBeforeIt() {
        // Chrome opened before the range, still open after it.
        val ev = listOf(Ev(-50, "chrome", Kind.FRONT), Ev(500, "chrome", Kind.BACK))
        assertEquals(100L, foregroundMs(ev, 0, 100, home))
    }

    @Test
    fun overlappingResumeDoesNotDoubleCount() {
        val ev = listOf(
            Ev(0, "a", Kind.FRONT),
            Ev(10, "b", Kind.FRONT),
            Ev(12, "a", Kind.BACK),
            Ev(20, "b", Kind.BACK)
        )
        assertEquals(20L, foregroundMs(ev, 0, 100, home))
    }

    @Test
    fun firstUseAfterWake() {
        val ev = listOf(Ev(5, "", Kind.UNLOCK), Ev(40, "", Kind.UNLOCK))
        assertEquals(40L, firstUse(ev, 10))
        assertNull(firstUse(ev, 50))
        // No lock screen: no unlock event, the first app in front counts.
        assertEquals(
            30L,
            firstUse(listOf(Ev(30, "chrome", Kind.FRONT), Ev(60, "", Kind.UNLOCK)), 10)
        )
    }

    @Test
    fun offPhoneIsTimeWithNoAppInFront() {
        // Woke at 0, Chrome 10..30, block screen (own app, skipped) 40..90.
        val ev = listOf(
            Ev(10, "chrome", Kind.FRONT),
            Ev(30, "chrome", Kind.BACK),
            Ev(40, "dev.thirtymin.app", Kind.FRONT)
        )
        assertEquals(80L, offPhoneMs(ev, 0, 100, home + "dev.thirtymin.app"))
    }
}
