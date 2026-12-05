package dev.thirtymin.app

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDateTime
import java.time.ZoneId

// "Morning" (day slot of Auto): the original 30 Min palette (amber + green, warm greys)
// turned light. Amber = actions (at most once or twice per screen), green = success only.
// Text shades of amber and green are darkened to pass 4.5:1 on the cream ground.
private val Morning =
    lightColorScheme(
        primary = Color(0xFF9A5F0E),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFF6E1BF),
        onPrimaryContainer = Color(0xFF3D2A08),
        secondary = Color(0xFF6B5E4C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFEFE6D8),
        onSecondaryContainer = Color(0xFF2B2116),
        tertiary = Color(0xFF4A7746),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFD6E8D2),
        onTertiaryContainer = Color(0xFF1F3A1C),
        error = Color(0xFFB3261E),
        background = Color(0xFFFBF6EE),
        onBackground = Color(0xFF2B2116),
        surface = Color(0xFFFBF6EE),
        onSurface = Color(0xFF2B2116),
        surfaceVariant = Color(0xFFEDE3D3),
        onSurfaceVariant = Color(0xFF6B5E4C),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF7F0E5),
        surfaceContainer = Color(0xFFF3EBDD),
        surfaceContainerHigh = Color(0xFFEDE3D3),
        surfaceContainerHighest = Color(0xFFE6DAC7),
        outline = Color(0xFF8A7E6C),
        outlineVariant = Color(0xFFE0D5C4)
    )

// One variable font file (res/font/manrope.ttf, OFL: licenses/Manrope-OFL.txt), one Font entry per weight used.
private val Manrope =
    FontFamily(
        listOf(200, 300, 400, 500, 600, 700, 800).map { w ->
            Font(
                R.font.manrope,
                FontWeight(w),
                variationSettings = FontVariation.Settings(FontVariation.weight(w))
            )
        }
    )

private fun manrope(size: Int, line: Int, weight: Int, spacing: Float = 0f) = TextStyle(
    fontFamily = Manrope,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = spacing.sp
)

private val MorningType =
    Typography(
        displayLarge = manrope(128, 128, 200, -6f), // streak hero
        displayMedium = manrope(68, 68, 300, -2f).copy(fontFeatureSettings = "tnum"), // countdown
        headlineLarge = manrope(32, 40, 500, -0.5f),
        headlineMedium = manrope(28, 36, 600, -0.4f),
        titleLarge = manrope(22, 28, 600),
        titleMedium = manrope(16, 24, 700),
        titleSmall = manrope(15, 20, 600),
        bodyLarge = manrope(16, 24, 400),
        bodyMedium = manrope(14, 20, 400),
        bodySmall = manrope(13, 18, 400),
        labelLarge = manrope(14, 20, 700),
        labelMedium = manrope(12, 16, 700),
        labelSmall = manrope(12, 16, 600)
    )

private val MorningShape =
    Shapes(
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(28.dp)
    )

// "Night": design "Daybreak" (redesign canvas, direction A), the sky is the clock.
// Deep sky blue ground, one coral accent, cool greys. Night slot of Auto.
private val Daybreak =
    darkColorScheme(
        primary = Color(0xFFFF8A65),
        onPrimary = Color(0xFF2A0E04),
        primaryContainer = Color(0xFF2A3566), // dawn blue: dark coral tints read as brown
        onPrimaryContainer = Color(0xFFFFD6C7),
        secondary = Color(0xFFA7B1CC),
        onSecondary = Color(0xFF0D1430),
        secondaryContainer = Color(0xFF232E57),
        onSecondaryContainer = Color(0xFFE9EEFA),
        tertiary = Color(0xFFFF8A65),
        onTertiary = Color(0xFF2A0E04),
        tertiaryContainer = Color(0xFFA3503A),
        onTertiaryContainer = Color(0xFFFFE6DC),
        error = Color(0xFFF2B8B5),
        background = Color(0xFF0D1430),
        onBackground = Color(0xFFE9EEFA),
        surface = Color(0xFF0D1430),
        onSurface = Color(0xFFE9EEFA),
        surfaceVariant = Color(0xFF232E57),
        onSurfaceVariant = Color(0xFFA7B1CC),
        surfaceContainerLowest = Color(0xFF080D22),
        surfaceContainerLow = Color(0xFF111A3B),
        surfaceContainer = Color(0xFF151F44),
        surfaceContainerHigh = Color(0xFF1C2750),
        surfaceContainerHighest = Color(0xFF24305C),
        outline = Color(0xFF6E7899),
        outlineVariant = Color(0xFF283462),
        scrim = Color(0xFF000000)
    )

