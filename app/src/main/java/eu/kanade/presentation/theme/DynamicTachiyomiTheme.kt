package eu.kanade.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.theme.TachiyomiShapes
import eu.kanade.presentation.theme.TachiyomiTypography
import eu.kanade.presentation.theme.colorscheme.CustomColorScheme
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ANZ -->
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
// ANZ <--
@Composable
fun DynamicTachiyomiTheme(
    animate: Boolean = true,
    colorSeed: Int? = null,
    contrast: Double = 0.0,
    enabled: Boolean = Injekt.get<UiPreferences>().dynamicAnimeTheme().collectAsState().value,
    content: @Composable () -> Unit,
) {
    val uiPreferences = Injekt.get<UiPreferences>()
    val isAmoled by uiPreferences.themeDarkAmoled().collectAsState()
    // ANZ -->
    val style by uiPreferences.themeCoverBasedStyle().collectAsState()
    // ANZ <--
    val isDark = isSystemInDarkTheme()

    if (colorSeed != null && enabled) {
        // ANZ -->
        val colorScheme = rememberDynamicColorScheme(colorSeed, isDark, isAmoled, style, contrast)
        // ANZ <--
        // ANZ -->
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            shapes = TachiyomiShapes,
            typography = TachiyomiTypography,
            content = content,
        )
        // ANZ <--
    } else {
        // Fallback to standard theme
        TachiyomiTheme(content = content)
    }
}

@Composable
private fun rememberDynamicColorScheme(
    seed: Int,
    isDark: Boolean,
    isAmoled: Boolean,
    // ANZ -->
    style: PaletteStyle,
    // ANZ <--
    contrast: Double,
): ColorScheme {
    // ANZ -->
    val colorScheme = remember(seed, isDark, isAmoled, style, contrast) {
        val scheme = generateColorSchemeFromSeed(seed, isDark, style)
        // ANZ <--
        if (isDark && isAmoled) {
            scheme.copy(
                background = Color.Black,
                onBackground = Color.White,
                surface = Color.Black,
                onSurface = Color.White,
                surfaceVariant = Color(0xFF0C0C0C),
                surfaceContainerLowest = Color(0xFF0C0C0C),
                surfaceContainerLow = Color(0xFF0C0C0C),
                surfaceContainer = Color(0xFF0C0C0C),
                surfaceContainerHigh = Color(0xFF131313),
                surfaceContainerHighest = Color(0xFF1B1B1B),
            )
        } else {
            scheme
        }
    }
    return colorScheme
}

private val dynamicColorSchemeCache = androidx.collection.LruCache<Long, ColorScheme>(64)

// ANZ -->
private fun generateColorSchemeFromSeed(seed: Int, dark: Boolean, style: PaletteStyle): ColorScheme {
    val cacheKey = (seed.toLong() and 0xFFFFFFFFL) or
        ((if (dark) 1L else 0L) shl 32) or
        (style.ordinal.toLong() shl 33)
    val cached = dynamicColorSchemeCache.get(cacheKey)
    if (cached != null) return cached

    val result = CustomColorScheme.generateColorSchemeFromSeed(
        seed = Color(seed),
        style = style,
        dark = dark,
    )
    dynamicColorSchemeCache.put(cacheKey, result)
    return result
}
// ANZ <--
