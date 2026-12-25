package com.example.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore by preferencesDataStore(name = "asistenteai_settings")

@Serializable
data class EtecsaSpecialNumber(
    val id: String,
    val alias: String,
    val phoneNumber: String
)

@Serializable
data class EtecsaUssdEntry(
    val id: String,
    val code: String,
    val functionName: String,
    val category: String = "custom"
)

@Serializable
data class BancaUssdEntry(
    val id: String,
    val code: String,
    val functionName: String,
    val keyword: String = "",
    val category: String = "custom"
)

@Serializable
data class BankCardEntry(
    val id: String,
    val alias: String,
    val cardNumber: String,
    val bank: String = "BANMET"
)

@Serializable
data class SearchFolderEntry(
    val uri: String,
    val label: String
)

enum class AgentVoiceGender {
    FEMALE, MALE
}

enum class SpeechRecognitionMode {
    ANDROID_GOOGLE,
    INTEGRATED_SHERPA_ONNX
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val resumeSessionPrompt: Boolean = true,
    val lastLoadedModelId: String = "",
    val defaultSystemPrompt: String = "You are AsistenteAI, a helpful, concise, privacy-first AI assistant.",
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val maxTokens: Int = 1024,
    val repeatPenalty: Float = 1.1f,
    val contextSize: Int = 2048,
    val threadCount: Int = 4,
    val gpuOffloadLayers: Int = 0,
    val streamResponses: Boolean = true,
    val languageCode: String = "en",
    val hasInitializedLocale: Boolean = false,
    val agentEnabled: Boolean = true,
    val agentName: String = "Asistente",
    val agentVoiceGender: AgentVoiceGender = AgentVoiceGender.MALE,
    val agentBackgroundEnabled: Boolean = false,
    val speechRecognitionMode: SpeechRecognitionMode = SpeechRecognitionMode.ANDROID_GOOGLE,
    val activeOfflineSttModelId: String = "",
    val customInstructionsEnabled: Boolean = true,
    val customInstructions: List<String> = emptyList(),
    val userMemoryEnabled: Boolean = true,
    val userPreferences: List<String> = emptyList(),
    val superPermissionsPluginEnabled: Boolean = false,
    val superPermSearchFolderUri: String = "",
    val superPermSearchFolderLabel: String = "",
    val superPermSearchFolders: List<SearchFolderEntry> = emptyList(),
    val googlePluginEnabled: Boolean = false,
    val googleClientId: String = "",
    val googleClientSecret: String = "",
    val googleAccessToken: String = "",
    val googleRefreshToken: String = "",
    val googleTokenExpiryMs: Long = 0L,
    val googleAccountEmail: String = "",
    val googleGmailEnabled: Boolean = true,
    val googleDriveEnabled: Boolean = true,
    val googleCalendarEnabled: Boolean = true,
    val etecsaPluginEnabled: Boolean = false,
    val etecsaMyNumber: String = "",
    val etecsaTransferPin: String = "",
    val etecsaSpecialNumbers: List<EtecsaSpecialNumber> = emptyList(),
    val etecsaUssdCodes: List<EtecsaUssdEntry> = emptyList(),
    val etecsaUssdCustomized: Boolean = false,
    val bancaPluginEnabled: Boolean = false,
    val bancaSelectedBank: String = "BANMET",
    val bancaPersonalCards: List<BankCardEntry> = emptyList(),
    val bancaTrustedCards: List<BankCardEntry> = emptyList(),
    val bancaUssdCodes: List<BancaUssdEntry> = emptyList(),
    val bancaUssdCustomized: Boolean = false,
    val allowIncompatibleModels: Boolean = false,
    val autoWebSearchEnabled: Boolean = false,
    val cloudProxyEnabled: Boolean = false
) {
    fun effectiveSearchFolders(): List<SearchFolderEntry> {
        val cleaned = superPermSearchFolders
            .filter { it.uri.isNotBlank() }
            .distinctBy { it.uri }
        if (cleaned.isNotEmpty()) return cleaned
        return if (superPermSearchFolderUri.isNotBlank()) {
            listOf(
                SearchFolderEntry(
                    uri = superPermSearchFolderUri,
                    label = superPermSearchFolderLabel.ifBlank { "Carpeta" }
                )
            )
        } else {
            emptyList()
        }
    }
}

