package com.example.engine

import android.content.Context
import com.example.data.local.CloudProviderType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Calendar
import java.util.UUID

@Serializable
data class CloudApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val apiKey: String,
    val label: String = "",
    val lastTestedOk: Boolean? = null,
    val exhaustedUntilMs: Long = 0L
)

@Serializable
data class CloudProviderPoolConfig(
    val autoSelectModel: Boolean = true,
    val backupKeys: List<CloudApiKeyEntry> = emptyList(),
    val primaryExhaustedUntilMs: Long = 0L
)

data class ResolvedApiKey(
    val id: String,
    val apiKey: String,
    val label: String,
    val isPrimary: Boolean
)

data class CloudConnectionTestResult(
    val message: String,
    val elapsedMs: Long,
    val discoveredModels: List<String>,
    val resolvedBaseUrl: String? = null
)

object CloudKeyRotationHelper {
    const val PRIMARY_KEY_ID = "__primary__"

    fun maskApiKey(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "••••"
        return if (trimmed.length <= 4) {
            "••••"
        } else {
            "••••${trimmed.takeLast(4)}"
        }
    }

    fun nextLocalMidnightMs(nowMs: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.timeInMillis
    }

    fun isQuotaExhaustedError(httpCode: Int, errorBody: String): Boolean {
        if (httpCode == 429) return true
        val lower = errorBody.lowercase()
        val quotaSignals = listOf(
            "quota",
            "rate_limit",
            "rate limit",
            "insufficient_quota",
            "resource_exhausted",
            "tokens per",
            "token limit",
            "daily limit",
            "exceeded your current quota",
            "credit balance",
            "insufficient credit",
            "billing",
            "limit exceeded",
            "too many requests"
        )
        return if (httpCode == 402 || httpCode == 403 || httpCode == 400 || httpCode == 401) {
            quotaSignals.any { it in lower }
        } else {
            false
        }
    }

    fun isModelUnavailableError(httpCode: Int, errorBody: String): Boolean {
        if (httpCode == 404) return true
        val lower = errorBody.lowercase()
        return httpCode == 400 && (
            "model_not_found" in lower ||
                "does not exist" in lower ||
                "not found" in lower ||
                "not supported" in lower ||
                "unknown model" in lower ||
                "invalid model" in lower ||
                "deprecated" in lower
            )
    }

    fun buildOrderedKeys(
        primaryKey: String,
        config: CloudProviderPoolConfig,
        nowMs: Long = System.currentTimeMillis()
    ): List<ResolvedApiKey> {
        val result = mutableListOf<ResolvedApiKey>()
        val seen = mutableSetOf<String>()
        val cleanPrimary = primaryKey.trim()
        if (cleanPrimary.isNotEmpty() && config.primaryExhaustedUntilMs <= nowMs) {
            seen.add(cleanPrimary)
            result.add(
                ResolvedApiKey(
                    id = PRIMARY_KEY_ID,
                    apiKey = cleanPrimary,
                    label = "Principal",
                    isPrimary = true
                )
            )
        }
        config.backupKeys.forEachIndexed { idx, entry ->
            val cleanBackup = entry.apiKey.trim()
            if (cleanBackup.isEmpty() || cleanBackup in seen) return@forEachIndexed
            if (entry.exhaustedUntilMs <= nowMs) {
                seen.add(cleanBackup)
                result.add(
                    ResolvedApiKey(
                        id = entry.id,
                        apiKey = cleanBackup,
                        label = entry.label.ifBlank { "Respaldo ${idx + 1}" },
                        isPrimary = false
                    )
                )
            }
        }
        return result
    }

    fun hasAnyConfiguredKey(primaryKey: String, config: CloudProviderPoolConfig): Boolean {
        return primaryKey.isNotBlank() || config.backupKeys.any { it.apiKey.isNotBlank() }
    }

    fun earliestResetTimeMs(config: CloudProviderPoolConfig, nowMs: Long = System.currentTimeMillis()): Long? {
        val futureTimes = buildList {
            if (config.primaryExhaustedUntilMs > nowMs) add(config.primaryExhaustedUntilMs)
            config.backupKeys.forEach { if (it.exhaustedUntilMs > nowMs) add(it.exhaustedUntilMs) }
        }
        return futureTimes.minOrNull()
    }

    private val excludedModelTokens = listOf(
        "embedding",
        "text-embedding",
        "whisper",
        "tts",
        "dall-e",
        "imagen",
        "veo",
        "moderation",
        "rerank",
        "transcribe",
        "babbage",
        "davinci",
        "ada",
        "curie",
        "audio",
        "realtime",
        "aqa",
        "learnlm",
        "robotics",
        "computer-use",
        "sora",
        "lyria"
    )

