package com.jarvis.assistant.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

val JarvisBlack = Color(0xFF000000)
val JarvisWhite = Color(0xFFFFFFFF)
val JarvisGray = Color(0xFF808080)
val JarvisDividerDark = Color(0xFF262626)
val JarvisDividerLight = Color(0xFFD9D9D9)

private val JarvisDarkScheme = darkColorScheme(
    primary = JarvisWhite,
    onPrimary = JarvisBlack,
    secondary = JarvisGray,
    onSecondary = JarvisBlack,
    background = JarvisBlack,
    onBackground = JarvisWhite,
    surface = JarvisBlack,
    onSurface = JarvisWhite,
    surfaceVariant = JarvisBlack,
    onSurfaceVariant = JarvisGray,
    outline = JarvisDividerDark,
    outlineVariant = JarvisDividerDark,
)

private val JarvisLightScheme = lightColorScheme(
    primary = JarvisBlack,
    onPrimary = JarvisWhite,
    secondary = JarvisGray,
    onSecondary = JarvisWhite,
    background = JarvisWhite,
    onBackground = JarvisBlack,
    surface = JarvisWhite,
    onSurface = JarvisBlack,
    surfaceVariant = JarvisWhite,
    onSurfaceVariant = JarvisGray,
    outline = JarvisDividerLight,
    outlineVariant = JarvisDividerLight,
)

val JarvisStatusStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    letterSpacing = 2.4.sp,
)

val JarvisTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 22.sp,
        lineHeight = 28.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = JarvisStatusStyle,
    labelSmall = JarvisStatusStyle.copy(fontSize = 11.sp),
)

@Composable
fun JarvisTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) JarvisDarkScheme else JarvisLightScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = JarvisTypography,
        content = content,
    )
}
