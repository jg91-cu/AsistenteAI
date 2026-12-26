package com.example

import com.example.data.local.CatalogDefaults
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.data.local.ModelCapability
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

class HybridRoutingAndCompatibilityTest {

    private fun fakeProfile(totalRamGb: Float, maxParams: Float = 3.5f) = DeviceHardwareProfile(
        deviceName = "Test ${totalRamGb}GB Phone",
        socName = "Snapdragon",
        totalRamGb = totalRamGb,
        availableRamGb = totalRamGb * 0.5f,
        cpuCores = 8,
        primaryAbi = "arm64-v8a",
        supportsVulkan = true,
        recommendedQuantization = "Q4_K_M",
        recommendedMaxParamsB = maxParams,
        recommendedContextSize = 2048,
        recommendedThreads = 4,
        memoryTierLabel = "Tier"
    )

    @Test
    fun deviceAdvisor_assessesThreeCompatibilityTiersByRam() {
        val lowRamProfile = fakeProfile(totalRamGb = 3.8f, maxParams = 1.0f)
        val midRamProfile = fakeProfile(totalRamGb = 6.0f, maxParams = 2.0f)
        val highRamProfile = fakeProfile(totalRamGb = 8.0f, maxParams = 3.5f)

        val tiny2Gb = CatalogDefaults.localModels.first { it.id == "smollm2_360m_q8" }
        val mid4Gb = CatalogDefaults.localModels.first { it.id == "qwen25_1_5b_q4km" }
        val mid6Gb = CatalogDefaults.localModels.first { it.id == "qwen25_3b_q4km" }
        val high8Gb = CatalogDefaults.localModels.first { it.id == "qwen25_7b_q4km" }
        val heavy12Gb = CatalogDefaults.localModels.first { it.id == "gemma4_26b_a4b_iq2m" }

        // 4GB phone: 2GB = COMFORTABLE (green), 4GB = RECOMMENDED (blue), 6GB+ = INCOMPATIBLE (red)
        assertEquals(ModelCompatibilityTier.COMFORTABLE, DeviceAdvisor.assessCompatibility(tiny2Gb, lowRamProfile))
        assertEquals(ModelCompatibilityTier.RECOMMENDED, DeviceAdvisor.assessCompatibility(mid4Gb, lowRamProfile))
        assertEquals(ModelCompatibilityTier.INCOMPATIBLE, DeviceAdvisor.assessCompatibility(mid6Gb, lowRamProfile))
        assertEquals(ModelCompatibilityTier.INCOMPATIBLE, DeviceAdvisor.assessCompatibility(heavy12Gb, lowRamProfile))
        assertFalse(DeviceAdvisor.isModelCompatible(heavy12Gb, lowRamProfile))
        assertTrue(DeviceAdvisor.isModelCompatible(heavy12Gb.copy(isDownloaded = true), lowRamProfile))

        // 6GB phone: 4GB = COMFORTABLE, 6GB = RECOMMENDED, 8GB = INCOMPATIBLE
        assertEquals(ModelCompatibilityTier.COMFORTABLE, DeviceAdvisor.assessCompatibility(mid4Gb, midRamProfile))
        assertEquals(ModelCompatibilityTier.RECOMMENDED, DeviceAdvisor.assessCompatibility(mid6Gb, midRamProfile))
        assertEquals(ModelCompatibilityTier.INCOMPATIBLE, DeviceAdvisor.assessCompatibility(high8Gb, midRamProfile))

        // 8GB phone: 6GB = COMFORTABLE, 8GB = RECOMMENDED, 12GB = INCOMPATIBLE
        assertEquals(ModelCompatibilityTier.COMFORTABLE, DeviceAdvisor.assessCompatibility(mid6Gb, highRamProfile))
        assertEquals(ModelCompatibilityTier.RECOMMENDED, DeviceAdvisor.assessCompatibility(high8Gb, highRamProfile))
        assertEquals(ModelCompatibilityTier.INCOMPATIBLE, DeviceAdvisor.assessCompatibility(heavy12Gb, highRamProfile))
    }

    @Test
    fun catalog_excludesLocalVisionAndImageModelsAndKeepsChatAndVoice() {
        val byCap = CatalogDefaults.localModels.groupBy { it.capability }
        assertTrue((byCap[ModelCapability.CHAT.name]?.size ?: 0) >= 16)
        assertNull(byCap[ModelCapability.VISION.name])
        assertNull(byCap[ModelCapability.IMAGE.name])
        assertTrue((byCap[ModelCapability.VOICE.name]?.size ?: 0) >= 5)
        assertNull(byCap[ModelCapability.AUDIO.name])

        val chatCapableCount = CatalogDefaults.localModels.count { it.supportsCapability(ModelCapability.CHAT) }
        assertTrue(chatCapableCount >= 16)
    }

