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

    fun androidSafetyMarginGb(totalRamGb: Float): Float = when {
        totalRamGb <= 4.5f -> 1.6f
        totalRamGb <= 6.5f -> 2.0f
        totalRamGb <= 9.0f -> 2.4f
        else -> 2.8f
    }

    /**
     * Estimates peak resident RAM for an active offline Sherpa-ONNX voice model
     * (ONNX INT8 weights + encoder/decoder scratch buffers + shared Silero VAD).
     */
    fun estimateVoiceModelRamGb(voiceModel: LocalModelEntity?): Float {
        if (voiceModel == null) return 0f
        val sizeGb = if (voiceModel.sizeBytes > 0L) {
            voiceModel.sizeBytes.toFloat() / (1024f * 1024f * 1024f)
        } else {
            (voiceModel.parameterBillions * 1.1f).coerceAtLeast(0.12f)
        }
        return (sizeGb * 1.25f) + 0.15f
    }

    /**
     * Estimates peak resident RAM for a local llama.cpp chat model
     * (weights + KV cache + compute buffers).
     */
    fun estimateChatModelRamGb(model: LocalModelEntity): Float {
        val sizeGb = if (model.sizeBytes > 0L) {
            model.sizeBytes.toFloat() / (1024f * 1024f * 1024f)
        } else {
            (model.parameterBillions * 0.68f).coerceAtLeast(0.35f)
        }
        return (sizeGb * 1.25f) + 0.25f
    }

    fun computeVoiceRamBudget(
        profile: DeviceHardwareProfile?,
        activeVoiceModel: LocalModelEntity?
    ): VoiceRamBudget? {
        if (profile == null || activeVoiceModel == null) return null
        val total = profile.totalRamGb
        val voiceGb = estimateVoiceModelRamGb(activeVoiceModel)
        val androidMarginGb = androidSafetyMarginGb(total)
        val maxChatGb = (total - voiceGb - androidMarginGb).coerceAtLeast(0f)
        return VoiceRamBudget(
            totalDeviceRamGb = total,
            voiceRamGb = voiceGb,
            androidMarginGb = androidMarginGb,
            maxChatRamGb = maxChatGb,
            activeVoiceModelName = activeVoiceModel.name
        )
    }

    fun canChatModelFitWithVoice(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?,
        activeVoiceModel: LocalModelEntity?
    ): Boolean {
        if (profile == null || activeVoiceModel == null) return true
        if (model.capability == com.example.data.local.ModelCapability.VOICE.name ||
            model.capability == com.example.data.local.ModelCapability.AUDIO.name
        ) {
            return true
        }
        val chatGb = estimateChatModelRamGb(model)
        val voiceGb = estimateVoiceModelRamGb(activeVoiceModel)
        val androidMarginGb = androidSafetyMarginGb(profile.totalRamGb)
        return (chatGb + voiceGb + androidMarginGb) <= (profile.totalRamGb + 0.05f)
    }

    fun assessCompatibility(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?,
        activeVoiceModel: LocalModelEntity? = null
    ): ModelCompatibilityTier {
        if (profile == null) {
            return if (model.isRecommended) ModelCompatibilityTier.RECOMMENDED else ModelCompatibilityTier.COMFORTABLE
        }
        val ram = profile.totalRamGb
        if (model.recommendedMinRamGb > (ram + 0.55f)) {
            return ModelCompatibilityTier.INCOMPATIBLE
        }
        val isChatModel = model.capability != com.example.data.local.ModelCapability.VOICE.name &&
            model.capability != com.example.data.local.ModelCapability.AUDIO.name
        if (isChatModel && activeVoiceModel != null && !canChatModelFitWithVoice(model, profile, activeVoiceModel)) {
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
        profile: DeviceHardwareProfile?,
        activeVoiceModel: LocalModelEntity? = null
    ): Boolean {
        if (profile == null || model.isDownloaded || model.isCustomImport) return true
        return assessCompatibility(model, profile, activeVoiceModel) != ModelCompatibilityTier.INCOMPATIBLE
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
        tightMargin: Boolean = false,
        reservedVoiceRamGb: Float = 0f
    ): Boolean {
        if (profile == null) return true
        val modelSizeGb = if (model.sizeBytes > 0L) {
            model.sizeBytes.toFloat() / (1024f * 1024f * 1024f)
        } else {
            (model.parameterBillions * 0.68f).coerceAtLeast(0.4f)
        }
        val safeReservedVoice = reservedVoiceRamGb.coerceAtLeast(0f)
        // Small models (<1.0 GB) are generally safe when no extra voice reservation is active
        if (modelSizeGb <= 1.0f && safeReservedVoice <= 0.01f) return true
        val reclaimableGb = (currentlyLoadedModelSizeBytes.toFloat() / (1024f * 1024f * 1024f)).coerceAtLeast(0f)
        val effectiveFreeGb = profile.availableRamGb + (reclaimableGb * 0.75f)
        val requiredFreeGb = if (tightMargin) {
            // Level 2 ("aún más contexto"): keep ~450 MB OS cushion + reserved voice RAM
            modelSizeGb * 1.15f + 0.45f + safeReservedVoice
        } else {
            // Level 1 / standard safe margin + reserved voice RAM
            modelSizeGb * 1.35f + 0.55f + safeReservedVoice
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

    /**
     * Checks whether enough live free RAM exists AFTER unloading chat/vision models
     * to initialize a Stable Diffusion GGUF model on Android CPU without triggering LMK kill.
     */
    fun hasSafeFreeRamForImageModel(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?
    ): Boolean {
        if (profile == null) return true
        val modelSizeGb = if (model.sizeBytes > 0L) {
            model.sizeBytes.toFloat() / (1024f * 1024f * 1024f)
        } else {
            (model.parameterBillions * 1.5f).coerceAtLeast(1.0f)
        }
        // After unloading LLM/VLM, keep at least ~400 MB OS headroom above model weights + compute buffers
        val requiredFreeGb = modelSizeGb * 1.15f + 0.40f
        return profile.availableRamGb >= requiredFreeGb
    }

    /**
     * Caps CPU threads on mobile big.LITTLE SoCs to avoid OpenMP contention and UI/OS stalls.
     */
    fun safeImageThreads(desiredThreads: Int, profile: DeviceHardwareProfile?): Int {
        val coreCap = ((profile?.cpuCores ?: 4) / 2).coerceIn(2, 4)
        return desiredThreads.coerceIn(2, coreCap)
    }

    /**
     * Selects safe resolution (multiple of 64), step count, and CFG scale for CPU-only
     * stable-diffusion.cpp on Android so SD 1.5 Q8/Q4 does not hang or OOM during UNet/VAE decode.
     */
    fun recommendedImageGenParams(
        model: LocalModelEntity,
        profile: DeviceHardwareProfile?,
        desiredThreads: Int = 4
    ): ImageGenRuntimeParams {
        val nameLower = model.name.lowercase()
        val idLower = model.id.lowercase()
        val isTurbo = "turbo" in nameLower || "turbo" in idLower ||
            "lightning" in nameLower || "lcm" in nameLower
        val isHeavyQ8OrLarge = "Q8" in model.quantization.uppercase() ||
            model.sizeBytes >= 1_700_000_000L ||
            model.parameterBillions >= 2.0f
        val availGb = profile?.availableRamGb ?: 4.0f
        val threads = safeImageThreads(desiredThreads, profile)

        return if (isTurbo) {
            val size = when {
                availGb >= 4.5f -> 512
                availGb >= 2.8f -> 384
                else -> 256
            }
            val steps = if (availGb < 2.8f) 2 else 4
            ImageGenRuntimeParams(
                width = size,
                height = size,
                steps = steps,
                cfgScale = 1.0f,
                threads = threads
            )
        } else {
            val size = when {
                availGb >= 5.5f && !isHeavyQ8OrLarge -> 512
                availGb >= 3.5f -> 384
                else -> 256
            }
            val steps = when {
                availGb >= 5.0f -> 8
                availGb >= 3.2f -> 6
                else -> 4
            }
            val cfg = if (availGb < 3.2f) 4.5f else 5.5f
            ImageGenRuntimeParams(
                width = size,
                height = size,
                steps = steps,
                cfgScale = cfg,
                threads = threads
            )
        }
    }

    private data class Quad(
        val quant: String,
        val maxParams: Float,
        val ctx: Int,
        val tier: String
    )
}

data class ImageGenRuntimeParams(
    val width: Int,
    val height: Int,
    val steps: Int,
    val cfgScale: Float,
    val threads: Int
)

data class VoiceRamBudget(
    val totalDeviceRamGb: Float,
    val voiceRamGb: Float,
    val androidMarginGb: Float,
    val maxChatRamGb: Float,
    val activeVoiceModelName: String
)
