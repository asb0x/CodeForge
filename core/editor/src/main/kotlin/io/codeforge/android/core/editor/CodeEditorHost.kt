package io.codeforge.android.core.editor

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.res.ResourcesCompat
import io.codeforge.android.core.designsystem.CodeForgeColors
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.R as DesignR
import io.codeforge.android.core.storage.CodeLanguage
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.Magnifier

/**
 * Compose wrapper around sora-editor [CodeEditor] configured with TextMate/Tree-sitter grammars,
 * sticky scroll, bracket-pair colorization, code folding, auto-indent, magnifier, pinch-to-zoom,
 * two-finger tap palette gesture, and IME-safe input flags.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun CodeEditorHost(
    tab: EditorTabState?,
    controller: CodeEditorController,
    languageSupportManager: LanguageSupportManager,
    fontSizeSp: Float,
    ligaturesEnabled: Boolean,
    tabWidth: Int,
    wordWrapEnabled: Boolean,
    onContentChanged: (uriString: String, newText: String) -> Unit,
    onCursorChanged: (uriString: String, line: Int, column: Int) -> Unit,
    onFontSizeChanged: (Float) -> Unit,
    onTwoFingerTap: () -> Unit,
    modifier: Modifier = Modifier,
    onSelectionChanged: (uriString: String, hasSelection: Boolean) -> Unit = { _, _ -> },
) {
    val colors: CodeForgeColors = CodeForgeTheme.colors
    val context = LocalContext.current
    val currentTab by rememberUpdatedState(tab)
    val currentOnContentChanged by rememberUpdatedState(onContentChanged)
    val currentOnCursorChanged by rememberUpdatedState(onCursorChanged)
    val currentOnFontSizeChanged by rememberUpdatedState(onFontSizeChanged)
    val currentOnTwoFingerTap by rememberUpdatedState(onTwoFingerTap)
    val currentOnSelectionChanged by rememberUpdatedState(onSelectionChanged)
    val currentFontSize by rememberUpdatedState(fontSizeSp)

    val jetbrainsTypeface = remember(context) {
        ResourcesCompat.getFont(context, DesignR.font.jetbrains_mono_regular) ?: Typeface.MONOSPACE
    }

    var editorInstance by remember { mutableStateOf<CodeEditor?>(null) }
    var appliedFontSizeSp by remember { mutableFloatStateOf(fontSizeSp) }
    var appliedTabWidth by remember { mutableIntStateOf(tabWidth) }

    LaunchedEffect(colors) {
        CodeForgeEditorColorSchemeFactory.syncTextMateTheme(colors)
        editorInstance?.let { editor ->
            editor.colorScheme = CodeForgeEditorColorSchemeFactory.buildScheme(colors)
            editor.invalidate()
        }
    }

    DisposableEffect(controller) {
        onDispose {
            editorInstance?.let {
                controller.detach(it)
                it.release()
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            CodeEditor(ctx).apply {
                typefaceText = jetbrainsTypeface
                typefaceLineNumber = jetbrainsTypeface
                setTextSize(fontSizeSp)
                setTabWidth(tabWidth)
                isLigatureEnabled = ligaturesEnabled
                setWordwrap(wordWrapEnabled)
                setPinLineNumber(true)
                val gutterMarginPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    8f,
                    ctx.resources.displayMetrics,
                )
                setDividerMargin(gutterMarginPx, gutterMarginPx)
                isHighlightCurrentLine = true
                isHighlightCurrentBlock = true
                isHighlightBracketPair = true
                isCursorAnimationEnabled = false
                isHardwareAcceleratedDrawAllowed = false
                setInterceptParentHorizontalScrollIfNeeded(true)
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

                props.apply {
                    stickyScroll = true
                    stickyScrollMaxLines = 3
                    showMinimap = false
                    symbolPairAutoCompletion = true
                    autoIndent = true
                    disallowSuggestions = true
                    minimizeComposingTextUpdate = true
                    highlightMatchingDelimiters = true
                    boldMatchingDelimiters = true
                    isScalable = true
                }
                val minPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, ctx.resources.displayMetrics)
                val maxPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 24f, ctx.resources.displayMetrics)
                setScaleTextSizes(minPx, maxPx)
                getComponent(Magnifier::class.java).isEnabled = true

                colorScheme = CodeForgeEditorColorSchemeFactory.buildScheme(colors)

                subscribeEvent(ContentChangeEvent::class.java) { _, _ ->
                    if (!controller.isSuppressingCallbacks()) {
                        val active = currentTab ?: return@subscribeEvent
                        currentOnContentChanged(active.uriString, text.toString())
                    }
                }
                subscribeEvent(SelectionChangeEvent::class.java) { event, _ ->
                    if (!controller.isSuppressingCallbacks()) {
                        val active = currentTab ?: return@subscribeEvent
                        currentOnCursorChanged(active.uriString, event.left.line, event.left.column)
                        currentOnSelectionChanged(active.uriString, event.isSelected)
                    }
                }

                // Pinch-zoom persistence + two-finger tap command palette gesture
                val scaleDetector = ScaleGestureDetector(
                    ctx,
                    object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        override fun onScale(detector: ScaleGestureDetector): Boolean {
                            val next = (currentFontSize * detector.scaleFactor).coerceIn(10f, 24f)
                            setTextSize(next)
                            currentOnFontSizeChanged(next)
                            return true
                        }
                    },
                )
                var twoFingerDownTime = 0L
                var twoFingerMoved = false
                setOnTouchListener { _, event ->
                    scaleDetector.onTouchEvent(event)
                    when (event.actionMasked) {
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            if (event.pointerCount == 2) {
                                twoFingerDownTime = event.eventTime
                                twoFingerMoved = false
                            } else {
                                twoFingerDownTime = 0L
                            }
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (event.pointerCount >= 2 && scaleDetector.isInProgress) {
                                twoFingerMoved = true
                            }
                        }
                        MotionEvent.ACTION_POINTER_UP -> {
                            if (event.pointerCount == 2 &&
                                !twoFingerMoved &&
                                twoFingerDownTime > 0L &&
                                (event.eventTime - twoFingerDownTime) < 280L
                            ) {
                                twoFingerDownTime = 0L
                                currentOnTwoFingerTap()
                                return@setOnTouchListener true
                            }
                        }
                    }
                    false
                }

                controller.attach(this)
                editorInstance = this
            }
        },
        update = { editor ->
            if (appliedFontSizeSp != fontSizeSp) {
                appliedFontSizeSp = fontSizeSp
                editor.setTextSize(fontSizeSp)
            }
            if (appliedTabWidth != tabWidth) {
                appliedTabWidth = tabWidth
                editor.setTabWidth(tabWidth)
            }
            if (editor.isLigatureEnabled != ligaturesEnabled) {
                editor.isLigatureEnabled = ligaturesEnabled
            }
            if (editor.isWordwrap != wordWrapEnabled) {
                editor.setWordwrap(wordWrapEnabled)
            }
            controller.bindTabIfNeeded(editor, tab) { lang: CodeLanguage ->
                languageSupportManager.createLanguage(lang, tabWidth = tabWidth)
            }
        },
    )
}
