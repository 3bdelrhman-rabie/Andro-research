package com.hyperresearch.android.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

object HyperresearchColors {
    val Background = Color(0xFF0D1117)
    val Surface = Color(0xFF161B22)
    val SurfaceElevated = Color(0xFF1F2630)
    val Border = Color(0xFF30363D)
    val TextPrimary = Color(0xFFF0F6FC)
    val TextSecondary = Color(0xFF8B949E)
    val AccentCyan = Color(0xFF38BDF8)
    val AccentBlue = Color(0xFF58A6FF)
    val SuccessGreen = Color(0xFF3FB950)
    val WarningAmber = Color(0xFFD29922)
    val DangerRed = Color(0xFFF85149)
}

private val DarkColors = darkColorScheme(
    primary = HyperresearchColors.AccentCyan,
    onPrimary = Color(0xFF061A2B),
    primaryContainer = Color(0xFF132F4C),
    onPrimaryContainer = Color(0xFFBAE6FD),
    secondary = HyperresearchColors.AccentBlue,
    onSecondary = Color(0xFF051830),
    secondaryContainer = Color(0xFF172B4D),
    onSecondaryContainer = Color(0xFFCBE2FF),
    tertiary = HyperresearchColors.SuccessGreen,
    onTertiary = Color(0xFF04210D),
    background = HyperresearchColors.Background,
    onBackground = HyperresearchColors.TextPrimary,
    surface = HyperresearchColors.Surface,
    onSurface = HyperresearchColors.TextPrimary,
    surfaceVariant = HyperresearchColors.SurfaceElevated,
    onSurfaceVariant = HyperresearchColors.TextSecondary,
    surfaceContainer = HyperresearchColors.Surface,
    surfaceContainerLow = HyperresearchColors.Background,
    surfaceContainerHigh = HyperresearchColors.SurfaceElevated,
    outline = HyperresearchColors.Border,
    outlineVariant = HyperresearchColors.Border,
    error = HyperresearchColors.DangerRed,
    onError = Color(0xFF280707),
    errorContainer = Color(0xFF3D1418),
    onErrorContainer = Color(0xFFFFB4AB)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF2563EB),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    outline = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626)
)

@Suppress("DEPRECATION")
@Composable
fun HyperresearchTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivity()
            if (activity != null) {
                val window = activity.window
                window.statusBarColor = colorScheme.background.toArgb()
                window.navigationBarColor = colorScheme.surface.toArgb()
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
