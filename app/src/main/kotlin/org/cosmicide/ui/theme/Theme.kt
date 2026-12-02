/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.cosmicide.common.Prefs

/**
 * Semantic status & IDE accent colors harmonized for both light and dark themes
 * with >= 4.5:1 text contrast and >= 3:1 icon contrast.
 */
@Immutable
data class CosmicSemanticColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val debugActive: Color,
    val debugPaused: Color,
    val searchMatchContainer: Color,
    val onSearchMatchContainer: Color,
    val heartAccent: Color,
)

private val LightSemanticColors = CosmicSemanticColors(
    success = Color(0xFF146C2E),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFC4EED0),
    onSuccessContainer = Color(0xFF072711),
    warning = Color(0xFF8C5000),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFDDB5),
    onWarningContainer = Color(0xFF2D1600),
    debugActive = Color(0xFF146C2E),
    debugPaused = Color(0xFF9A5B00),
    searchMatchContainer = Color(0xFFFFE082),
    onSearchMatchContainer = Color(0xFF261900),
    heartAccent = Color(0xFFBA1A4A),
)

private val DarkSemanticColors = CosmicSemanticColors(
    success = Color(0xFF6DD58C),
    onSuccess = Color(0xFF003915),
    successContainer = Color(0xFF0F5223),
    onSuccessContainer = Color(0xFFC4EED0),
    warning = Color(0xFFFFB960),
    onWarning = Color(0xFF4A2800),
    warningContainer = Color(0xFF6A3C00),
    onWarningContainer = Color(0xFFFFDDB5),
    debugActive = Color(0xFF6DD58C),
    debugPaused = Color(0xFFFFB960),
    searchMatchContainer = Color(0xFF6E4F00),
    onSearchMatchContainer = Color(0xFFFFE7A3),
    heartAccent = Color(0xFFFFB1C0),
)

/**
 * Expressive dark fallback color scheme for API < 31 or when Dynamic Color is disabled.
 * Uses Material 3 tonal surface container steps paired with vibrant indigo-violet accents.
 */
private val CosmicDarkColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFC2C1FF),
    onPrimary = Color(0xFF252374),
    primaryContainer = Color(0xFF3C3C8C),
    onPrimaryContainer = Color(0xFFE2E0FF),
    secondary = Color(0xFFC6C4DD),
    onSecondary = Color(0xFF2F2F42),
    secondaryContainer = Color(0xFF464559),
    onSecondaryContainer = Color(0xFFE3E0FA),
    tertiary = Color(0xFFECB8D4),
    onTertiary = Color(0xFF48253A),
    tertiaryContainer = Color(0xFF613B51),
    onTertiaryContainer = Color(0xFFFFD8EC),
    background = Color(0xFF13131A),
    onBackground = Color(0xFFE4E1EC),
    surface = Color(0xFF13131A),
    onSurface = Color(0xFFE4E1EC),
    surfaceVariant = Color(0xFF464652),
    onSurfaceVariant = Color(0xFFC7C5D4),
    surfaceContainerLowest = Color(0xFF0E0E14),
    surfaceContainerLow = Color(0xFF1B1B23),
    surfaceContainer = Color(0xFF1F1F27),
    surfaceContainerHigh = Color(0xFF2A2932),
    surfaceContainerHighest = Color(0xFF35343D),
    outline = Color(0xFF918F9E),
    outlineVariant = Color(0xFF464652),
)

/**
 * Provides the resolved dark theme state honoring user preference (`system` / `light` / `dark`).
 */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * Provides contrast-safe semantic colors for status pills, diagnostics, debug states, and highlights.
 */
val LocalCosmicSemanticColors = staticCompositionLocalOf { LightSemanticColors }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
val AppShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    largeIncreased = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IDETheme(
    darkThemeOverride: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDark = isDeviceInDarkTheme()
    val reducedMotion = rememberReducedMotion()

    var themeMode by remember(context) {
        mutableStateOf(runCatching { Prefs.themeMode }.getOrDefault(Prefs.THEME_MODE_SYSTEM))
    }
    var useDynamicColor by remember(context) {
        mutableStateOf(runCatching { Prefs.dynamicColor }.getOrDefault(true))
    }

    DisposableEffect(context) {
        val prefs = context.getSharedPreferences(
            context.packageName + "_preferences",
            Context.MODE_PRIVATE,
        )
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                Prefs.KEY_THEME_MODE -> {
                    themeMode = runCatching { Prefs.themeMode }.getOrDefault(Prefs.THEME_MODE_SYSTEM)
                }
                Prefs.KEY_DYNAMIC_COLOR -> {
                    useDynamicColor = runCatching { Prefs.dynamicColor }.getOrDefault(true)
                }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    val darkTheme = darkThemeOverride ?: when (themeMode) {
        Prefs.THEME_MODE_LIGHT -> false
        Prefs.THEME_MODE_DARK -> true
        else -> systemDark
    }

    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> CosmicDarkColorScheme
        else -> expressiveLightColorScheme()
    }

    val semanticColors = if (darkTheme) DarkSemanticColors else LightSemanticColors
    val motionScheme = remember(reducedMotion) { cosmicMotionScheme(reducedMotion) }

    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalReducedMotion provides reducedMotion,
        LocalCosmicSemanticColors provides semanticColors,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = motionScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content,
        )
    }
}

@Composable
fun isDeviceInDarkTheme(): Boolean {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val nightMode = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    if (nightMode == Configuration.UI_MODE_NIGHT_YES) {
        return true
    }
    if (nightMode == Configuration.UI_MODE_NIGHT_NO) {
        return false
    }
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiModeManager?.nightMode == UiModeManager.MODE_NIGHT_YES
}
