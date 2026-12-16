package io.codeforge.android.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.pow

enum class CodeForgeThemeId(val storageKey: String, val displayName: String) {
    CATPPUCCIN_MOCHA("catppuccin_mocha", "Catppuccin Mocha"),
    TOKYO_NIGHT("tokyo_night", "Tokyo Night"),
    AMOLED_BLACK("amoled_black", "AMOLED Black");

    companion object {
        fun fromKey(key: String?): CodeForgeThemeId =
            entries.firstOrNull { it.storageKey == key } ?: CATPPUCCIN_MOCHA
    }
}

@Immutable
data class CodeForgeColors(
    val themeId: CodeForgeThemeId,
    val background: Color,
    val surface: Color,
    val surfaceDim: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val outline: Color,
    // Editor & syntax semantic tokens
    val editorLineNumber: Color,
    val editorCurrentLine: Color,
    val editorSelection: Color,
    val syntaxKeyword: Color,
    val syntaxString: Color,
    val syntaxNumber: Color,
    val syntaxComment: Color,
    val syntaxFunction: Color,
    val syntaxType: Color,
    val syntaxOperator: Color,
) {
    fun toMaterialColorScheme(): ColorScheme = darkColorScheme(
        primary = primary,
        onPrimary = background,
        primaryContainer = surface,
        onPrimaryContainer = onSurface,
        secondary = secondary,
        onSecondary = background,
        secondaryContainer = surface,
        onSecondaryContainer = onSurface,
        tertiary = success,
        onTertiary = background,
        background = background,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceDim,
        onSurfaceVariant = onSurfaceVariant,
        surfaceContainerLowest = surfaceDim,
        surfaceContainerLow = background,
        surfaceContainer = surface,
        surfaceContainerHigh = surface,
        surfaceContainerHighest = outline,
        outline = outline,
        outlineVariant = outline.copy(alpha = 0.6f),
        error = error,
        onError = background,
    )
}

val CatppuccinMochaColors = CodeForgeColors(
    themeId = CodeForgeThemeId.CATPPUCCIN_MOCHA,
    background = Color(0xFF1E1E2E),
    surface = Color(0xFF313244),
    surfaceDim = Color(0xFF181825),
    onSurface = Color(0xFFCDD6F4),
    onSurfaceVariant = Color(0xFFA6ADC8),
    primary = Color(0xFF89B4FA),
    secondary = Color(0xFFCBA6F7),
    success = Color(0xFFA6E3A1),
    warning = Color(0xFFF9E2AF),
    error = Color(0xFFF38BA8),
    outline = Color(0xFF45475A),
    editorLineNumber = Color(0xFF7F849C),
    editorCurrentLine = Color(0xFF2A2B3C),
    editorSelection = Color(0xFF45475A),
    syntaxKeyword = Color(0xFFCBA6F7),
    syntaxString = Color(0xFFA6E3A1),
    syntaxNumber = Color(0xFFFAB387),
    syntaxComment = Color(0xFF7F849C),
    syntaxFunction = Color(0xFF89B4FA),
    syntaxType = Color(0xFFF9E2AF),
    syntaxOperator = Color(0xFF94E2D5),
)

val TokyoNightColors = CodeForgeColors(
    themeId = CodeForgeThemeId.TOKYO_NIGHT,
    background = Color(0xFF1A1B26),
    surface = Color(0xFF24283B),
    surfaceDim = Color(0xFF16161E),
    onSurface = Color(0xFFC0CAF5),
    onSurfaceVariant = Color(0xFF9AA5CE),
    primary = Color(0xFF7AA2F7),
    secondary = Color(0xFFBB9AF7),
    success = Color(0xFF9ECE6A),
    warning = Color(0xFFE0AF68),
    error = Color(0xFFF7768E),
    outline = Color(0xFF3B4261),
    editorLineNumber = Color(0xFF565F89),
    editorCurrentLine = Color(0xFF292E42),
    editorSelection = Color(0xFF33467C),
    syntaxKeyword = Color(0xFFBB9AF7),
    syntaxString = Color(0xFF9ECE6A),
    syntaxNumber = Color(0xFFFF9E64),
    syntaxComment = Color(0xFF565F89),
    syntaxFunction = Color(0xFF7AA2F7),
    syntaxType = Color(0xFFE0AF68),
    syntaxOperator = Color(0xFF89DDFF),
)

val AmoledBlackColors = CodeForgeColors(
    themeId = CodeForgeThemeId.AMOLED_BLACK,
    background = Color(0xFF000000),
    surface = Color(0xFF0A0A0A),
    surfaceDim = Color(0xFF000000),
    onSurface = Color(0xFFE6E6E6),
    onSurfaceVariant = Color(0xFF9A9A9A),
    primary = Color(0xFF82AAFF),
    secondary = Color(0xFFC792EA),
    success = Color(0xFF8BD649),
    warning = Color(0xFFFFCB6B),
    error = Color(0xFFFF5370),
    outline = Color(0xFF262626),
    editorLineNumber = Color(0xFF636363),
    editorCurrentLine = Color(0xFF141414),
    editorSelection = Color(0xFF2B3B55),
    syntaxKeyword = Color(0xFFC792EA),
    syntaxString = Color(0xFF8BD649),
    syntaxNumber = Color(0xFFF78C6C),
    syntaxComment = Color(0xFF6A6A6A),
    syntaxFunction = Color(0xFF82AAFF),
    syntaxType = Color(0xFFFFCB6B),
    syntaxOperator = Color(0xFF89DDFF),
)

fun colorsForTheme(id: CodeForgeThemeId): CodeForgeColors = when (id) {
    CodeForgeThemeId.CATPPUCCIN_MOCHA -> CatppuccinMochaColors
    CodeForgeThemeId.TOKYO_NIGHT -> TokyoNightColors
    CodeForgeThemeId.AMOLED_BLACK -> AmoledBlackColors
}

val LocalCodeForgeColors = staticCompositionLocalOf { CatppuccinMochaColors }

/**
 * Strict 4 dp spacing grid and layout constants from §2 & §4.
 */
object CodeForgeSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp

    val minTouchTarget = 48.dp
    val symbolRailHeight = 42.dp
    val topBarHeight = 38.dp
    val tabStripHeight = 28.dp
    val drawerWidth = 290.dp
}

object WcagContrast {
    fun relativeLuminance(color: Color): Double {
        fun channel(c: Float): Double {
            val v = c.toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = relativeLuminance(foreground)
        val l2 = relativeLuminance(background)
        val bright = maxOf(l1, l2)
        val dark = minOf(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }
}
