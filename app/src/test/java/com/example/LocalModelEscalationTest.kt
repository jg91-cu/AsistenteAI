package com.example

import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.HybridModelRouter
import com.example.engine.LocalEscalationLevel
import com.example.engine.PromptIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelEscalationTest {

    @Test
    fun isMoreContextRequest_detectsSpanishAndEnglishFollowUps() {
        assertTrue(HybridModelRouter.isMoreContextRequest("Dame más contexto de eso"))
        assertTrue(HybridModelRouter.isMoreContextRequest("Puedes profundizar un poco?"))
        assertTrue(HybridModelRouter.isMoreContextRequest("Amplía la respuesta por favor"))
        assertTrue(HybridModelRouter.isMoreContextRequest("Can you elaborate with more details?"))
        assertFalse(HybridModelRouter.isMoreContextRequest("Hola, cómo estás"))
        assertFalse(HybridModelRouter.isMoreContextRequest("Enciende la linterna"))
    }

    @Test
    fun indicatesInsufficientContext_detectsUnsureOrLimitedReplies() {
        assertTrue(HybridModelRouter.indicatesInsufficientContext("Lo siento, no tengo más información sobre ese tema."))
        assertTrue(HybridModelRouter.indicatesInsufficientContext("Necesito más contexto para responder."))
        assertTrue(HybridModelRouter.indicatesInsufficientContext("I don't have enough information to elaborate."))
        assertTrue(HybridModelRouter.indicatesInsufficientContext("Para ajustar el cliente ID de autenticación de Google, sigue los pasos de seguridad para tu cuenta."))
        assertFalse(HybridModelRouter.indicatesInsufficientContext("El río Amazonas es el más caudaloso del mundo."))
    }

    @Test
    fun hasSafeFreeRamToLoad_blocksHeavyUpgradeWhenFreeRamIsLow() {
        val qwen3b = LocalModelEntity(
            id = "qwen_3b",
            name = "Qwen2.5-3B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            sizeBytes = 2_100_000_000L,
            parameterBillions = 3.0f,
            isDownloaded = true
        )
        val lowFreeRam = DeviceHardwareProfile(
            deviceName = "Test Phone",
            socName = "Test",
            totalRamGb = 8.0f,
            availableRamGb = 2.0f,
            cpuCores = 8,
            primaryAbi = "arm64-v8a",
            supportsVulkan = true,
            recommendedQuantization = "Q4_K_M",
            recommendedMaxParamsB = 3.5f,
            recommendedContextSize = 4096,
            recommendedThreads = 4,
            memoryTierLabel = "Performance"
        )
        val plentyFreeRam = lowFreeRam.copy(availableRamGb = 4.2f)

        assertFalse(DeviceAdvisor.hasSafeFreeRamToLoad(qwen3b, lowFreeRam, currentlyLoadedModelSizeBytes = 700_000_000L))
        assertTrue(DeviceAdvisor.hasSafeFreeRamToLoad(qwen3b, plentyFreeRam, currentlyLoadedModelSizeBytes = 700_000_000L))

        val (ctxLow, batchLow) = DeviceAdvisor.safeRuntimeParams(4096, 512, lowFreeRam)
        assertEquals(1024, ctxLow)
        assertEquals(128, batchLow)
    }

    @Test
    fun findLargerLocalModel_picksBiggerParameterOrContextModel() {
        val small = LocalModelEntity(
            id = "small",
            name = "Tiny 1B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            parameterBillions = 1.0f,
            contextLimit = 2048,
            isDownloaded = true
        )
        val medium = LocalModelEntity(
            id = "medium",
            name = "Chat 3B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            parameterBillions = 3.0f,
            contextLimit = 4096,
            isDownloaded = true
        )
        val largeNotDownloaded = LocalModelEntity(
            id = "large_dl",
            name = "Huge 8B",
            family = "Llama",
            capability = ModelCapability.CHAT.name,
            parameterBillions = 8.0f,
            contextLimit = 8192,
            isDownloaded = false
        )
        val largeCtxSameSize = LocalModelEntity(
            id = "same_size_big_ctx",
            name = "Tiny 1B Long",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            parameterBillions = 1.0f,
            contextLimit = 8192,
            isDownloaded = true
        )
        val voiceModel = LocalModelEntity(
            id = "voice",
            name = "Whisper",
            family = "Whisper",
            capability = ModelCapability.VOICE.name,
            parameterBillions = 5.0f,
            contextLimit = 8192,
            isDownloaded = true
        )

        val bestUpgrade = HybridModelRouter.findLargerLocalModel(
            currentModel = small,
            readyModels = listOf(small, medium, largeNotDownloaded, largeCtxSameSize, voiceModel),
            intent = PromptIntent.GENERAL_REASONING
        )
        assertEquals("medium", bestUpgrade?.id)

        val ctxUpgrade = HybridModelRouter.findLargerLocalModel(
            currentModel = small,
            readyModels = listOf(small, largeCtxSameSize, voiceModel),
            intent = PromptIntent.DOCUMENT_LONG_CONTEXT
        )
        assertEquals("same_size_big_ctx", ctxUpgrade?.id)

        val noneAvailable = HybridModelRouter.findLargerLocalModel(
            currentModel = medium,
            readyModels = listOf(small, medium, largeNotDownloaded, voiceModel),
            intent = PromptIntent.GENERAL_REASONING
        )
        assertNull(noneAvailable)
    }

    @Test
    fun classifyEscalationLevel_distinguishesDeepStandardAndNone() {
        assertEquals(
            LocalEscalationLevel.DEEP,
            HybridModelRouter.classifyEscalationLevel("Dame aún más contexto sobre esto")
        )
        assertEquals(
            LocalEscalationLevel.DEEP,
            HybridModelRouter.classifyEscalationLevel("Explícalo con aún más detalles, por favor")
        )
        assertEquals(
            LocalEscalationLevel.DEEP,
            HybridModelRouter.classifyEscalationLevel("Usa el modelo más grande para responder")
        )
        assertEquals(
            LocalEscalationLevel.DEEP,
            HybridModelRouter.classifyEscalationLevel("Give me even more detail and do a deep dive")
        )
        assertEquals(
            LocalEscalationLevel.STANDARD,
            HybridModelRouter.classifyEscalationLevel("Dame más contexto")
        )
        assertEquals(
            LocalEscalationLevel.STANDARD,
            HybridModelRouter.classifyEscalationLevel("Puedes darme más detalles?")
        )
        assertEquals(
            LocalEscalationLevel.STANDARD,
            HybridModelRouter.classifyEscalationLevel("Can you elaborate more?")
        )
        assertEquals(
            LocalEscalationLevel.NONE,
            HybridModelRouter.classifyEscalationLevel("Cuál es la capital de Francia?")
        )
    }

    @Test
    fun pickBestModelForFreeRam_respectsStandardVsTightMarginsAndFiltersCapabilities() {
        val currentSmall = LocalModelEntity(
            id = "lfm_1b",
            name = "LFM2.5 1.2B",
            family = "LFM",
            capability = ModelCapability.CHAT.name,
            sizeBytes = 750_000_000L,
            parameterBillions = 1.2f,
            contextLimit = 4096,
            isDownloaded = true
        )
        // 1.5 GiB -> STANDARD needs 1.5*1.35 + 0.55 = 2.575 GB; DEEP needs 1.5*1.15 + 0.45 = 2.175 GB
        val mid2b = LocalModelEntity(
            id = "gemma_2b",
            name = "Gemma 2B",
            family = "Gemma",
            capability = ModelCapability.CHAT.name,
            sizeBytes = (1.5 * 1024 * 1024 * 1024).toLong(),
            parameterBillions = 2.0f,
            contextLimit = 4096,
            isDownloaded = true
        )
        // 2.0 GiB -> STANDARD needs 2.0*1.35 + 0.55 = 3.25 GB; DEEP needs 2.0*1.15 + 0.45 = 2.75 GB
        val big3b = LocalModelEntity(
            id = "qwen_3b",
            name = "Qwen2.5 3B",
            family = "Qwen",
            capability = ModelCapability.CHAT.name,
            sizeBytes = (2.0 * 1024 * 1024 * 1024).toLong(),
            parameterBillions = 3.0f,
            contextLimit = 4096,
            isDownloaded = true
        )
        val hugeNotDownloaded = big3b.copy(id = "llama_8b", parameterBillions = 8.0f, isDownloaded = false)
        val imageModel = big3b.copy(id = "sd_q4", capability = ModelCapability.IMAGE.name, parameterBillions = 4.0f)
        val audioModel = big3b.copy(id = "tts_big", capability = ModelCapability.AUDIO.name, parameterBillions = 4.0f)
        val voiceModel = big3b.copy(id = "whisper_big", capability = ModelCapability.VOICE.name, parameterBillions = 4.0f)

        val models = listOf(currentSmall, mid2b, big3b, hugeNotDownloaded, imageModel, audioModel, voiceModel)

        val baseProfile = DeviceHardwareProfile(
            deviceName = "Test Phone",
            socName = "Test",
            totalRamGb = 6.0f,
            availableRamGb = 2.95f,
            cpuCores = 8,
            primaryAbi = "arm64-v8a",
            supportsVulkan = true,
            recommendedQuantization = "Q4_K_M",
            recommendedMaxParamsB = 3.5f,
            recommendedContextSize = 4096,
            recommendedThreads = 4,
            memoryTierLabel = "Balanced"
        )

        // At 2.95 GB free: STANDARD fits mid2b (2.575 GB) but NOT big3b (3.25 GB)
        val standardPick = HybridModelRouter.pickBestModelForFreeRam(
            currentModel = currentSmall,
            readyModels = models,
            freeRamProfile = baseProfile,
            intent = PromptIntent.GENERAL_REASONING,
            tightMargin = false
        )
        assertEquals("gemma_2b", standardPick?.id)

        // At 2.95 GB free: DEEP tight margin fits big3b (2.75 GB)
        val deepPick = HybridModelRouter.pickBestModelForFreeRam(
            currentModel = currentSmall,
            readyModels = models,
            freeRamProfile = baseProfile,
            intent = PromptIntent.GENERAL_REASONING,
            tightMargin = true
        )
        assertEquals("qwen_3b", deepPick?.id)

        // At 2.10 GB free: neither mid2b (2.175 GB) nor big3b (2.75 GB) fits safely even in DEEP mode
        val lowProfile = baseProfile.copy(availableRamGb = 2.10f)
        val rejected = HybridModelRouter.pickBestModelForFreeRam(
            currentModel = currentSmall,
            readyModels = models,
            freeRamProfile = lowProfile,
            intent = PromptIntent.GENERAL_REASONING,
            tightMargin = true
        )
        assertNull(rejected)

        // Tight memory runtime parameter caps
        val (ctxTightLow, batchTightLow) = DeviceAdvisor.safeRuntimeParams(
            desiredContextSize = 4096,
            desiredBatchSize = 512,
            profile = baseProfile.copy(availableRamGb = 2.5f),
            tightMemoryMode = true
        )
        assertEquals(1024, ctxTightLow)
        assertEquals(128, batchTightLow)

        val (ctxTightMid, batchTightMid) = DeviceAdvisor.safeRuntimeParams(
            desiredContextSize = 4096,
            desiredBatchSize = 512,
            profile = baseProfile.copy(availableRamGb = 3.5f),
            tightMemoryMode = true
        )
        assertEquals(2048, ctxTightMid)
        assertEquals(256, batchTightMid)
    }
}
