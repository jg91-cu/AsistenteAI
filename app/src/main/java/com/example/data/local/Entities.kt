package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class ExecutionMode {
    HYBRID
}

enum class MessageRole {
    USER, ASSISTANT, SYSTEM
}

enum class AttachmentType {
    NONE, IMAGE, DOCUMENT, AUDIO
}

enum class ModelCapability {
    CHAT, VISION, IMAGE, AUDIO, VOICE
}

enum class CloudProviderType {
    OPENAI, ANTHROPIC, GEMINI, DEEPSEEK, KIMI, OPENROUTER, OLLAMA, LM_STUDIO, CUSTOM
}

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val mode: String = ExecutionMode.HYBRID.name,
    val modelId: String = "",
    val modelName: String = "No Model Loaded",
    val systemPrompt: String = "",
    val topicSummary: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String,
    val content: String,
    val attachmentName: String = "",
    val attachmentType: String = AttachmentType.NONE.name,
    val attachmentUri: String = "",
    val generatedImagePath: String = "",
    val modelLabel: String = "",
    val tokensPerSec: Float = 0f,
    val latencyMs: Long = 0L,
    val tokenCount: Int = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val isError: Boolean = false
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val family: String,
    val capability: String = ModelCapability.CHAT.name,
    val runtimeEngine: String = "llama.cpp",
    val filePath: String = "",
    val mmprojPath: String = "",
    val sizeBytes: Long = 0L,
    val quantization: String = "Q4_K_M",
    val parameterBillions: Float = 1.5f,
    val contextLimit: Int = 4096,
    val isDownloaded: Boolean = false,
    val isCustomImport: Boolean = false,
    val downloadUrl: String = "",
    val mmprojUrl: String = "",
    val description: String = "",
    val recommendedMinRamGb: Int = 4,
    val isRecommended: Boolean = false,
    val secondaryCapabilities: String = ""
) {
    fun supportsCapability(cap: ModelCapability): Boolean {
        if (capability == cap.name) return true
        if (secondaryCapabilities.isBlank()) return false
        return secondaryCapabilities.split(',').any { it.trim() == cap.name }
    }
}

@Entity(tableName = "cloud_providers")
data class CloudProviderEntity(
    @PrimaryKey val id: String,
    val type: String,
    val displayName: String,
    val baseUrl: String,
    val apiKey: String = "",
    val selectedModel: String,
    val availableModelsCsv: String,
    val isEnabled: Boolean = false,
    val isConfigured: Boolean = false,
    val lastTestedOk: Boolean? = null
) {
    fun hasConfiguredParameters(): Boolean {
        if (baseUrl.isBlank() || selectedModel.isBlank()) return false
        val providerType = runCatching { CloudProviderType.valueOf(type) }
            .getOrDefault(CloudProviderType.CUSTOM)
        return when (providerType) {
            CloudProviderType.OLLAMA,
            CloudProviderType.LM_STUDIO,
            CloudProviderType.CUSTOM -> isConfigured && baseUrl.startsWith("http")
            else -> apiKey.isNotBlank() && isConfigured
        }
    }
}

@Entity(tableName = "task_workflows")
data class TaskWorkflowEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String,
    val systemPrompt: String,
    val promptTemplate: String,
    val category: String,
    val isCustom: Boolean = false
)

@Entity(tableName = "supported_languages")
data class SupportedLanguageEntity(
    @PrimaryKey val code: String,
    val nativeName: String,
    val englishName: String,
    val isDefaultFallback: Boolean = false
)