    @Test
    fun hybridRouter_picksBestLocalModelPerIntentAndReusesLoadedRamModel() {
        val downloadedPool = listOf(
            CatalogDefaults.localModels.first { it.id == "smollm2_360m_q8" },
            CatalogDefaults.localModels.first { it.id == "qwen25_coder_3b_q4km" }
        )

        val codingPick = HybridModelRouter.pickBestLocalModel(PromptIntent.CODING_AND_MATH, downloadedPool)
        assertEquals("qwen25_coder_3b_q4km", codingPick?.id)

        val quickColdPick = HybridModelRouter.pickBestLocalModel(PromptIntent.QUICK_CHAT, downloadedPool)
        assertEquals("smollm2_360m_q8", quickColdPick?.id)

        // When qwen25_coder_3b_q4km is already warm in RAM, quick chat reuses it to avoid reload delay
        val quickWarmPick = HybridModelRouter.pickBestLocalModel(
            intent = PromptIntent.QUICK_CHAT,
            readyModels = downloadedPool,
            loadedChatModelId = "qwen25_coder_3b_q4km"
        )
        assertEquals("qwen25_coder_3b_q4km", quickWarmPick?.id)

        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.VISION, downloadedPool))
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.IMAGE_GENERATION, downloadedPool))
    }

    @Test
    fun hybridRouter_classifiesNaturalImageGenAndSkipsNonVisionCloud() {
        assertEquals(
            PromptIntent.IMAGE_GENERATION,
            HybridModelRouter.classifyIntent("Genera una imagen de un atardecer", false, false, false)
        )
        assertEquals(
            PromptIntent.CODING_AND_MATH,
            HybridModelRouter.classifyIntent("Escribe una función en Kotlin para ordenar una lista", false, false, false)
        )

        val textOnlyProvider = CloudProviderEntity(
            id = "provider_deepseek",
            type = CloudProviderType.DEEPSEEK.name,
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-test",
            selectedModel = "deepseek-chat",
            availableModelsCsv = "deepseek-chat,deepseek-reasoner",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )
        assertNull(HybridModelRouter.pickBestCloudModel(PromptIntent.VISION, listOf(textOnlyProvider)))

        val visionProvider = CloudProviderEntity(
            id = "provider_openai",
            type = CloudProviderType.OPENAI.name,
            displayName = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            selectedModel = "gpt-4o-mini",
            availableModelsCsv = "gpt-4o-mini,gpt-4o",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )
        assertNotNull(HybridModelRouter.pickBestCloudModel(PromptIntent.VISION, listOf(textOnlyProvider, visionProvider)))
    }

    @Test
    fun hybridRouter_enforcesStrictCapabilitiesAndPrefersLightweightForPlugins() {
        val chatOnly = listOf(CatalogDefaults.localModels.first { it.id == "qwen25_1_5b_q4km" })
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.VISION, chatOnly))
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.IMAGE_GENERATION, chatOnly))

        val legacyVision = chatOnly.first().copy(
            id = "legacy_vlm",
            capability = ModelCapability.VISION.name,
            secondaryCapabilities = ModelCapability.CHAT.name
        )
        val legacyImage = chatOnly.first().copy(
            id = "legacy_sd",
            capability = ModelCapability.IMAGE.name
        )
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.VISION, listOf(legacyVision)))
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.QUICK_CHAT, listOf(legacyVision)))
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.IMAGE_GENERATION, listOf(legacyImage)))
        assertNull(HybridModelRouter.pickBestLocalModel(PromptIntent.QUICK_CHAT, listOf(legacyImage)))

        // Plugin requests prefer lightweight 0.6B-2.2B models over 7B models when cold, or reuse warm RAM
        val chatPool = listOf(
            CatalogDefaults.localModels.first { it.id == "qwen25_1_5b_q4km" },
            CatalogDefaults.localModels.first { it.id == "qwen25_7b_q4km" }
        )
        val coldPluginPick = HybridModelRouter.pickBestLocalModel(
            intent = PromptIntent.GENERAL_REASONING,
            readyModels = chatPool,
            isPluginRequest = true
        )
        assertEquals("qwen25_1_5b_q4km", coldPluginPick?.id)
    }

    @Test
    fun hybridRouter_ranksUntestedEnabledCloudProvidersAndPrioritizesVerified() {
        val untestedCloud = CloudProviderEntity(
            id = "provider_gemini",
            type = CloudProviderType.GEMINI.name,
            displayName = "Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiKey = "AIza-test",
            selectedModel = "gemini-2.5-flash",
            availableModelsCsv = "gemini-2.5-flash",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = null
        )
        val verifiedCloud = CloudProviderEntity(
            id = "provider_openai",
            type = CloudProviderType.OPENAI.name,
            displayName = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            selectedModel = "gpt-4o-mini",
            availableModelsCsv = "gpt-4o-mini",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )

        val untestedOnly = HybridModelRouter.rankCloudModels(PromptIntent.QUICK_CHAT, listOf(untestedCloud))
        assertEquals(1, untestedOnly.size)
        assertEquals("provider_gemini", untestedOnly.first().first.id)

        val rankedBoth = HybridModelRouter.rankCloudModels(PromptIntent.QUICK_CHAT, listOf(untestedCloud, verifiedCloud))
        assertEquals("provider_openai", rankedBoth.first().first.id)
    }

    @Test
    fun hybridRouter_detectsBroaderExplanationRequestsAndEvasiveQuestions() {
        assertTrue(HybridModelRouter.isMoreContextRequest("Dame una explicación más amplia"))
        assertTrue(HybridModelRouter.isMoreContextRequest("más contexto por favor"))
        assertTrue(HybridModelRouter.isMoreContextRequest("quiero saber más"))
        assertTrue(HybridModelRouter.isMoreContextRequest("no me convence esa respuesta"))
        assertTrue(HybridModelRouter.isMoreContextRequest("I want to know more"))
        assertFalse(HybridModelRouter.isMoreContextRequest("¿Qué hora es?"))

        // Evasive clarifying questions should be caught and escalated
        assertTrue(
            HybridModelRouter.asksClarifyingQuestionInsteadOfAnswering(
                "Claro, ¿quieres saber algo específico sobre este tema?"
            )
        )
        assertTrue(
            HybridModelRouter.indicatesInsufficientContext(
                "¿Hay algún aspecto en particular en el que te gustaría profundizar?"
            )
        )
        assertTrue(
            HybridModelRouter.asksClarifyingQuestionInsteadOfAnswering(
                "Would you like to know something specific?"
            )
        )

        // A genuinely long, thorough explanation ending in a polite closing question must NOT be flagged
        val longDetailedReply = "La fotosíntesis es el proceso mediante el cual las plantas convierten la luz solar en energía química. ".repeat(8) +
            "¿Te gustaría saber algo más en específico?"
        assertFalse(HybridModelRouter.asksClarifyingQuestionInsteadOfAnswering(longDetailedReply))
    }

    @Test
    fun hybridRouter_routesImageGenerationStrictlyToCompatibleCloudProviders() {
        val deepseek = CloudProviderEntity(
            id = "provider_deepseek",
            type = CloudProviderType.DEEPSEEK.name,
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-ds",
            selectedModel = "deepseek-chat",
            availableModelsCsv = "deepseek-chat",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )
        val gemini = CloudProviderEntity(
            id = "provider_gemini",
            type = CloudProviderType.GEMINI.name,
            displayName = "Google Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta",
            apiKey = "AIza-test",
            selectedModel = "gemini-2.5-flash",
            availableModelsCsv = "gemini-2.5-flash,gemini-2.5-flash-image",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )
        val openai = CloudProviderEntity(
            id = "provider_openai",
            type = CloudProviderType.OPENAI.name,
            displayName = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-oa",
            selectedModel = "gpt-4o-mini",
            availableModelsCsv = "gpt-4o-mini,gpt-image-1",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )

        assertTrue(HybridModelRouter.rankCloudModels(PromptIntent.IMAGE_GENERATION, listOf(deepseek)).isEmpty())
        val ranked = HybridModelRouter.rankCloudModels(PromptIntent.IMAGE_GENERATION, listOf(deepseek, openai, gemini))
        assertEquals(2, ranked.size)
        assertEquals("provider_gemini", ranked[0].first.id)
        assertEquals("gemini-2.5-flash-image", ranked[0].second)
        assertEquals("provider_openai", ranked[1].first.id)
        assertEquals("gpt-image-1", ranked[1].second)
    }
}

