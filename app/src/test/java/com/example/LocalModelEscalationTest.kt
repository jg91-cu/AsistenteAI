package com.example

import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.engine.HybridModelRouter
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
        assertFalse(HybridModelRouter.indicatesInsufficientContext("El río Amazonas es el más caudaloso del mundo."))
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
}
