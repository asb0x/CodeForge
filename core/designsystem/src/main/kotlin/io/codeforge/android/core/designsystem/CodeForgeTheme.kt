package io.codeforge.android.core.designsystem

import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

object CodeForgeMotion {
    const val STANDARD_DURATION_MS = 180
    const val SHORT_DURATION_MS = 150

    fun <T> standardTween(reducedMotion: Boolean): FiniteAnimationSpec<T> = tween(
        durationMillis = if (reducedMotion) 0 else STANDARD_DURATION_MS,
        easing = FastOutSlowInEasing,
    )

    fun <T> shortTween(reducedMotion: Boolean): FiniteAnimationSpec<T> = tween(
        durationMillis = if (reducedMotion) 0 else SHORT_DURATION_MS,
        easing = FastOutSlowInEasing,
    )

    fun isReducedMotion(context: Context): Boolean {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        return scale == 0f || !ValueAnimator.areAnimatorsEnabled()
    }
}

val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun CodeForgeTheme(
    themeId: CodeForgeThemeId = CodeForgeThemeId.CATPPUCCIN_MOCHA,
    content: @Composable () -> Unit,
) {
    val colors = remember(themeId) { colorsForTheme(themeId) }
    val context = LocalContext.current
    val reducedMotion = remember(context) { CodeForgeMotion.isReducedMotion(context) }

    CompositionLocalProvider(
        LocalCodeForgeColors provides colors,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = colors.toMaterialColorScheme(),
            typography = CodeForgeTypography,
            content = content,
        )
    }
}

object CodeForgeTheme {
    val colors: CodeForgeColors
        @Composable
        @ReadOnlyComposable
        get() = LocalCodeForgeColors.current

    val reducedMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalReducedMotion.current
}