    fun rankModelsForProvider(
        type: CloudProviderType,
        candidates: List<String>,
        needsVision: Boolean = false
    ): List<String> {
        val distinct = candidates
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val chatEligible = distinct.filter { id ->
            val lower = id.lowercase()
            excludedModelTokens.none { token -> token in lower }
        }.ifEmpty { distinct }

        return chatEligible.sortedWith(
            compareByDescending<String> { modelScore(type, it.lowercase(), needsVision) }
                .thenBy { it.length }
        )
    }

    private fun modelScore(type: CloudProviderType, lower: String, needsVision: Boolean): Int {
        var score = 0
        // Slight penalty for experimental/preview/dated snapshots when stable alias exists
        if ("preview" in lower) score -= 5
        if ("exp" in lower) score -= 8
        if ("beta" in lower) score -= 5
        if ("lite" in lower) score -= 12
        if ("free" in lower && type != CloudProviderType.OPENROUTER) score -= 5
        if ("vision" in lower || "vl" in lower) {
            score += if (needsVision) 40 else -4
        }

        when (type) {
            CloudProviderType.GEMINI -> {
                score += when {
                    lower.startsWith("gemini-2.5-pro") -> 120
                    lower.startsWith("gemini-2.5-flash") -> 115
                    lower.startsWith("gemini-2.0-flash") -> 95
                    lower.startsWith("gemini-1.5-pro") -> 85
                    lower.startsWith("gemini-1.5-flash") -> 80
                    lower.startsWith("gemini-pro") -> 60
                    else -> 20
                }
                if (needsVision && "gemini" in lower) score += 20
                if ("thinking" in lower) score -= 10
            }
            CloudProviderType.OPENAI -> {
                score += when {
                    lower == "gpt-4.1" || lower.startsWith("gpt-4.1-") && "mini" !in lower && "nano" !in lower -> 125
                    lower == "gpt-4o" -> 120
                    lower.startsWith("gpt-4.1-mini") -> 112
                    lower.startsWith("gpt-4o-mini") -> 108
                    lower.startsWith("o3-mini") || lower.startsWith("o4-mini") -> 100
                    lower.startsWith("gpt-4-turbo") -> 92
                    lower.startsWith("gpt-4") -> 80
                    lower.startsWith("gpt-3.5") -> 40
                    else -> 20
                }
                if (needsVision && ("gpt-4o" in lower || "gpt-4.1" in lower)) score += 25
                if ("nano" in lower) score -= 15
                if ("codex" in lower) score -= 15
                if ("search" in lower) score -= 10
                if (Regex("""-\d{4}-\d{2}-\d{2}$""").containsMatchIn(lower)) score -= 8
            }
            CloudProviderType.ANTHROPIC -> {
                score += when {
                    "claude-sonnet-4" in lower -> 130
                    "claude-3-7-sonnet" in lower -> 122
                    "claude-3-5-sonnet" in lower -> 115
                    "claude-3-5-haiku" in lower -> 95
                    "claude-3-opus" in lower -> 90
                    "claude-3-sonnet" in lower -> 75
                    "claude-3-haiku" in lower -> 65
                    else -> 20
                }
                if (lower.endsWith("-latest")) score += 6
                if (needsVision && "claude-3" in lower) score += 20
            }
            CloudProviderType.DEEPSEEK -> {
                score += when {
                    lower == "deepseek-chat" -> 120
                    lower == "deepseek-reasoner" -> 110
                    "v3" in lower -> 100
                    "r1" in lower -> 95
                    else -> 40
                }
            }
            CloudProviderType.KIMI -> {
                score += when {
                    "moonshot-v1-128k" in lower -> 120
                    "moonshot-v1-32k" in lower -> 105
                    "moonshot-v1-8k" in lower -> 95
                    "kimi" in lower -> 115
                    else -> 40
                }
            }
            CloudProviderType.OPENROUTER -> {
                score += when {
                    "claude-3.5-sonnet" in lower || "claude-sonnet-4" in lower -> 125
                    "gemini-2.5-flash" in lower || "gemini-2.5-pro" in lower -> 120
                    "gpt-4o" in lower && "mini" !in lower -> 118
                    "llama-3.3-70b" in lower -> 108
                    "qwen-2.5-72b" in lower || "qwen2.5-72b" in lower -> 104
                    "deepseek-chat" in lower -> 100
                    "instruct" in lower -> 60
                    else -> 30
                }
            }
            CloudProviderType.OLLAMA,
            CloudProviderType.LM_STUDIO,
            CloudProviderType.CUSTOM -> {
                score += when {
                    "instruct" in lower -> 50
                    "chat" in lower -> 45
                    "llama" in lower || "qwen" in lower || "gemma" in lower || "mistral" in lower -> 35
                    else -> 15
                }
            }
        }
        return score
    }
}

