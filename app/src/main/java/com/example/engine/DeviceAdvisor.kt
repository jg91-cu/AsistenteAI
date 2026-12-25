package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.example.data.local.LocalModelEntity

data class DeviceHardwareProfile(
    val deviceName: String,
    val socName: String,
    val totalRamGb: Float,
    val availableRamGb: Float,
    val cpuCores: Int,
    val primaryAbi: String,
    val supportsVulkan: Boolean,
    val recommendedQuantization: String,
    val recommendedMaxParamsB: Float,
    val recommendedContextSize: Int,
    val recommendedThreads: Int,
    val memoryTierLabel: String
)

enum class ModelCompatibilityTier {
    COMFORTABLE,   // Verde claro: funciona de sobra en este dispositivo
    RECOMMENDED,   // Azul: recomendado / ideal para la gama del dispositivo
    INCOMPATIBLE   // Rojo: pide más RAM de la que tiene el dispositivo
}

object DeviceAdvisor {
    fun inspect(context: Context): DeviceHardwareProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalRamGb = memInfo.totalMem.toFloat() / (1024f * 1024f * 1024f)
        val availableRamGb = memInfo.availMem.toFloat() / (1024f * 1024f * 1024f)
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val socName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != "unknown" } ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }
        val supportsVulkan = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
        )

        val (quant, maxParams, ctx, tier) = when {
            totalRamGb >= 11.0f -> Quad("Q4_K_M / Q8_0", 7.0f, 4096, "Flagship Tier (12GB+ RAM)")
            totalRamGb >= 7.2f -> Quad("Q4_K_M", 3.5f, 4096, "Performance Tier (8GB RAM)")
            totalRamGb >= 5.2f -> Quad("Q4_K_M / Q4_0", 2.0f, 2048, "Balanced Tier (6GB RAM)")
            else -> Quad("Q4_0 / Q8_0 (Tiny)", 1.0f, 1024, "Compact Tier (<=4GB RAM)")
        }

        val optimalThreads = (cpuCores / 2).coerceIn(2, 6)

        return DeviceHardwareProfile(
            deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            socName = socName,
            totalRamGb = totalRamGb,
            availableRamGb = availableRamGb,
            cpuCores = cpuCores,
            primaryAbi = primaryAbi,
            supportsVulkan = supportsVulkan,
            recommendedQuantization = quant,
            recommendedMaxParamsB = maxParams,
            recommendedContextSize = ctx,
            recommendedThreads = optimalThreads,
            memoryTierLabel = tier
        )
    }

    fun assessCompatibility(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?
    ): ModelCompatibilityTier {
        if (profile == null) {
            return if (model.isRecommended) ModelCompatibilityTier.RECOMMENDED else ModelCompatibilityTier.COMFORTABLE
        }
        val ram = profile.totalRamGb
        if (model.recommendedMinRamGb > (ram + 0.55f)) {
            return ModelCompatibilityTier.INCOMPATIBLE
        }
        val runsWithPlentyHeadroom =
            model.recommendedMinRamGb <= (ram - 1.5f) ||
                (ram >= 6.0f && model.recommendedMinRamGb <= 3) ||
                (model.recommendedMinRamGb <= 2 && ram >= 3.0f)
        return if (runsWithPlentyHeadroom) {
            ModelCompatibilityTier.COMFORTABLE
        } else {
            ModelCompatibilityTier.RECOMMENDED
        }
    }

    fun isModelCompatible(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?
    ): Boolean {
        if (profile == null || model.isDownloaded || model.isCustomImport) return true
        return assessCompatibility(model, profile) != ModelCompatibilityTier.INCOMPATIBLE
    }

    /**
     * Checks live free RAM (not just total device RAM) before loading a model so
     * switching from a small model (e.g. LFM2.5 1.2B) to a large one (e.g. Qwen2.5 3B)
     * does not trigger a native OOM crash or infinite swap hang.
     */
    fun hasSafeFreeRamToLoad(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?,
        currentlyLoadedModelSizeBytes: Long = 0L,
        tightMargin: Boolean = false
    ): Boolean {
        if (profile == null) return true
        val modelSizeGb = if (model.sizeBytes > 0L) {
            model.sizeBytes.toFloat() / (1024f * 1024f * 1024f)
        } else {
            (model.parameterBillions * 0.68f).coerceAtLeast(0.4f)
        }
        // Small models (<1.0 GB) are generally safe to load on supported devices
        if (modelSizeGb <= 1.0f) return true
        val reclaimableGb = (currentlyLoadedModelSizeBytes.toFloat() / (1024f * 1024f * 1024f)).coerceAtLeast(0f)
        val effectiveFreeGb = profile.availableRamGb + (reclaimableGb * 0.75f)
        val requiredFreeGb = if (tightMargin) {
            // Level 2 ("aún más contexto"): keep ~450 MB OS cushion so Android LMK doesn't kill the app
            modelSizeGb * 1.15f + 0.45f
        } else {
            // Level 1 / standard safe margin
            modelSizeGb * 1.35f + 0.55f
        }
        return effectiveFreeGb >= requiredFreeGb
    }

    /**
     * Caps context size and batch size based on live available RAM to prevent native OOM kills.
     */
    fun safeRuntimeParams(
        desiredContextSize: Int,
        desiredBatchSize: Int,
        profile: DeviceHardwareProfile?,
        tightMemoryMode: Boolean = false
    ): Pair<Int, Int> {
        if (profile == null) return desiredContextSize to desiredBatchSize
        val avail = profile.availableRamGb
        val safeCtx = when {
            tightMemoryMode && avail < 2.8f -> desiredContextSize.coerceAtMost(1024)
            tightMemoryMode -> desiredContextSize.coerceAtMost(2048)
            avail < 2.2f -> desiredContextSize.coerceAtMost(1024)
            avail < 3.2f -> desiredContextSize.coerceAtMost(2048)
            else -> desiredContextSize
        }
        val safeBatch = when {
            tightMemoryMode && avail < 2.8f -> desiredBatchSize.coerceAtMost(128)
            tightMemoryMode -> desiredBatchSize.coerceAtMost(256)
            avail < 2.2f -> desiredBatchSize.coerceAtMost(128)
            avail < 3.2f -> desiredBatchSize.coerceAtMost(256)
            else -> desiredBatchSize
        }
        return safeCtx to safeBatch
    }

    private data class Quad(
        val quant: String,
        val maxParams: Float,
        val ctx: Int,
        val tier: String
    )
}
