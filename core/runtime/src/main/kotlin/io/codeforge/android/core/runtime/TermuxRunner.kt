package io.codeforge.android.core.runtime

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.CodeLanguage
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class TermuxStatus(
    val isInstalled: Boolean,
    val hasRunCommandPermission: Boolean,
    val versionName: String? = null,
)

/**
 * Tier 2 optional integration with Termux via `com.termux.RUN_COMMAND` and a PendingIntent
 * result receiver. Never uses QUERY_ALL_PACKAGES; relies on `<queries><package android:name="com.termux" /></queries>`.
 */
@Singleton
class TermuxRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: CodeForgeDispatchers,
) : CodeRunner {

    override val id: String = "tier2_termux"

    override fun supports(language: CodeLanguage): Boolean =
        language in setOf(
            CodeLanguage.PYTHON,
            CodeLanguage.C,
            CodeLanguage.CPP,
            CodeLanguage.JAVASCRIPT,
            CodeLanguage.LUA,
            CodeLanguage.SHELL,
        )

    override fun isAvailable(): Boolean = checkStatus().isInstalled

    fun checkStatus(): TermuxStatus {
        val pm = context.packageManager
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(TERMUX_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(TERMUX_PACKAGE, 0)
            }
        }.getOrNull() ?: return TermuxStatus(isInstalled = false, hasRunCommandPermission = false)

        val granted = ContextCompat.checkSelfPermission(context, PERMISSION_RUN_COMMAND) ==
            PackageManager.PERMISSION_GRANTED
        return TermuxStatus(
            isInstalled = true,
            hasRunCommandPermission = granted,
            versionName = pkgInfo.versionName,
        )
    }

    override fun run(request: RunRequest): Flow<RunEvent> = callbackFlow {
        val status = checkStatus()
        if (!status.isInstalled) {
            send(
                RunEvent.Failure(
                    "Termux is not installed. Install Termux (F-Droid/GitHub) and add " +
                        "'allow-external-apps=true' to ~/.termux/termux.properties.",
                ),
            )
            close()
            return@callbackFlow
        }
        if (!status.hasRunCommandPermission) {
            send(
                RunEvent.Failure(
                    "Missing com.termux.permission.RUN_COMMAND permission. Grant Termux Run Command " +
                        "permission in Android App Settings.",
                ),
            )
            close()
            return@callbackFlow
        }

        val (cmdPath, args) = resolveTermuxCommand(request)
        val resultAction = "${context.packageName}.TERMUX_RESULT.${UUID.randomUUID()}"
        val startMs = System.currentTimeMillis()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val bundle = intent.getBundleExtra("result") ?: intent.extras
                val stdout = bundle?.getString("stdout").orEmpty()
                val stderr = bundle?.getString("stderr").orEmpty()
                val errCode = bundle?.getInt("err", 0) ?: 0
                val errmsg = bundle?.getString("errmsg").orEmpty()
                val exitCode = bundle?.getInt("exitCode", if (errCode == 0) 0 else errCode) ?: 0

                if (stdout.isNotEmpty()) trySend(RunEvent.Stdout(stdout.toByteArray()))
                if (stderr.isNotEmpty()) trySend(RunEvent.Stderr(stderr.toByteArray()))
                if (errCode != 0 && errmsg.isNotEmpty()) {
                    trySend(
                        RunEvent.Failure(
                            "Termux error ($errCode): $errmsg. Ensure allow-external-apps=true is set in ~/.termux/termux.properties.",
                        ),
                    )
                } else {
                    trySend(RunEvent.Exit(exitCode, (System.currentTimeMillis() - startMs).coerceAtLeast(1L)))
                }
                close()
            }
        }

        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(resultAction),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val resultIntent = Intent(resultAction).setPackage(context.packageName)
        val piFlags = PendingIntent.FLAG_ONE_SHOT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pendingIntent = PendingIntent.getBroadcast(context, 0, resultIntent, piFlags)

        val intent = Intent(ACTION_RUN_COMMAND).apply {
            setClassName(TERMUX_PACKAGE, TERMUX_SERVICE)
            putExtra("com.termux.RUN_COMMAND_PATH", cmdPath)
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent)
        }

        runCatching {
            context.startService(intent)
        }.onFailure { err ->
            trySend(
                RunEvent.Failure(
                    "Unable to start Termux RunCommandService: ${err.message}. " +
                        "Check allow-external-apps=true in ~/.termux/termux.properties.",
                    err,
                ),
            )
            close()
        }

        awaitClose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }.flowOn(dispatchers.io)

    private fun resolveTermuxCommand(request: RunRequest): Pair<String, List<String>> {
        val bin = "/data/data/com.termux/files/usr/bin"
        val localFile = request.projectRoot?.localPath?.let { "$it/${request.relativePath}" } ?: request.fileName
        return when (request.language) {
            CodeLanguage.PYTHON -> "$bin/python3" to listOf(localFile)
            CodeLanguage.JAVASCRIPT -> "$bin/node" to listOf(localFile)
            CodeLanguage.LUA -> "$bin/lua" to listOf(localFile)
            CodeLanguage.SHELL -> "$bin/bash" to listOf(localFile)
            CodeLanguage.C -> "$bin/sh" to listOf("-c", "clang \"$localFile\" -o /tmp/cf_out && /tmp/cf_out")
            CodeLanguage.CPP -> "$bin/sh" to listOf("-c", "clang++ \"$localFile\" -o /tmp/cf_out && /tmp/cf_out")
            else -> "$bin/sh" to listOf("-c", "echo 'Unsupported Termux language'")
        }
    }

    companion object {
        const val TERMUX_PACKAGE = "com.termux"
        const val TERMUX_SERVICE = "com.termux.app.RunCommandService"
        const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
        const val INSTALL_TOOLCHAIN_SNIPPET =
            "pkg update && pkg install -y python clang nodejs-lts lua54 git && mkdir -p ~/.termux && echo 'allow-external-apps=true' >> ~/.termux/termux.properties"
    }
}
