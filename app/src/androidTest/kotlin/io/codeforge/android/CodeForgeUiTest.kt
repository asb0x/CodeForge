package io.codeforge.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.codeforge.android.core.designsystem.CodeForgeTheme
import io.codeforge.android.core.designsystem.CodeForgeThemeId
import io.codeforge.android.feature.palette.CommandPaletteOverlay
import io.codeforge.android.feature.palette.PaletteEntry
import io.codeforge.android.feature.terminal.DualDetentBottomSheet
import io.codeforge.android.feature.terminal.SheetDetent
import io.codeforge.android.feature.terminal.TerminalTab
import io.codeforge.android.core.runtime.TermuxStatus
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CodeForgeUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun commandPaletteDisplaysAndSelectsEntry() {
        var selectedId = ""
        composeRule.setContent {
            CodeForgeTheme(CodeForgeThemeId.CATPPUCCIN_MOCHA) {
                CommandPaletteOverlay(
                    visible = true,
                    commands = listOf(PaletteEntry.Command("run", "Run Active File")),
                    files = emptyList(),
                    symbols = emptyList(),
                    onDismiss = {},
                    onSelectEntry = { entry ->
                        if (entry is PaletteEntry.Command) selectedId = entry.id
                    },
                )
            }
        }
        composeRule.onNodeWithText("Run Active File").assertIsDisplayed().performClick()
        assertTrue(selectedId == "run")
    }

    @Test
    fun floatingRunPillReflectsRunningAndIdleStates() {
        var clicked = false
        composeRule.setContent {
            CodeForgeTheme(CodeForgeThemeId.TOKYO_NIGHT) {
                FloatingRunPill(
                    visible = true,
                    phase = RunPillPhase.RUNNING,
                    elapsedMs = 140L,
                    isHtmlPreview = false,
                    onClick = { clicked = true },
                )
            }
        }
        composeRule.onNodeWithContentDescription("Stop running code").assertIsDisplayed().performClick()
        assertTrue(clicked)
    }

    @Test
    fun bottomSheetSwitchesTabsAtPeekDetent() {
        var activeTab = TerminalTab.TERMINAL
        composeRule.setContent {
            CodeForgeTheme(CodeForgeThemeId.AMOLED_BLACK) {
                DualDetentBottomSheet(
                    detent = SheetDetent.PEEK,
                    onDetentChanged = {},
                    activeTab = activeTab,
                    onTabSelected = { activeTab = it },
                    lines = emptyList(),
                    problems = emptyList(),
                    lastRunSummary = "Done",
                    lastExitCode = 0,
                    stagedChanges = emptyList(),
                    termuxStatus = TermuxStatus(false, false),
                    useTermuxSession = false,
                    onToggleTermuxSession = {},
                    previewUrl = null,
                    onSendStdin = {},
                    onClearOutput = {},
                    onJumpToProblem = {},
                    onSyncStagedChanges = {},
                    onDiscardStagedChanges = {},
                )
            }
        }
        composeRule.onNodeWithText("Problems").assertIsDisplayed().performClick()
        assertTrue(activeTab == TerminalTab.PROBLEMS)
    }
}
