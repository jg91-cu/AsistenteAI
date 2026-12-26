package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY isPinned DESC, updatedAt DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: String): ChatSessionEntity?

    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getMostRecentSession(): ChatSessionEntity?

    @Upsert
    suspend fun upsertSession(session: ChatSessionEntity)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("DELETE FROM chat_sessions")
    suspend fun deleteAllSessions()

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getMessagesOnce(sessionId: String): List<ChatMessageEntity>

    @Upsert
    suspend fun upsertMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteMessage(messageId: String)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId AND timestamp >= :fromTimestamp")
    suspend fun deleteMessagesFrom(sessionId: String, fromTimestamp: Long)
}

@Dao
interface ModelDao {
    @Query("SELECT * FROM local_models ORDER BY isDownloaded DESC, isRecommended DESC, parameterBillions ASC")
    fun observeAllModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE isDownloaded = 1 ORDER BY name ASC")
    fun observeDownloadedModels(): Flow<List<LocalModelEntity>>

    @Query("SELECT * FROM local_models WHERE id = :id LIMIT 1")
    suspend fun getModelById(id: String): LocalModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertModel(model: LocalModelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(models: List<LocalModelEntity>)

    @Query("DELETE FROM local_models WHERE id = :id")
    suspend fun deleteModel(id: String)

    @Query("DELETE FROM local_models WHERE id IN (:ids)")
    suspend fun deleteModelsByIds(ids: List<String>)

    @Query(
        "DELETE FROM local_models WHERE runtimeEngine = 'whisper.cpp' " +
            "OR id IN (:ids)"
    )
    suspend fun deleteObsoleteSttModels(ids: List<String>)

    @Query("DELETE FROM local_models WHERE capability IN ('IMAGE', 'VISION')")
    suspend fun deleteLocalVisionAndImageModels()

    @Query(
        "UPDATE local_models SET name = :name, family = :family, capability = :capability, " +
            "secondaryCapabilities = :secondaryCapabilities, " +
            "quantization = :quant, description = :desc, sizeBytes = :sizeBytes, " +
            "recommendedMinRamGb = :minRamGb, isRecommended = :isRecommended WHERE id = :id"
    )
    suspend fun refreshCatalogMetadata(
        id: String,
        name: String,
        family: String,
        capability: String,
        secondaryCapabilities: String,
        quant: String,
        desc: String,
        sizeBytes: Long,
        minRamGb: Int,
        isRecommended: Boolean
    )
}

@Dao
interface CloudProviderDao {
    @Query("SELECT * FROM cloud_providers ORDER BY isEnabled DESC, displayName ASC")
    fun observeProviders(): Flow<List<CloudProviderEntity>>

    @Query("SELECT * FROM cloud_providers WHERE id = :id LIMIT 1")
    suspend fun getProviderById(id: String): CloudProviderEntity?

    @Query("SELECT * FROM cloud_providers WHERE isEnabled = 1 ORDER BY displayName ASC")
    suspend fun getEnabledProvidersOnce(): List<CloudProviderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(provider: CloudProviderEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(providers: List<CloudProviderEntity>)

    @Update
    suspend fun updateProvider(provider: CloudProviderEntity)
}

@Dao
interface WorkflowDao {
    @Query("SELECT * FROM task_workflows ORDER BY isCustom DESC, title ASC")
    fun observeWorkflows(): Flow<List<TaskWorkflowEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflow(workflow: TaskWorkflowEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(workflows: List<TaskWorkflowEntity>)

    @Query("DELETE FROM task_workflows WHERE id = :id")
    suspend fun deleteWorkflow(id: String)
}

@Dao
interface LanguageDao {
    @Query("SELECT * FROM supported_languages ORDER BY isDefaultFallback DESC, englishName ASC")
    fun observeSupportedLanguages(): Flow<List<SupportedLanguageEntity>>

    @Query("SELECT * FROM supported_languages WHERE code = :code LIMIT 1")
    suspend fun getLanguageByCode(code: String): SupportedLanguageEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(languages: List<SupportedLanguageEntity>)
}
