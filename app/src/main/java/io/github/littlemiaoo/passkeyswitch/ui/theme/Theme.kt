package io.github.littlemiaoo.passkeyswitch.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// 动态取色效果不佳时的兜底配色
val FallbackLight = lightColorScheme(
    primary = Color(0xFF355698),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF565E71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDAE2F9),
    onSecondaryContainer = Color(0xFF131B2C),
    tertiary = Color(0xFF715573),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCD7FB),
    onTertiaryContainer = Color(0xFF29132D),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFAF9FD),
    onBackground = Color(0xFF1A1B20),
    surface = Color(0xFFFAF9FD),
    onSurface = Color(0xFF1A1B20),
    surfaceVariant = Color(0xFFE1E2EC),
    onSurfaceVariant = Color(0xFF44474F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F3FA),
    surfaceContainer = Color(0xFFEEEDF6),
    surfaceContainerHigh = Color(0xFFE8E7F0),
    surfaceContainerHighest = Color(0xFFE2E2EB),
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6D0),
)

val FallbackDark = darkColorScheme(
    primary = Color(0xFFB0C6FF),
    onPrimary = Color(0xFF002D6E),
    primaryContainer = Color(0xFF183E7E),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFFBEC6DC),
    onSecondary = Color(0xFF283041),
    secondaryContainer = Color(0xFF3E4759),
    onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFFDFBBDE),
    onTertiary = Color(0xFF402843),
    tertiaryContainer = Color(0xFF583E5B),
    onTertiaryContainer = Color(0xFFFCD7FB),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF121318),
    onBackground = Color(0xFFE3E2E9),
    surface = Color(0xFF121318),
    onSurface = Color(0xFFE3E2E9),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceContainerLowest = Color(0xFF0D0E13),
    surfaceContainerLow = Color(0xFF1A1B20),
    surfaceContainer = Color(0xFF1E1F25),
    surfaceContainerHigh = Color(0xFF292A30),
    surfaceContainerHighest = Color(0xFF33343B),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474F),
)

@Immutable
data class AppSemanticColors(
    val successContainer: Color,
    val onSuccessContainer: Color,
    val successIndicator: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val iconContainer: Color,
    val onIconContainer: Color,
)

private val LightSemanticColors = AppSemanticColors(
    successContainer = Color(0xFFDCF3E3),
    onSuccessContainer = Color(0xFF124D29),
    successIndicator = Color(0xFF1F7A43),
    warningContainer = Color(0xFFFCE8D5),
    onWarningContainer = Color(0xFF5C2D0C),
    iconContainer = Color(0xFFDDE4FF),
    onIconContainer = Color(0xFF2B468B),
)

private val DarkSemanticColors = AppSemanticColors(
    successContainer = Color(0xFF193F2A),
    onSuccessContainer = Color(0xFFB4E7C4),
    successIndicator = Color(0xFF6FD194),
    warningContainer = Color(0xFF4D2E15),
    onWarningContainer = Color(0xFFFDD6B5),
    iconContainer = Color(0xFF2B3A63),
    onIconContainer = Color(0xFFC6D4FF),
)

val LocalAppColors = staticCompositionLocalOf { LightSemanticColors }

// 个别厂商系统取色效果不佳时改为 false
private const val USE_DYNAMIC_COLOR = true

@Composable
fun PasskeySwitchTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    // minSdk 34，动态取色（API 31+）始终可用
    val colors = when {
        USE_DYNAMIC_COLOR && dark -> dynamicDarkColorScheme(context)
        USE_DYNAMIC_COLOR -> dynamicLightColorScheme(context)
        dark -> FallbackDark
        else -> FallbackLight
    }
    val semantic = if (dark) {
        DarkSemanticColors.copy(
            iconContainer = colors.primaryContainer.copy(alpha = 0.72f),
            onIconContainer = colors.onPrimaryContainer,
        )
    } else {
        LightSemanticColors.copy(
            iconContainer = colors.primaryContainer.copy(alpha = 0.78f),
            onIconContainer = colors.primary,
        )
    }
    CompositionLocalProvider(LocalAppColors provides semantic) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}
