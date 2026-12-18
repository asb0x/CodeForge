package io.codeforge.android.core.aiactions

import android.net.Uri
import io.codeforge.android.core.aiactions.chat.AiChatUseCase
import io.codeforge.android.core.aiactions.diff.PatchApplier
import io.codeforge.android.core.aiactions.diff.PatchApplyResult
import io.codeforge.android.core.aiactions.diff.UnifiedDiffEngine
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import io.mockk.coEvery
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

class DiffAndPatchTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatchers = object : CodeForgeDispatchers {
        override val io: CoroutineDispatcher = Dispatchers.Unconfined
        override val default: CoroutineDispatcher = Dispatchers.Unconfined
        override val main: CoroutineDispatcher = Dispatchers.Unconfined
    }

    @Test
    fun `unified diff splits hunks and applies only accepted hunks`() {
        val original = (1..20).joinToString("\n") { "line_$it" } + "\n"
        val proposed = (1..20).joinToString("\n") { idx ->
            when (idx) {
                2 -> "line_2_modified"
                18 -> "line_18_modified"
                else -> "line_$idx"
            }
        } + "\n"

        val proposal = UnifiedDiffEngine.createProposal(
            fileUriString = "file:///proj/Sample.kt",
            relativePath = "Sample.kt",
            originalContent = original,
            proposedContent = proposed,
        )

        assertEquals(2, proposal.hunks.size)
        // Reject second hunk, accept first hunk only
        val partial = proposal.toggleHunk(proposal.hunks[1].id)
        val result = UnifiedDiffEngine.applyAcceptedHunks(original, partial.hunks)

        assertTrue("line_2_modified" in result)
        assertFalse("line_18_modified" in result)
        assertTrue("line_18" in result)
    }

    @Test
    fun `patch applier applies atomically, detects stale file hash, and restores via undo`() = runTest {
        val projectDir = tempFolder.newFolder("proj")
        val targetFile = File(projectDir, "Main.kt").apply {
            writeText("fun greet() = \"hi\"\n")
        }
        val undoDir = tempFolder.newFolder("undo")
        val root = ProjectRoot(
            rootUriString = "file://${projectDir.absolutePath}",
            name = "proj",
            isSafTree = false,
            localPath = projectDir.absolutePath,
        )

        val fileRepo = mockk<ProjectFileRepository>()
        coEvery { fileRepo.readTextFile(any(), any()) } answers {
            AppResult.Success(targetFile.readText())
        }
        coEvery { fileRepo.writeTextFile(any(), any()) } answers {
            targetFile.writeText(secondArg())
            AppResult.Success(Unit)
        }

        val uriStr = "file://${targetFile.absolutePath}"
        val proposal = UnifiedDiffEngine.createProposal(
            fileUriString = uriStr,
            relativePath = "Main.kt",
            originalContent = "fun greet() = \"hi\"\n",
            proposedContent = "fun greet() = \"hello\"\n",
        )

        val applier = PatchApplier(undoDir, fileRepo, testDispatchers)

        // Happy apply
        val applied = applier.applyPatch(proposal, root)
        assertTrue(applied is PatchApplyResult.Applied)
        assertEquals("fun greet() = \"hello\"\n", targetFile.readText())

        // Stale-patch detection: re-applying old proposal after file changed fails with Stale
        val stale = applier.applyPatch(proposal, root)
        assertTrue(stale is PatchApplyResult.Stale)

        // Undo restores exact original content
        val snapshot = (applied as PatchApplyResult.Applied).snapshot
        val undone = applier.undo(snapshot)
        assertTrue(undone is AppResult.Success)
        assertEquals("fun greet() = \"hi\"\n", targetFile.readText())
    }

    @Test
    fun `patch applier blocks path traversal outside project root`() = runTest {
        val projectDir = tempFolder.newFolder("proj_sec")
        val undoDir = tempFolder.newFolder("undo_sec")
        val root = ProjectRoot("file://${projectDir.absolutePath}", "proj", false, projectDir.absolutePath)
        val fileRepo = mockk<ProjectFileRepository>()
        val applier = PatchApplier(undoDir, fileRepo, testDispatchers)

        val evilProposal = UnifiedDiffEngine.createProposal(
            fileUriString = "file:///etc/passwd",
            relativePath = "../../etc/passwd",
            originalContent = "a\n",
            proposedContent = "b\n",
        )
        val res = applier.applyPatch(evilProposal, root)
        assertTrue(res is PatchApplyResult.Failed)
    }

    @Test
    fun `replaceLineRange cleanly substitutes selected span`() {
        val original = "alpha\nbeta gamma\ndelta"
        val updated = AiChatUseCase.replaceLineRange(
            originalFile = original,
            startLineOneBased = 2,
            startColOneBased = 6,
            endLineOneBased = 2,
            endColOneBased = 11,
            replacement = "OMEGA",
        )
        assertEquals("alpha\nbeta OMEGA\ndelta", updated)
    }
}
