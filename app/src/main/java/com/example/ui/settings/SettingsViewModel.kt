package com.example.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.BuildConfig
import com.example.agent.AgentWakeService
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.data.local.SupportedLanguageEntity
import com.example.data.prefs.AgentVoiceGender
import com.example.data.prefs.AppSettings
import com.example.data.prefs.SpeechRecognitionMode
import com.example.engine.AppUpdateState
import com.example.engine.CustomInstructionsHelper
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.DownloadProgressState
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val supportedLanguages: List<SupportedLanguageEntity> = emptyList(),
    val deviceProfile: DeviceHardwareProfile? = null,
    val modelsDiskMb: Float = 0f,
    val activeTtsEngineLabel: String = "",
    val downloadedOfflineSttModels: List<LocalModelEntity> = emptyList(),
    val offlineSttDownloadProgress: DownloadProgressState? = null,
    val isOfflineSttLoaded: Boolean = false,
    val isLoadingOfflineStt: Boolean = false,
    val showDownloadOfflineSttPrompt: Boolean = false,
    val appUpdateState: AppUpdateState = AppUpdateState.Idle,
    val snackbarMessage: String? = null
)

class SettingsViewModel(
    private val context: Context,
    private val container: AppContainer
) : ViewModel() {

    private val _extra = MutableStateFlow(SettingsUiState())

    val uiState: StateFlow<SettingsUiState> = combine(
        container.settingsStore.settings,
        container.database.languageDao().observeSupportedLanguages(),
        container.agentManager.state,
        container.database.modelDao().observeDownloadedModels(),
        container.modelDownloadManager.downloads,
        container.sherpaOnnxSpeechEngine.isLoaded,
        _extra
    ) { values ->
        val settings = values[0] as AppSettings
        @Suppress("UNCHECKED_CAST")
        val languages = values[1] as List<SupportedLanguageEntity>
        val agentState = values[2] as com.example.agent.AgentRuntimeState
        @Suppress("UNCHECKED_CAST")
        val downloadedModels = values[3] as List<LocalModelEntity>
        @Suppress("UNCHECKED_CAST")
        val downloads = values[4] as Map<String, DownloadProgressState>
        val sttLoaded = values[5] as Boolean
        val extra = values[6] as SettingsUiState

        val sherpaModels = downloadedModels.filter {
            it.isDownloaded &&
                (it.capability == ModelCapability.VOICE.name || it.capability == ModelCapability.AUDIO.name) &&
                it.runtimeEngine == "sherpa-onnx" &&
                container.sherpaOnnxSpeechEngine.isModelReady(it)
        }
        val sttProgress = downloads["sherpa_whisper_base"]
            ?: downloads.values.firstOrNull { it.modelId.startsWith("sherpa_") }

        extra.copy(
            settings = settings,
            supportedLanguages = languages,
            activeTtsEngineLabel = agentState.activeTtsEngineLabel,
            downloadedOfflineSttModels = sherpaModels,
            offlineSttDownloadProgress = sttProgress,
            isOfflineSttLoaded = sttLoaded
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = _extra.value
    )

    init {
        container.agentManager.refreshTtsEngine()
        refreshStorageUsage()
    }

    fun refreshTtsEngine() {
        container.agentManager.refreshTtsEngine()
    }

    fun refreshStorageUsage() {
        viewModelScope.launch(Dispatchers.IO) {
            val modelsDir = File(context.filesDir, "models")
            val totalBytes = modelsDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val mb = totalBytes.toFloat() / (1024f * 1024f)
            _extra.update {
                it.copy(
                    modelsDiskMb = mb,
                    deviceProfile = DeviceAdvisor.inspect(context)
                )
            }
        }
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            container.settingsStore.update(transform)
        }
    }

    fun setThemeMode(mode: ThemeMode) = updateSettings { it.copy(themeMode = mode) }

    fun setLanguage(code: String) = updateSettings {
        it.copy(languageCode = code, hasInitializedLocale = true)
    }

    fun setAllowIncompatibleModels(enabled: Boolean) = updateSettings {
        it.copy(allowIncompatibleModels = enabled)
    }

    fun toggleUserMemory(enabled: Boolean) = updateSettings { it.copy(userMemoryEnabled = enabled) }

    fun addUserPreference(rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            var added = false
            container.settingsStore.update { current ->
                val (merged, didAdd) = CustomInstructionsHelper.mergePreference(
                    current.userPreferences,
                    trimmed
                )
                added = didAdd
                current.copy(userMemoryEnabled = true, userPreferences = merged)
            }
            _extra.update {
                it.copy(snackbarMessage = if (added) "Preference saved to memory" else "Preference already saved")
            }
        }
    }

    fun updateUserPreference(index: Int, newText: String) {
        val cleaned = newText.trim()
        if (cleaned.isBlank()) return
        updateSettings { current ->
            if (index !in current.userPreferences.indices) return@updateSettings current
            val updated = current.userPreferences.toMutableList().apply { set(index, cleaned) }
            current.copy(userPreferences = updated)
        }
    }

    fun removeUserPreference(index: Int) {
        updateSettings { current ->
            if (index !in current.userPreferences.indices) return@updateSettings current
            val updated = current.userPreferences.toMutableList().apply { removeAt(index) }
            current.copy(userPreferences = updated)
        }
    }

    fun clearUserPreferences() {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(userPreferences = emptyList()) }
            _extra.update { it.copy(snackbarMessage = "Cleared saved likes & preferences") }
        }
    }

    fun toggleCustomInstructions(enabled: Boolean) = updateSettings { it.copy(customInstructionsEnabled = enabled) }

    fun addCustomInstruction(rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            var added = false
            container.settingsStore.update { current ->
                val (merged, didAdd) = CustomInstructionsHelper.mergeInstruction(
                    current.customInstructions,
                    trimmed
                )
                added = didAdd
                current.copy(customInstructionsEnabled = true, customInstructions = merged)
            }
            _extra.update {
                it.copy(snackbarMessage = if (added) "Custom instruction saved" else "Instruction already exists")
            }
        }
    }

    fun updateCustomInstruction(index: Int, newText: String) {
        val cleaned = newText.trim()
        if (cleaned.isBlank()) return
        updateSettings { current ->
            if (index !in current.customInstructions.indices) return@updateSettings current
            val updated = current.customInstructions.toMutableList().apply { set(index, cleaned) }
            current.copy(customInstructions = updated)
        }
    }

    fun removeCustomInstruction(index: Int) {
        updateSettings { current ->
            if (index !in current.customInstructions.indices) return@updateSettings current
            val updated = current.customInstructions.toMutableList().apply { removeAt(index) }
            current.copy(customInstructions = updated)
        }
    }

    fun clearCustomInstructions() {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(customInstructions = emptyList()) }
            _extra.update { it.copy(snackbarMessage = "Cleared all custom instructions") }
        }
    }

    fun setAgentEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update {
                if (enabled) {
                    it.copy(agentEnabled = true, agentName = it.agentName.ifBlank { "Asistente" })
                } else {
                    it.copy(agentEnabled = false, agentBackgroundEnabled = false)
                }
            }
            if (!enabled) {
                AgentWakeService.stop(context)
                container.agentManager.stopAll()
            } else {
                container.agentManager.refreshTtsEngine()
            }
        }
    }

    fun setAgentName(name: String) {
        val clean = name.trim().ifBlank { "Asistente" }
        updateSettings { it.copy(agentName = clean) }
    }

    fun setAgentVoiceGender(gender: AgentVoiceGender) {
        updateSettings { it.copy(agentVoiceGender = gender) }
    }

    fun setAgentBackgroundEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(agentBackgroundEnabled = enabled) }
            if (enabled) {
                runCatching { AgentWakeService.start(context) }
            } else {
                AgentWakeService.stop(context)
            }
        }
    }

    fun setSpeechRecognitionMode(mode: SpeechRecognitionMode) {
        viewModelScope.launch {
            if (mode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX) {
                val readyModels = uiState.value.downloadedOfflineSttModels
                if (readyModels.isEmpty()) {
                    _extra.update { it.copy(showDownloadOfflineSttPrompt = true) }
                    return@launch
                }
                val currentId = uiState.value.settings.activeOfflineSttModelId
                val targetModel = readyModels.firstOrNull { it.id == currentId } ?: readyModels.first()
                _extra.update { it.copy(isLoadingOfflineStt = true) }
                val lang = container.settingsStore.settings.first().languageCode
                container.sherpaOnnxSpeechEngine.ensureLoaded(targetModel, lang).fold(
                    onSuccess = {
                        container.settingsStore.update {
                            it.copy(
                                speechRecognitionMode = SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX,
                                activeOfflineSttModelId = targetModel.id
                            )
                        }
                        _extra.update {
                            it.copy(
                                isLoadingOfflineStt = false,
                                snackbarMessage = "${targetModel.name}: Listo"
                            )
                        }
                    },
                    onFailure = { err ->
                        _extra.update {
                            it.copy(
                                isLoadingOfflineStt = false,
                                snackbarMessage = "Error: ${err.message}"
                            )
                        }
                    }
                )
            } else {
                container.settingsStore.update {
                    it.copy(speechRecognitionMode = SpeechRecognitionMode.ANDROID_GOOGLE)
                }
                container.sherpaOnnxSpeechEngine.release()
            }
        }
    }

    fun dismissDownloadOfflineSttPrompt() {
        _extra.update { it.copy(showDownloadOfflineSttPrompt = false) }
    }

    fun confirmDownloadOfflineSttPrompt() {
        _extra.update { it.copy(showDownloadOfflineSttPrompt = false) }
        downloadRecommendedOfflineStt()
    }

    fun selectActiveOfflineSttModel(modelId: String) {
        viewModelScope.launch {
            val target = uiState.value.downloadedOfflineSttModels.firstOrNull { it.id == modelId }
                ?: return@launch
            _extra.update { it.copy(isLoadingOfflineStt = true) }
            val lang = container.settingsStore.settings.first().languageCode
            container.sherpaOnnxSpeechEngine.ensureLoaded(target, lang).fold(
                onSuccess = {
                    container.settingsStore.update {
                        it.copy(
                            speechRecognitionMode = SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX,
                            activeOfflineSttModelId = modelId
                        )
                    }
                    _extra.update {
                        it.copy(
                            isLoadingOfflineStt = false,
                            snackbarMessage = "${target.name}: Listo"
                        )
                    }
                },
                onFailure = { err ->
                    _extra.update {
                        it.copy(
                            isLoadingOfflineStt = false,
                            snackbarMessage = "Error: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun downloadRecommendedOfflineStt() {
        viewModelScope.launch {
            val modelDao = container.database.modelDao()
            val target = modelDao.observeAllModels().first().firstOrNull { it.id == "sherpa_whisper_base" }
                ?: return@launch
            val lang = container.settingsStore.settings.first().languageCode
            if (target.isDownloaded && container.sherpaOnnxSpeechEngine.isModelReady(target)) {
                _extra.update { it.copy(isLoadingOfflineStt = true) }
                container.sherpaOnnxSpeechEngine.ensureLoaded(target, lang)
                container.settingsStore.update {
                    it.copy(
                        speechRecognitionMode = SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX,
                        activeOfflineSttModelId = target.id
                    )
                }
                _extra.update {
                    it.copy(
                        isLoadingOfflineStt = false,
                        snackbarMessage = "${target.name}: Listo"
                    )
                }
                return@launch
            }
            container.modelDownloadManager.startDownload(target)
            var sawActiveDownload = false
            val installed = combine(
                modelDao.observeDownloadedModels(),
                container.modelDownloadManager.downloads
            ) { list, dlMap ->
                val ready = list.any {
                    it.id == target.id &&
                        it.isDownloaded &&
                        container.sherpaOnnxSpeechEngine.isModelReady(it)
                }
                val dl = dlMap[target.id]
                if (dl != null && !dl.statusLabel.startsWith("Error:")) {
                    sawActiveDownload = true
                }
                when {
                    ready -> true
                    dl?.statusLabel?.startsWith("Error:") == true -> false
                    sawActiveDownload && dl == null -> false
                    else -> null
                }
            }.first { it != null } == true

            if (installed) {
                val readyTarget = modelDao.getModelById(target.id) ?: target
                _extra.update { it.copy(isLoadingOfflineStt = true) }
                container.sherpaOnnxSpeechEngine.ensureLoaded(readyTarget, lang)
                container.settingsStore.update {
                    it.copy(
                        speechRecognitionMode = SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX,
                        activeOfflineSttModelId = readyTarget.id
                    )
                }
                refreshStorageUsage()
                _extra.update {
                    it.copy(
                        isLoadingOfflineStt = false,
                        snackbarMessage = "${readyTarget.name}: Listo"
                    )
                }
            }
        }
    }

    fun cancelOfflineSttDownload() {
        val id = uiState.value.offlineSttDownloadProgress?.modelId ?: "sherpa_whisper_base"
        container.modelDownloadManager.cancelDownload(id)
    }

    fun applyAdvisorOptimalSettings() {
        val profile = DeviceAdvisor.inspect(context)
        viewModelScope.launch {
            container.settingsStore.update {
                it.copy(
                    contextSize = profile.recommendedContextSize,
                    threadCount = profile.recommendedThreads,
                    gpuOffloadLayers = if (profile.supportsVulkan) 16 else 0
                )
            }
            _extra.update {
                it.copy(
                    deviceProfile = profile,
                    snackbarMessage = "Applied optimal settings (${profile.recommendedThreads} threads, ${profile.recommendedContextSize} ctx)"
                )
            }
        }
    }

    fun clearAllChats() {
        viewModelScope.launch {
            container.database.chatDao().deleteAllSessions()
            _extra.update { it.copy(snackbarMessage = "All local chat histories cleared.") }
        }
    }

    suspend fun exportAllChatsJson(): String = withContext(Dispatchers.IO) {
        val dao = container.database.chatDao()
        val sessions = dao.observeSessions().first()
        buildJsonObject {
            put("app", "AsistenteAI")
            put("exportedAt", System.currentTimeMillis())
            put("sessions", buildJsonArray {
                sessions.forEach { session ->
                    val msgs = dao.getMessagesOnce(session.id)
                    add(buildJsonObject {
                        put("id", session.id)
                        put("title", session.title)
                        put("mode", session.mode)
                        put("modelName", session.modelName)
                        put("messages", buildJsonArray {
                            msgs.forEach { m ->
                                add(buildJsonObject {
                                    put("role", m.role)
                                    put("content", m.content)
                                    put("timestamp", m.timestamp)
                                })
                            }
                        })
                    })
                }
            })
        }.toString()
    }

    fun checkForAppUpdate() {
        if (_extra.value.appUpdateState is AppUpdateState.Checking) return
        viewModelScope.launch {
            _extra.update { it.copy(appUpdateState = AppUpdateState.Checking) }
            val result = container.appUpdateChecker.checkForUpdate(
                currentVersionCode = BuildConfig.APP_BUILD_NUMBER,
                currentVersionName = BuildConfig.VERSION_NAME,
                currentCommitSha = BuildConfig.APP_COMMIT_SHA
            )
            _extra.update { it.copy(appUpdateState = result) }
        }
    }

    fun clearMessage() {
        _extra.update { it.copy(snackbarMessage = null) }
    }

    class Factory(
        private val context: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(context, container) as T
        }
    }
}
