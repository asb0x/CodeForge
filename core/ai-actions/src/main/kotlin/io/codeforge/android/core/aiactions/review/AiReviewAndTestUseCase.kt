package io.codeforge.android.core.aiactions.review

import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiMessage
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.provider.AiProviderFactory
import io.codeforge.android.core.ai.security.PromptGuard
import io.codeforge.android.core.ai.security.SecretScanner
import io.codeforge.android.core.aiactions.diff.UnifiedDiffEngine
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.git.GitRepository
import io.codeforge.android.core.runtime.RunEvent
import io.codeforge.android.core.runtime.RunRequest
import io.codeforge.android.core.runtime.RunnerRegistry
import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class ReviewOutcome(
    val markdownReport: String,
    val staticFindingsCount: Int,
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
)

data class GeneratedTestsResult(
    val testFileName: String,
    val testRelativePath: String,
    val testCode: String,
    val coverageReport: HeuristicCoverageReport,
    val runOutput: String? = null,
    val runExitCode: Int? = null,
    val errorMessage: String? = null,
)

/**
 * S8 Review & Test Generation use-cases:
 * - Reviews Git diffs or active files for bugs, security issues, duplication, and performance.
 * - Generates unit tests for the active file/selection, saves upon user action, runs through
 *   existing Tier 1/Tier 2 runners, and reports heuristic coverage gaps.
 */
