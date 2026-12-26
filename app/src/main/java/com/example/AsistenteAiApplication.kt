package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.example.agent.AgentManager
import com.example.agent.AgentWakeService
import com.example.data.local.AsistenteAiDatabase
import com.example.data.prefs.SettingsStore
import com.example.engine.AppUpdateChecker
import com.example.engine.BancaRemotaPluginExecutor
import com.example.engine.CloudApiKeyPoolStore
import com.example.engine.CloudConnectivityMonitor
import com.example.engine.CloudInferenceService
import com.example.engine.CloudProviderHealthTracker
import com.example.engine.DevicePluginExecutor
import com.example.engine.DocumentParser
import com.example.engine.EtecsaPluginExecutor
import com.example.engine.GoogleWorkspacePluginExecutor
import com.example.engine.LocalInferenceEngine
import com.example.engine.ModelDownloadManager
import com.example.engine.SherpaOnnxSpeechEngine
import com.example.engine.WebSearchService
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(private val app: Application) {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val activeChatSessionId = MutableStateFlow<String?>(null)
    val isAppInForeground = MutableStateFlow(false)
    val openChatSignal = MutableStateFlow(0L)

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(45, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val database: AsistenteAiDatabase by lazy {
        AsistenteAiDatabase.getInstance(app)
    }

    val settingsStore: SettingsStore by lazy {
        SettingsStore(app)
    }

    val documentParser: DocumentParser by lazy {
        DocumentParser(app)
    }

    val localInferenceEngine: LocalInferenceEngine by lazy {
        LocalInferenceEngine(app)
    }

    val cloudApiKeyPoolStore: CloudApiKeyPoolStore by lazy {
        CloudApiKeyPoolStore(app)
    }

    val cloudConnectivityMonitor: CloudConnectivityMonitor by lazy {
        CloudConnectivityMonitor(app, okHttpClient)
    }

    val cloudProviderHealthTracker: CloudProviderHealthTracker by lazy {
        CloudProviderHealthTracker()
    }

    val cloudInferenceService: CloudInferenceService by lazy {
        CloudInferenceService(app, okHttpClient, cloudApiKeyPoolStore, settingsStore)
    }

    val appUpdateChecker: AppUpdateChecker by lazy {
        AppUpdateChecker(app, okHttpClient)
    }

    val webSearchService: WebSearchService by lazy {
        WebSearchService(okHttpClient)
    }

    val modelDownloadManager: ModelDownloadManager by lazy {
        ModelDownloadManager(app, okHttpClient, database.modelDao(), applicationScope)
    }

    val sherpaOnnxSpeechEngine: SherpaOnnxSpeechEngine by lazy {
        SherpaOnnxSpeechEngine(app)
    }

    val devicePluginExecutor: DevicePluginExecutor by lazy {
        DevicePluginExecutor(app, okHttpClient)
    }

    val googleWorkspacePluginExecutor: GoogleWorkspacePluginExecutor by lazy {
        GoogleWorkspacePluginExecutor(app, okHttpClient, settingsStore)
    }

    val etecsaPluginExecutor: EtecsaPluginExecutor by lazy {
        EtecsaPluginExecutor(app, database, localInferenceEngine)
    }

    val bancaRemotaPluginExecutor: BancaRemotaPluginExecutor by lazy {
        BancaRemotaPluginExecutor(app, etecsaPluginExecutor, database, settingsStore, applicationScope)
    }

    val agentManager: AgentManager by lazy {
        AgentManager(
            context = app,
            database = database,
            settingsStore = settingsStore,
            localInferenceEngine = localInferenceEngine,
            cloudInferenceService = cloudInferenceService,
            cloudConnectivityMonitor = cloudConnectivityMonitor,
            cloudProviderHealthTracker = cloudProviderHealthTracker,
            sherpaOnnxSpeechEngine = sherpaOnnxSpeechEngine,
            devicePluginExecutor = devicePluginExecutor,
            googleWorkspacePluginExecutor = googleWorkspacePluginExecutor,
            etecsaPluginExecutor = etecsaPluginExecutor,
            bancaRemotaPluginExecutor = bancaRemotaPluginExecutor,
            activeChatSessionId = activeChatSessionId,
            isAppInForeground = isAppInForeground,
            scope = applicationScope
        )
    }
}

class AsistenteAiApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.applicationScope.launch(Dispatchers.IO) {
            runCatching { PDFBoxResourceLoader.init(applicationContext) }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivities = 0

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                if (startedActivities > 0) {
                    container.isAppInForeground.value = true
                    container.agentManager.hideBackgroundOverlayOnly()
                    container.applicationScope.launch(Dispatchers.IO) {
                        val providers = runCatching {
                            container.database.cloudProviderDao().getEnabledProvidersOnce()
                        }.getOrDefault(emptyList())
                        container.cloudConnectivityMonitor.probe(providers, force = false)
                    }
                }
            }

            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) {
                    container.isAppInForeground.value = false
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        container.agentManager.start()
        container.applicationScope.launch {
            AsistenteAiDatabase.seedCatalogAndPresets(container.database)
            container.applicationScope.launch(Dispatchers.IO) {
                val providers = runCatching {
                    container.database.cloudProviderDao().getEnabledProvidersOnce()
                }.getOrDefault(emptyList())
                container.cloudConnectivityMonitor.probe(providers, force = true)
            }
            container.settingsStore.migrateAsistenteDefaultsIfNeeded()
            val currentSettings = container.settingsStore.settings.first()
            if (!currentSettings.hasInitializedLocale) {
                val deviceLang = java.util.Locale.getDefault().language.lowercase()
                val dbMatch = container.database.languageDao().getLanguageByCode(deviceLang)
                val resolvedCode = dbMatch?.code ?: "en"
                container.settingsStore.update {
                    it.copy(
                        languageCode = resolvedCode,
                        hasInitializedLocale = true
                    )
                }
            }
            if (currentSettings.speechRecognitionMode == com.example.data.prefs.SpeechRecognitionMode.INTEGRATED_SHERPA_ONNX) {
                val downloaded = container.database.modelDao().observeDownloadedModels().first()
                val sttModel = downloaded.firstOrNull {
                    it.id == currentSettings.activeOfflineSttModelId &&
                        it.runtimeEngine == "sherpa-onnx" &&
                        container.sherpaOnnxSpeechEngine.isModelReady(it)
                } ?: downloaded.firstOrNull {
                    it.runtimeEngine == "sherpa-onnx" &&
                        container.sherpaOnnxSpeechEngine.isModelReady(it)
                }
                if (sttModel != null) {
                    container.sherpaOnnxSpeechEngine.ensureLoaded(sttModel, currentSettings.languageCode)
                }
            }
            if (currentSettings.agentEnabled && currentSettings.agentBackgroundEnabled) {
                val hasMic = ContextCompat.checkSelfPermission(
                    this@AsistenteAiApplication,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (hasMic) {
                    runCatching { AgentWakeService.start(this@AsistenteAiApplication) }
                }
            }
        }
    }
}
