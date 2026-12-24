package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.prefs.AppSettings
import com.example.ui.AsistenteAiApp
import com.example.ui.theme.AsistenteAiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as AsistenteAiApplication).container
        handleOpenChatIntent(intent, appContainer)

        setContent {
            val settings by appContainer.settingsStore.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings()
            )
            AsistenteAiTheme(themeMode = settings.themeMode) {
                AsistenteAiApp(container = appContainer)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val appContainer = (application as AsistenteAiApplication).container
        handleOpenChatIntent(intent, appContainer)
    }

    private fun handleOpenChatIntent(intent: Intent?, appContainer: AppContainer) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_CHAT, false) == true) {
            val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
            if (!sessionId.isNullOrBlank()) {
                appContainer.activeChatSessionId.value = sessionId
            }
            appContainer.agentManager.hideBackgroundOverlayOnly()
            appContainer.openChatSignal.value = System.currentTimeMillis()
        }
    }

    companion object {
        const val EXTRA_OPEN_CHAT = "extra_open_chat"
        const val EXTRA_SESSION_ID = "extra_session_id"
    }
}
