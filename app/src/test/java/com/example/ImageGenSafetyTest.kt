package com.example

import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.ImagePromptHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGenSafetyTest {

    private fun profile(availRamGb: Float, totalRamGb: Float = 8.0f, cores: Int = 8) =
        DeviceHardwareProfile(
            deviceName = "Test Phone",
            socName = "Snapdragon",
            totalRamGb = totalRamGb,
            availableRamGb = availRamGb,
            cpuCores = cores,
            primaryAbi = "arm64-v8a",
            supportsVulkan = true,
            recommendedQuantization = "Q4_K_M",
            recommendedMaxParamsB = 3.5f,
            recommendedContextSize = 2048,
            recommendedThreads = 4,
            memoryTierLabel = "Tier"
        )

    private val sdQ8 = LocalModelEntity(
        id = "sd_v15_q8",
        name = "Stable Diffusion 1.5 (Q8)",
        family = "Image",
        capability = ModelCapability.IMAGE.name,
        runtimeEngine = "stable-diffusion.cpp",
        sizeBytes = 1_760_000_000L,
        quantization = "Q8_0",
        parameterBillions = 1.0f,
        contextLimit = 512,
        downloadUrl = "",
        description = "Test fixture",
        recommendedMinRamGb = 6,
        isRecommended = false
    )

    private val sdTurbo = LocalModelEntity(
        id = "sd_turbo_q4",
        name = "SD-Turbo (Local Image Gen)",
        family = "Image",
        capability = ModelCapability.IMAGE.name,
        runtimeEngine = "stable-diffusion.cpp",
        sizeBytes = 1_850_000_000L,
        quantization = "Q4_0",
        parameterBillions = 1.0f,
        contextLimit = 512,
        downloadUrl = "",
        description = "Test fixture",
        recommendedMinRamGb = 4,
        isRecommended = true
    )

    @Test
    fun hasSafeFreeRamForImageModel_blocksGuaranteedOomAndAllowsHealthyRam() {
        assertFalse(DeviceAdvisor.hasSafeFreeRamForImageModel(sdQ8, profile(availRamGb = 1.8f)))
        assertTrue(DeviceAdvisor.hasSafeFreeRamForImageModel(sdQ8, profile(availRamGb = 3.2f)))
    }

    @Test
    fun recommendedImageGenParams_adaptsResolutionStepsCfgAndThreadsForCpuSafety() {

        // SD 1.5 Q8 with moderate free RAM (4.0 GB after unloading chat/vision) -> 384x384, 6 steps, capped 4 threads
        val q8Mid = DeviceAdvisor.recommendedImageGenParams(sdQ8, profile(availRamGb = 4.0f, cores = 8), desiredThreads = 8)
        assertEquals(384, q8Mid.width)
        assertEquals(384, q8Mid.height)
        assertEquals(6, q8Mid.steps)
        assertEquals(5.5f, q8Mid.cfgScale, 0.01f)
        assertEquals(4, q8Mid.threads)
        assertEquals(0, q8Mid.width % 64)

        // SD 1.5 Q8 with tight free RAM (2.6 GB) -> 256x256, 4 steps, cfg 4.5
        val q8Low = DeviceAdvisor.recommendedImageGenParams(sdQ8, profile(availRamGb = 2.6f, cores = 8), desiredThreads = 6)
        assertEquals(256, q8Low.width)
        assertEquals(256, q8Low.height)
        assertEquals(4, q8Low.steps)
        assertEquals(4.5f, q8Low.cfgScale, 0.01f)
        assertEquals(4, q8Low.threads)

        // SD-Turbo with 4.6 GB free -> 512x512, 4 steps, CFG 1.0 (single pass)
        val turboHigh = DeviceAdvisor.recommendedImageGenParams(sdTurbo, profile(availRamGb = 4.6f, cores = 8), desiredThreads = 4)
        assertEquals(512, turboHigh.width)
        assertEquals(4, turboHigh.steps)
        assertEquals(1.0f, turboHigh.cfgScale, 0.01f)

        // SD-Turbo with 2.5 GB free -> 256x256, 2 steps, CFG 1.0
        val turboLow = DeviceAdvisor.recommendedImageGenParams(sdTurbo, profile(availRamGb = 2.5f, cores = 4), desiredThreads = 4)
        assertEquals(256, turboLow.width)
        assertEquals(2, turboLow.steps)
        assertEquals(2, turboLow.threads)
    }

    @Test
    fun imagePromptHelper_stripsSpanishDefiniteArticlePrefix() {
        val resolved = ImagePromptHelper.resolve(
            rawPrompt = "créame la imagen de 2 lobos en la nieve",
            explicitModeToggle = false,
            lastImagePrompt = null,
            lastAssistantWasImage = false
        )
        assertEquals("2 lobos en la nieve", resolved?.finalPrompt)
    }
}
