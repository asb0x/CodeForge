package io.codeforge.android.core.ai.device

import android.app.ActivityManager
import android.content.Context
import android.os.Environment
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.ai.provider.OllamaProvider
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceResourceSnapshot(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val lowMemoryState: Boolean,
    val availableStorageMb: Long,
    val cpuCores: Int,
)

data class ModelResourceAssessment(
    val snapshot: DeviceResourceSnapshot,
    val estimatedParamBillions: Double?,
    val estimatedRequiredRamMb: Long?,
    val isLikelyTooHeavy: Boolean,
    val warnings: List<String>,
)

/**
 * Inspects device RAM, storage, and CPU cores and warns when a local or on-device model
 * is likely too heavy for available hardware. Never claims unverified local inference support.
 */
@Singleton
class DeviceResourceInspector @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun snapshot(): DeviceResourceSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(0L)
        val availRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)

        val stat = runCatching { StatFs(context.filesDir.absolutePath) }
            .getOrElse { StatFs(Environment.getDataDirectory().absolutePath) }
        val availStorageMb = (stat.availableBytes / (1024L * 1024L)).coerceAtLeast(0L)

        return DeviceResourceSnapshot(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            lowMemoryState = memInfo.lowMemory,
            availableStorageMb = availStorageMb,
            cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
        )
    }

    fun assessModel(
        modelIdOrName: String,
        explicitParamBillions: Double? = null,
        snapshot: DeviceResourceSnapshot = snapshot(),
    ): ModelResourceAssessment {
        val params = explicitParamBillions ?: OllamaProvider.parseParamBillions(modelIdOrName)
        val warnings = mutableListOf<String>()

        if (snapshot.lowMemoryState || snapshot.availableRamMb < 512L) {
            warnings += "Device is currently in a low-memory state (${snapshot.availableRamMb} MB RAM free)."
        }

        // Rough 4-bit quantized footprint: ~0.75 GB per 1B params + KV cache/runtime overhead (~700 MB)
        val estimatedRamMb = params?.let { ((it * 750.0) + 700.0).toLong() }
        if (estimatedRamMb != null) {
            if (estimatedRamMb > snapshot.totalRamMb) {
                warnings += "Model (~${params}B, est. ${estimatedRamMb} MB RAM) exceeds total device RAM (${snapshot.totalRamMb} MB)."
            } else if (estimatedRamMb > snapshot.availableRamMb) {
                warnings += "Model (~${params}B, est. ${estimatedRamMb} MB RAM) exceeds currently free RAM (${snapshot.availableRamMb} MB)."
            }
            if (estimatedRamMb > snapshot.availableStorageMb) {
                warnings += "Available storage (${snapshot.availableStorageMb} MB) may be insufficient to store model weights (~${estimatedRamMb} MB)."
            }
        } else if (snapshot.totalRamMb in 1L..4095L) {
            warnings += "Device has ${snapshot.totalRamMb} MB total RAM; running >3B local models on-device is unlikely to fit comfortably."
        }

        return ModelResourceAssessment(
            snapshot = snapshot,
            estimatedParamBillions = params,
            estimatedRequiredRamMb = estimatedRamMb,
            isLikelyTooHeavy = warnings.isNotEmpty(),
            warnings = warnings,
        )
    }
}
