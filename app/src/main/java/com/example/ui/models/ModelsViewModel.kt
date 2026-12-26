package com.example.ui.models

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.local.CloudProviderEntity
import com.example.data.local.CloudProviderType
import com.example.data.local.LocalModelEntity
import com.example.data.local.ModelCapability
import com.example.data.prefs.AppSettings
import com.example.data.prefs.BancaUssdEntry
import com.example.data.prefs.BankCardEntry
import com.example.data.prefs.EtecsaSpecialNumber
import com.example.data.prefs.EtecsaUssdEntry
import com.example.data.prefs.SearchFolderEntry
import com.example.data.prefs.SpeechRecognitionMode
import com.example.engine.BancaRemotaPluginExecutor
import com.example.engine.CloudKeyRotationHelper
import com.example.engine.CloudProviderPoolConfig
import com.example.engine.CubaDetectionStatus
import com.example.engine.CustomInstructionsHelper
import com.example.engine.DeviceAdvisor
import com.example.engine.DeviceHardwareProfile
import com.example.engine.DownloadProgressState
import com.example.engine.EtecsaPluginExecutor
import com.example.engine.LoadedEngineState
import com.example.engine.ModelCompatibilityTier
import com.example.engine.VoiceRamBudget
import com.example.ui.i18n.stringsForLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class ModelsTab {
    MY_MODELS, CATALOG, CLOUD_APIS
}

data class ModelsUiState(
    val selectedTab: ModelsTab = ModelsTab.MY_MODELS,
    val selectedCapabilityFilter: ModelCapability? = null,
    val allModels: List<LocalModelEntity> = emptyList(),
    val cloudProviders: List<CloudProviderEntity> = emptyList(),
    val downloads: Map<String, DownloadProgressState> = emptyMap(),
    val engineState: LoadedEngineState = LoadedEngineState(),
    val deviceProfile: DeviceHardwareProfile? = null,
    val testStatusMap: Map<String, String> = emptyMap(),
    val testingProviderIds: Set<String> = emptySet(),
    val cloudPoolConfigs: Map<String, CloudProviderPoolConfig> = emptyMap(),
    val testingBackupKeyProviderId: String? = null,
    val backupKeyErrorMap: Map<String, String> = emptyMap(),
    val customInstructionsEnabled: Boolean = true,
    val customInstructions: List<String> = emptyList(),
    val userMemoryEnabled: Boolean = true,
    val userPreferences: List<String> = emptyList(),
    val speechRecognitionMode: SpeechRecognitionMode = SpeechRecognitionMode.ANDROID_GOOGLE,
    val activeOfflineSttModelId: String = "",
    val activeOfflineVoiceModel: LocalModelEntity? = null,
    val voiceRamBudget: VoiceRamBudget? = null,
    val isOfflineSttLoaded: Boolean = false,
    val exportingModelId: String? = null,
    val isImportingModel: Boolean = false,
    val agentEnabled: Boolean = false,
    val superPermissionsPluginEnabled: Boolean = false,
    val superPermSearchFolderLabel: String = "",
    val superPermSearchFolders: List<SearchFolderEntry> = emptyList(),
    val googlePluginEnabled: Boolean = false,
    val googleClientId: String = "",
    val googleClientSecret: String = "",
    val googleAccountEmail: String = "",
    val googleHasToken: Boolean = false,
    val googleGmailEnabled: Boolean = true,
    val googleDriveEnabled: Boolean = true,
    val googleCalendarEnabled: Boolean = true,
    val isGoogleAuthInProgress: Boolean = false,
    val isCubaDetected: Boolean = false,
    val cubaDetectedNumber: String = "",
    val cubaCarrierLabel: String = "",
    val etecsaPluginEnabled: Boolean = false,
    val etecsaMyNumber: String = "",
    val etecsaTransferPin: String = "",
    val etecsaSpecialNumbers: List<EtecsaSpecialNumber> = emptyList(),
    val etecsaUssdCodes: List<EtecsaUssdEntry> = emptyList(),
    val bancaPluginEnabled: Boolean = false,
    val bancaSelectedBank: String = "BANMET",
    val bancaPersonalCards: List<BankCardEntry> = emptyList(),
    val bancaTrustedCards: List<BankCardEntry> = emptyList(),
    val bancaUssdCodes: List<BancaUssdEntry> = emptyList(),
    val cubaRefreshTick: Int = 0,
    val allowIncompatibleModels: Boolean = false,
    val cloudProxyEnabled: Boolean = false,
    val snackbarMessage: String? = null
)

