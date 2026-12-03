package dev.thirtymin.app

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Sunrise and sunset on [date] at [lat], [lon] (degrees), as local times in [zone].
 * Sunrise equation (NOAA style), good to a minute or two: plenty for a theme switch.
 * Null when the sun does not rise or set that day (polar day or night).
 */
fun sunTimes(date: LocalDate, lat: Double, lon: Double, zone: ZoneId): Pair<LocalTime, LocalTime>? {
    val n = date.toEpochDay() + 2440588.0 - 2451545.0 // days since J2000, at noon
    val mean = n - lon / 360
    val m = (357.5291 + 0.98560028 * mean).mod(360.0)
    val mr = Math.toRadians(m)
    val center = 1.9148 * sin(mr) + 0.02 * sin(2 * mr) + 0.0003 * sin(3 * mr)
    val lambda = Math.toRadians((m + center + 180 + 102.9372).mod(360.0))
    val transit = 2451545.0 + mean + 0.0053 * sin(mr) - 0.0069 * sin(2 * lambda)
    val sinDec = sin(lambda) * sin(Math.toRadians(23.4397))
    val cosDec = cos(asin(sinDec))
    val latR = Math.toRadians(lat)
    val cosW = (sin(Math.toRadians(-0.833)) - sin(latR) * sinDec) / (cos(latR) * cosDec)
    if (cosW !in -1.0..1.0) return null
    val half = Math.toDegrees(acos(cosW)) / 360
    fun at(julian: Double) = Instant.ofEpochMilli(((julian - 2440587.5) * 86_400_000).roundToLong())
        .atZone(zone).toLocalTime()
    return at(transit - half) to at(transit + half)
}

/** Night look by the sun: before sunrise or after sunset. Null = no sunrise/sunset today. */
fun nightBySun(now: LocalDateTime, lat: Double, lon: Double, zone: ZoneId): Boolean? {
    val (rise, set) = sunTimes(now.toLocalDate(), lat, lon, zone) ?: return null
    val t = now.toLocalTime()
    return t < rise || t >= set
}