// One variable font file (res/font/figtree.ttf, OFL: licenses/Figtree-OFL.txt), one Font entry per weight used.
private val Figtree =
    FontFamily(
        listOf(300, 400, 500, 600, 700).map { w ->
            Font(
                R.font.figtree,
                FontWeight(w),
                variationSettings = FontVariation.Settings(FontVariation.weight(w))
            )
        }
    )

private fun figtree(size: Int, line: Int, weight: Int, spacing: Float = 0f) = TextStyle(
    fontFamily = Figtree,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = spacing.sp
)

private val Type =
    Typography(
        // streak hero
        displayLarge = figtree(112, 112, 300, -4f).copy(fontFeatureSettings = "tnum"),
        displayMedium = figtree(88, 88, 300, -3f).copy(fontFeatureSettings = "tnum"), // countdown
        headlineLarge = figtree(30, 36, 700, -0.5f),
        headlineMedium = figtree(28, 34, 700, -0.5f),
        titleLarge = figtree(22, 28, 600),
        titleMedium = figtree(17, 24, 600),
        titleSmall = figtree(16, 22, 600),
        bodyLarge = figtree(17, 25, 400),
        bodyMedium = figtree(15, 21, 400),
        bodySmall = figtree(14, 20, 400),
        labelLarge = figtree(15, 20, 600),
        labelMedium = figtree(13, 16, 600),
        labelSmall = figtree(13, 16, 500)
    )

// Shape rule: actions are pills, cards 16, sheets 28.
private val Shape =
    Shapes(
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
        extraLarge = RoundedCornerShape(28.dp)
    )

/** True inside Night (Daybreak), false inside Morning: for the few screens that differ in layout. */
val LocalDaybreak = staticCompositionLocalOf { true }

/**
 * [daybreak]: Auto follows the app's night mode (Settings > Appearance sets it per app,
 * see MainActivity.saveTheme): night = Daybreak, day = Morning.
 */
@Composable
fun ThirtyMinTheme(daybreak: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDaybreak provides daybreak) {
        MaterialTheme(
            colorScheme = if (daybreak) Daybreak else Morning,
            typography = if (daybreak) Type else MorningType,
            shapes = if (daybreak) Shape else MorningShape,
            content = content
        )
    }

/**
 * Outside an Activity (the block overlay): the saved Appearance choice. Auto = by
 * the sun for the time zone's city, else the system night mode. The service's own
 * Configuration may not carry the per-app mode.
 */
fun daybreakFor(context: Context): Boolean = when (SessionStore(context).theme) {
    UiModeManager.MODE_NIGHT_NO -> false

    UiModeManager.MODE_NIGHT_YES -> true

    else -> sunNight(context) ?: (
        (
            context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK
            ) == Configuration.UI_MODE_NIGHT_YES
        )
}

/** Auto by the sun right now; null when the time zone is not listed (or no sunset today). */
fun sunNight(context: Context): Boolean? {
    val (lat, lon) = zoneCity(context) ?: return null
    return nightBySun(LocalDateTime.now(), lat, lon, ZoneId.systemDefault())
}

/** Frozen days (weekly streak freeze): icy blue, apart from both palettes. */
val Frost: Color
    @Composable @ReadOnlyComposable
    get() = if (LocalDaybreak.current) Color(0xFF9CC5E0) else Color(0xFF3F7FAE)

/** A running streak's flame: warm orange, apart from the amber accent (3:1 on cream). */
val Flame: Color
    @Composable @ReadOnlyComposable
    get() = if (LocalDaybreak.current) Color(0xFFFFA05C) else Color(0xFFD9620F)

/**
 * Flame beside a streak of 1 or more; pops in when the streak starts, shrinks away at 0.
 * Bottom sits on the text baseline when used with alignBy in a Row.
 */
@Composable
fun StreakFlame(streak: Int, size: Dp, modifier: Modifier = Modifier, keepSpace: Boolean = false) {
    // Bounce in, but leave with a short plain shrink: a spring towards 0 overshoots
    // below it, flipping and flickering the flame on its way out.
    val scale by animateFloatAsState(
        if (streak > 0) 1f else 0f,
        if (streak > 0) {
            spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow)
        } else {
            tween(150)
        },
        label = "flame"
    )
    // keepSpace: centred layouts keep the slot, so nothing beside it jumps sideways.
    if (streak == 0 && scale == 0f && !keepSpace) return
    Icon(
        painterResource(R.drawable.ic_local_fire_department),
        contentDescription = null,
        modifier.size(size).graphicsLayer {
            scaleX = scale.coerceAtLeast(0f)
            scaleY = scale.coerceAtLeast(0f)
            transformOrigin = TransformOrigin(0.5f, 1f)
        },
        tint = Flame
    )
}
