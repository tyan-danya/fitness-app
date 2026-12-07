package com.dtyan.fitdiary.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/*
 * Фирменная палитра всегда своя (dynamic color отключён сознательно):
 * акценты разделов — часть характера приложения.
 */

private val LightColors = lightColorScheme(
    primary = Color(0xFF17553E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE7EFDD),
    onPrimaryContainer = Color(0xFF183B2D),
    secondary = Color(0xFF315C48),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE7EFDD),
    onSecondaryContainer = Color(0xFF183B2D),
    tertiary = Color(0xFF356047),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE7EFDD),
    onTertiaryContainer = Color(0xFF183B2D),
    background = Color(0xFFF7F7EF),
    onBackground = Color(0xFF14241F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF14241F),
    surfaceVariant = Color(0xFFEDF1E6),
    onSurfaceVariant = Color(0xFF53665B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFEFB),
    surfaceContainer = Color(0xFFF5F5EC),
    surfaceContainerHigh = Color(0xFFEBEEE1),
    surfaceContainerHighest = Color(0xFFE4E8DB),
    outline = Color(0xFF78857B),
    outlineVariant = Color(0xFFD9DFD2),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA6E7BD),
    onPrimary = Color(0xFF183B2D),
    primaryContainer = Color(0xFF263B30),
    onPrimaryContainer = Color(0xFFD9EDDF),
    secondary = Color(0xFFACCBB0),
    onSecondary = Color(0xFF183B2D),
    secondaryContainer = Color(0xFF263B30),
    onSecondaryContainer = Color(0xFFD9EDDF),
    tertiary = Color(0xFFA6E7BD),
    onTertiary = Color(0xFF183B2D),
    tertiaryContainer = Color(0xFF263B30),
    onTertiaryContainer = Color(0xFFD9EDDF),
    background = Color(0xFF14221C),
    onBackground = Color(0xFFEAF2ED),
    surface = Color(0xFF18251E),
    onSurface = Color(0xFFEAF2ED),
    surfaceVariant = Color(0xFF263B30),
    onSurfaceVariant = Color(0xFFB5C7BA),
    surfaceContainerLowest = Color(0xFF121E18),
    surfaceContainerLow = Color(0xFF1A2820),
    surfaceContainer = Color(0xFF202F25),
    surfaceContainerHigh = Color(0xFF26382C),
    surfaceContainerHighest = Color(0xFF304236),
    outline = Color(0xFF7E8B81),
    outlineVariant = Color(0xFF35443B),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFECACA),
)

/** Крупные дружелюбные скругления. */
private val FitShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun FitDiaryTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val accents = if (darkTheme) DarkFitAccents else LightFitAccents
    CompositionLocalProvider(LocalFitAccents provides accents) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FitTypography,
            shapes = FitShapes,
            content = content,
        )
    }
}