class CloudApiKeyPoolStore(context: Context) {
    private val file = File(context.filesDir, "cloud_api_key_pool.json")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _configs = MutableStateFlow<Map<String, CloudProviderPoolConfig>>(loadFromDisk())
    val configs: StateFlow<Map<String, CloudProviderPoolConfig>> = _configs.asStateFlow()

    @Synchronized
    private fun loadFromDisk(): Map<String, CloudProviderPoolConfig> {
        return runCatching {
            if (!file.exists()) return emptyMap()
            val raw = file.readText()
            if (raw.isBlank()) return emptyMap()
            json.decodeFromString<Map<String, CloudProviderPoolConfig>>(raw)
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    private fun persist(updated: Map<String, CloudProviderPoolConfig>) {
        _configs.value = updated
        runCatching {
            file.writeText(json.encodeToString(updated))
        }
    }

    fun getConfig(providerId: String): CloudProviderPoolConfig {
        return _configs.value[providerId] ?: CloudProviderPoolConfig()
    }

    @Synchronized
    fun setAutoSelectModel(providerId: String, enabled: Boolean) {
        val current = getConfig(providerId)
        persist(_configs.value + (providerId to current.copy(autoSelectModel = enabled)))
    }

    @Synchronized
    fun addBackupKey(
        providerId: String,
        apiKey: String,
        label: String = "",
        lastTestedOk: Boolean? = true
    ) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) return
        val current = getConfig(providerId)
        val existing = current.backupKeys.firstOrNull { it.apiKey == trimmed }
        val updatedList = if (existing != null) {
            current.backupKeys.map {
                if (it.id == existing.id) {
                    it.copy(
                        label = label.trim().ifBlank { it.label },
                        lastTestedOk = lastTestedOk,
                        exhaustedUntilMs = 0L
                    )
                } else it
            }
        } else {
            current.backupKeys + CloudApiKeyEntry(
                id = UUID.randomUUID().toString(),
                apiKey = trimmed,
                label = label.trim(),
                lastTestedOk = lastTestedOk,
                exhaustedUntilMs = 0L
            )
        }
        persist(_configs.value + (providerId to current.copy(backupKeys = updatedList)))
    }

    @Synchronized
    fun removeBackupKey(providerId: String, keyId: String) {
        val current = getConfig(providerId)
        val updatedList = current.backupKeys.filterNot { it.id == keyId }
        persist(_configs.value + (providerId to current.copy(backupKeys = updatedList)))
    }

    @Synchronized
    fun markKeyExhausted(
        providerId: String,
        keyValue: String,
        primaryKey: String,
        untilMs: Long
    ) {
        val current = getConfig(providerId)
        val trimmedTarget = keyValue.trim()
        val updated = if (trimmedTarget == primaryKey.trim()) {
            current.copy(primaryExhaustedUntilMs = untilMs)
        } else {
            current.copy(
                backupKeys = current.backupKeys.map { entry ->
                    if (entry.apiKey.trim() == trimmedTarget) {
                        entry.copy(exhaustedUntilMs = untilMs)
                    } else entry
                }
            )
        }
        persist(_configs.value + (providerId to updated))
    }

    @Synchronized
    fun clearKeyCooldown(providerId: String, keyIdOrPrimary: String) {
        val current = getConfig(providerId)
        val updated = if (keyIdOrPrimary == CloudKeyRotationHelper.PRIMARY_KEY_ID) {
            current.copy(primaryExhaustedUntilMs = 0L)
        } else {
            current.copy(
                backupKeys = current.backupKeys.map { entry ->
                    if (entry.id == keyIdOrPrimary) entry.copy(exhaustedUntilMs = 0L) else entry
                }
            )
        }
        persist(_configs.value + (providerId to updated))
    }

    @Synchronized
    fun clearExpiredCooldowns(nowMs: Long = System.currentTimeMillis()) {
        val currentMap = _configs.value
        var changed = false
        val updatedMap = currentMap.mapValues { (_, config) ->
            val newPrimary = if (config.primaryExhaustedUntilMs in 1..nowMs) {
                changed = true
                0L
            } else config.primaryExhaustedUntilMs
            val newBackups = config.backupKeys.map { entry ->
                if (entry.exhaustedUntilMs in 1..nowMs) {
                    changed = true
                    entry.copy(exhaustedUntilMs = 0L)
                } else entry
            }
            config.copy(primaryExhaustedUntilMs = newPrimary, backupKeys = newBackups)
        }
        if (changed) {
            persist(updatedMap)
        }
    }
}
