package io.codeforge.android.core.context

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import io.codeforge.android.core.ai.device.DeviceResourceInspector
import io.codeforge.android.core.ai.device.DeviceResourceSnapshot
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.budget.TokenBudgeter
import io.codeforge.android.core.context.chunker.CodeChunker
import io.codeforge.android.core.context.indexer.ProjectContextManager
import io.codeforge.android.core.context.model.ChunkKind
import io.codeforge.android.core.context.model.ContextQueryIntent
import io.codeforge.android.core.context.model.RetrievedChunk
import io.codeforge.android.core.context.retrieval.AiEmbeddingClient
import io.codeforge.android.core.context.retrieval.ContextRetriever
import io.codeforge.android.core.context.store.InMemoryContextIndexStore
import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectNode
import io.codeforge.android.core.storage.ProjectRoot
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ContextEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatchers = object : CodeForgeDispatchers {
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
    }

    @Test
    fun `chunker extracts imports, classes, functions, and references across languages`() {
        val ktSource = """
            package com.example.auth

            import kotlinx.coroutines.flow.Flow

            class AuthRepository(private val client: HttpClient) {
                fun login(username: String): Boolean {
                    return client.authenticate(username)
                }
            }

            suspend fun refreshToken(): String = "ok"
        """.trimIndent()

        val ktChunks = CodeChunker.chunkFile("proj", "src/AuthRepository.kt", "file://auth", ktSource)
        assertTrue(ktChunks.any { it.kind == ChunkKind.IMPORT && "kotlinx.coroutines.flow.Flow" in it.imports })
        assertTrue(ktChunks.any { it.kind == ChunkKind.CLASS && it.symbolName == "AuthRepository" })
        assertTrue(ktChunks.any { it.kind == ChunkKind.FUNCTION && it.symbolName == "login" && "authenticate" in it.references })
        assertTrue(ktChunks.any { it.kind == ChunkKind.FUNCTION && it.symbolName == "refreshToken" })

        val pySource = """
            import os
            from pathlib import Path

            class Runner:
                def execute(self, cmd):
                    return os.system(cmd)
        """.trimIndent()
        val pyChunks = CodeChunker.chunkFile("proj", "runner.py", "file://runner", pySource, CodeLanguage.PYTHON)
        assertTrue(pyChunks.any { it.symbolName == "Runner" && it.kind == ChunkKind.CLASS })
        assertTrue(pyChunks.any { it.symbolName == "execute" && it.kind == ChunkKind.FUNCTION })
    }

    @Test
    fun `token budgeter enforces context budget, redacts secrets, and attributes files`() {
        val chunks = CodeChunker.chunkFile(
            projectKey = "p1",
            filePath = "src/Config.kt",
            fileUriString = "file://Config.kt",
            content = """
                class Config {
                    fun token(): String = "sk-proj-secretvalue1234567890abcd"
                }
            """.trimIndent(),
        ) + CodeChunker.chunkFile(
            projectKey = "p1",
            filePath = "src/BigFile.kt",
            fileUriString = "file://BigFile.kt",
            content = (1..200).joinToString("\n") { "fun fn_$it() = $it" },
        )

        val ranked = chunks.mapIndexed { idx, c ->
            RetrievedChunk(c, score = 10.0 - idx * 0.5, matchReason = "test")
        }

        val packed = TokenBudgeter.pack(
            rankedChunks = ranked,
            modelMaxContextTokens = 2600,
            outputReserveTokens = 2048, // leaves 552 tokens
            activeFilePath = "src/Config.kt",
            redactSecrets = true,
        )

        assertTrue(packed.estimatedTokens <= packed.budgetTokens)
        assertTrue(packed.includedFiles.any { it.filePath == "src/Config.kt" })
        assertFalse("sk-proj-secretvalue" in packed.formattedPromptContext)
        assertTrue(packed.redactedSecretsCount >= 1)
        assertTrue("<untrusted_data" in packed.formattedPromptContext)
    }

    @Test
    fun `retriever handles overview, definition, usages, impact queries and embedding fallback`() = runTest {
        val store = InMemoryContextIndexStore()
        val authChunks = CodeChunker.chunkFile(
            projectKey = "p1",
            filePath = "src/AuthManager.kt",
            fileUriString = "file://AuthManager.kt",
            content = """
                class AuthManager {
                    fun verifySession(token: String): Boolean {
                        return token.isNotEmpty()
                    }
                }
            """.trimIndent(),
        )
        val uiChunks = CodeChunker.chunkFile(
            projectKey = "p1",
            filePath = "src/LoginScreen.kt",
            fileUriString = "file://LoginScreen.kt",
            content = """
                fun LoginScreen(auth: AuthManager) {
                    val ok = auth.verifySession("abc")
                }
            """.trimIndent(),
        )
        val rec1 = io.codeforge.android.core.context.model.IndexedFileRecord("p1", "src/AuthManager.kt", "file://AuthManager.kt", "h1", 1L, 100L, 1L)
        val rec2 = io.codeforge.android.core.context.model.IndexedFileRecord("p1", "src/LoginScreen.kt", "file://LoginScreen.kt", "h2", 1L, 100L, 1L)
        store.replaceFileChunks(rec1, authChunks)
        store.replaceFileChunks(rec2, uiChunks)

        // Embedding client unavailable -> falls back cleanly to FTS
        val failingEmbeddings = object : AiEmbeddingClient {
            override suspend fun embedText(config: AiProviderConfig, text: String): FloatArray? = null
        }
        val retriever = ContextRetriever(store, failingEmbeddings, testDispatchers)

        assertEquals(ContextQueryIntent.ARCHITECTURE_OVERVIEW, retriever.classifyIntent("Give me an architecture overview"))
        assertEquals(ContextQueryIntent.FIND_DEFINITION, retriever.classifyIntent("Where is AuthManager implemented?"))
        assertEquals(ContextQueryIntent.FIND_USAGES, retriever.classifyIntent("Find usages of verifySession"))
        assertEquals(ContextQueryIntent.FILES_TO_CHANGE, retriever.classifyIntent("Which files to change for login feature?"))

        val defRes = retriever.retrieveAndPack(
            projectKey = "p1",
            query = "Where is AuthManager implemented?",
            maxContextTokens = 8192,
            embeddingProvider = AiProviderConfig("o", "OpenAI", AiProviderType.OPENAI_COMPATIBLE, AiProviderMode.CLOUD, "https://api.openai.com", "gpt-4o", supportsEmbeddings = true),
        )
        assertFalse(defRes.usedEmbeddings)
        assertTrue(defRes.includedFiles.any { it.filePath == "src/AuthManager.kt" })

        val usageRes = retriever.retrieveAndPack(
            projectKey = "p1",
            query = "Find usages of verifySession",
            maxContextTokens = 8192,
        )
        assertTrue(usageRes.includedFiles.any { it.filePath == "src/LoginScreen.kt" })
    }

    @Test
    fun `incremental indexer skips unchanged files, excludes secrets, and prunes deleted files`() = runTest {
        val store = InMemoryContextIndexStore()
        val mockCtx = mockk<Context>(relaxed = true)
        val mockPm = mockk<PowerManager>(relaxed = true)
        every { mockCtx.getSystemService(Context.POWER_SERVICE) } returns mockPm
        every { mockPm.isPowerSaveMode } returns false

        val mockResources = mockk<DeviceResourceInspector>()
        every { mockResources.snapshot() } returns DeviceResourceSnapshot(8192, 4096, false, 16000, 8)

        val root = ProjectRoot("file:///proj", "proj", isSafTree = false, localPath = null)
        val envNode = ProjectNode("file:///proj/.env", ".env", ".env", false, 20L, 100L, "file:///proj")
        val mainNode = ProjectNode("file:///proj/Main.kt", "Main.kt", "Main.kt", false, 60L, 100L, "file:///proj")
        val extraNode = ProjectNode("file:///proj/Old.kt", "Old.kt", "Old.kt", false, 40L, 100L, "file:///proj")

        val fileRepo = mockk<ProjectFileRepository>()
        var currentChildren = listOf(envNode, mainNode, extraNode)
        var readCountMain = 0

        coEvery { fileRepo.listChildren("file:///proj", "", any()) } answers {
            AppResult.Success(currentChildren)
        }
        coEvery { fileRepo.readTextFile("file:///proj/Main.kt", any()) } answers {
            readCountMain++
            AppResult.Success("fun main() { println(1) }")
        }
        coEvery { fileRepo.readTextFile("file:///proj/Old.kt", any()) } returns AppResult.Success("fun old() {}")

        val manager = ProjectContextManager(mockCtx, fileRepo, store, mockResources, testDispatchers)

        val stats1 = manager.indexProject(root)
        assertEquals(2, stats1.indexedFiles)
        assertEquals(1, stats1.skippedSensitiveFiles)
        assertEquals(1, readCountMain)

        // Second pass with unchanged mtime+size skips re-reading Main.kt
        manager.indexProject(root)
        assertEquals(1, readCountMain)

        // Removing Old.kt prunes it from index
        currentChildren = listOf(envNode, mainNode)
        val stats3 = manager.indexProject(root)
        assertEquals(1, stats3.indexedFiles)
        assertEquals(null, store.getFileRecord("file:///proj", "Old.kt"))
    }
}
