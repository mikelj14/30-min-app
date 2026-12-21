package dev.thirtymin.app

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// Screen time from Android's usage events (needs usage access). Read on the
// phone only, nothing is stored.

/** One usage event, reduced to what screen time needs. */
data class Ev(val at: Long, val pkg: String, val kind: Kind)

enum class Kind { FRONT, BACK, SCREEN_OFF, UNLOCK }

/**
 * Ms some app other than [skip] was in front between [from] and [to].
 * [events] oldest first; ones outside the range only set who is in front
 * (their times are clamped). Screen off ends the app in front.
 */
fun foregroundMs(events: List<Ev>, from: Long, to: Long, skip: Set<String>): Long {
    var cur: String? = null
    var since = from
    var total = 0L
    for (e in events) {
        val t = e.at.coerceIn(from, to)
        when (e.kind) {
            Kind.FRONT -> {
                if (cur != null) total += t - since
                cur = e.pkg.takeUnless { it in skip }
                since = t
            }

            Kind.BACK -> if (e.pkg == cur) {
                total += t - since
                cur = null
            }

            Kind.SCREEN_OFF -> {
                if (cur != null) total += t - since
                cur = null
            }

            Kind.UNLOCK -> Unit
        }
    }
    if (cur != null) total += to - since
    return total
}

/** First unlock, or first app in front (phone without a lock screen), at or after [after]. */
fun firstUse(events: List<Ev>, after: Long): Long? =
    events.firstOrNull { (it.kind == Kind.UNLOCK || it.kind == Kind.FRONT) && it.at >= after }?.at

/** Ms between [woke] and [now] with no app in front: phone down, locked, or on the block screen. */
fun offPhoneMs(events: List<Ev>, woke: Long, now: Long, skip: Set<String>): Long =
    now - woke - foregroundMs(events, woke, now, skip)

/** Minutes: screen time since midnight; [woke] (ms) and time off the phone since, null before waking. */
data class ScreenTime(val today: Int, val woke: Long?, val off: Int?)

/**
 * Today's screen time. Woke = today's block start, else the first use after
 * the wake time.
 * Null without usage access or on a failed read. Slow: IO.
 */
fun screenTime(context: Context, rows: List<SessionRecord>, wake: LocalTime): ScreenTime? = try {
    if (!hasUsageAccess(context)) {
        null
    } else {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val skip = skipPackages(context)
        val midnight = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val events = events(context, midnight - LOOKBACK_MS, now)
        val woke = (
            rows.firstOrNull { it.day == today.toEpochDay() }?.startedAt
                ?: firstUse(events, today.atTime(wake).atZone(zone).toInstant().toEpochMilli())
            )?.takeIf { it <= now } // clock set back since then: no answer, not a negative one
        ScreenTime(
            (foregroundMs(events, midnight, now, skip) / MINUTE_MS).toInt(),
            woke,
            woke?.let { (offPhoneMs(events, it, now, skip) / MINUTE_MS).toInt() }
        )
    }
} catch (e: RuntimeException) {
    Log.w("ScreenTime", "screen time read failed", e)
    null
}

/** Not screen time: 30 Min itself (the block screen) and the home screen. */
private fun skipPackages(context: Context): Set<String> {
    val home = context.packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        PackageManager.MATCH_DEFAULT_ONLY
    )?.activityInfo?.packageName
    return setOfNotNull(context.packageName, home)
}

private fun events(context: Context, from: Long, to: Long): List<Ev> {
    val q = context.getSystemService(UsageStatsManager::class.java).queryEvents(from, to)
    val e = UsageEvents.Event()
    val out = ArrayList<Ev>()
    while (q.hasNextEvent()) {
        q.getNextEvent(e)
        val kind = when (e.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED -> Kind.FRONT
            UsageEvents.Event.ACTIVITY_PAUSED -> Kind.BACK
            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> Kind.SCREEN_OFF
            UsageEvents.Event.KEYGUARD_HIDDEN -> Kind.UNLOCK
            else -> null
        } ?: continue
        out += Ev(e.timeStamp, e.packageName, kind)
    }
    return out
}

// ponytail: an app already in front over an hour before the range is missed; widen if numbers run low.
private const val LOOKBACK_MS = 60 * 60 * 1000L
private const val MINUTE_MS = 60_000L
