package io.codeforge.android

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.DefaultCodeForgeDispatchers
import io.codeforge.android.core.editor.LanguageSupportManager
import io.codeforge.android.core.runtime.DynamicRuntimeManager
import io.codeforge.android.core.runtime.NativeExecRunner
import io.codeforge.android.core.runtime.RunEvent
import io.codeforge.android.core.runtime.RunRequest
import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import io.github.rosemoe.sora.widget.CodeEditor
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DeviceSpikesAndE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun spike3a_soraEditorHandles50kLinesWithTreeSitter() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val langMgr = LanguageSupportManager(context)
        val lines = buildString {
            for (i in 1..50_000) {
                append("def fn_").append(i).append("(x): return x + ").append(i).append('\n')
            }
        }
        var lineCount = 0
        var elapsedMs = 0L
        composeRule.runOnUiThread {
            val t0 = System.nanoTime()
            val editor = CodeEditor(context)
            editor.setEditorLanguage(langMgr.createLanguage(CodeLanguage.PYTHON, tabWidth = 4))
            editor.setText(lines)
            editor.setSelection(49_950, 0, true)
            elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            lineCount = editor.text.lineCount
            editor.release()
        }
        assertTrue("Expected >= 50000 lines, got $lineCount", lineCount >= 50_000)
        assertTrue("50k line bind took too long: ${elapsedMs}ms", elapsedMs < 5_000L)
    }

    @Test
    fun spike3b_tier1NativeExecutablesRunOnDevice() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatchers = DefaultCodeForgeDispatchers()
        val fileRepo = ProjectFileRepository(context, dispatchers)
        val runtimeMgr = DynamicRuntimeManager(context)
        val runner = NativeExecRunner(context, runtimeMgr, fileRepo, dispatchers)

        val workDir = File(context.filesDir, "spike3b_test").apply {
            deleteRecursively()
            mkdirs()
        }
        val pyFile = File(workDir, "test.py").apply { writeText("print('PY_OK', 6 * 7)\n") }
        val jsFile = File(workDir, "test.js").apply { writeText("console.log('JS_OK', 21 + 21);\n") }
        val cFile = File(workDir, "test.c").apply {
            writeText("#include <stdio.h>\nint main(void){ printf(\"C_OK\\n\"); return 0; }\n")
        }
        val luaFile = File(workDir, "test.lua").apply { writeText("print('LUA_OK', 40 + 2)\n") }
        val root = ProjectRoot(
            rootUriString = android.net.Uri.fromFile(workDir).toString(),
            name = "spike3b",
            isSafTree = false,
            localPath = workDir.absolutePath,
        )

        suspend fun runAndCollect(file: File, lang: CodeLanguage): Pair<Int, String> {
            val events = runner.run(
                RunRequest(
                    fileUriString = android.net.Uri.fromFile(file).toString(),
                    fileName = file.name,
                    relativePath = file.name,
                    language = lang,
                    projectRoot = root,
                    timeoutSeconds = 15,
                ),
            ).toList()
            val out = events.filterIsInstance<RunEvent.Stdout>()
                .joinToString("") { it.bytes.toString(Charsets.UTF_8) }
            val err = events.filterIsInstance<RunEvent.Stderr>()
                .joinToString("") { it.bytes.toString(Charsets.UTF_8) }
            val exit = events.filterIsInstance<RunEvent.Exit>().lastOrNull()?.code ?: -99
            assertTrue("Run failed for ${file.name}: err=$err events=$events", exit == 0)
            return exit to out
        }

        val (_, pyOut) = runAndCollect(pyFile, CodeLanguage.PYTHON)
        assertTrue("Unexpected pyOut=$pyOut", pyOut.contains("PY_OK 42"))

        val (_, jsOut) = runAndCollect(jsFile, CodeLanguage.JAVASCRIPT)
        assertTrue("Unexpected jsOut=$jsOut", jsOut.contains("JS_OK 42"))

        val (_, cOut) = runAndCollect(cFile, CodeLanguage.C)
        assertTrue("Unexpected cOut=$cOut", cOut.contains("C_OK"))

        val (_, luaOut) = runAndCollect(luaFile, CodeLanguage.LUA)
        assertTrue("Unexpected luaOut=$luaOut", luaOut.contains("LUA_OK\t42"))
    }

    @Test
    fun spike3c_lruCacheAcceleratesDirectoryReads() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dispatchers = DefaultCodeForgeDispatchers()
        val fileRepo = ProjectFileRepository(context, dispatchers)
        val dir = File(context.filesDir, "spike3c_cache").apply {
            deleteRecursively()
            mkdirs()
        }
        repeat(150) { idx ->
            File(dir, "file_$idx.py").writeText("x = $idx\n")
        }
        val uri = android.net.Uri.fromFile(dir).toString()
        val cold = fileRepo.listChildren(uri, "", forceRefresh = true)
        assertTrue(cold is AppResult.Success && cold.value.size == 150)

        val t0 = System.nanoTime()
        val warm = fileRepo.listChildren(uri, "", forceRefresh = false)
        val warmUs = (System.nanoTime() - t0) / 1_000L
        assertTrue(warm is AppResult.Success && warm.value.size == 150)
        assertTrue("Warm LRU listing took ${warmUs}us", warmUs < 50_000L)
    }

    @Test
    fun e2e_onboardingSampleProjectRunAllLanguagesAndSwitchTheme() {
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithText("Create Sample Project (Python / C / JS / Lua / HTML)")
                .fetchSemanticsNodes().isNotEmpty() ||
                composeRule.onAllNodesWithContentDescription("Run active file")
                    .fetchSemanticsNodes().isNotEmpty()
        }
        // If onboarding is visible, create the sample project
        val hasOnboarding = composeRule
            .onAllNodesWithText("Create Sample Project (Python / C / JS / Lua / HTML)")
            .fetchSemanticsNodes()
            .isNotEmpty()
        if (hasOnboarding) {
            composeRule.onNodeWithText("Create Sample Project (Python / C / JS / Lua / HTML)")
                .performClick()
        }

        // Open sample project & run Python, C (TinyCC -run), JS (QuickJS), Lua 5.4, plus UI navigation
        fun openFileViaPaletteAndRun(query: String, subtitlePath: String, expectedOutput: String) {
            val fileName = subtitlePath.substringAfterLast('/')
            composeRule.onNodeWithText("⌘K").performClick()
            composeRule.onAllNodes(hasSetTextAction()).onLast().performTextInput(query)
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithText(subtitlePath).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onAllNodesWithText(subtitlePath).onLast().performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithText(fileName).fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodesWithContentDescription("Run active file").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithContentDescription("Run active file").performClick()
            composeRule.waitUntil(10_000L) {
                composeRule.onAllNodesWithText(expectedOutput, substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        }

        // Wait for Run button & execute Python sample
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithContentDescription("Run active file").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Run active file").performClick()
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithText("[0] Hello from CodeForge!", substring = true)
                .fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithContentDescription("Run active file").fetchSemanticsNodes().isNotEmpty()
        }

        openFileViaPaletteAndRun("hello.c", "src/hello.c", "Hello from TinyCC in CodeForge!")
        openFileViaPaletteAndRun("app.js", "src/app.js", "QuickJS -> CodeForge -> Offline IDE")
        openFileViaPaletteAndRun("init.lua", "src/init.lua", "fib(10) =\t55")

        // Open index.html and trigger local Web Preview server (Tier 3)
        composeRule.onNodeWithText("⌘K").performClick()
        composeRule.onAllNodes(hasSetTextAction()).onLast().performTextInput("index.html")
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasText("index.html") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodes(hasText("index.html") and hasClickAction()).onFirst().performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithText("Preview").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Run active file").performClick()
        try {
            composeRule.waitUntil(15_000L) {
                composeRule.onAllNodesWithText("127.0.0.1", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
        } catch (t: Throwable) {
            throw AssertionError("Preview wait timed out. Tree:\n" + composeRule.onRoot().printToString(), t)
        }

        // Verify Problems tab & close bottom sheet
        composeRule.onNodeWithText("Problems").performClick()
        composeRule.onNodeWithContentDescription("Close bottom sheet").performClick()

        // Tap a Symbol Rail key
        composeRule.onNodeWithText("TAB").assertIsDisplayed().performClick()

        // Open Settings, switch theme to Tokyo Night, return to editor
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.onNodeWithText("Tokyo Night").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("Back to editor").performClick()
        composeRule.onNodeWithContentDescription("Run active file").assertIsDisplayed()
    }
}
