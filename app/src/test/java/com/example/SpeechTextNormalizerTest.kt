package com.example

import com.example.agent.SpeechTextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTextNormalizerTest {

    @Test
    fun normalizeForSpeech_removesUnnecessaryDashesAndKeepsNegativeNumbers() {
        val raw = """
            Hola — aquí tienes los pasos:
            - Opción A - rápida
            - Modelo Q4-K-M
            La temperatura es de -5 grados.
        """.trimIndent()

        val spoken = SpeechTextNormalizer.normalizeForSpeech(raw, languageCode = "es")
        assertFalse(spoken.contains("—"))
        assertFalse(spoken.contains(" - "))
        assertFalse(spoken.contains("Q4-K-M"))
        assertTrue(spoken.contains("Q4 K M"))
        assertTrue(spoken.contains("-5"))
    }

    @Test
    fun normalizeForSpeech_stripsEmojisAndAsciiEmoticons() {
        val raw = """
            Por eso para cosas en tiempo real como:
            - ⏰ La hora actual
            - 💵 Tasas de cambio
            - 🌤️ El clima :) 😊
        """.trimIndent()

        val spoken = SpeechTextNormalizer.normalizeForSpeech(raw, languageCode = "es")
        assertFalse(spoken.contains("⏰"))
        assertFalse(spoken.contains("💵"))
        assertFalse(spoken.contains("🌤"))
        assertFalse(spoken.contains("😊"))
        assertFalse(spoken.contains(":)"))
        assertTrue(spoken.contains("La hora actual"))
        assertTrue(spoken.contains("Tasas de cambio"))
        assertTrue(spoken.contains("El clima"))
    }

    @Test
    fun normalizeForSpeech_spellsPhoneNumbersDigitByDigitWithoutManglingOtherNumbers() {
        val cubanIntl = SpeechTextNormalizer.normalizeForSpeech("Llama al +53 5 234 5678 hoy.", "es")
        assertEquals("Llama al más 5 3, 5, 2 3 4, 5 6 7 8 hoy.", cubanIntl)

        val cubanPlain = SpeechTextNormalizer.normalizeForSpeech("Teléfono: 52345678.", "es")
        assertEquals("Teléfono: 5 2 3 4 5 6 7 8.", cubanPlain)

        val cubanDashed = SpeechTextNormalizer.normalizeForSpeech("Contacto 5234-5678", "es")
        assertEquals("Contacto 5 2 3 4, 5 6 7 8", cubanDashed)

        val usPhone = SpeechTextNormalizer.normalizeForSpeech("Call +1 (305) 555-1234", "en")
        assertEquals("Call plus 1, 3 0 5, 5 5 5, 1 2 3 4", usPhone)

        // Non-phone values must NOT be spelled digit-by-digit
        val nonPhone = SpeechTextNormalizer.normalizeForSpeech("Precio $1,250.50 a las 09:06 del 2026-12-26.", "es")
        assertTrue(nonPhone.contains("1,250.50"))
        assertTrue(nonPhone.contains("09:06"))
        assertTrue(nonPhone.contains("2026"))
    }

    @Test
    fun formatForSpeech_speaksOnlyTimeForLocalTimeQueriesEvenWhenTextIsLong() {
        val longReply = "Son las 09:06 (sábado, 26 de diciembre de 2026, zona America/Havana). " +
            "Recuerda que puedes consultar otros husos horarios cuando quieras."

        assertEquals(
            "Son las 9:06.",
            SpeechTextNormalizer.formatForSpeech(longReply, userPrompt = "dime la hora", languageCode = "es")
        )
        assertEquals(
            "Son las 9:06.",
            SpeechTextNormalizer.formatForSpeech(longReply, userPrompt = "qué hora es", languageCode = "es")
        )
        assertEquals(
            "Es la 1:15.",
            SpeechTextNormalizer.formatForSpeech("Ahora mismo es la 01:15 de la madrugada.", userPrompt = "dime la hora", languageCode = "es")
        )
        assertEquals(
            "It is 9:06 AM.",
            SpeechTextNormalizer.formatForSpeech("It is 09:06 AM (Saturday, Dec 26, 2026).", userPrompt = "what time is it", languageCode = "en")
        )

        // Flagged direct TIME plugin reply speaks only the time
        assertEquals(
            "Son las 9:06.",
            SpeechTextNormalizer.formatForSpeech(longReply, userPrompt = null, languageCode = "es", isTimeResponse = true)
        )
    }

    @Test
    fun isLocalOnlyTimeQuery_respectsExternalPlacesAndDateQueries() {
        assertTrue(SpeechTextNormalizer.isLocalOnlyTimeQuery("dime la hora"))
        assertTrue(SpeechTextNormalizer.isLocalOnlyTimeQuery("¿Qué hora es?"))
        assertTrue(SpeechTextNormalizer.isLocalOnlyTimeQuery("dime la hora del celular"))
        assertTrue(SpeechTextNormalizer.isLocalOnlyTimeQuery("la hora"))
        assertFalse(SpeechTextNormalizer.isLocalOnlyTimeQuery("dime la hora en Madrid"))
        assertFalse(SpeechTextNormalizer.isLocalOnlyTimeQuery("what time is it in Tokyo"))
        assertFalse(SpeechTextNormalizer.isLocalOnlyTimeQuery("dime la hora y fecha"))
        assertFalse(SpeechTextNormalizer.isLocalOnlyTimeQuery("qué fecha es hoy"))
    }
}
