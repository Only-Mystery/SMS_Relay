package com.smsrelay.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.smsrelay.app.model.ThemeMode

private val LightColorScheme = lightColorScheme(
    primary = BrandIndigo,
    onPrimary = Color.White,
    primaryContainer = BrandIndigoSoft,
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = BrandCyan,
    onSecondary = Color.White,
    secondaryContainer = BrandCyanSoft,
    onSecondaryContainer = Color(0xFF164E63),
    tertiary = ChannelWebhook,
    onTertiary = Color.White,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightSurfaceVariant,
    surfaceContainerHighest = Color(0xFFDFE7F3),
    outline = LightOutline,
    outlineVariant = LightOutlineSubtle,
    error = StatusRose,
    onError = Color.White,
    errorContainer = StatusRoseSoft,
    onErrorContainer = Color(0xFF991B1B)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0A1D42),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF042F38),
    secondaryContainer = Color(0xFF155E75),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = Color(0xFFA78BFA),
    onTertiary = Color(0xFF2E1065),
    background = DarkBackground,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = Color(0xFF0D1526),
    surfaceContainerLow = DarkSurface,
    surfaceContainer = DarkSurfaceElevated,
    surfaceContainerHigh = DarkSurfaceVariant,
    surfaceContainerHighest = Color(0xFF2A3B63),
    outline = DarkOutline,
    outlineVariant = DarkOutlineSubtle,
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = StatusRoseDarkSoft,
    onErrorContainer = Color(0xFFFECACA)
)

data class RelayExtendedColors(
    val isDark: Boolean,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val neutralContainer: Color,
    val onNeutralContainer: Color,
    val cardBorder: Color,
    val textTertiary: Color
)

private val LightExtendedColors = RelayExtendedColors(
    isDark = false,
    success = StatusEmerald,
    successContainer = StatusEmeraldSoft,
    onSuccessContainer = Color(0xFF065F46),
    warning = StatusAmber,
    warningContainer = StatusAmberSoft,
    onWarningContainer = Color(0xFF92400E),
    danger = StatusRose,
    dangerContainer = StatusRoseSoft,
    onDangerContainer = Color(0xFF991B1B),
    neutralContainer = StatusSlateSoft,
    onNeutralContainer = Color(0xFF334155),
    cardBorder = LightOutlineSubtle,
    textTertiary = LightTextTertiary
)

private val DarkExtendedColors = RelayExtendedColors(
    isDark = true,
    success = Color(0xFF34D399),
    successContainer = StatusEmeraldDarkSoft,
    onSuccessContainer = Color(0xFFA7F3D0),
    warning = Color(0xFFFBBF24),
    warningContainer = StatusAmberDarkSoft,
    onWarningContainer = Color(0xFFFDE68A),
    danger = Color(0xFFF87171),
    dangerContainer = StatusRoseDarkSoft,
    onDangerContainer = Color(0xFFFECACA),
    neutralContainer = StatusSlateDarkSoft,
    onNeutralContainer = Color(0xFFCBD5E1),
    cardBorder = DarkOutlineSubtle,
    textTertiary = DarkTextTertiary
)

val LocalRelayColors = staticCompositionLocalOf { LightExtendedColors }

object SmsRelayThemeTokens {
    val colors: RelayExtendedColors
        @Composable get() = LocalRelayColors.current
}

@Composable
fun SmsRelayTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalRelayColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SmsRelayTypography,
            content = content
        )
    }
}
