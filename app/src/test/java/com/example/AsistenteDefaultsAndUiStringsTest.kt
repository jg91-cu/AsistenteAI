package com.example

import com.example.data.prefs.AppSettings
import com.example.ui.chat.ChatUiState
import com.example.ui.i18n.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsistenteDefaultsAndUiStringsTest {

    @Test
    fun appSettings_defaultsToAsistenteEnabledAndNamedAsistente() {
        val defaults = AppSettings()
        assertTrue(defaults.agentEnabled)
        assertEquals("Asistente", defaults.agentName)
    }

    @Test
    fun chatUiState_defaultsToAsistenteActiveWithoutConfiguredModels() {
        val uiState = ChatUiState()
        assertTrue(uiState.agentEnabled)
        assertEquals("Asistente", uiState.agentName)
        assertFalse(uiState.hasConfiguredModels)
    }

    @Test
    fun localizedStrings_useAsistenteTerminologyAndIncludeModelsPrompt() {
        val es = stringsForLanguage("es")
        assertTrue(es.agentSectionTitle.contains("Asistente", ignoreCase = true))
        assertFalse(es.agentSectionTitle.contains("Agente", ignoreCase = true))
        assertTrue(es.enableAgentTitle.contains("Asistente", ignoreCase = true))
        assertFalse(es.enableAgentTitle.contains("Agente", ignoreCase = true))
        assertTrue(es.agentNameLabel.contains("Asistente", ignoreCase = true))
        assertTrue(es.assistantNeedsModelsMessage.isNotBlank())
        assertTrue(es.assistantNeedsModelsTapHint.isNotBlank())
        assertTrue(es.goToModelsBtn.isNotBlank())
        assertTrue(es.cloudUnavailableMessage.isNotBlank())
        assertTrue(es.modelInMemoryBadge.isNotBlank())
        assertTrue(es.modelInstalledBadge.isNotBlank())
        assertTrue(es.noLocalImageModelMsg.isNotBlank())

        val en = stringsForLanguage("en")
        assertTrue(en.agentSectionTitle.contains("Assistant", ignoreCase = true))
        assertFalse(en.agentSectionTitle.contains("Agent", ignoreCase = true))
        assertTrue(en.enableAgentTitle.contains("Assistant", ignoreCase = true))
        assertFalse(en.enableAgentTitle.contains("Agent", ignoreCase = true))
        assertTrue(en.assistantNeedsModelsMessage.isNotBlank())
        assertTrue(en.assistantNeedsModelsTapHint.isNotBlank())
        assertTrue(en.goToModelsBtn.isNotBlank())
        assertTrue(en.cloudUnavailableMessage.isNotBlank())
        assertTrue(en.modelInMemoryBadge.isNotBlank())
        assertTrue(en.modelInstalledBadge.isNotBlank())
        assertTrue(en.noLocalImageModelMsg.isNotBlank())
    }
}
