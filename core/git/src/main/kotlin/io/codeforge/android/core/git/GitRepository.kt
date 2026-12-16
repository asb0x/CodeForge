package io.codeforge.android.core.git

import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.lib.BatchingProgressMonitor
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class GitFileStatus(
    val path: String,
    val stateLabel: String,
    val isStaged: Boolean,
)

data class GitCommitEntry(
    val shortId: String,
    val message: String,
    val author: String,
    val timestampSeconds: Int,
)

data class GitRepositorySummary(
    val isInitialized: Boolean,
    val currentBranch: String = "—",
    val branches: List<String> = emptyList(),
    val changes: List<GitFileStatus> = emptyList(),
    val recentCommits: List<GitCommitEntry> = emptyList(),
    val isStagedSafMirror: Boolean = false,
)

@Singleton
class GitRepository @Inject constructor(
    private val fileRepository: ProjectFileRepository,
    private val credentialStore: GitCredentialStore,
    private val dispatchers: CodeForgeDispatchers,
) {
    fun resolveWorkingDir(root: ProjectRoot, appFilesDir: File): File {
        if (!root.isSafTree && root.localPath != null) {
            return File(root.localPath)
        }
        val safeKey = root.rootUriString.hashCode().toUInt().toString(16)
        return File(appFilesDir, "git_staging/$safeKey")
    }

    suspend fun syncFromSaf(root: ProjectRoot, workingDir: File): AppResult<Int> =
        fileRepository.stageProjectToDirectory(root, workingDir)

    suspend fun summary(root: ProjectRoot, appFilesDir: File): AppResult<GitRepositorySummary> =
        withContext(dispatchers.io) {
            runCatching {
                val dir = resolveWorkingDir(root, appFilesDir)
                val gitDir = File(dir, ".git")
                if (!gitDir.exists()) {
                    return@runCatching GitRepositorySummary(
                        isInitialized = false,
                        isStagedSafMirror = root.isSafTree,
                    )
                }
                Git.open(dir).use { git ->
                    val branch = runCatching { git.repository.branch ?: "HEAD" }.getOrDefault("HEAD")
                    val branches = runCatching {
                        git.branchList().call().map { it.name.removePrefix("refs/heads/") }
                    }.getOrDefault(emptyList())

                    val status = git.status().call()
                    val changes = buildList {
                        status.added.forEach { add(GitFileStatus(it, "A", isStaged = true)) }
                        status.changed.forEach { add(GitFileStatus(it, "M", isStaged = true)) }
                        status.removed.forEach { add(GitFileStatus(it, "D", isStaged = true)) }
                        status.modified.forEach { add(GitFileStatus(it, "M", isStaged = false)) }
                        status.untracked.forEach { add(GitFileStatus(it, "?", isStaged = false)) }
                        status.missing.forEach { add(GitFileStatus(it, "D", isStaged = false)) }
                        status.conflicting.forEach { add(GitFileStatus(it, "!", isStaged = false)) }
                    }.sortedWith(compareBy<GitFileStatus> { !it.isStaged }.thenBy { it.path })

                    val commits = runCatching {
                        git.log().setMaxCount(20).call().map { c ->
                            GitCommitEntry(
                                shortId = c.name.take(7),
                                message = c.shortMessage,
                                author = c.authorIdent.name,
                                timestampSeconds = c.commitTime,
                            )
                        }
                    }.getOrDefault(emptyList())

                    GitRepositorySummary(
                        isInitialized = true,
                        currentBranch = branch,
                        branches = branches,
                        changes = changes,
                        recentCommits = commits,
                        isStagedSafMirror = root.isSafTree,
                    )
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(it.message ?: "Failed to read Git status", it) },
            )
        }

    suspend fun init(dir: File): AppResult<Unit> = withContext(dispatchers.io) {
        runCatching {
            dir.mkdirs()
            Git.init().setDirectory(dir).setInitialBranch("main").call().close()
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(it.message ?: "git init failed", it) },
        )
    }

    suspend fun stage(dir: File, filePattern: String): AppResult<Unit> = withContext(dispatchers.io) {
        runCatching {
            Git.open(dir).use { git ->
                git.add().addFilepattern(filePattern).call()
            }
            Unit
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(it.message ?: "git add failed", it) },
        )
    }

    suspend fun unstage(dir: File, filePattern: String): AppResult<Unit> = withContext(dispatchers.io) {
        runCatching {
            Git.open(dir).use { git ->
                git.reset().addPath(filePattern).call()
            }
            Unit
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(it.message ?: "git reset failed", it) },
        )
    }

    suspend fun commit(dir: File, message: String, authorName: String, authorEmail: String): AppResult<String> =
        withContext(dispatchers.io) {
            runCatching {
                require(message.isNotBlank()) { "Commit message cannot be empty" }
                Git.open(dir).use { git ->
                    val rev = git.commit()
                        .setMessage(message.trim())
                        .setAuthor(
                            authorName.ifBlank { "CodeForge User" },
                            authorEmail.ifBlank { "user@codeforge.local" },
                        )
                        .call()
                    rev.name.take(7)
                }
            }.fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { AppResult.Error(it.message ?: "git commit failed", it) },
            )
        }

    suspend fun diff(dir: File, path: String? = null): AppResult<String> = withContext(dispatchers.io) {
        runCatching {
            Git.open(dir).use { git ->
                val out = ByteArrayOutputStream()
                git.diff()
                    .setOutputStream(out)
                    .apply {
                        if (!path.isNullOrBlank()) {
                            setPathFilter(org.eclipse.jgit.treewalk.filter.PathFilter.create(path))
                        }
                    }
                    .call()
                out.toString(Charsets.UTF_8.name())
            }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { AppResult.Error(it.message ?: "git diff failed", it) },
        )
    }

    suspend fun checkoutBranch(dir: File, branchName: String, createIfMissing: Boolean = false): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatching {
                Git.open(dir).use { git ->
                    val exists = git.branchList().call().any { it.name == "refs/heads/$branchName" }
                    git.checkout()
                        .setName(branchName)
                        .setCreateBranch(!exists && createIfMissing)
                        .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.SET_UPSTREAM)
                        .call()
                }
                Unit
            }.fold(
                onSuccess = { AppResult.Success(Unit) },
                onFailure = { AppResult.Error(it.message ?: "git checkout failed", it) },
            )
        }

    suspend fun clone(
        remoteUrl: String,
        targetDir: File,
        onProgress: (String) -> Unit = {},
    ): AppResult<Unit> = withContext(dispatchers.io) {
        runCatching {
            val creds = credentialStore.load()
            Git.cloneRepository()
                .setURI(remoteUrl)
                .setDirectory(targetDir)
                .setProgressMonitor(callbackMonitor(onProgress))
                .apply {
                    if (creds != null) {
                        setCredentialsProvider(UsernamePasswordCredentialsProvider(creds.username, creds.token))
                    }
                }
                .call()
                .close()
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(it.message ?: "git clone failed", it) },
        )
    }

    suspend fun pull(dir: File, onProgress: (String) -> Unit = {}): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatching {
                val creds = credentialStore.load()
                Git.open(dir).use { git ->
                    git.pull()
                        .setProgressMonitor(callbackMonitor(onProgress))
                        .apply {
                            if (creds != null) {
                                setCredentialsProvider(UsernamePasswordCredentialsProvider(creds.username, creds.token))
                            }
                        }
                        .call()
                }
                Unit
            }.fold(
                onSuccess = { AppResult.Success(Unit) },
                onFailure = { AppResult.Error(it.message ?: "git pull failed", it) },
            )
        }

    suspend fun push(dir: File, onProgress: (String) -> Unit = {}): AppResult<Unit> =
        withContext(dispatchers.io) {
            runCatching {
                val creds = credentialStore.load()
                Git.open(dir).use { git ->
                    git.push()
                        .setProgressMonitor(callbackMonitor(onProgress))
                        .apply {
                            if (creds != null) {
                                setCredentialsProvider(UsernamePasswordCredentialsProvider(creds.username, creds.token))
                            }
                        }
                        .call()
                }
                Unit
            }.fold(
                onSuccess = { AppResult.Success(Unit) },
                onFailure = { AppResult.Error(it.message ?: "git push failed", it) },
            )
        }

    private fun callbackMonitor(onProgress: (String) -> Unit) = object : BatchingProgressMonitor() {
        override fun onUpdate(taskName: String?, workCurr: Int, duration: java.time.Duration?) {
            if (!taskName.isNullOrBlank()) onProgress("$taskName ($workCurr)")
        }

        override fun onUpdate(
            taskName: String?,
            workCurr: Int,
            workTotal: Int,
            percentDone: Int,
            duration: java.time.Duration?,
        ) {
            if (!taskName.isNullOrBlank()) onProgress("$taskName $percentDone%")
        }

        override fun onEndTask(taskName: String?, workCurr: Int, duration: java.time.Duration?) {
            if (!taskName.isNullOrBlank()) onProgress("$taskName done")
        }

        override fun onEndTask(
            taskName: String?,
            workCurr: Int,
            workTotal: Int,
            percentDone: Int,
            duration: java.time.Duration?,
        ) {
            if (!taskName.isNullOrBlank()) onProgress("$taskName 100%")
        }
    }
}
