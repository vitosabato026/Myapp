package it.promozionepuglia.gironeb.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import it.promozionepuglia.gironeb.R
import it.promozionepuglia.gironeb.data.ThemeMode

/**
 * Colori dell'app, stile "sportivo scuro": blu notte con accento lime (tema principale),
 * e una versione chiara con accento verde. Contrasti verificati: testi e accenti ≥ 4,5:1.
 */
@Immutable
data class AppColors(
    val bg: Color,
    val surface: Color,
    /** Superficie rialzata: pillole, chip, righe evidenziate. */
    val surface2: Color,
    val nav: Color,
    val line: Color,
    val divider: Color,
    val text: Color,
    val text2: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val accent2: Color,
    val win: Color,
    val draw: Color,
    val loss: Color,
    val live: Color,
    val isDark: Boolean,
) {
    val zonePromotion get() = win
    val zonePlayoff get() = accent2
    val zonePlayout get() = if (isDark) Color(0xFFF0A830) else Color(0xFFB86E00)
    val zoneRelegation get() = loss

    /** Grafici: gol fatti e subiti (validati per daltonismo e contrasto su entrambi i temi). */
    val chartFor get() = if (isDark) Color(0xFF3584D4) else Color(0xFF1F6FB2)
    val chartAgainst get() = if (isDark) Color(0xFFBC7F10) else Color(0xFFA65F00)
}

val LightAppColors = AppColors(
    bg = Color(0xFFF2F4F8), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFEDF1F6), nav = Color(0xFFFFFFFF),
    line = Color(0xFFDDE3EC), divider = Color(0xFFE9EDF3),
    text = Color(0xFF0E1626), text2 = Color(0xFF33425A), muted = Color(0xFF5B6B83),
    accent = Color(0xFF3B7300), onAccent = Color(0xFFFFFFFF), accent2 = Color(0xFF1F6FB2),
    win = Color(0xFF1F7A45), draw = Color(0xFF6B7A90), loss = Color(0xFFC62828), live = Color(0xFFC8282E),
    isDark = false,
)

val DarkAppColors = AppColors(
    bg = Color(0xFF0A101C), surface = Color(0xFF131B2B), surface2 = Color(0xFF1C2639), nav = Color(0xFF0E1523),
    line = Color(0xFF22304A), divider = Color(0xFF1A2538),
    text = Color(0xFFF1F4F9), text2 = Color(0xFFC3CDDB), muted = Color(0xFF8B9AB2),
    accent = Color(0xFFC6F432), onAccent = Color(0xFF0A101C), accent2 = Color(0xFF5AB0FF),
    win = Color(0xFF2FBF71), draw = Color(0xFF6B7A90), loss = Color(0xFFFF5A5F), live = Color(0xFFFF5A5F),
    isDark = true,
)

val LocalAppColors = staticCompositionLocalOf { LightAppColors }

val GoogleSans = FontFamily(
    Font(R.font.google_sans_regular, FontWeight.Normal),
    Font(R.font.google_sans_medium, FontWeight.Medium),
    Font(R.font.google_sans_bold, FontWeight.Bold),
)

private val AppTypography = Typography().run {
    fun TextStyle.gs() = copy(fontFamily = GoogleSans)
    Typography(
        displayLarge = displayLarge.gs(), displayMedium = displayMedium.gs(), displaySmall = displaySmall.gs(),
        headlineLarge = headlineLarge.gs(), headlineMedium = headlineMedium.gs(),
        headlineSmall = headlineSmall.gs().copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.gs().copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.gs().copy(fontWeight = FontWeight.Bold),
        titleSmall = titleSmall.gs(),
        bodyLarge = bodyLarge.gs(), bodyMedium = bodyMedium.gs(), bodySmall = bodySmall.gs(),
        labelLarge = labelLarge.gs(), labelMedium = labelMedium.gs(),
        labelSmall = labelSmall.gs().copy(fontSize = 11.sp),
    )
}

@Composable
fun PromozioneTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val c = if (dark) DarkAppColors else LightAppColors
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.accent, onPrimary = c.onAccent, secondary = c.accent2,
            background = c.bg, onBackground = c.text, surface = c.bg, onSurface = c.text,
            surfaceContainer = c.surface, surfaceVariant = c.surface, onSurfaceVariant = c.muted,
            outline = c.line, outlineVariant = c.divider,
            secondaryContainer = c.line, onSecondaryContainer = c.text,
        )
    } else {
        lightColorScheme(
            primary = c.accent, onPrimary = c.onAccent, secondary = c.accent2,
            background = c.bg, onBackground = c.text, surface = c.bg, onSurface = c.text,
            surfaceContainer = c.surface, surfaceVariant = c.surface, onSurfaceVariant = c.muted,
            outline = c.line, outlineVariant = c.divider,
            secondaryContainer = c.line, onSecondaryContainer = c.text,
        )
    }
    CompositionLocalProvider(LocalAppColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = AppTypography) {
            CompositionLocalProvider(LocalContentColor provides c.text, content = content)
        }
    }
}

object AppTheme {
    val colors: AppColors @Composable get() = LocalAppColors.current

    /** Punteggi e numeri: grassetto con cifre tabellari, così non "ballano" quando cambiano. */
    val score = TextStyle(fontFamily = GoogleSans, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
}
