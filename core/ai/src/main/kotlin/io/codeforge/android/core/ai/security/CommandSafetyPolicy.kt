package io.codeforge.android.core.ai.security

import java.io.File

data class CommandSpec(
    val executable: String,
    val args: List<String> = emptyList(),
) {
    fun toDisplayString(): String = buildList {
        add(executable)
        addAll(args)
    }.joinToString(" ") { token ->
        if (token.any { it.isWhitespace() || it in "\"'" }) {
            "\"${token.replace("\"", "\\\"")}\""
        } else {
            token
        }
    }
}

sealed interface CommandEvaluation {
    data class Allowed(val spec: CommandSpec) : CommandEvaluation
    data class RequiresApproval(
        val spec: CommandSpec,
        val exactCommand: String,
        val isDestructive: Boolean,
        val reasons: List<String>,
    ) : CommandEvaluation

    data class Rejected(val reason: String) : CommandEvaluation
}

/**
 * Policy engine for model-initiated or agent commands.
 * - Rejects shell wrappers (`sh -c`, `bash -c`) and concatenated shell strings.
 * - Auto-allows only a strict read-only / build / test / lint allowlist inside the project.
 * - Requires explicit user approval for everything else and flags destructive patterns.
 */
object CommandSafetyPolicy {
    private val shellExecutables = setOf("sh", "bash", "zsh", "ash", "dash", "cmd", "powershell")
    private val shellMetaChars = setOf(';', '&', '|', '`', '$', '>', '<', '\n', '\r')

    private val safeGradleTasks = setOf(
        "help", "tasks", "projects", "assembleDebug", "compileDebugKotlin",
        "test", "testDebugUnitTest", "lint", "lintDebug", "check", "ktlintCheck", "detekt",
    )

    private val safeGitSubcommands = setOf("status", "diff", "log", "branch", "show", "rev-parse")

    fun evaluate(spec: CommandSpec, projectRoot: File? = null): CommandEvaluation {
        val exe = spec.executable.trim()
        if (exe.isEmpty()) {
            return CommandEvaluation.Rejected("Command executable cannot be empty")
        }
        if (exe.any { it in shellMetaChars || it.isWhitespace() }) {
            return CommandEvaluation.Rejected("Executable contains unsafe characters or whitespace; shell strings are forbidden")
        }
        val exeBase = File(exe).name.lowercase()
        if (exeBase in shellExecutables && spec.args.any { it == "-c" || it == "-lc" }) {
            return CommandEvaluation.Rejected("Shell string execution ('$exeBase -c') is forbidden; pass executable and argument array directly")
        }

        val reasons = mutableListOf<String>()
        var isDestructive = false

        // Detect metacharacters in args (piping, command substitution, redirects)
        val joined = spec.toDisplayString()
        if (spec.args.any { arg -> arg.any { it in shellMetaChars } }) {
            reasons += "Contains shell control or redirection characters"
            if ('|' in joined && ("sh" in joined.lowercase() || "bash" in joined.lowercase())) {
                isDestructive = true
                reasons += "Matches remote-pipe-to-shell pattern"
            }
        }

        if (isDestructivePattern(exeBase, spec.args, projectRoot)) {
            isDestructive = true
            reasons += "Matches destructive or system-modifying command pattern"
        }

        if (projectRoot != null && referencesOutsideProject(spec.args, projectRoot)) {
            isDestructive = true
            reasons += "Argument references a path outside the project root"
        }

        if (!isDestructive && reasons.isEmpty() && isAllowlistedSafeCommand(exeBase, spec.args)) {
            return CommandEvaluation.Allowed(spec)
        }

        if (reasons.isEmpty()) {
            reasons += "Command is not in the safe build/test/lint allowlist"
        }

        return CommandEvaluation.RequiresApproval(
            spec = spec,
            exactCommand = joined,
            isDestructive = isDestructive,
            reasons = reasons.distinct(),
        )
    }

    private fun isAllowlistedSafeCommand(exeBase: String, args: List<String>): Boolean {
        return when (exeBase) {
            "gradlew", "./gradlew", "gradle" -> {
                val nonFlagArgs = args.filterNot { it.startsWith("-") }
                nonFlagArgs.isNotEmpty() && nonFlagArgs.all { task ->
                    task in safeGradleTasks || task.substringAfterLast(':') in safeGradleTasks
                }
            }
            "pytest" -> args.none { it.startsWith("--exec") }
            "python", "python3" -> {
                args.size >= 2 && args[0] == "-m" && args[1] in setOf("pytest", "unittest", "py_compile", "flake8", "ruff")
            }
            "npm", "pnpm", "yarn" -> {
                args.firstOrNull() in setOf("test", "run") && (args.firstOrNull() == "test" || args.getOrNull(1) in setOf("test", "lint", "typecheck", "build"))
            }
            "cargo" -> args.firstOrNull() in setOf("test", "check", "clippy")
            "git" -> {
                val sub = args.firstOrNull() ?: return false
                sub in safeGitSubcommands
            }
            else -> false
        }
    }

    private fun isDestructivePattern(exeBase: String, args: List<String>, projectRoot: File?): Boolean {
        val joinedLower = (listOf(exeBase) + args).joinToString(" ").lowercase()
        if (exeBase == "rm" && args.any { a -> a.startsWith("-") && ('r' in a || 'f' in a) }) {
            return true
        }
        if (exeBase == "git" && ("reset --hard" in joinedLower || "push --force" in joinedLower || "push -f" in joinedLower || "clean -f" in joinedLower)) {
            return true
        }
        if (exeBase in setOf("chmod", "chown") && args.any { it == "-R" || it == "--recursive" }) {
            return true
        }
        if (exeBase in setOf("mkfs", "dd", "shutdown", "reboot", "su", "sudo")) {
            return true
        }
        if (exeBase in setOf("curl", "wget") && ("|sh" in joinedLower.replace(" ", "") || "|bash" in joinedLower.replace(" ", ""))) {
            return true
        }
        if (projectRoot != null && exeBase in setOf("mv", "cp", "tee", "touch") && referencesOutsideProject(args, projectRoot)) {
            return true
        }
        return false
    }

    private fun referencesOutsideProject(args: List<String>, projectRoot: File): Boolean {
        for (arg in args) {
            if (arg.startsWith("-")) continue
            if (arg.startsWith("/") || ".." in arg.split('/', '\\')) {
                val res = PathSafetyGuard.resolveInsideRoot(projectRoot, arg)
                if (res is io.codeforge.android.core.common.AppResult.Error) return true
            }
        }
        return false
    }
}
