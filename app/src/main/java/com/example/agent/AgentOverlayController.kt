package com.example.agent

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.AppContainer
import com.example.MainActivity
import com.example.data.prefs.AppSettings
import com.example.ui.components.VividAgentOrbCanvas
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsForLanguage
import com.example.ui.theme.AsistenteAiTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.PI

class AgentOverlayController(
    private val context: Context,
    private val container: AppContainer
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var observeJob: Job? = null
    private var overlayView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null

    fun start() {
        if (observeJob != null) return
        observeJob = scope.launch {
            combine(
                container.agentManager.state,
                container.settingsStore.settings,
                container.isAppInForeground
            ) { agentState, settings, inForeground ->
                agentState.showBackgroundOverlay &&
                    !inForeground &&
                    settings.agentEnabled &&
                    settings.agentBackgroundEnabled &&
                    Settings.canDrawOverlays(context)
            }.collect { shouldShow ->
                if (shouldShow) {
                    showOverlay()
                } else {
                    hideOverlay()
                }
            }
        }
    }

    fun release() {
        observeJob?.cancel()
        observeJob = null
        mainHandler.post { hideOverlay() }
        scope.cancel()
    }

    private fun showOverlay() {
        if (overlayView != null) return
        if (!Settings.canDrawOverlays(context)) return

        val owner = OverlayLifecycleOwner().apply {
            performRestore()
            handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            handleLifecycleEvent(Lifecycle.Event.ON_START)
            handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        val view = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setContent {
                val agentState by container.agentManager.state.collectAsState()
                val settings by container.settingsStore.settings.collectAsState(initial = AppSettings())
                val strings = remember(settings.languageCode) {
                    stringsForLanguage(settings.languageCode)
                }
                AsistenteAiTheme(themeMode = settings.themeMode) {
                    CompositionLocalProvider(LocalAppStrings provides strings) {
                        FloatingAgentOrbOverlayContent(
                            agentName = settings.agentName.ifBlank { "Asistente" },
                            agentState = agentState,
                            onTapOrbOpenApp = { openChatInForeground() },
                            onDismissAndContinueBackground = {
                                container.agentManager.dismissBackgroundOverlayAndContinueListening()
                                hideOverlay()
                            }
                        )
                    }
                }
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        runCatching {
            windowManager.addView(view, params)
            overlayView = view
            lifecycleOwner = owner
        }.onFailure {
            owner.destroy()
        }
    }

    private fun hideOverlay() {
        val view = overlayView ?: return
        overlayView = null
        runCatching { windowManager.removeViewImmediate(view) }
        lifecycleOwner?.destroy()
        lifecycleOwner = null
    }

    private fun openChatInForeground() {
        container.agentManager.hideBackgroundOverlayOnly()
        hideOverlay()
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_CHAT, true)
            container.activeChatSessionId.value?.let { sessionId ->
                putExtra(MainActivity.EXTRA_SESSION_ID, sessionId)
            }
        }
        runCatching { context.startActivity(intent) }
    }
}

@Composable
private fun FloatingAgentOrbOverlayContent(
    agentName: String,
    agentState: AgentRuntimeState,
    onTapOrbOpenApp: () -> Unit,
    onDismissAndContinueBackground: () -> Unit
) {
    val strings = LocalAppStrings.current
    val smoothedAmplitude by animateFloatAsState(
        targetValue = agentState.voiceAmplitude.coerceIn(0f, 1f),
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "overlay_voice_amp"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "overlay_orb_phase")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "overlay_phase"
    )
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "overlay_shockwave_pulse"
    )

    val isSpeakingOrGreeting = agentState.status == AgentStatus.SPEAKING || agentState.status == AgentStatus.GREETING
    val isListening = agentState.status == AgentStatus.LISTENING_COMMAND || agentState.status == AgentStatus.LISTENING_WAKE_WORD
    val isThinking = agentState.status == AgentStatus.THINKING

    val primaryColor = when (agentState.status) {
        AgentStatus.SPEAKING, AgentStatus.GREETING -> MaterialTheme.colorScheme.primary
        AgentStatus.LISTENING_COMMAND -> MaterialTheme.colorScheme.secondary
        AgentStatus.LISTENING_WAKE_WORD -> MaterialTheme.colorScheme.tertiary
        AgentStatus.THINKING -> MaterialTheme.colorScheme.primary
        AgentStatus.ERROR -> MaterialTheme.colorScheme.error
        AgentStatus.IDLE -> MaterialTheme.colorScheme.primary
    }
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary

    val statusText = when (agentState.status) {
        AgentStatus.SPEAKING, AgentStatus.GREETING -> strings.agentSpeaking
        AgentStatus.LISTENING_COMMAND -> strings.agentListeningCommand
        AgentStatus.LISTENING_WAKE_WORD -> String.format(strings.agentListeningWake, agentName)
        AgentStatus.THINKING -> strings.agentThinking
        AgentStatus.ERROR -> agentState.errorMessage ?: strings.agentThinking
        AgentStatus.IDLE -> agentName
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismissAndContinueBackground
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 8.dp,
            shadowElevation = 18.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .border(
                    width = 1.5.dp,
                    color = primaryColor.copy(alpha = 0.42f + smoothedAmplitude * 0.48f),
                    shape = RoundedCornerShape(28.dp)
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .testTag("background_orb_overlay_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = agentName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (agentState.isCloudConnected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.secondaryContainer
                            }
                        ) {
                            Text(
                                text = if (agentState.isCloudConnected) {
                                    agentState.cloudStatusLabel.ifBlank { "Online" }
                                } else {
                                    "Offline"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (agentState.isCloudConnected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismissAndContinueBackground,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("overlay_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = strings.overlayCloseDesc,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(168.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onTapOrbOpenApp)
                        .testTag("overlay_orb_button"),
                    contentAlignment = Alignment.Center
                ) {
                    VividAgentOrbCanvas(
                        smoothedAmplitude = smoothedAmplitude,
                        phase = phase,
                        pulseProgress = pulseProgress,
                        isSpeakingOrGreeting = isSpeakingOrGreeting,
                        isListening = isListening,
                        isThinking = isThinking,
                        primaryColor = primaryColor,
                        secondaryColor = secondaryColor,
                        tertiaryColor = tertiaryColor
                    )
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = primaryColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (agentState.overlayUserQuery.isNotBlank()) {
                    Text(
                        text = "\"${agentState.overlayUserQuery}\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (agentState.overlayResponseText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clickable(onClick = onTapOrbOpenApp)
                    ) {
                        Text(
                            text = agentState.overlayResponseText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }

                Text(
                    text = strings.overlayTapOrbToOpenChat,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

private class OverlayLifecycleOwner :
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    fun performRestore() {
        savedStateController.performRestore(null)
    }

    fun handleLifecycleEvent(event: Lifecycle.Event) {
        lifecycleRegistry.handleLifecycleEvent(event)
    }

    fun destroy() {
        runCatching {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
    }
}
