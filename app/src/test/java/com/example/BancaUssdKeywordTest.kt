package com.example

import com.example.data.prefs.AppSettings
import com.example.data.prefs.BancaUssdEntry
import com.example.engine.BancaRemotaPluginExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BancaUssdKeywordTest {

    @Test
    fun matchesEntryKeywordOrCode_handlesAccentsCommaSeparatedAndCodes() {
        val entry = BancaUssdEntry(
            id = "agua_custom",
            code = "*444*53#",
            functionName = "Pago de agua",
            keyword = "pagar agua, factura hidráulica, x",
            category = "custom"
        )

        assertTrue(
            BancaRemotaPluginExecutor.matchesEntryKeywordOrCode(
                normPrompt = "quiero pagar agua ahora",
                rawPromptLower = "quiero pagar agua ahora",
                entry = entry
            )
        )
        assertTrue(
            BancaRemotaPluginExecutor.matchesEntryKeywordOrCode(
                normPrompt = "consultar factura hidraulica",
                rawPromptLower = "consultar factura hidráulica",
                entry = entry
            )
        )
        assertTrue(
            BancaRemotaPluginExecutor.matchesEntryKeywordOrCode(
                normPrompt = "marca *444*53#",
                rawPromptLower = "marca *444*53#",
                entry = entry
            )
        )
        // Too-short keyword "x" should not trigger false positives
        assertFalse(
            BancaRemotaPluginExecutor.matchesEntryKeywordOrCode(
                normPrompt = "examen de historia",
                rawPromptLower = "examen de historia",
                entry = entry
            )
        )
    }

    @Test
    fun effectiveUssdCodes_returnsDefaultsUntilCustomized() {
        val defaultSettings = AppSettings(bancaUssdCustomized = false)
        val defaults = BancaRemotaPluginExecutor.effectiveUssdCodes(defaultSettings, isEs = true)
        assertEquals(BancaRemotaPluginExecutor.REGISTERED_BANK_USSD_CODES.size, defaults.size)
        assertTrue(defaults.all { it.keyword.isNotBlank() })

        val customList = listOf(
            BancaUssdEntry("c1", "*444*99#", "Servicio custom", "mi banco", "custom")
        )
        val customizedSettings = AppSettings(bancaUssdCustomized = true, bancaUssdCodes = customList)
        val effective = BancaRemotaPluginExecutor.effectiveUssdCodes(customizedSettings, isEs = true)
        assertEquals(customList, effective)
    }
}
