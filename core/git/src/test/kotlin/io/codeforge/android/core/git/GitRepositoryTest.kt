package io.codeforge.android.core.git

import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GitRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `init stage commit branch checkout and diff work on local directory`() = runBlocking {
        val repoDir = tempFolder.newFolder("sample_repo")
        val dispatchers = object : CodeForgeDispatchers {
            override val io = Dispatchers.IO
            override val default = Dispatchers.Default
            override val main = Dispatchers.Unconfined
        }
        val repo = GitRepository(
            fileRepository = ProjectFileRepository(
                context = mockk(relaxed = true),
                dispatchers = dispatchers,
            ),
            credentialStore = GitCredentialStore(
                context = mockk(relaxed = true),
                dispatchers = dispatchers,
            ),
            dispatchers = dispatchers,
        )
        val initRes = repo.init(repoDir)
        assertTrue((initRes as? AppResult.Error)?.let { "${it.message}: ${it.cause}" } ?: "ok", initRes is AppResult.Success)
        File(repoDir, "main.py").writeText("print('v1')\n")
        assertTrue(repo.stage(repoDir, "." ) is AppResult.Success)
        val commitRes = repo.commit(repoDir, "initial commit", "Ada", "ada@codeforge.local")
        assertTrue(commitRes is AppResult.Success)

        File(repoDir, "main.py").writeText("print('v2-updated')\n")
        val diffRes = repo.diff(repoDir, "main.py")
        assertTrue((diffRes as? AppResult.Error)?.message ?: "ok", diffRes is AppResult.Success)
        val diffText = (diffRes as AppResult.Success).value
        assertTrue("Unexpected diff: $diffText", diffText.contains("+print('v2-updated')"))

        assertTrue(repo.checkoutBranch(repoDir, "feature/ui", createIfMissing = true) is AppResult.Success)
        val root = ProjectRoot("file://${repoDir.absolutePath}", "sample_repo", isSafTree = false, localPath = repoDir.absolutePath)
        val summary = (repo.summary(root, tempFolder.newFolder("staging")) as AppResult.Success).value
        assertEquals("feature/ui", summary.currentBranch)
        assertEquals(1, summary.recentCommits.size)
        assertEquals("initial commit", summary.recentCommits.first().message)
    }
}
