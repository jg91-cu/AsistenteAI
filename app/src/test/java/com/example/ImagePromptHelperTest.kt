package com.example

import com.example.data.local.ChatMessageEntity
import com.example.data.local.MessageRole
import com.example.engine.HybridModelRouter
import com.example.engine.ImagePromptHelper
import com.example.engine.PromptIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagePromptHelperTest {

    @Test
    fun isExplicitImageRequest_detectsSpanishAndEnglishVariants() {
        assertTrue(ImagePromptHelper.isExplicitImageRequest("créame una imagen de 2 lobos"))
        assertTrue(ImagePromptHelper.isExplicitImageRequest("creame una imagen de 2 lobos"))
        assertTrue(ImagePromptHelper.isExplicitImageRequest("hazme una foto de un paisaje"))
        assertTrue(ImagePromptHelper.isExplicitImageRequest("genérame un dibujo de un castillo"))
        assertTrue(ImagePromptHelper.isExplicitImageRequest("dibújame un gato"))
        assertTrue(ImagePromptHelper.isExplicitImageRequest("/imagine two wolves in snow"))
        assertTrue(ImagePromptHelper.isExplicitImageRequest("create an image of a dragon"))

        assertEquals(
            PromptIntent.IMAGE_GENERATION,
            HybridModelRouter.classifyIntent("créame una imagen de 2 lobos", hasImage = false, hasDocument = false, wantsImageGen = false)
        )
    }

    @Test
    fun isExplicitImageRequest_ignoresQuestionsAndGallerySearches() {
        assertFalse(ImagePromptHelper.isExplicitImageRequest("¿cómo se crea una imagen?"))
        assertFalse(ImagePromptHelper.isExplicitImageRequest("busca una foto en mi galería"))
        assertFalse(ImagePromptHelper.isExplicitImageRequest("¿dónde está la imagen?"))
        assertFalse(ImagePromptHelper.isExplicitImageRequest("hola, ¿cómo estás?"))
    }

    @Test
    fun resolve_handlesFreshFollowUpAndReferencePreviousRules() {
        // 1. First request
        val first = ImagePromptHelper.resolve(
            rawPrompt = "créame una imagen de 2 lobos",
            explicitModeToggle = false,
            lastImagePrompt = null,
            lastAssistantWasImage = false
        )
        assertNotNull(first)
        assertEquals("2 lobos", first!!.finalPrompt)
        assertFalse(first.usedPreviousContext)

        // 2. Follow-up details right after an image refine it
        val refined = ImagePromptHelper.resolve(
            rawPrompt = "de noche con nieve y luna llena",
            explicitModeToggle = false,
            lastImagePrompt = "2 lobos",
            lastAssistantWasImage = true
        )
        assertNotNull(refined)
        assertEquals("2 lobos, de noche con nieve y luna llena", refined!!.finalPrompt)
        assertTrue(refined.usedPreviousContext)

        // 3. "creame otra imagen de un barco" resets previous context
        val fresh = ImagePromptHelper.resolve(
            rawPrompt = "créame otra imagen de un barco",
            explicitModeToggle = false,
            lastImagePrompt = "2 lobos, de noche con nieve y luna llena",
            lastAssistantWasImage = true
        )
        assertNotNull(fresh)
        assertEquals("un barco", fresh!!.finalPrompt)
        assertFalse(fresh.usedPreviousContext)

        // 4. "creame otra imagen de un barco que contenga algo de la anterior" keeps previous context
        val linked = ImagePromptHelper.resolve(
            rawPrompt = "créame otra imagen de un barco que contenga algo de la anterior",
            explicitModeToggle = false,
            lastImagePrompt = "2 lobos",
            lastAssistantWasImage = true
        )
        assertNotNull(linked)
        assertTrue(linked!!.usedPreviousContext)
        assertTrue(linked.finalPrompt.startsWith("2 lobos,"))
        assertTrue(linked.finalPrompt.contains("barco"))

        // 5. Question right after an image does NOT hijack normal chat
        val question = ImagePromptHelper.resolve(
            rawPrompt = "¿dónde está la imagen?",
            explicitModeToggle = false,
            lastImagePrompt = "2 lobos",
            lastAssistantWasImage = true
        )
        assertNull(question)
    }

    @Test
    fun extractLastImagePrompt_readsSpanishAndEnglishFormats() {
        val history = listOf(
            ChatMessageEntity(
                id = "1",
                sessionId = "s1",
                role = MessageRole.ASSISTANT.name,
                content = "Imagen generada para: **2 lobos en la nieve**",
                generatedImagePath = "/tmp/sd_1.png",
                timestamp = 1L
            )
        )
        assertEquals("2 lobos en la nieve", ImagePromptHelper.extractLastImagePrompt(history))
    }
}
