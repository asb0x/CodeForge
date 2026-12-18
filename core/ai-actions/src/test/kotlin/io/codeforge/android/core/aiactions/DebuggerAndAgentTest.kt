package io.codeforge.android.core.aiactions

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiModelInfo
import io.codeforge.android.core.ai.model.AiPrivacyBadge
import io.codeforge.android.core.ai.model.AiProvider
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.ai.provider.AiProviderFactory
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.aiactions.agent.AgentPhase
import io.codeforge.android.core.aiactions.agent.AgentRunConfig
import io.codeforge.android.core.aiactions.agent.AgentToolExecutor
import io.codeforge.android.core.aiactions.agent.AgentToolOutcome
import io.codeforge.android.core.aiactions.agent.AiAgentOrchestrator
import io.codeforge.android.core.aiactions.debug.TraceAndErrorParser
import io.codeforge.android.core.aiactions.diff.PatchApplier
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.model.PackedContext
import io.codeforge.android.core.context.retrieval.ContextRetriever
import io.codeforge.android.core.git.GitRepository
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DebuggerAndAgentTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatchers = object : CodeForgeDispatchers {
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
    }

    @Test
    fun `trace parser extracts python, C, JVM, and lua error locations`() {
        val pyTrace = """
            Traceback (most recent call last):
              File "src/main.py", line 14, in run
                print(x)
            NameError: name 'x' is not defined
        """.trimIndent()
        val parsedPy = TraceAndErrorParser.parse(pyTrace)
        assertEquals("src/main.py", parsedPy.primaryFrame?.filePath)
        assertEquals(14, parsedPy.primaryFrame?.line)
        assertTrue("NameError" in parsedPy.errorSummary)

        val cTrace = "src/hello.c:8:5: error: expected ';' before 'return'"
        val parsedC = TraceAndErrorParser.parse(cTrace)
        assertEquals("src/hello.c", parsedC.primaryFrame?.filePath)
        assertEquals(8, parsedC.primaryFrame?.line)
        assertEquals(5, parsedC.primaryFrame?.column)

        val jvmTrace = "at io.codeforge.Main.greet(Main.kt:42)"
        val parsedJvm = TraceAndErrorParser.parse(jvmTrace)
        assertEquals("Main.kt", parsedJvm.primaryFrame?.filePath)
        assertEquals(42, parsedJvm.primaryFrame?.line)

        val luaTrace = "lua: init.lua:9: attempt to call a nil value"
        val parsedLua = TraceAndErrorParser.parse(luaTrace)
        assertEquals("init.lua", parsedLua.primaryFrame?.filePath)
        assertEquals(9, parsedLua.primaryFrame?.line)
    }

    @Test
    fun `agent tool executor gates edits, destructive commands, and sensitive files`() = runTest {
        val projDir = tempFolder.newFolder("agent_proj")
        val appDir = tempFolder.newFolder("app_files")
        val mainFile = File(projDir, "main.py").apply { writeText("print('old')\n") }
        File(projDir, ".env").writeText("API_KEY=secret")
        val root = ProjectRoot("file://${projDir.absolutePath}", "agent_proj", false, projDir.absolutePath)

        val fileRepo = mockk<ProjectFileRepository>()
        coEvery { fileRepo.readTextFile(any(), any()) } answers {
            val uri = firstArg<String>()
            val path = uri.removePrefix("file://")
            AppResult.Success(File(path).readText())
        }
        val retriever = mockk<ContextRetriever>()
        coEvery { retriever.retrieveAndPack(any(), any(), any(), any(), any(), any(), any()) } returns
            PackedContext("", emptyList(), emptyList(), 0, 1000, 0, false)
        val gitRepo = mockk<GitRepository>()

        val executor = AgentToolExecutor(fileRepo, retriever, gitRepo, testDispatchers)

        // propose_edit must NOT write directly
        val editOutcome = executor.executeTool(
            rawCall = AiToolCall(
                id = "1",
                name = "propose_edit",
                argumentsJson = buildJsonObject {
                    put("path", "main.py")
                    put("replacement_content", "print('new')\n")
                },
            ),
            projectRoot = root,
            appFilesDir = appDir,
            privacyRules = ProjectPrivacyRules(),
            redactSecrets = true,
        )
        assertTrue(editOutcome is AgentToolOutcome.NeedsPatchApproval)
        assertEquals("print('old')\n", mainFile.readText())

        // Destructive rm -rf requires approval with isDestructive=true
        val cmdOutcome = executor.executeTool(
            rawCall = AiToolCall(
                id = "2",
                name = "run_command",
                argumentsJson = buildJsonObject {
                    put("executable", "rm")
                    put("args", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("-rf")); add(kotlinx.serialization.json.JsonPrimitive("build")) })
                },
            ),
            projectRoot = root,
            appFilesDir = appDir,
            privacyRules = ProjectPrivacyRules(),
            redactSecrets = true,
        )
        assertTrue(cmdOutcome is AgentToolOutcome.NeedsCommandApproval && cmdOutcome.approval.isDestructive)

        // Sensitive .env read is blocked
        val envRead = executor.executeTool(
            rawCall = AiToolCall(
                id = "3",
                name = "read_file",
                argumentsJson = buildJsonObject { put("path", ".env") },
            ),
            projectRoot = root,
            appFilesDir = appDir,
            privacyRules = ProjectPrivacyRules(),
            redactSecrets = true,
        )
        assertTrue(envRead is AgentToolOutcome.Observation && "denied" in envRead.output.lowercase())
    }

    @Test
    fun `agent orchestrator requires diff approval before applying edit and completes`() = runTest {
        val projDir = tempFolder.newFolder("orch_proj")
        val appDir = tempFolder.newFolder("orch_app")
        val undoDir = tempFolder.newFolder("orch_undo")
        val mainFile = File(projDir, "app.py").apply { writeText("x = 1\n") }
        val root = ProjectRoot("file://${projDir.absolutePath}", "orch_proj", false, projDir.absolutePath)

        val fileRepo = mockk<ProjectFileRepository>()
        coEvery { fileRepo.readTextFile(any(), any()) } answers {
            AppResult.Success(mainFile.readText())
        }
        coEvery { fileRepo.writeTextFile(any(), any()) } answers {
            mainFile.writeText(secondArg())
            AppResult.Success(Unit)
        }

        val executor = AgentToolExecutor(fileRepo, mockk(relaxed = true), mockk(relaxed = true), testDispatchers)
        val applier = PatchApplier(undoDir, fileRepo, testDispatchers)

        val cfg = AiProviderConfig("mock", "Mock", AiProviderType.OPENAI_COMPATIBLE, AiProviderMode.LOCAL_NETWORK, "http://127.0.0.1:1234", "m")
        var turn = 0
        val fakeProvider = object : AiProvider {
            override val config = cfg
            override fun capabilities() = AiCapabilities(true, true, false, true, 8192)
            override suspend fun listModels(): AppResult<List<AiModelInfo>> = AppResult.Success(emptyList())
            override suspend fun testConnection() = AppResult.Success("ok")
            override fun chat(request: AiRequest): Flow<AiEvent> = flow {
                turn++
                emit(AiEvent.Started(AiPrivacyBadge.Local("LOCAL"), "m"))
                if (turn == 1) {
                    emit(AiEvent.TextDelta("PLAN:\n1. Update app.py\n2. Summarize"))
                    emit(
                        AiEvent.ToolCall(
                            AiToolCall(
                                id = "c1",
                                name = "propose_edit",
                                argumentsJson = buildJsonObject {
                                    put("path", "app.py")
                                    put("replacement_content", "x = 42\n")
                                },
                            ),
                        ),
                    )
                    emit(AiEvent.Usage(AiUsage(50, 20)))
                } else {
                    emit(AiEvent.TextDelta("SUMMARY: Updated x to 42."))
                    emit(AiEvent.Usage(AiUsage(60, 15)))
                }
                emit(AiEvent.Completed("stop"))
            }
        }
        val factory = mockk<AiProviderFactory>()
        every { factory.create(cfg) } returns fakeProvider

        val orchestrator = AiAgentOrchestrator(factory, executor, applier, testDispatchers)
        val job = launch {
            orchestrator.runGoal("Set x to 42", cfg, root, appDir, AgentRunConfig(maxIterations = 4))
        }

        // Wait until orchestrator reaches AWAITING_PATCH_APPROVAL
        orchestrator.state.first { it.phase == AgentPhase.AWAITING_PATCH_APPROVAL }
        // File must still be untouched before approval
        assertEquals("x = 1\n", mainFile.readText())

        orchestrator.resolvePatchApproval(true)
        job.join()

        assertEquals(AgentPhase.COMPLETED, orchestrator.state.value.phase)
        assertEquals("x = 42\n", mainFile.readText())
        assertFalse(orchestrator.state.value.planSteps.isEmpty())
    }
}