class ModelsViewModel(
    private val context: Context,
    private val container: AppContainer
) : ViewModel() {

    private val modelDao = container.database.modelDao()
    private val cloudDao = container.database.cloudProviderDao()

    private val _localUi = MutableStateFlow(ModelsUiState())

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val profile = DeviceAdvisor.inspect(context)
            _localUi.update { it.copy(deviceProfile = profile) }
        }
    }

    val uiState: StateFlow<ModelsUiState> = combine(
        modelDao.observeAllModels(),
        cloudDao.observeProviders(),
        container.modelDownloadManager.downloads,
        container.localInferenceEngine.state,
        container.settingsStore.settings,
        container.sherpaOnnxSpeechEngine.isLoaded,
        container.modelDownloadManager.exportingModelId,
        container.cloudApiKeyPoolStore.configs,
        _localUi
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val models = values[0] as List<LocalModelEntity>
        @Suppress("UNCHECKED_CAST")
        val providers = values[1] as List<CloudProviderEntity>
        @Suppress("UNCHECKED_CAST")
        val downloads = values[2] as Map<String, DownloadProgressState>
        val engine = values[3] as LoadedEngineState
        val settings = values[4] as AppSettings
        val sttLoaded = values[5] as Boolean
        val exportingId = values[6] as String?
        @Suppress("UNCHECKED_CAST")
        val poolConfigs = values[7] as Map<String, CloudProviderPoolConfig>
        val local = values[8] as ModelsUiState
        val cubaStatus = container.etecsaPluginExecutor.detectCubanNumberInfo(settings)
        val activeVoiceModel = if (
            settings.speechRecognitionMode == SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX || sttLoaded
        ) {
            val readyVoice = models.filter {
                it.isDownloaded &&
                    (it.capability == ModelCapability.VOICE.name || it.capability == ModelCapability.AUDIO.name) &&
                    it.runtimeEngine == "sherpa-onnx"
            }
            readyVoice.firstOrNull { it.id == settings.activeOfflineSttModelId }
                ?: readyVoice.firstOrNull { it.id == "sherpa_whisper_base" }
                ?: readyVoice.firstOrNull()
        } else {
            null
        }
        val voiceBudget = DeviceAdvisor.computeVoiceRamBudget(local.deviceProfile, activeVoiceModel)
        local.copy(
            allModels = models,
            cloudProviders = providers,
            downloads = downloads,
            engineState = engine,
            cloudPoolConfigs = poolConfigs,
            customInstructionsEnabled = settings.customInstructionsEnabled,
            customInstructions = settings.customInstructions,
            userMemoryEnabled = settings.userMemoryEnabled,
            userPreferences = settings.userPreferences,
            speechRecognitionMode = settings.speechRecognitionMode,
            activeOfflineSttModelId = settings.activeOfflineSttModelId,
            activeOfflineVoiceModel = activeVoiceModel,
            voiceRamBudget = voiceBudget,
            isOfflineSttLoaded = sttLoaded,
            exportingModelId = exportingId,
            agentEnabled = settings.agentEnabled,
            superPermissionsPluginEnabled = settings.superPermissionsPluginEnabled,
            superPermSearchFolderLabel = settings.superPermSearchFolderLabel,
            superPermSearchFolders = settings.effectiveSearchFolders(),
            googlePluginEnabled = settings.googlePluginEnabled,
            googleClientId = settings.googleClientId,
            googleClientSecret = settings.googleClientSecret,
            googleAccountEmail = settings.googleAccountEmail,
            googleHasToken = settings.googleAccessToken.isNotBlank(),
            googleGmailEnabled = settings.googleGmailEnabled,
            googleDriveEnabled = settings.googleDriveEnabled,
            googleCalendarEnabled = settings.googleCalendarEnabled,
            isCubaDetected = cubaStatus.isCubaDetected,
            cubaDetectedNumber = cubaStatus.detectedNumber,
            cubaCarrierLabel = cubaStatus.carrierLabel,
            etecsaPluginEnabled = settings.etecsaPluginEnabled,
            etecsaMyNumber = settings.etecsaMyNumber,
            etecsaTransferPin = settings.etecsaTransferPin,
            etecsaSpecialNumbers = settings.etecsaSpecialNumbers,
            etecsaUssdCodes = EtecsaPluginExecutor.effectiveUssdCodes(
                settings = settings,
                isEs = settings.languageCode.lowercase().startsWith("es")
            ),
            bancaPluginEnabled = settings.bancaPluginEnabled,
            bancaSelectedBank = settings.bancaSelectedBank,
            bancaPersonalCards = settings.bancaPersonalCards,
            bancaTrustedCards = settings.bancaTrustedCards,
            bancaUssdCodes = BancaRemotaPluginExecutor.effectiveUssdCodes(
                settings = settings,
                isEs = settings.languageCode.lowercase().startsWith("es")
            ),
            allowIncompatibleModels = settings.allowIncompatibleModels,
            cloudProxyEnabled = settings.cloudProxyEnabled
        )
    }
        .flowOn(Dispatchers.IO)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = _localUi.value
        )

    fun selectTab(tab: ModelsTab) {
        _localUi.update { it.copy(selectedTab = tab) }
    }

    fun setCapabilityFilter(capability: ModelCapability?) {
        _localUi.update { it.copy(selectedCapabilityFilter = capability) }
    }

    fun clearMessage() {
        _localUi.update { it.copy(snackbarMessage = null) }
    }

    fun toggleCustomInstructions(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(customInstructionsEnabled = enabled) }
        }
    }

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
                current.copy(
                    customInstructionsEnabled = true,
                    customInstructions = merged
                )
            }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (added) "Custom instruction saved" else "Instruction already exists"
                )
            }
        }
    }

    fun updateCustomInstruction(index: Int, newText: String) {
        val cleaned = newText.trim()
        if (cleaned.isBlank()) return
        viewModelScope.launch {
            container.settingsStore.update { current ->
                if (index !in current.customInstructions.indices) return@update current
                val updated = current.customInstructions.toMutableList().apply { set(index, cleaned) }
                current.copy(customInstructions = updated)
            }
        }
    }

    fun removeCustomInstruction(index: Int) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                if (index !in current.customInstructions.indices) return@update current
                val updated = current.customInstructions.toMutableList().apply { removeAt(index) }
                current.copy(customInstructions = updated)
            }
        }
    }

    fun clearCustomInstructions() {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(customInstructions = emptyList()) }
            _localUi.update { it.copy(snackbarMessage = "Cleared all custom instructions") }
        }
    }

    fun toggleUserMemory(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(userMemoryEnabled = enabled) }
        }
    }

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
                current.copy(
                    userMemoryEnabled = true,
                    userPreferences = merged
                )
            }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (added) "Preference saved to memory" else "Preference already saved"
                )
            }
        }
    }

    fun updateUserPreference(index: Int, newText: String) {
        val cleaned = newText.trim()
        if (cleaned.isBlank()) return
        viewModelScope.launch {
            container.settingsStore.update { current ->
                if (index !in current.userPreferences.indices) return@update current
                val updated = current.userPreferences.toMutableList().apply { set(index, cleaned) }
                current.copy(userPreferences = updated)
            }
        }
    }

    fun removeUserPreference(index: Int) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                if (index !in current.userPreferences.indices) return@update current
                val updated = current.userPreferences.toMutableList().apply { removeAt(index) }
                current.copy(userPreferences = updated)
            }
        }
    }

    fun clearUserPreferences() {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(userPreferences = emptyList()) }
            _localUi.update { it.copy(snackbarMessage = "Cleared saved likes & preferences") }
        }
    }

    fun toggleSuperPermissionsPlugin(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(superPermissionsPluginEnabled = enabled) }
        }
    }

    fun addSuperPermSearchFolder(uri: Uri) {
        viewModelScope.launch {
            val docId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }
                .getOrNull()
                ?.substringAfterLast(':')
                ?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast(':')
                ?: "Carpeta"
            val entry = SearchFolderEntry(uri = uri.toString(), label = docId)
            container.settingsStore.update { current ->
                val updated = (current.effectiveSearchFolders() + entry).distinctBy { it.uri }
                current.copy(
                    superPermSearchFolders = updated,
                    superPermSearchFolderUri = updated.firstOrNull()?.uri.orEmpty(),
                    superPermSearchFolderLabel = updated.firstOrNull()?.label.orEmpty()
                )
            }
        }
    }

    fun removeSuperPermSearchFolder(uriString: String) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                val updated = current.effectiveSearchFolders().filterNot { it.uri == uriString }
                current.copy(
                    superPermSearchFolders = updated,
                    superPermSearchFolderUri = updated.firstOrNull()?.uri.orEmpty(),
                    superPermSearchFolderLabel = updated.firstOrNull()?.label.orEmpty()
                )
            }
        }
    }

    fun toggleGooglePlugin(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(googlePluginEnabled = enabled) }
        }
    }

    fun updateGoogleCapabilities(gmail: Boolean, drive: Boolean, calendar: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update {
                it.copy(
                    googleGmailEnabled = gmail,
                    googleDriveEnabled = drive,
                    googleCalendarEnabled = calendar
                )
            }
        }
    }

    fun saveGoogleClientConfig(clientId: String, clientSecret: String) {
        viewModelScope.launch {
            container.settingsStore.update {
                it.copy(
                    googleClientId = clientId.trim(),
                    googleClientSecret = clientSecret.trim()
                )
            }
        }
    }

    fun connectGoogleOAuth(
        clientId: String,
        clientSecret: String,
        gmail: Boolean,
        drive: Boolean,
        calendar: Boolean
    ) {
        if (_localUi.value.isGoogleAuthInProgress) return
        viewModelScope.launch {
            _localUi.update { it.copy(isGoogleAuthInProgress = true) }
            container.googleWorkspacePluginExecutor.startInteractiveOAuthSignIn(
                clientId = clientId,
                clientSecret = clientSecret,
                includeGmail = gmail,
                includeDrive = drive,
                includeCalendar = calendar
            ).fold(
                onSuccess = { email ->
                    _localUi.update {
                        it.copy(
                            isGoogleAuthInProgress = false,
                            snackbarMessage = "Google conectado: $email"
                        )
                    }
                },
                onFailure = { err ->
                    _localUi.update {
                        it.copy(
                            isGoogleAuthInProgress = false,
                            snackbarMessage = "OAuth error: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun saveGoogleManualToken(clientId: String, clientSecret: String, token: String) {
        if (_localUi.value.isGoogleAuthInProgress) return
        viewModelScope.launch {
            _localUi.update { it.copy(isGoogleAuthInProgress = true) }
            container.googleWorkspacePluginExecutor.saveManualAccessToken(
                clientId = clientId,
                clientSecret = clientSecret,
                accessToken = token
            ).fold(
                onSuccess = { email ->
                    _localUi.update {
                        it.copy(
                            isGoogleAuthInProgress = false,
                            snackbarMessage = "Google conectado: ${email.ifBlank { "OK" }}"
                        )
                    }
                },
                onFailure = { err ->
                    _localUi.update {
                        it.copy(
                            isGoogleAuthInProgress = false,
                            snackbarMessage = "Error token Google: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun disconnectGoogleAccount() {
        viewModelScope.launch {
            container.googleWorkspacePluginExecutor.disconnectAccount()
            _localUi.update { it.copy(snackbarMessage = "Cuenta de Google desconectada") }
        }
    }

    fun toggleEtecsaPlugin(enabled: Boolean) {
        viewModelScope.launch {
            val detected = uiState.value.cubaDetectedNumber
            container.settingsStore.update { current ->
                current.copy(
                    etecsaPluginEnabled = enabled,
                    etecsaMyNumber = if (current.etecsaMyNumber.isBlank() && detected.isNotBlank()) detected else current.etecsaMyNumber
                )
            }
            if (enabled) {
                val settings = container.settingsStore.settings.first()
                container.etecsaPluginExecutor.ensureEtecsaChatSession(settings)
            }
        }
    }

    fun saveEtecsaMyNumber(number: String) {
        val cleaned = number.trim()
        viewModelScope.launch {
            container.settingsStore.update { it.copy(etecsaMyNumber = cleaned) }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (cleaned.isNotBlank()) "Mi Número guardado: $cleaned"
                    else "Mi Número eliminado"
                )
            }
        }
    }

    fun saveEtecsaTransferPin(pin: String) {
        val digits = pin.filter { it.isDigit() }.take(4)
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            if (digits.isNotEmpty() && digits.length != 4) {
                _localUi.update {
                    it.copy(
                        snackbarMessage = if (isEs) "La clave debe tener exactamente 4 dígitos."
                        else "Transfer PIN must be exactly 4 digits."
                    )
                }
                return@launch
            }
            container.settingsStore.update { it.copy(etecsaTransferPin = digits) }
            _localUi.update {
                it.copy(
                    snackbarMessage = when {
                        digits.isEmpty() && isEs -> "Clave de transferir saldo eliminada"
                        digits.isEmpty() -> "Transfer balance PIN cleared"
                        isEs -> "Clave de transferir saldo guardada"
                        else -> "Transfer balance PIN saved"
                    }
                )
            }
        }
    }

    fun saveEtecsaUssdCode(
        existingId: String?,
        functionName: String,
        code: String,
        category: String
    ) {
        val cleanName = functionName.trim()
        val cleanCode = code.trim()
        val cleanCat = category.trim().ifBlank { "custom" }
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            if (cleanName.isBlank() || cleanCode.isBlank()) {
                _localUi.update {
                    it.copy(
                        snackbarMessage = if (isEs) "Completa el nombre de la función y el código USSD."
                        else "Fill in both the function name and the USSD code."
                    )
                }
                return@launch
            }
            container.settingsStore.update { current ->
                val baseList = EtecsaPluginExecutor.effectiveUssdCodes(
                    current,
                    current.languageCode.lowercase().startsWith("es")
                )
                val updatedList = if (!existingId.isNullOrBlank() && baseList.any { it.id == existingId }) {
                    baseList.map { entry ->
                        if (entry.id == existingId) {
                            entry.copy(
                                functionName = cleanName,
                                code = cleanCode,
                                category = cleanCat
                            )
                        } else {
                            entry
                        }
                    }
                } else {
                    baseList + EtecsaUssdEntry(
                        id = UUID.randomUUID().toString(),
                        code = cleanCode,
                        functionName = cleanName,
                        category = cleanCat
                    )
                }
                current.copy(
                    etecsaUssdCodes = updatedList,
                    etecsaUssdCustomized = true
                )
            }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (isEs) "USSD guardado: $cleanName ($cleanCode)"
                    else "USSD saved: $cleanName ($cleanCode)"
                )
            }
        }
    }

    fun deleteEtecsaUssdCode(id: String) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                val baseList = EtecsaPluginExecutor.effectiveUssdCodes(
                    current,
                    current.languageCode.lowercase().startsWith("es")
                )
                current.copy(
                    etecsaUssdCodes = baseList.filterNot { it.id == id },
                    etecsaUssdCustomized = true
                )
            }
        }
    }

    fun restoreDefaultEtecsaUssdCodes() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            container.settingsStore.update { current ->
                current.copy(
                    etecsaUssdCodes = emptyList(),
                    etecsaUssdCustomized = false
                )
            }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (isEs) "Códigos USSD predeterminados restaurados"
                    else "Default USSD codes restored"
                )
            }
        }
    }

    fun addEtecsaSpecialNumber(alias: String, phoneNumber: String) {
        val cleanAlias = alias.trim()
        val cleanPhone = phoneNumber.trim()
        if (cleanAlias.isBlank() || cleanPhone.isBlank()) return
        viewModelScope.launch {
            container.settingsStore.update { current ->
                val filtered = current.etecsaSpecialNumbers.filterNot {
                    it.alias.equals(cleanAlias, ignoreCase = true)
                }
                val entry = EtecsaSpecialNumber(
                    id = UUID.randomUUID().toString(),
                    alias = cleanAlias,
                    phoneNumber = cleanPhone
                )
                current.copy(etecsaSpecialNumbers = filtered + entry)
            }
            _localUi.update { it.copy(snackbarMessage = "Guardado: $cleanAlias ($cleanPhone)") }
        }
    }

    fun removeEtecsaSpecialNumber(id: String) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                current.copy(
                    etecsaSpecialNumbers = current.etecsaSpecialNumbers.filterNot { it.id == id }
                )
            }
        }
    }

    fun launchEtecsaUssd(ussdCode: String, label: String) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val res = container.etecsaPluginExecutor.executeUssdAction(ussdCode, label, settings)
            container.etecsaPluginExecutor.logServiceActionToEtecsaChat(
                userActionText = "$label ($ussdCode)",
                assistantResultText = res.message,
                toolUsed = res.toolUsed,
                settings = settings
            )
            _localUi.update {
                it.copy(snackbarMessage = res.message)
            }
        }
    }

    fun openEtecsaChat() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            container.etecsaPluginExecutor.ensureEtecsaChatSession(settings)
            container.activeChatSessionId.value = EtecsaPluginExecutor.ETECSA_CHAT_SESSION_ID
            container.openChatSignal.value = System.currentTimeMillis()
        }
    }

    fun refreshCubaDetection() {
        _localUi.update { it.copy(cubaRefreshTick = it.cubaRefreshTick + 1) }
    }

    fun toggleBancaPlugin(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(bancaPluginEnabled = enabled) }
            if (enabled) {
                val settings = container.settingsStore.settings.first()
                container.bancaRemotaPluginExecutor.ensureBancaChatSession(settings)
            }
        }
    }

    fun setBancaSelectedBank(bank: String) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(bancaSelectedBank = bank) }
        }
    }

    fun saveBancaUssdCode(
        existingId: String?,
        functionName: String,
        code: String,
        keyword: String,
        category: String
    ) {
        val cleanName = functionName.trim()
        val cleanCode = code.trim()
        val cleanKeyword = keyword.trim()
        val cleanCat = category.trim().ifBlank { "custom" }
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            if (cleanName.isBlank() || cleanCode.isBlank()) {
                _localUi.update {
                    it.copy(
                        snackbarMessage = if (isEs) "Completa el nombre de la función y el código USSD."
                        else "Fill in both the function name and the USSD code."
                    )
                }
                return@launch
            }
            container.settingsStore.update { current ->
                val baseList = BancaRemotaPluginExecutor.effectiveUssdCodes(
                    current,
                    current.languageCode.lowercase().startsWith("es")
                )
                val updatedList = if (!existingId.isNullOrBlank() && baseList.any { it.id == existingId }) {
                    baseList.map { entry ->
                        if (entry.id == existingId) {
                            entry.copy(
                                functionName = cleanName,
                                code = cleanCode,
                                keyword = cleanKeyword,
                                category = cleanCat
                            )
                        } else {
                            entry
                        }
                    }
                } else {
                    baseList + BancaUssdEntry(
                        id = UUID.randomUUID().toString(),
                        code = cleanCode,
                        functionName = cleanName,
                        keyword = cleanKeyword,
                        category = cleanCat
                    )
                }
                current.copy(
                    bancaUssdCodes = updatedList,
                    bancaUssdCustomized = true
                )
            }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (isEs) "USSD bancario guardado: $cleanName ($cleanCode)"
                    else "Bank USSD saved: $cleanName ($cleanCode)"
                )
            }
        }
    }

    fun deleteBancaUssdCode(id: String) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                val baseList = BancaRemotaPluginExecutor.effectiveUssdCodes(
                    current,
                    current.languageCode.lowercase().startsWith("es")
                )
                current.copy(
                    bancaUssdCodes = baseList.filterNot { it.id == id },
                    bancaUssdCustomized = true
                )
            }
        }
    }

    fun restoreDefaultBancaUssdCodes() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val isEs = settings.languageCode.lowercase().startsWith("es")
            container.settingsStore.update { current ->
                current.copy(
                    bancaUssdCodes = emptyList(),
                    bancaUssdCustomized = false
                )
            }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (isEs) "Códigos USSD bancarios predeterminados restaurados"
                    else "Default bank USSD codes restored"
                )
            }
        }
    }

    fun addBancaPersonalCard(alias: String, cardNumber: String, bank: String) {
        val cleanAlias = alias.trim()
        val cleanNumber = cardNumber.filter { it.isDigit() }
        if (cleanAlias.isBlank() || cleanNumber.length < 4) return
        viewModelScope.launch {
            container.settingsStore.update { current ->
                val filtered = current.bancaPersonalCards.filterNot {
                    it.alias.equals(cleanAlias, ignoreCase = true)
                }
                val entry = BankCardEntry(
                    id = UUID.randomUUID().toString(),
                    alias = cleanAlias,
                    cardNumber = cleanNumber,
                    bank = bank
                )
                current.copy(bancaPersonalCards = filtered + entry)
            }
            _localUi.update { it.copy(snackbarMessage = "Tarjeta personal guardada: $cleanAlias ($bank)") }
        }
    }

    fun removeBancaPersonalCard(id: String) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                current.copy(
                    bancaPersonalCards = current.bancaPersonalCards.filterNot { it.id == id }
                )
            }
        }
    }

    fun addBancaTrustedCard(alias: String, cardNumber: String, bank: String) {
        val cleanAlias = alias.trim()
        val cleanNumber = cardNumber.filter { it.isDigit() }
        if (cleanAlias.isBlank() || cleanNumber.length < 4) return
        viewModelScope.launch {
            container.settingsStore.update { current ->
                val filtered = current.bancaTrustedCards.filterNot {
                    it.alias.equals(cleanAlias, ignoreCase = true)
                }
                val entry = BankCardEntry(
                    id = UUID.randomUUID().toString(),
                    alias = cleanAlias,
                    cardNumber = cleanNumber,
                    bank = bank
                )
                current.copy(bancaTrustedCards = filtered + entry)
            }
            _localUi.update { it.copy(snackbarMessage = "Tarjeta de confianza guardada: $cleanAlias ($bank)") }
        }
    }

    fun removeBancaTrustedCard(id: String) {
        viewModelScope.launch {
            container.settingsStore.update { current ->
                current.copy(
                    bancaTrustedCards = current.bancaTrustedCards.filterNot { it.id == id }
                )
            }
        }
    }

    fun launchBancaUssd(ussdCode: String, label: String) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val res = container.bancaRemotaPluginExecutor.executeShortcutUssd(ussdCode, label, settings)
            container.bancaRemotaPluginExecutor.logServiceActionToBancaChat(
                userActionText = "$label ($ussdCode)",
                assistantResultText = res.message,
                toolUsed = res.toolUsed,
                settings = settings
            )
            _localUi.update {
                it.copy(snackbarMessage = res.message)
            }
        }
    }

    fun checkBancaPersonalCardBalance(card: BankCardEntry) {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            val res = container.bancaRemotaPluginExecutor.startBalanceCheckForSpecificCard(card, settings)
            container.bancaRemotaPluginExecutor.logServiceActionToBancaChat(
                userActionText = "Consultar saldo • ${card.alias} (${card.bank})",
                assistantResultText = res.message,
                toolUsed = res.toolUsed,
                settings = settings
            )
            _localUi.update {
                it.copy(snackbarMessage = res.message)
            }
        }
    }

    fun openBancaChat() {
        viewModelScope.launch {
            val settings = container.settingsStore.settings.first()
            container.bancaRemotaPluginExecutor.ensureBancaChatSession(settings)
            container.activeChatSessionId.value = BancaRemotaPluginExecutor.BANCA_CHAT_SESSION_ID
            container.openChatSignal.value = System.currentTimeMillis()
        }
    }

    fun downloadModel(model: LocalModelEntity) {
        val currentState = uiState.value
        val tier = DeviceAdvisor.assessCompatibility(
            model = model,
            profile = currentState.deviceProfile,
            activeVoiceModel = currentState.activeOfflineVoiceModel
        )
        if (!model.isDownloaded &&
            tier == ModelCompatibilityTier.INCOMPATIBLE &&
            !currentState.allowIncompatibleModels
        ) {
            viewModelScope.launch {
                val lang = container.settingsStore.settings.first().languageCode
                val str = stringsForLanguage(lang)
                val budget = currentState.voiceRamBudget
                val message = if (budget != null && model.capability != ModelCapability.VOICE.name) {
                    val chatNeed = DeviceAdvisor.estimateChatModelRamGb(model)
                    String.format(
                        "%s necesita ~%.1f GB, pero con %s (~%.1f GB) + margen Android (%.1f GB) solo quedan %.1f GB libres.",
                        model.name,
                        chatNeed,
                        budget.activeVoiceModelName,
                        budget.voiceRamGb,
                        budget.androidMarginGb,
                        budget.maxChatRamGb
                    )
                } else {
                    str.incompatibleDownloadBlockedMsg
                }
                _localUi.update { it.copy(snackbarMessage = message) }
            }
            return
        }
        val currentDownloads = currentState.downloads
        val alreadyPending = currentDownloads.containsKey(model.id)
        val hasActive = currentDownloads.isNotEmpty()
        container.modelDownloadManager.startDownload(model)
        val msg = when {
            alreadyPending -> "${model.name} ya está en la cola de descarga"
            hasActive -> "En cola: ${model.name} (se descargará al terminar la actual)"
            else -> "Descargando ${model.name}..."
        }
        _localUi.update { it.copy(snackbarMessage = msg) }
    }

    fun cancelDownload(modelId: String) {
        container.modelDownloadManager.cancelDownload(modelId)
    }

    fun recommendedExportTarget(model: LocalModelEntity): Pair<String, String> =
        container.modelDownloadManager.recommendedExportFileName(model)

    fun isArchiveImport(uri: Uri): Boolean =
        container.modelDownloadManager.isArchiveImportCandidate(uri)

    fun exportModelToUri(model: LocalModelEntity, destUri: Uri) {
        viewModelScope.launch {
            _localUi.update { it.copy(snackbarMessage = "Guardando ${model.name} en el teléfono...") }
            container.modelDownloadManager.exportModelToUri(model, destUri).fold(
                onSuccess = { name ->
                    _localUi.update {
                        it.copy(snackbarMessage = "$name guardado en el teléfono")
                    }
                },
                onFailure = { err ->
                    _localUi.update {
                        it.copy(snackbarMessage = "Error al guardar modelo: ${err.message}")
                    }
                }
            )
        }
    }

    fun detectImportCapability(uri: Uri): ModelCapability {
        val name = container.modelDownloadManager.peekFileName(uri)
        return com.example.engine.ModelDownloadManager.detectCapability(name) ?: ModelCapability.CHAT
    }

    fun importLocalModel(uri: Uri, capability: ModelCapability?) {
        viewModelScope.launch {
            _localUi.update { it.copy(isImportingModel = true) }
            container.modelDownloadManager.importLocalModel(uri, capability).fold(
                onSuccess = { imported ->
                    val importedCap = runCatching { ModelCapability.valueOf(imported.capability) }.getOrNull()
                    _localUi.update {
                        it.copy(
                            isImportingModel = false,
                            selectedTab = ModelsTab.MY_MODELS,
                            selectedCapabilityFilter = if (it.selectedCapabilityFilter == null || it.selectedCapabilityFilter == importedCap) {
                                it.selectedCapabilityFilter
                            } else {
                                importedCap
                            },
                            snackbarMessage = "Importado en ${imported.capability}: ${imported.name}"
                        )
                    }
                },
                onFailure = { err ->
                    _localUi.update {
                        it.copy(
                            isImportingModel = false,
                            snackbarMessage = "Error al importar: ${err.message}"
                        )
                    }
                }
            )
        }
    }

    fun deleteModelFiles(model: LocalModelEntity) {
        viewModelScope.launch {
            if (uiState.value.engineState.loadedChatModel?.id == model.id) {
                container.localInferenceEngine.unloadChatModel()
            }
            if (model.runtimeEngine == "sherpa-onnx") {
                container.sherpaOnnxSpeechEngine.release()
            }
            container.modelDownloadManager.deleteDownloadedFiles(model)
            val currentSettings = container.settingsStore.settings.first()
            if (currentSettings.activeOfflineSttModelId == model.id) {
                val remainingSherpa = modelDao.observeDownloadedModels().first().firstOrNull {
                    it.id != model.id &&
                        it.isDownloaded &&
                        (it.capability == ModelCapability.VOICE.name || it.capability == ModelCapability.AUDIO.name) &&
                        it.runtimeEngine == "sherpa-onnx"
                }
                container.settingsStore.update {
                    it.copy(
                        activeOfflineSttModelId = remainingSherpa?.id ?: "",
                        speechRecognitionMode = if (remainingSherpa != null) {
                            it.speechRecognitionMode
                        } else {
                            SpeechRecognitionMode.ANDROID_GOOGLE
                        }
                    )
                }
            }
            _localUi.update { it.copy(snackbarMessage = "Deleted ${model.name}") }
        }
    }

    fun saveCloudProvider(provider: CloudProviderEntity) {
        viewModelScope.launch {
            val baseValid = provider.baseUrl.isNotBlank() && provider.selectedModel.isNotBlank()
            val pType = runCatching {
                CloudProviderType.valueOf(provider.type)
            }.getOrDefault(CloudProviderType.CUSTOM)
            val keyValid = when (pType) {
                CloudProviderType.OLLAMA,
                CloudProviderType.LM_STUDIO,
                CloudProviderType.CUSTOM -> true
                else -> provider.apiKey.isNotBlank()
            }
            val configured = baseValid && keyValid
            val sanitized = provider.copy(
                isConfigured = configured,
                isEnabled = configured && provider.isEnabled,
                lastTestedOk = if (configured) provider.lastTestedOk else null
            )
            cloudDao.upsertProvider(sanitized)
            container.cloudProviderHealthTracker.clearProvider(sanitized.id)
            _localUi.update {
                it.copy(
                    snackbarMessage = if (configured) {
                        "Saved ${provider.displayName}"
                    } else {
                        "Parameters incomplete — ${provider.displayName} remains disabled"
                    }
                )
            }
        }
    }

    fun addCustomProvider(name: String, baseUrl: String, apiKey: String, modelId: String) {
        if (name.isBlank() || baseUrl.isBlank() || modelId.isBlank()) return
        viewModelScope.launch {
            val entity = CloudProviderEntity(
                id = "custom_${UUID.randomUUID().toString().take(8)}",
                type = CloudProviderType.CUSTOM.name,
                displayName = name.trim(),
                baseUrl = baseUrl.trim(),
                apiKey = apiKey.trim(),
                selectedModel = modelId.trim(),
                availableModelsCsv = modelId.trim(),
                isEnabled = true,
                isConfigured = true
            )
            cloudDao.upsertProvider(entity)
            _localUi.update { it.copy(snackbarMessage = "Added ${entity.displayName}") }
        }
    }

    fun toggleCloudProvider(provider: CloudProviderEntity, enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !provider.hasConfiguredParameters()) {
                _localUi.update {
                    it.copy(snackbarMessage = "Configure parameters for ${provider.displayName} first.")
                }
                return@launch
            }
            cloudDao.upsertProvider(provider.copy(isEnabled = enabled))
        }
    }

    fun testCloudProvider(provider: CloudProviderEntity) {
        if (!provider.hasConfiguredParameters()) {
            _localUi.update {
                it.copy(snackbarMessage = "Configure parameters for ${provider.displayName} before testing.")
            }
            return
        }
        viewModelScope.launch {
            _localUi.update { it.copy(testingProviderIds = it.testingProviderIds + provider.id) }
            container.cloudInferenceService.testSingleKey(provider).fold(
                onSuccess = { result ->
                    val type = runCatching { CloudProviderType.valueOf(provider.type) }
                        .getOrDefault(CloudProviderType.CUSTOM)
                    val poolConfig = container.cloudApiKeyPoolStore.getConfig(provider.id)
                    val existingModels = provider.availableModelsCsv
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    val rankedDiscovered = if (result.discoveredModels.isNotEmpty()) {
                        CloudKeyRotationHelper.rankModelsForProvider(type, result.discoveredModels, needsVision = false)
                    } else emptyList()
                    val mergedModels = (rankedDiscovered + existingModels).distinct().take(40)
                    val resolvedModel = if (poolConfig.autoSelectModel && rankedDiscovered.isNotEmpty()) {
                        rankedDiscovered.first()
                    } else {
                        provider.selectedModel
                    }
                    container.cloudApiKeyPoolStore.clearKeyCooldown(
                        provider.id,
                        CloudKeyRotationHelper.PRIMARY_KEY_ID
                    )
                    container.cloudProviderHealthTracker.recordSuccess(provider.id)
                    cloudDao.upsertProvider(
                        provider.copy(
                            selectedModel = resolvedModel,
                            availableModelsCsv = if (mergedModels.isNotEmpty()) mergedModels.joinToString(",") else provider.availableModelsCsv,
                            isConfigured = true,
                            isEnabled = true,
                            lastTestedOk = true
                        )
                    )
                    _localUi.update {
                        it.copy(
                            testingProviderIds = it.testingProviderIds - provider.id,
                            testStatusMap = it.testStatusMap + (provider.id to result.message)
                        )
                    }
                },
                onFailure = { err ->
                    cloudDao.upsertProvider(provider.copy(lastTestedOk = false))
                    _localUi.update {
                        it.copy(
                            testingProviderIds = it.testingProviderIds - provider.id,
                            testStatusMap = it.testStatusMap + (provider.id to "Error: ${err.message}")
                        )
                    }
                }
            )
        }
    }

    fun setProviderAutoSelectModel(providerId: String, enabled: Boolean) {
        viewModelScope.launch {
            container.cloudApiKeyPoolStore.setAutoSelectModel(providerId, enabled)
            if (enabled) {
                val provider = _localUi.value.cloudProviders.firstOrNull { it.id == providerId }
                    ?: cloudDao.observeProviders().first().firstOrNull { it.id == providerId }
                if (provider != null) {
                    val type = runCatching { CloudProviderType.valueOf(provider.type) }
                        .getOrDefault(CloudProviderType.CUSTOM)
                    val models = provider.availableModelsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    val best = CloudKeyRotationHelper.rankModelsForProvider(type, models, needsVision = false).firstOrNull()
                    if (!best.isNullOrBlank() && best != provider.selectedModel) {
                        cloudDao.upsertProvider(provider.copy(selectedModel = best))
                    }
                }
            }
        }
    }

    fun clearBackupKeyError(providerId: String) {
        _localUi.update { it.copy(backupKeyErrorMap = it.backupKeyErrorMap - providerId) }
    }

    fun addAndVerifyBackupApiKey(provider: CloudProviderEntity, apiKey: String, label: String) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            _localUi.update {
                it.copy(backupKeyErrorMap = it.backupKeyErrorMap + (provider.id to "Ingresa una API key válida."))
            }
            return
        }
        val poolConfig = container.cloudApiKeyPoolStore.getConfig(provider.id)
        if (trimmedKey == provider.apiKey.trim()) {
            _localUi.update {
                it.copy(backupKeyErrorMap = it.backupKeyErrorMap + (provider.id to "Esa clave ya es la API principal."))
            }
            return
        }
        if (poolConfig.backupKeys.any { it.apiKey.trim() == trimmedKey }) {
            _localUi.update {
                it.copy(backupKeyErrorMap = it.backupKeyErrorMap + (provider.id to "Esa API key ya está añadida como respaldo."))
            }
            return
        }
        viewModelScope.launch {
            _localUi.update {
                it.copy(
                    testingBackupKeyProviderId = provider.id,
                    backupKeyErrorMap = it.backupKeyErrorMap - provider.id
                )
            }
            container.cloudInferenceService.testSingleKey(provider, apiKeyOverride = trimmedKey).fold(
                onSuccess = {
                    container.cloudApiKeyPoolStore.addBackupKey(
                        providerId = provider.id,
                        apiKey = trimmedKey,
                        label = label.trim(),
                        lastTestedOk = true
                    )
                    _localUi.update {
                        it.copy(
                            testingBackupKeyProviderId = null,
                            backupKeyErrorMap = it.backupKeyErrorMap - provider.id,
                            snackbarMessage = "API de respaldo verificada y añadida (${CloudKeyRotationHelper.maskApiKey(trimmedKey)})"
                        )
                    }
                },
                onFailure = { err ->
                    _localUi.update {
                        it.copy(
                            testingBackupKeyProviderId = null,
                            backupKeyErrorMap = it.backupKeyErrorMap + (provider.id to "No se pudo verificar: ${err.message}")
                        )
                    }
                }
            )
        }
    }

    fun removeBackupApiKey(providerId: String, keyId: String) {
        container.cloudApiKeyPoolStore.removeBackupKey(providerId, keyId)
        _localUi.update { it.copy(snackbarMessage = "API de respaldo eliminada") }
    }

    fun reactivateExhaustedKey(providerId: String, keyIdOrPrimary: String) {
        container.cloudApiKeyPoolStore.clearKeyCooldown(providerId, keyIdOrPrimary)
        _localUi.update { it.copy(snackbarMessage = "API key reactivada") }
    }

    fun setCloudProxyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsStore.update { it.copy(cloudProxyEnabled = enabled) }
            _localUi.update {
                it.copy(
                    snackbarMessage = if (enabled) {
                        "Proxy para países restringidos activado"
                    } else {
                        "Proxy desactivado (conexión directa)"
                    }
                )
            }
        }
    }

    class Factory(
        private val context: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ModelsViewModel(context, container) as T
        }
    }
}
