package io.codeforge.android.core.designsystem

import org.junit.Assert.assertTrue
import org.junit.Test

class DesignSystemTest {

    @Test
    fun `all themes meet WCAG AA 4_5 contrast ratio for primary text`() {
        CodeForgeThemeId.entries.forEach { themeId ->
            val colors = colorsForTheme(themeId)
            val bgRatio = WcagContrast.contrastRatio(colors.onSurface, colors.background)
            val surfaceRatio = WcagContrast.contrastRatio(colors.onSurface, colors.surface)
            val variantBgRatio = WcagContrast.contrastRatio(colors.onSurfaceVariant, colors.background)
            val primaryBgRatio = WcagContrast.contrastRatio(colors.primary, colors.background)

            assertTrue("$themeId onSurface/background=$bgRatio", bgRatio >= 4.5)
            assertTrue("$themeId onSurface/surface=$surfaceRatio", surfaceRatio >= 4.5)
            assertTrue("$themeId onSurfaceVariant/background=$variantBgRatio", variantBgRatio >= 4.5)
            assertTrue("$themeId primary/background=$primaryBgRatio", primaryBgRatio >= 4.5)
        }
    }

    @Test
    fun `textmate theme generator includes all required scopes and hex colors`() {
        CodeForgeThemeId.entries.forEach { themeId ->
            val colors = colorsForTheme(themeId)
            val json = TextMateThemeGenerator.generateJson(colors)
            assertTrue(json.contains(themeId.displayName))
            assertTrue(json.contains(TextMateThemeGenerator.toHexRgb(colors.background)))
            assertTrue(json.contains(TextMateThemeGenerator.toHexRgb(colors.primary)))
            assertTrue(json.contains("comment"))
            assertTrue(json.contains("keyword"))
            assertTrue(json.contains("string"))
        }
    }
}
