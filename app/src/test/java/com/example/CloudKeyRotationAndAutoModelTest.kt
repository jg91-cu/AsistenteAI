package com.example

import com.example.data.local.CloudProviderType
import com.example.engine.CloudApiKeyEntry
import com.example.engine.CloudKeyRotationHelper
import com.example.engine.CloudProviderPoolConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class CloudKeyRotationAndAutoModelTest {

    @Test
    fun maskApiKey_hidesPrefixAndShowsLastFour() {
        assertEquals("••••wxyz", CloudKeyRotationHelper.maskApiKey("sk-1234567890wxyz"))
        assertEquals("••••", CloudKeyRotationHelper.maskApiKey("abc"))
        assertEquals("••••", CloudKeyRotationHelper.maskApiKey("   "))
    }

    @Test
    fun nextLocalMidnightMs_returnsFutureMidnightWithin24Hours() {
        val now = System.currentTimeMillis()
        val midnight = CloudKeyRotationHelper.nextLocalMidnightMs(now)
        assertTrue(midnight > now)
        val delta = midnight - now
        assertTrue(delta <= 24L * 60L * 60L * 1000L)

        val cal = Calendar.getInstance().apply { timeInMillis = midnight }
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertEquals(0, cal.get(Calendar.SECOND))
        assertEquals(0, cal.get(Calendar.MILLISECOND))
    }

    @Test
    fun isQuotaExhaustedError_detects429AndQuotaBodiesOnly() {
        assertTrue(CloudKeyRotationHelper.isQuotaExhaustedError(429, ""))
        assertTrue(CloudKeyRotationHelper.isQuotaExhaustedError(403, """{"error":"RESOURCE_EXHAUSTED quota exceeded"}"""))
        assertTrue(CloudKeyRotationHelper.isQuotaExhaustedError(402, "Insufficient credit balance"))
        assertTrue(CloudKeyRotationHelper.isQuotaExhaustedError(400, "Daily token limit reached"))

        assertFalse(CloudKeyRotationHelper.isQuotaExhaustedError(401, "Invalid API key"))
        assertFalse(CloudKeyRotationHelper.isQuotaExhaustedError(404, "Model not found"))
        assertFalse(CloudKeyRotationHelper.isQuotaExhaustedError(500, "Internal server error"))
    }

    @Test
    fun isModelUnavailableError_detects404AndMissingModelBodies() {
        assertTrue(CloudKeyRotationHelper.isModelUnavailableError(404, "Not found"))
        assertTrue(CloudKeyRotationHelper.isModelUnavailableError(400, "The model does not exist"))
        assertFalse(CloudKeyRotationHelper.isModelUnavailableError(429, "Quota exceeded"))
        assertFalse(CloudKeyRotationHelper.isModelUnavailableError(401, "Unauthorized"))
    }

    @Test
    fun buildOrderedKeys_skipsExhaustedPrimaryAndPromotesBackupThenRestores() {
        val now = 1_000_000L
        val tomorrow = now + 86_400_000L
        val configExhausted = CloudProviderPoolConfig(
            autoSelectModel = true,
            primaryExhaustedUntilMs = tomorrow,
            backupKeys = listOf(
                CloudApiKeyEntry(id = "b1", apiKey = "key-backup-1", label = "Cuenta 2", exhaustedUntilMs = 0L),
                CloudApiKeyEntry(id = "b2", apiKey = "key-backup-2", label = "Cuenta 3", exhaustedUntilMs = tomorrow)
            )
        )

        val orderedNow = CloudKeyRotationHelper.buildOrderedKeys("key-primary", configExhausted, nowMs = now)
        assertEquals(listOf("key-backup-1"), orderedNow.map { it.apiKey })

        val orderedTomorrow = CloudKeyRotationHelper.buildOrderedKeys("key-primary", configExhausted, nowMs = tomorrow + 1)
        assertEquals(listOf("key-primary", "key-backup-1", "key-backup-2"), orderedTomorrow.map { it.apiKey })
    }

    @Test
    fun buildOrderedKeys_deduplicatesMatchingKeys() {
        val config = CloudProviderPoolConfig(
            backupKeys = listOf(
                CloudApiKeyEntry(id = "b1", apiKey = "same-key"),
                CloudApiKeyEntry(id = "b2", apiKey = "other-key"),
                CloudApiKeyEntry(id = "b3", apiKey = "other-key")
            )
        )
        val ordered = CloudKeyRotationHelper.buildOrderedKeys("same-key", config, nowMs = 100L)
        assertEquals(listOf("same-key", "other-key"), ordered.map { it.apiKey })
    }

    @Test
    fun rankModelsForProvider_filtersNonChatAndPicksBestVersion() {
        val geminiCandidates = listOf(
            "text-embedding-004",
            "imagen-3.0-generate-002",
            "gemini-1.5-flash",
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-2.0-flash-exp"
        )
        val geminiRanked = CloudKeyRotationHelper.rankModelsForProvider(CloudProviderType.GEMINI, geminiCandidates)
        assertEquals("gemini-2.5-pro", geminiRanked.first())
        assertFalse("text-embedding-004" in geminiRanked)
        assertFalse("imagen-3.0-generate-002" in geminiRanked)

        val openAiCandidates = listOf(
            "whisper-1",
            "dall-e-3",
            "gpt-3.5-turbo",
            "gpt-4o-mini",
            "gpt-4o",
            "gpt-4.1"
        )
        val openAiRanked = CloudKeyRotationHelper.rankModelsForProvider(CloudProviderType.OPENAI, openAiCandidates)
        assertEquals("gpt-4.1", openAiRanked.first())
        assertFalse("whisper-1" in openAiRanked)
        assertFalse("dall-e-3" in openAiRanked)

        val anthropicCandidates = listOf(
            "claude-3-haiku-20240307",
            "claude-3-5-sonnet-latest",
            "claude-3-7-sonnet-latest"
        )
        val anthropicRanked = CloudKeyRotationHelper.rankModelsForProvider(CloudProviderType.ANTHROPIC, anthropicCandidates)
        assertEquals("claude-3-7-sonnet-latest", anthropicRanked.first())
    }
}
