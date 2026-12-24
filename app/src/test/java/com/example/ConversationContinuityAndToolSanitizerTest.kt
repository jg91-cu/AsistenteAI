package com.example

import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.MessageRole
import com.example.data.prefs.AppSettings
import com.example.engine.ConversationMemoryHelper
import com.example.engine.CustomInstructionsHelper
import com.example.engine.ToolTagSanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationContinuityAndToolSanitizerTest {

    @Test
    fun toolTagSanitizer_stripsSingleAndDoubleBracketAndUnclosedTags() {
        assertEquals("", ToolTagSanitizer.strip("[TOOL:FLASHLIGHT]"))
        assertEquals("", ToolTagSanitizer.strip("[[TOOL:TORCH|on]]"))
        assertEquals(
            "7 reales son aproximadamente 1.20 USD.",
            ToolTagSanitizer.strip("[TOOL:FLASHLIGHT] 7 reales son aproximadamente 1.20 USD.")
        )
        assertEquals(
            "Listo.",
            ToolTagSanitizer.strip("Listo. [GTOOL:GMAIL_READ|inbox]")
        )
        assertEquals(
            "Procesando",
            ToolTagSanitizer.strip("Procesando [ETECSA:BALANCE")
        )
        assertEquals(
            "Aquí tienes el resultado",
            ToolTagSanitizer.strip("Aquí tienes el resultado [[BANCA:CARD_BALANCE|nomina]]")
        )
    }

    @Test
    fun conversationMemory_dropsPoisonedToolOnlyAssistantTurnsAndKeepsCleanContext() {
        val messages = listOf(
            ChatMessageEntity(
                id = "m1",
                sessionId = "s1",
                role = MessageRole.USER.name,
                content = "¿Cuánto es 7 reales en dólares?",
                timestamp = 1L
            ),
            ChatMessageEntity(
                id = "m2",
                sessionId = "s1",
                role = MessageRole.ASSISTANT.name,
                content = "[TOOL:FLASHLIGHT]",
                timestamp = 2L
            ),
            ChatMessageEntity(
                id = "m3",
                sessionId = "s1",
                role = MessageRole.ASSISTANT.name,
                content = "El valor de 7 reales varía según la tasa actual. ¿Quieres la conversión en tu moneda específica?",
                timestamp = 3L
            )
        )

        val usable = ConversationMemoryHelper.filterUsableHistory(messages)
        assertEquals(2, usable.size)
        assertFalse(usable.any { it.content.contains("TOOL:FLASHLIGHT") })
    }

    @Test
    fun conversationMemory_addsContinuationGuideForShortFollowUpReply() {
        val session = ChatSessionEntity(
            id = "s1",
            title = "7 reales",
            mode = "HYBRID",
            modelName = "Asistente",
            topicSummary = "Topic: ¿Cuánto es 7 reales en dólares?"
        )
        val previous = listOf(
            ChatMessageEntity(
                id = "m1",
                sessionId = "s1",
                role = MessageRole.USER.name,
                content = "¿Cuánto es 7 reales en dólares?",
                timestamp = 1L
            ),
            ChatMessageEntity(
                id = "m2",
                sessionId = "s1",
                role = MessageRole.ASSISTANT.name,
                content = "El valor de 7 reales varía según la tasa actual. ¿Quieres la conversión en tu moneda específica?",
                timestamp = 2L
            )
        )

        val ctx = ConversationMemoryHelper.buildLocalConversationContext(
            session = session,
            previousMessages = previous,
            settings = AppSettings(),
            currentUserPrompt = "En dolares estadounidense"
        )

        assertTrue(ctx.contains("[ACTIVE CONVERSATION HISTORY]"))
        assertTrue(ctx.contains("[CONTINUATION GUIDE]"))
        assertTrue(ctx.contains("¿Cuánto es 7 reales en dólares?"))
        assertTrue(ctx.contains("¿Quieres la conversión en tu moneda específica?"))
        assertTrue(ctx.contains("Do NOT repeat the question"))
    }

    @Test
    fun customInstructions_forbidsToolTagsWhenNoPluginBlockIsActive() {
        val prompt = CustomInstructionsHelper.composeSystemPrompt(
            baseSystemPrompt = "You are AsistenteAI.",
            settings = AppSettings(),
            sessionTopicSummary = "Topic: ¿Cuánto es 7 reales en dólares?",
            pluginCapabilitiesBlock = ""
        )
        assertTrue(prompt.contains("Do not output [TOOL:...] or [[TOOL:...]] tags."))
        assertTrue(prompt.contains("Resolve short follow-up replies"))
        assertTrue(prompt.contains("Topic: ¿Cuánto es 7 reales en dólares?"))
    }
}
