package com.example

import com.example.data.local.CatalogDefaults
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.HybridModelRouter
import com.example.engine.ModelCompatibilityTier
import com.example.engine.PromptIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRamBudgetTest {

    private fun profile(totalRamGb: Float) = DeviceHardwareProfile(
        deviceName = "Test ${totalRamGb}GB",
        socName = "Snapdragon",
        totalRamGb = totalRamGb,
        availableRamGb = totalRamGb * 0.55f,
        cpuCores = 8,
        primaryAbi = "arm64-v8a",
        supportsVulkan = true,
        recommendedQuantization = "Q4_K_M",
        recommendedMaxParamsB = 3.0f,
        recommendedContextSize = 2048,
        recommendedThreads = 4,
        memoryTierLabel = "Tier"
    )

    @Test
    fun computeVoiceRamBudget_scalesWithVoiceModelAndAndroidMargin() {
        val sixGb = profile(6.0f)
        val whisperBase = CatalogDefaults.localModels.first { it.id == "sherpa_whisper_base" }
        val whisperMedium = CatalogDefaults.localModels.first { it.id == "sherpa_whisper_medium" }

        val baseBudget = DeviceAdvisor.computeVoiceRamBudget(sixGb, whisperBase)!!
        val mediumBudget = DeviceAdvisor.computeVoiceRamBudget(sixGb, whisperMedium)!!

        assertEquals(2.0f, baseBudget.androidMarginGb, 0.01f)
        assertTrue(mediumBudget.voiceRamGb > baseBudget.voiceRamGb)
        assertTrue(mediumBudget.maxChatRamGb < baseBudget.maxChatRamGb)
        assertEquals(
            6.0f,
            baseBudget.voiceRamGb + baseBudget.androidMarginGb + baseBudget.maxChatRamGb,
            0.05f
        )
    }

    @Test
    fun assessCompatibility_blocksChatModelsThatOverflowCombinedRamWithVoice() {
        val fourGb = profile(4.0f)
        val whisperSmall = CatalogDefaults.localModels.first { it.id == "sherpa_whisper_small" }
        val qwen15 = CatalogDefaults.localModels.first { it.id == "qwen25_1_5b_q4km" }
        val qwen3 = CatalogDefaults.localModels.first { it.id == "qwen25_3b_q4km" }

        // Voice Small (~0.69 GB) + Android margin (1.6 GB) => ~1.71 GB left for chat on 4 GB phone
        assertTrue(DeviceAdvisor.canChatModelFitWithVoice(qwen15, fourGb, whisperSmall))
        assertFalse(DeviceAdvisor.canChatModelFitWithVoice(qwen3, fourGb, whisperSmall))
        assertEquals(
            ModelCompatibilityTier.INCOMPATIBLE,
            DeviceAdvisor.assessCompatibility(qwen3, fourGb, whisperSmall)
        )
    }

    @Test
    fun hybridRouter_excludesLocalChatModelsThatDoNotFitWithActiveVoiceModel() {
        val fourGb = profile(4.0f)
        val whisperSmall = CatalogDefaults.localModels.first { it.id == "sherpa_whisper_small" }
        val qwen15 = CatalogDefaults.localModels.first { it.id == "qwen25_1_5b_q4km" }
        val qwen3 = CatalogDefaults.localModels.first { it.id == "qwen25_3b_q4km" }

        val onlyTooBig = HybridModelRouter.pickBestLocalModel(
            intent = PromptIntent.GENERAL_REASONING,
            readyModels = listOf(qwen3),
            deviceProfile = fourGb,
            activeVoiceModel = whisperSmall
        )
        assertNull(onlyTooBig)

        val pickedSafe = HybridModelRouter.pickBestLocalModel(
            intent = PromptIntent.GENERAL_REASONING,
            readyModels = listOf(qwen15, qwen3),
            deviceProfile = fourGb,
            activeVoiceModel = whisperSmall
        )
        assertNotNull(pickedSafe)
        assertEquals("qwen25_1_5b_q4km", pickedSafe?.id)
    }
}
