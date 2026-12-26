package com.example

import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.engine.CloudProviderHealthTracker
import com.example.engine.CloudProxyHelper
import com.example.engine.HybridModelRouter
import com.example.engine.PromptIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class CloudClockSyncAndCircuitBreakerTest {

    @Test
    fun clockSync_calibratesOneHourSkewFromDateHeaderAndServerJson() {
        CloudProxyHelper.clearClockOffsetForTesting()
        try {
            val realServerEpochSec = 1_766_759_487L
            val skewedLocalMs = (realServerEpochSec - 3600L) * 1000L // phone 1 hour behind

            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val dateHeader = fmt.format(Date(realServerEpochSec * 1000L))

            assertTrue(CloudProxyHelper.calibrateClockFromDateHeader(dateHeader, skewedLocalMs))
            assertEquals(3600L, CloudProxyHelper.getClockOffsetSeconds())
            assertEquals(realServerEpochSec, CloudProxyHelper.adjustedEpochSec(skewedLocalMs))

            CloudProxyHelper.clearClockOffsetForTesting()
            val body = """{"error":"Marca de tiempo inválida o expirada.","serverTimeSec":$realServerEpochSec}"""
            assertTrue(
                CloudProxyHelper.calibrateClockFromResponse(
                    dateHeader = null,
                    serverTimeHeader = null,
                    responseBody = body,
                    localNowMs = skewedLocalMs
                )
            )
            assertEquals(realServerEpochSec, CloudProxyHelper.adjustedEpochSec(skewedLocalMs))
            assertTrue(CloudProxyHelper.isExpiredTimestampError(401, body))
            assertFalse(CloudProxyHelper.isExpiredTimestampError(401, """{"error":"Invalid API key"}"""))
        } finally {
            CloudProxyHelper.clearClockOffsetForTesting()
        }
    }

    @Test
    fun circuitBreaker_pausesFailingProvidersButNeverPausesExpiredTimestamp() {
        var now = 1_000_000L
        val tracker = CloudProviderHealthTracker(clockMs = { now })

        // Proxy clock skew should NOT pause the provider
        tracker.recordFailure("openai", "API Error (401): Marca de tiempo inválida o expirada")
        assertFalse(tracker.isPaused("openai", now))

        // Real invalid key 401 pauses immediately for 10 min
        tracker.recordFailure("openai", "API Error (401): Incorrect API key provided")
        assertTrue(tracker.isPaused("openai", now))
        assertTrue(tracker.isPaused("openai", now + 9 * 60_000L))
        assertFalse(tracker.isPaused("openai", now + 10 * 60_000L + 1L))

        // 5xx requires 2 consecutive failures before opening circuit
        tracker.recordFailure("deepseek", "API Error (502): Bad Gateway")
        assertFalse(tracker.isPaused("deepseek", now))
        tracker.recordFailure("deepseek", "API Error (502): Bad Gateway")
        assertTrue(tracker.isPaused("deepseek", now))

        // Success closes circuit immediately
        tracker.recordSuccess("deepseek")
        assertFalse(tracker.isPaused("deepseek", now))

        // 429 pauses for 60s
        tracker.recordFailure("gemini", "API Error (429): Rate limit exceeded")
        assertTrue(tracker.isPaused("gemini", now + 30_000L))
        assertFalse(tracker.isPaused("gemini", now + 61_000L))
    }

    @Test
    fun rankCloudModels_skipsPausedProviders() {
        val openai = CloudProviderEntity(
            id = "openai",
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
        val deepseek = CloudProviderEntity(
            id = "deepseek",
            type = CloudProviderType.DEEPSEEK.name,
            displayName = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-test",
            selectedModel = "deepseek-chat",
            availableModelsCsv = "deepseek-chat",
            isEnabled = true,
            isConfigured = true,
            lastTestedOk = true
        )

        val ranked = HybridModelRouter.rankCloudModels(
            intent = PromptIntent.QUICK_CHAT,
            providers = listOf(openai, deepseek),
            pausedProviderIds = setOf("openai")
        )
        assertEquals(1, ranked.size)
        assertEquals("deepseek", ranked.first().first.id)

        val allPaused = HybridModelRouter.rankCloudModels(
            intent = PromptIntent.QUICK_CHAT,
            providers = listOf(openai, deepseek),
            pausedProviderIds = setOf("openai", "deepseek")
        )
        assertTrue(allPaused.isEmpty())
    }
}
