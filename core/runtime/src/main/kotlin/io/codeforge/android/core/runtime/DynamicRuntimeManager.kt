package io.codeforge.android.core.runtime

import android.content.Context
import com.google.android.play.core.splitinstall.SplitInstallManager
import com.google.android.play.core.splitinstall.SplitInstallManagerFactory
import com.google.android.play.core.splitinstall.SplitInstallRequest
import com.google.android.play.core.splitinstall.SplitInstallStateUpdatedListener
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class RuntimeModuleStatus(
    val kind: RuntimeKind,
    val isModuleInstalled: Boolean,
    val binaryFile: File?,
    val isExecutablePresent: Boolean,
    val isBundledInBase: Boolean = false,
)

sealed interface DynamicInstallEvent {
    data class Downloading(val bytesDownloaded: Long, val totalBytes: Long) : DynamicInstallEvent
    data object Installing : DynamicInstallEvent
    data object Installed : DynamicInstallEvent
    data class Failed(val errorCode: Int, val message: String) : DynamicInstallEvent
    data object Canceled : DynamicInstallEvent
}

@Singleton
class DynamicRuntimeManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val splitInstallManager: SplitInstallManager by lazy {
        SplitInstallManagerFactory.create(context)
    }

    fun resolveExecutable(kind: RuntimeKind): File? {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val primary = File(nativeDir, kind.binaryName)
        if (primary.exists() && primary.canExecute()) return primary

        // Check split APK native directories if extracted separately on Play-delivered installs.
        val splitDirs = context.applicationInfo.splitSourceDirs.orEmpty()
        for (apkPath in splitDirs) {
            val parent = File(apkPath).parentFile ?: continue
            val candidate = parent.walkTopDown()
                .maxDepth(4)
                .firstOrNull { it.name == kind.binaryName && it.canExecute() }
            if (candidate != null) return candidate
        }
        return null
    }

    fun statusForAll(): List<RuntimeModuleStatus> {
        val installedModules = runCatching { splitInstallManager.installedModules }.getOrDefault(emptySet())
        val baseNativeDir = File(context.applicationInfo.nativeLibraryDir)
        return RuntimeKind.entries.map { kind ->
            val bin = resolveExecutable(kind)
            val baseFile = File(baseNativeDir, kind.binaryName)
            val inBase = baseFile.exists() && baseFile.canExecute()
            RuntimeModuleStatus(
                kind = kind,
                isModuleInstalled = kind.moduleName in installedModules || bin != null,
                binaryFile = bin,
                isExecutablePresent = bin != null,
                isBundledInBase = inBase,
            )
        }
    }

    fun installModule(kind: RuntimeKind): Flow<DynamicInstallEvent> = callbackFlow {
        var sessionId = 0
        val listener = SplitInstallStateUpdatedListener { state ->
            if (state.sessionId() != sessionId && sessionId != 0) return@SplitInstallStateUpdatedListener
            when (state.status()) {
                SplitInstallSessionStatus.DOWNLOADING -> {
                    trySend(
                        DynamicInstallEvent.Downloading(
                            bytesDownloaded = state.bytesDownloaded(),
                            totalBytes = state.totalBytesToDownload().coerceAtLeast(1L),
                        ),
                    )
                }
                SplitInstallSessionStatus.INSTALLING -> trySend(DynamicInstallEvent.Installing)
                SplitInstallSessionStatus.INSTALLED -> {
                    trySend(DynamicInstallEvent.Installed)
                    close()
                }
                SplitInstallSessionStatus.CANCELED -> {
                    trySend(DynamicInstallEvent.Canceled)
                    close()
                }
                SplitInstallSessionStatus.FAILED -> {
                    trySend(
                        DynamicInstallEvent.Failed(
                            errorCode = state.errorCode(),
                            message = "Play module install failed (code ${state.errorCode()})",
                        ),
                    )
                    close()
                }
                else -> Unit
            }
        }

        splitInstallManager.registerListener(listener)
        val request = SplitInstallRequest.newBuilder()
            .addModule(kind.moduleName)
            .build()

        splitInstallManager.startInstall(request)
            .addOnSuccessListener { id -> sessionId = id }
            .addOnFailureListener { err ->
                trySend(
                    DynamicInstallEvent.Failed(
                        errorCode = -1,
                        message = err.message ?: "Play Feature Delivery unavailable on sideloaded builds",
                    ),
                )
                close()
            }

        awaitClose {
            splitInstallManager.unregisterListener(listener)
        }
    }

    fun requestUninstall(kind: RuntimeKind) {
        runCatching {
            splitInstallManager.deferredUninstall(listOf(kind.moduleName))
        }
    }
}