@Singleton
class AiReviewAndTestUseCase @Inject constructor(
    private val providerFactory: AiProviderFactory,
    private val gitRepository: GitRepository,
    private val fileRepository: ProjectFileRepository,
    private val runnerRegistry: RunnerRegistry,
    private val dispatchers: CodeForgeDispatchers,
) {
    fun reviewGitDiffOrFile(
        projectRoot: ProjectRoot?,
        appFilesDir: File,
        activeTab: EditorTabState?,
        providerConfig: AiProviderConfig,
        preferGitDiff: Boolean,
        redactSecrets: Boolean = true,
    ): Flow<ReviewOutcome> = flow {
        val diffText = if (preferGitDiff && projectRoot != null) {
            val dir = gitRepository.resolveWorkingDir(projectRoot, appFilesDir)
            (gitRepository.diff(dir) as? AppResult.Success)?.value.orEmpty()
        } else {
            ""
        }

        val (targetLabel, rawTarget) = when {
            diffText.isNotBlank() -> "Git Working Diff" to diffText
            activeTab != null -> activeTab.relativePath to activeTab.content
            else -> {
                emit(ReviewOutcome("No Git diff or active file available to review.", 0, errorMessage = "Nothing to review"))
                return@flow
            }
        }

        val staticFindings = StaticReviewAnalyzer.scanCodeForSecurityIssues(rawTarget)
        val safeContent = if (redactSecrets) SecretScanner.scanAndRedact(rawTarget).redactedText else rawTarget

        emit(
            ReviewOutcome(
                markdownReport = StaticReviewAnalyzer.formatReportMarkdown(targetLabel, staticFindings, "Generating AI review..."),
                staticFindingsCount = staticFindings.size,
                isStreaming = true,
            ),
        )

        val system = """
            You are a senior security & software engineer performing a focused code review.
            Analyze ONLY for:
            1. Bugs & edge-case failures
            2. Security issues (injection, hardcoded secrets, insecure storage/crypto, unsafe WebView/intents/exported components)
            3. Duplication & maintainability
            4. Performance & memory concerns
            Output concise Markdown bullet sections with exact line/file references.
            ${PromptGuard.UNTRUSTED_DATA_POLICY}
        """.trimIndent()

        val userPrompt = "Review target ($targetLabel):\n" +
            PromptGuard.wrapUntrusted("review_target", targetLabel, safeContent.take(32_000))

        val provider = providerFactory.create(providerConfig)
        val aiBody = StringBuilder()
        var errMsg: String? = null

        provider.chat(
            AiRequest(
                messages = listOf(AiMessage(AiRole.SYSTEM, system), AiMessage(AiRole.USER, userPrompt)),
                modelId = providerConfig.defaultModelId,
                stream = true,
            ),
        ).collect { ev ->
            when (ev) {
                is AiEvent.TextDelta -> {
                    aiBody.append(ev.text)
                    emit(
                        ReviewOutcome(
                            markdownReport = StaticReviewAnalyzer.formatReportMarkdown(targetLabel, staticFindings, aiBody.toString()),
                            staticFindingsCount = staticFindings.size,
                            isStreaming = true,
                        ),
                    )
                }
                is AiEvent.Error -> errMsg = ev.error.message
                else -> Unit
            }
        }

        emit(
            ReviewOutcome(
                markdownReport = StaticReviewAnalyzer.formatReportMarkdown(targetLabel, staticFindings, aiBody.toString()),
                staticFindingsCount = staticFindings.size,
                isStreaming = false,
                errorMessage = errMsg,
            ),
        )
    }.flowOn(dispatchers.io)

    suspend fun generateTestsForTab(
        tab: EditorTabState,
        selectedText: String?,
        providerConfig: AiProviderConfig,
        redactSecrets: Boolean = true,
    ): GeneratedTestsResult {
        val (testName, frameworkHint) = suggestTestFileAndFramework(tab.fileName, tab.language)
        val targetCode = selectedText?.takeIf { it.isNotBlank() } ?: tab.content
        val safeCode = if (redactSecrets) SecretScanner.scanAndRedact(targetCode).redactedText else targetCode

        val system = """
            You are a senior test engineer. Generate self-contained unit tests using $frameworkHint.
            Return ONLY the complete runnable test file inside a single fenced code block.
            ${PromptGuard.UNTRUSTED_DATA_POLICY}
        """.trimIndent()

        val prompt = buildString {
            append("Generate unit tests for `").append(tab.relativePath).append("` (").append(tab.language.displayName).append(").\n")
            append(PromptGuard.wrapUntrusted("source_code", tab.relativePath, safeCode.take(24_000)))
        }

        val provider = providerFactory.create(providerConfig)
        val out = StringBuilder()
        var errMsg: String? = null
        provider.chat(
            AiRequest(
                messages = listOf(AiMessage(AiRole.SYSTEM, system), AiMessage(AiRole.USER, prompt)),
                modelId = providerConfig.defaultModelId,
                stream = true,
            ),
        ).collect { ev ->
            when (ev) {
                is AiEvent.TextDelta -> out.append(ev.text)
                is AiEvent.Error -> errMsg = ev.error.message
                else -> Unit
            }
        }

        val testCode = if (errMsg == null && out.isNotBlank()) UnifiedDiffEngine.extractCodeBlock(out.toString()) else ""
        val coverage = StaticReviewAnalyzer.analyzeHeuristicCoverage(
            filePath = tab.relativePath,
            sourceContent = tab.content,
            testContent = testCode,
            language = tab.language,
        )
        val parentRel = tab.relativePath.substringBeforeLast('/', "")
        val testRel = if (parentRel.isEmpty()) testName else "$parentRel/$testName"

        return GeneratedTestsResult(
            testFileName = testName,
            testRelativePath = testRel,
            testCode = testCode,
            coverageReport = coverage,
            errorMessage = errMsg,
        )
    }

    suspend fun saveAndRunGeneratedTest(
        projectRoot: ProjectRoot?,
        sourceTab: EditorTabState,
        testFileName: String,
        testRelativePath: String,
        testCode: String,
        preferTermux: Boolean,
    ): Pair<Int?, String> {
        val lang = CodeLanguage.detect(testFileName)
        val runner = runnerRegistry.selectRunner(lang, preferTermux)
            ?: return null to "No local runner available for ${lang.displayName}."

        val createdUri: String? = if (projectRoot != null) {
            val parentRel = testRelativePath.substringBeforeLast('/', "")
            val parentUri = resolveParentUri(projectRoot, parentRel) ?: projectRoot.rootUriString
            val children = (fileRepository.listChildren(parentUri, parentRel, forceRefresh = true) as? AppResult.Success)?.value.orEmpty()
            val existing = children.firstOrNull { !it.isDirectory && it.name == testFileName }
            val uri = existing?.uriString ?: (fileRepository.createFile(parentUri, parentRel, testFileName) as? AppResult.Success)?.value?.uriString
            if (uri != null) {
                fileRepository.writeTextFile(uri, testCode)
            }
            uri
        } else {
            null
        }

        if (createdUri == null) {
            return null to "Could not save test file '$testRelativePath' in project."
        }

        val log = StringBuilder()
        var exitCode: Int? = null
        runner.run(
            RunRequest(
                fileUriString = createdUri,
                fileName = testFileName,
                relativePath = testRelativePath,
                language = lang,
                projectRoot = projectRoot,
                timeoutSeconds = 30,
                preferTermux = preferTermux,
            ),
        ).collect { ev ->
            when (ev) {
                is RunEvent.Info -> log.appendLine(ev.message)
                is RunEvent.Stdout -> log.append(ev.bytes.toString(Charsets.UTF_8))
                is RunEvent.Stderr -> log.append(ev.bytes.toString(Charsets.UTF_8))
                is RunEvent.Exit -> exitCode = ev.code
                is RunEvent.Failure -> log.appendLine("FAILURE: ${ev.message}")
            }
        }
        return exitCode to log.toString()
    }

    private suspend fun resolveParentUri(root: ProjectRoot, parentRel: String): String? {
        if (parentRel.isEmpty()) return root.rootUriString
        var uri = root.rootUriString
        var prefix = ""
        for (seg in parentRel.split('/').filter { it.isNotEmpty() }) {
            val children = (fileRepository.listChildren(uri, prefix) as? AppResult.Success)?.value.orEmpty()
            val dir = children.firstOrNull { it.isDirectory && it.name == seg } ?: return null
            uri = dir.uriString
            prefix = dir.relativePath
        }
        return uri
    }

    companion object {
        fun suggestTestFileAndFramework(fileName: String, language: CodeLanguage): Pair<String, String> {
            val base = fileName.substringBeforeLast('.')
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return when {
                ext == "kt" || ext == "kts" -> "${base}Test.kt" to "JUnit4 / kotlin.test"
                ext == "java" -> "${base}Test.java" to "JUnit4"
                language == CodeLanguage.PYTHON -> "test_${base}.py" to "Python unittest"
                language == CodeLanguage.JAVASCRIPT -> "${base}.test.js" to "Node/QuickJS assert tests"
                language == CodeLanguage.LUA -> "test_${base}.lua" to "Lua assert tests"
                language == CodeLanguage.C || language == CodeLanguage.CPP -> "test_${base}.$ext" to "C/C++ assert.h main() test"
                else -> "test_${base}.txt" to "unit tests"
            }
        }
    }
}