class SettingsStore(private val context: Context) {
    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val RESUME_PROMPT = booleanPreferencesKey("resume_session_prompt")
        val LAST_MODEL_ID = stringPreferencesKey("last_loaded_model_id")
        val SYSTEM_PROMPT = stringPreferencesKey("default_system_prompt")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_P = floatPreferencesKey("top_p")
        val TOP_K = intPreferencesKey("top_k")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val REPEAT_PENALTY = floatPreferencesKey("repeat_penalty")
        val CONTEXT_SIZE = intPreferencesKey("context_size")
        val THREAD_COUNT = intPreferencesKey("thread_count")
        val GPU_LAYERS = intPreferencesKey("gpu_offload_layers")
        val STREAM_RESPONSES = booleanPreferencesKey("stream_responses")
        val LANGUAGE_CODE = stringPreferencesKey("language_code")
        val HAS_INIT_LOCALE = booleanPreferencesKey("has_initialized_locale")
        val AGENT_ENABLED = booleanPreferencesKey("agent_enabled")
        val AGENT_NAME = stringPreferencesKey("agent_name")
        val AGENT_VOICE_GENDER = stringPreferencesKey("agent_voice_gender")
        val AGENT_BACKGROUND = booleanPreferencesKey("agent_background_enabled")
        val SPEECH_RECOGNITION_MODE = stringPreferencesKey("speech_recognition_mode")
        val ACTIVE_OFFLINE_STT_MODEL_ID = stringPreferencesKey("active_offline_stt_model_id")
        val CUSTOM_INSTRUCTIONS_ENABLED = booleanPreferencesKey("custom_instructions_enabled")
        val CUSTOM_INSTRUCTIONS_JSON = stringPreferencesKey("custom_instructions_json")
        val USER_MEMORY_ENABLED = booleanPreferencesKey("user_memory_enabled")
        val USER_PREFERENCES_JSON = stringPreferencesKey("user_preferences_json")
        val SUPER_PERM_PLUGIN_ENABLED = booleanPreferencesKey("super_perm_plugin_enabled")
        val SUPER_PERM_FOLDER_URI = stringPreferencesKey("super_perm_folder_uri")
        val SUPER_PERM_FOLDER_LABEL = stringPreferencesKey("super_perm_folder_label")
        val SUPER_PERM_FOLDERS_JSON = stringPreferencesKey("super_perm_folders_json")
        val GOOGLE_PLUGIN_ENABLED = booleanPreferencesKey("google_plugin_enabled")
        val GOOGLE_CLIENT_ID = stringPreferencesKey("google_client_id")
        val GOOGLE_CLIENT_SECRET = stringPreferencesKey("google_client_secret")
        val GOOGLE_ACCESS_TOKEN = stringPreferencesKey("google_access_token")
        val GOOGLE_REFRESH_TOKEN = stringPreferencesKey("google_refresh_token")
        val GOOGLE_TOKEN_EXPIRY_MS = androidx.datastore.preferences.core.longPreferencesKey("google_token_expiry_ms")
        val GOOGLE_ACCOUNT_EMAIL = stringPreferencesKey("google_account_email")
        val GOOGLE_GMAIL_ENABLED = booleanPreferencesKey("google_gmail_enabled")
        val GOOGLE_DRIVE_ENABLED = booleanPreferencesKey("google_drive_enabled")
        val GOOGLE_CALENDAR_ENABLED = booleanPreferencesKey("google_calendar_enabled")
        val ETECSA_PLUGIN_ENABLED = booleanPreferencesKey("etecsa_plugin_enabled")
        val ETECSA_MY_NUMBER = stringPreferencesKey("etecsa_my_number")
        val ETECSA_TRANSFER_PIN = stringPreferencesKey("etecsa_transfer_pin")
        val ETECSA_SPECIAL_NUMBERS_JSON = stringPreferencesKey("etecsa_special_numbers_json")
        val ETECSA_USSD_CODES_JSON = stringPreferencesKey("etecsa_ussd_codes_json")
        val ETECSA_USSD_CUSTOMIZED = booleanPreferencesKey("etecsa_ussd_customized")
        val BANCA_PLUGIN_ENABLED = booleanPreferencesKey("banca_plugin_enabled")
        val BANCA_SELECTED_BANK = stringPreferencesKey("banca_selected_bank")
        val BANCA_PERSONAL_CARDS_JSON = stringPreferencesKey("banca_personal_cards_json")
        val BANCA_TRUSTED_CARDS_JSON = stringPreferencesKey("banca_trusted_cards_json")
        val BANCA_USSD_CODES_JSON = stringPreferencesKey("banca_ussd_codes_json")
        val BANCA_USSD_CUSTOMIZED = booleanPreferencesKey("banca_ussd_customized")
        val ALLOW_INCOMPATIBLE_MODELS = booleanPreferencesKey("allow_incompatible_models")
        val AUTO_WEB_SEARCH_ENABLED = booleanPreferencesKey("auto_web_search_enabled")
        val CLOUD_PROXY_ENABLED = booleanPreferencesKey("cloud_proxy_enabled")
        val HAS_MIGRATED_ASISTENTE_V2 = booleanPreferencesKey("has_migrated_asistente_v2")
    }

    private fun decodeInstructions(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { Json.decodeFromString<List<String>>(raw) }
            .getOrDefault(emptyList())
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    private fun decodeSpecialNumbers(raw: String?): List<EtecsaSpecialNumber> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { Json.decodeFromString<List<EtecsaSpecialNumber>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.alias.isNotBlank() && it.phoneNumber.isNotBlank() }
    }

    private fun decodeUssdCodes(raw: String?): List<EtecsaUssdEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { Json.decodeFromString<List<EtecsaUssdEntry>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.code.isNotBlank() && it.functionName.isNotBlank() }
    }

    private fun decodeBancaUssdCodes(raw: String?): List<BancaUssdEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { Json.decodeFromString<List<BancaUssdEntry>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.code.isNotBlank() && it.functionName.isNotBlank() }
    }

    private fun decodeBankCards(raw: String?): List<BankCardEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { Json.decodeFromString<List<BankCardEntry>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.alias.isNotBlank() && it.cardNumber.isNotBlank() }
    }

    private fun decodeSearchFolders(
        rawJson: String?,
        legacyUri: String,
        legacyLabel: String
    ): List<SearchFolderEntry> {
        val decoded = if (!rawJson.isNullOrBlank()) {
            runCatching { Json.decodeFromString<List<SearchFolderEntry>>(rawJson) }
                .getOrDefault(emptyList())
                .filter { it.uri.isNotBlank() }
                .distinctBy { it.uri }
        } else {
            emptyList()
        }
        if (decoded.isNotEmpty()) return decoded
        return if (legacyUri.isNotBlank()) {
            listOf(SearchFolderEntry(uri = legacyUri, label = legacyLabel.ifBlank { "Carpeta" }))
        } else {
            emptyList()
        }
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val modeName = prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name
        val themeMode = runCatching { ThemeMode.valueOf(modeName) }.getOrDefault(ThemeMode.DARK)
        val voiceName = prefs[Keys.AGENT_VOICE_GENDER] ?: AgentVoiceGender.MALE.name
        val voiceGender = runCatching { AgentVoiceGender.valueOf(voiceName) }.getOrDefault(AgentVoiceGender.MALE)
        val speechModeName = prefs[Keys.SPEECH_RECOGNITION_MODE] ?: SpeechRecognitionMode.ANDROID_GOOGLE.name
        val speechMode = runCatching { SpeechRecognitionMode.valueOf(speechModeName) }
            .getOrDefault(SpeechRecognitionMode.ANDROID_GOOGLE)
        val defaultThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
        AppSettings(
            themeMode = themeMode,
            resumeSessionPrompt = prefs[Keys.RESUME_PROMPT] ?: true,
            lastLoadedModelId = prefs[Keys.LAST_MODEL_ID] ?: "",
            defaultSystemPrompt = prefs[Keys.SYSTEM_PROMPT]
                ?: "You are AsistenteAI, a helpful, concise, privacy-first AI assistant.",
            temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
            topP = prefs[Keys.TOP_P] ?: 0.9f,
            topK = prefs[Keys.TOP_K] ?: 40,
            maxTokens = prefs[Keys.MAX_TOKENS] ?: 1024,
            repeatPenalty = prefs[Keys.REPEAT_PENALTY] ?: 1.1f,
            contextSize = prefs[Keys.CONTEXT_SIZE] ?: 2048,
            threadCount = prefs[Keys.THREAD_COUNT] ?: defaultThreads,
            gpuOffloadLayers = prefs[Keys.GPU_LAYERS] ?: 0,
            streamResponses = prefs[Keys.STREAM_RESPONSES] ?: true,
            languageCode = prefs[Keys.LANGUAGE_CODE] ?: "en",
            hasInitializedLocale = prefs[Keys.HAS_INIT_LOCALE] ?: false,
            agentEnabled = if (prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] == true) {
                prefs[Keys.AGENT_ENABLED] ?: true
            } else {
                true
            },
            agentName = run {
                val raw = prefs[Keys.AGENT_NAME]?.trim().orEmpty()
                if (prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] != true && raw.equals("Pipo", ignoreCase = true)) {
                    "Asistente"
                } else {
                    raw.ifBlank { "Asistente" }
                }
            },
            agentVoiceGender = voiceGender,
            agentBackgroundEnabled = prefs[Keys.AGENT_BACKGROUND] ?: false,
            speechRecognitionMode = speechMode,
            activeOfflineSttModelId = prefs[Keys.ACTIVE_OFFLINE_STT_MODEL_ID] ?: "",
            customInstructionsEnabled = prefs[Keys.CUSTOM_INSTRUCTIONS_ENABLED] ?: true,
            customInstructions = decodeInstructions(prefs[Keys.CUSTOM_INSTRUCTIONS_JSON]),
            userMemoryEnabled = prefs[Keys.USER_MEMORY_ENABLED] ?: true,
            userPreferences = decodeInstructions(prefs[Keys.USER_PREFERENCES_JSON]),
            superPermissionsPluginEnabled = prefs[Keys.SUPER_PERM_PLUGIN_ENABLED] ?: false,
            superPermSearchFolderUri = prefs[Keys.SUPER_PERM_FOLDER_URI] ?: "",
            superPermSearchFolderLabel = prefs[Keys.SUPER_PERM_FOLDER_LABEL] ?: "",
            superPermSearchFolders = decodeSearchFolders(
                prefs[Keys.SUPER_PERM_FOLDERS_JSON],
                prefs[Keys.SUPER_PERM_FOLDER_URI] ?: "",
                prefs[Keys.SUPER_PERM_FOLDER_LABEL] ?: ""
            ),
            googlePluginEnabled = prefs[Keys.GOOGLE_PLUGIN_ENABLED] ?: false,
            googleClientId = prefs[Keys.GOOGLE_CLIENT_ID] ?: "",
            googleClientSecret = prefs[Keys.GOOGLE_CLIENT_SECRET] ?: "",
            googleAccessToken = prefs[Keys.GOOGLE_ACCESS_TOKEN] ?: "",
            googleRefreshToken = prefs[Keys.GOOGLE_REFRESH_TOKEN] ?: "",
            googleTokenExpiryMs = prefs[Keys.GOOGLE_TOKEN_EXPIRY_MS] ?: 0L,
            googleAccountEmail = prefs[Keys.GOOGLE_ACCOUNT_EMAIL] ?: "",
            googleGmailEnabled = prefs[Keys.GOOGLE_GMAIL_ENABLED] ?: true,
            googleDriveEnabled = prefs[Keys.GOOGLE_DRIVE_ENABLED] ?: true,
            googleCalendarEnabled = prefs[Keys.GOOGLE_CALENDAR_ENABLED] ?: true,
            etecsaPluginEnabled = prefs[Keys.ETECSA_PLUGIN_ENABLED] ?: false,
            etecsaMyNumber = prefs[Keys.ETECSA_MY_NUMBER] ?: "",
            etecsaTransferPin = prefs[Keys.ETECSA_TRANSFER_PIN] ?: "",
            etecsaSpecialNumbers = decodeSpecialNumbers(prefs[Keys.ETECSA_SPECIAL_NUMBERS_JSON]),
            etecsaUssdCodes = decodeUssdCodes(prefs[Keys.ETECSA_USSD_CODES_JSON]),
            etecsaUssdCustomized = prefs[Keys.ETECSA_USSD_CUSTOMIZED] ?: false,
            bancaPluginEnabled = prefs[Keys.BANCA_PLUGIN_ENABLED] ?: false,
            bancaSelectedBank = prefs[Keys.BANCA_SELECTED_BANK]?.takeIf { it.isNotBlank() } ?: "BANMET",
            bancaPersonalCards = decodeBankCards(prefs[Keys.BANCA_PERSONAL_CARDS_JSON]),
            bancaTrustedCards = decodeBankCards(prefs[Keys.BANCA_TRUSTED_CARDS_JSON]),
            bancaUssdCodes = decodeBancaUssdCodes(prefs[Keys.BANCA_USSD_CODES_JSON]),
            bancaUssdCustomized = prefs[Keys.BANCA_USSD_CUSTOMIZED] ?: false,
            allowIncompatibleModels = prefs[Keys.ALLOW_INCOMPATIBLE_MODELS] ?: false,
            autoWebSearchEnabled = prefs[Keys.AUTO_WEB_SEARCH_ENABLED] ?: false,
            cloudProxyEnabled = prefs[Keys.CLOUD_PROXY_ENABLED] ?: false
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val current = AppSettings(
                themeMode = runCatching {
                    ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
                }.getOrDefault(ThemeMode.DARK),
                resumeSessionPrompt = prefs[Keys.RESUME_PROMPT] ?: true,
                lastLoadedModelId = prefs[Keys.LAST_MODEL_ID] ?: "",
                defaultSystemPrompt = prefs[Keys.SYSTEM_PROMPT]
                    ?: "You are AsistenteAI, a helpful, concise, privacy-first AI assistant.",
                temperature = prefs[Keys.TEMPERATURE] ?: 0.7f,
                topP = prefs[Keys.TOP_P] ?: 0.9f,
                topK = prefs[Keys.TOP_K] ?: 40,
                maxTokens = prefs[Keys.MAX_TOKENS] ?: 1024,
                repeatPenalty = prefs[Keys.REPEAT_PENALTY] ?: 1.1f,
                contextSize = prefs[Keys.CONTEXT_SIZE] ?: 2048,
                threadCount = prefs[Keys.THREAD_COUNT]
                    ?: (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6),
                gpuOffloadLayers = prefs[Keys.GPU_LAYERS] ?: 0,
                streamResponses = prefs[Keys.STREAM_RESPONSES] ?: true,
                languageCode = prefs[Keys.LANGUAGE_CODE] ?: "en",
                hasInitializedLocale = prefs[Keys.HAS_INIT_LOCALE] ?: false,
                agentEnabled = if (prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] == true) {
                    prefs[Keys.AGENT_ENABLED] ?: true
                } else {
                    true
                },
                agentName = run {
                    val raw = prefs[Keys.AGENT_NAME]?.trim().orEmpty()
                    if (prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] != true && raw.equals("Pipo", ignoreCase = true)) {
                        "Asistente"
                    } else {
                        raw.ifBlank { "Asistente" }
                    }
                },
                agentVoiceGender = runCatching {
                    AgentVoiceGender.valueOf(prefs[Keys.AGENT_VOICE_GENDER] ?: AgentVoiceGender.MALE.name)
                }.getOrDefault(AgentVoiceGender.MALE),
                agentBackgroundEnabled = prefs[Keys.AGENT_BACKGROUND] ?: false,
                speechRecognitionMode = runCatching {
                    SpeechRecognitionMode.valueOf(
                        prefs[Keys.SPEECH_RECOGNITION_MODE] ?: SpeechRecognitionMode.ANDROID_GOOGLE.name
                    )
                }.getOrDefault(SpeechRecognitionMode.ANDROID_GOOGLE),
                activeOfflineSttModelId = prefs[Keys.ACTIVE_OFFLINE_STT_MODEL_ID] ?: "",
                customInstructionsEnabled = prefs[Keys.CUSTOM_INSTRUCTIONS_ENABLED] ?: true,
                customInstructions = decodeInstructions(prefs[Keys.CUSTOM_INSTRUCTIONS_JSON]),
                userMemoryEnabled = prefs[Keys.USER_MEMORY_ENABLED] ?: true,
                userPreferences = decodeInstructions(prefs[Keys.USER_PREFERENCES_JSON]),
                superPermissionsPluginEnabled = prefs[Keys.SUPER_PERM_PLUGIN_ENABLED] ?: false,
                superPermSearchFolderUri = prefs[Keys.SUPER_PERM_FOLDER_URI] ?: "",
                superPermSearchFolderLabel = prefs[Keys.SUPER_PERM_FOLDER_LABEL] ?: "",
                superPermSearchFolders = decodeSearchFolders(
                    prefs[Keys.SUPER_PERM_FOLDERS_JSON],
                    prefs[Keys.SUPER_PERM_FOLDER_URI] ?: "",
                    prefs[Keys.SUPER_PERM_FOLDER_LABEL] ?: ""
                ),
                googlePluginEnabled = prefs[Keys.GOOGLE_PLUGIN_ENABLED] ?: false,
                googleClientId = prefs[Keys.GOOGLE_CLIENT_ID] ?: "",
                googleClientSecret = prefs[Keys.GOOGLE_CLIENT_SECRET] ?: "",
                googleAccessToken = prefs[Keys.GOOGLE_ACCESS_TOKEN] ?: "",
                googleRefreshToken = prefs[Keys.GOOGLE_REFRESH_TOKEN] ?: "",
                googleTokenExpiryMs = prefs[Keys.GOOGLE_TOKEN_EXPIRY_MS] ?: 0L,
                googleAccountEmail = prefs[Keys.GOOGLE_ACCOUNT_EMAIL] ?: "",
                googleGmailEnabled = prefs[Keys.GOOGLE_GMAIL_ENABLED] ?: true,
                googleDriveEnabled = prefs[Keys.GOOGLE_DRIVE_ENABLED] ?: true,
                googleCalendarEnabled = prefs[Keys.GOOGLE_CALENDAR_ENABLED] ?: true,
                etecsaPluginEnabled = prefs[Keys.ETECSA_PLUGIN_ENABLED] ?: false,
                etecsaMyNumber = prefs[Keys.ETECSA_MY_NUMBER] ?: "",
                etecsaTransferPin = prefs[Keys.ETECSA_TRANSFER_PIN] ?: "",
                etecsaSpecialNumbers = decodeSpecialNumbers(prefs[Keys.ETECSA_SPECIAL_NUMBERS_JSON]),
                etecsaUssdCodes = decodeUssdCodes(prefs[Keys.ETECSA_USSD_CODES_JSON]),
                etecsaUssdCustomized = prefs[Keys.ETECSA_USSD_CUSTOMIZED] ?: false,
                bancaPluginEnabled = prefs[Keys.BANCA_PLUGIN_ENABLED] ?: false,
                bancaSelectedBank = prefs[Keys.BANCA_SELECTED_BANK]?.takeIf { it.isNotBlank() } ?: "BANMET",
                bancaPersonalCards = decodeBankCards(prefs[Keys.BANCA_PERSONAL_CARDS_JSON]),
                bancaTrustedCards = decodeBankCards(prefs[Keys.BANCA_TRUSTED_CARDS_JSON]),
                bancaUssdCodes = decodeBancaUssdCodes(prefs[Keys.BANCA_USSD_CODES_JSON]),
                bancaUssdCustomized = prefs[Keys.BANCA_USSD_CUSTOMIZED] ?: false,
                allowIncompatibleModels = prefs[Keys.ALLOW_INCOMPATIBLE_MODELS] ?: false,
                autoWebSearchEnabled = prefs[Keys.AUTO_WEB_SEARCH_ENABLED] ?: false,
                cloudProxyEnabled = prefs[Keys.CLOUD_PROXY_ENABLED] ?: false
            )
            val updated = transform(current)
            prefs[Keys.THEME_MODE] = updated.themeMode.name
            prefs[Keys.RESUME_PROMPT] = updated.resumeSessionPrompt
            prefs[Keys.LAST_MODEL_ID] = updated.lastLoadedModelId
            prefs[Keys.SYSTEM_PROMPT] = updated.defaultSystemPrompt
            prefs[Keys.TEMPERATURE] = updated.temperature
            prefs[Keys.TOP_P] = updated.topP
            prefs[Keys.TOP_K] = updated.topK
            prefs[Keys.MAX_TOKENS] = updated.maxTokens
            prefs[Keys.REPEAT_PENALTY] = updated.repeatPenalty
            prefs[Keys.CONTEXT_SIZE] = updated.contextSize
            prefs[Keys.THREAD_COUNT] = updated.threadCount
            prefs[Keys.GPU_LAYERS] = updated.gpuOffloadLayers
            prefs[Keys.STREAM_RESPONSES] = updated.streamResponses
            prefs[Keys.LANGUAGE_CODE] = updated.languageCode
            prefs[Keys.HAS_INIT_LOCALE] = updated.hasInitializedLocale
            prefs[Keys.AGENT_ENABLED] = updated.agentEnabled
            prefs[Keys.AGENT_NAME] = updated.agentName.ifBlank { "Asistente" }
            prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] = true
            prefs[Keys.AGENT_VOICE_GENDER] = updated.agentVoiceGender.name
            prefs[Keys.AGENT_BACKGROUND] = updated.agentBackgroundEnabled
            prefs[Keys.SPEECH_RECOGNITION_MODE] = updated.speechRecognitionMode.name
            prefs[Keys.ACTIVE_OFFLINE_STT_MODEL_ID] = updated.activeOfflineSttModelId
            prefs[Keys.CUSTOM_INSTRUCTIONS_ENABLED] = updated.customInstructionsEnabled
            prefs[Keys.CUSTOM_INSTRUCTIONS_JSON] = Json.encodeToString(
                updated.customInstructions.map { it.trim() }.filter { it.isNotBlank() }
            )
            prefs[Keys.USER_MEMORY_ENABLED] = updated.userMemoryEnabled
            prefs[Keys.USER_PREFERENCES_JSON] = Json.encodeToString(
                updated.userPreferences.map { it.trim() }.filter { it.isNotBlank() }
            )
            val normalizedFolders = updated.superPermSearchFolders
                .map { it.copy(uri = it.uri.trim(), label = it.label.trim().ifBlank { "Carpeta" }) }
                .filter { it.uri.isNotBlank() }
                .distinctBy { it.uri }
            prefs[Keys.SUPER_PERM_PLUGIN_ENABLED] = updated.superPermissionsPluginEnabled
            prefs[Keys.SUPER_PERM_FOLDERS_JSON] = Json.encodeToString(normalizedFolders)
            prefs[Keys.SUPER_PERM_FOLDER_URI] = normalizedFolders.firstOrNull()?.uri.orEmpty()
            prefs[Keys.SUPER_PERM_FOLDER_LABEL] = normalizedFolders.firstOrNull()?.label.orEmpty()
            prefs[Keys.GOOGLE_PLUGIN_ENABLED] = updated.googlePluginEnabled
            prefs[Keys.GOOGLE_CLIENT_ID] = updated.googleClientId.trim()
            prefs[Keys.GOOGLE_CLIENT_SECRET] = updated.googleClientSecret.trim()
            prefs[Keys.GOOGLE_ACCESS_TOKEN] = updated.googleAccessToken.trim()
            prefs[Keys.GOOGLE_REFRESH_TOKEN] = updated.googleRefreshToken.trim()
            prefs[Keys.GOOGLE_TOKEN_EXPIRY_MS] = updated.googleTokenExpiryMs
            prefs[Keys.GOOGLE_ACCOUNT_EMAIL] = updated.googleAccountEmail.trim()
            prefs[Keys.GOOGLE_GMAIL_ENABLED] = updated.googleGmailEnabled
            prefs[Keys.GOOGLE_DRIVE_ENABLED] = updated.googleDriveEnabled
            prefs[Keys.GOOGLE_CALENDAR_ENABLED] = updated.googleCalendarEnabled
            prefs[Keys.ETECSA_PLUGIN_ENABLED] = updated.etecsaPluginEnabled
            prefs[Keys.ETECSA_MY_NUMBER] = updated.etecsaMyNumber.trim()
            prefs[Keys.ETECSA_TRANSFER_PIN] = updated.etecsaTransferPin.filter { it.isDigit() }.take(4)
            prefs[Keys.ETECSA_SPECIAL_NUMBERS_JSON] = Json.encodeToString(
                updated.etecsaSpecialNumbers
                    .map {
                        it.copy(
                            alias = it.alias.trim(),
                            phoneNumber = it.phoneNumber.trim()
                        )
                    }
                    .filter { it.alias.isNotBlank() && it.phoneNumber.isNotBlank() }
            )
            prefs[Keys.ETECSA_USSD_CODES_JSON] = Json.encodeToString(
                updated.etecsaUssdCodes
                    .map {
                        it.copy(
                            code = it.code.trim(),
                            functionName = it.functionName.trim(),
                            category = it.category.trim().ifBlank { "custom" }
                        )
                    }
                    .filter { it.code.isNotBlank() && it.functionName.isNotBlank() }
            )
            prefs[Keys.ETECSA_USSD_CUSTOMIZED] = updated.etecsaUssdCustomized
            prefs[Keys.BANCA_PLUGIN_ENABLED] = updated.bancaPluginEnabled
            prefs[Keys.BANCA_SELECTED_BANK] = updated.bancaSelectedBank.ifBlank { "BANMET" }
            prefs[Keys.BANCA_PERSONAL_CARDS_JSON] = Json.encodeToString(
                updated.bancaPersonalCards
                    .map {
                        it.copy(
                            alias = it.alias.trim(),
                            cardNumber = it.cardNumber.trim(),
                            bank = it.bank.ifBlank { "BANMET" }
                        )
                    }
                    .filter { it.alias.isNotBlank() && it.cardNumber.isNotBlank() }
            )
            prefs[Keys.BANCA_TRUSTED_CARDS_JSON] = Json.encodeToString(
                updated.bancaTrustedCards
                    .map {
                        it.copy(
                            alias = it.alias.trim(),
                            cardNumber = it.cardNumber.trim(),
                            bank = it.bank.ifBlank { "BANMET" }
                        )
                    }
                    .filter { it.alias.isNotBlank() && it.cardNumber.isNotBlank() }
            )
            prefs[Keys.BANCA_USSD_CODES_JSON] = Json.encodeToString(
                updated.bancaUssdCodes
                    .map {
                        it.copy(
                            code = it.code.trim(),
                            functionName = it.functionName.trim(),
                            keyword = it.keyword.trim(),
                            category = it.category.trim().ifBlank { "custom" }
                        )
                    }
                    .filter { it.code.isNotBlank() && it.functionName.isNotBlank() }
            )
            prefs[Keys.BANCA_USSD_CUSTOMIZED] = updated.bancaUssdCustomized
            prefs[Keys.ALLOW_INCOMPATIBLE_MODELS] = updated.allowIncompatibleModels
            prefs[Keys.AUTO_WEB_SEARCH_ENABLED] = updated.autoWebSearchEnabled
            prefs[Keys.CLOUD_PROXY_ENABLED] = updated.cloudProxyEnabled
        }
    }

    suspend fun migrateAsistenteDefaultsIfNeeded() {
        context.dataStore.edit { prefs ->
            if (prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] == true) return@edit
            val currentName = prefs[Keys.AGENT_NAME]?.trim().orEmpty()
            prefs[Keys.AGENT_ENABLED] = true
            prefs[Keys.AGENT_NAME] = if (currentName.isBlank() || currentName.equals("Pipo", ignoreCase = true)) {
                "Asistente"
            } else {
                currentName
            }
            prefs[Keys.HAS_MIGRATED_ASISTENTE_V2] = true
        }
    }
}
