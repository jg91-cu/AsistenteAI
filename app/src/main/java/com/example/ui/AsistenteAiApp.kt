package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.AppContainer
import com.example.data.prefs.AppSettings
import com.example.ui.chat.ChatScreen
import com.example.ui.chat.ChatViewModel
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.i18n.stringsForLanguage
import com.example.ui.models.ModelsScreen
import com.example.ui.models.ModelsViewModel
import com.example.ui.settings.ParametersOptimizationScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import kotlinx.serialization.Serializable

import com.example.ui.components.PluginsScreen
import com.example.ui.models.ModelsTab
import androidx.navigation.toRoute

@Serializable object ChatRoute
@Serializable data class ModelsRoute(val initialTab: String? = null)
@Serializable object PluginsRoute
@Serializable object SettingsRoute
@Serializable object ParametersOptimizationRoute

@Composable
fun AsistenteAiApp(container: AppContainer) {
    val context = LocalContext.current
    val navController = rememberNavController()

    val appSettings by container.settingsStore.settings.collectAsStateWithLifecycle(
        initialValue = AppSettings()
    )
    val openChatSignal by container.openChatSignal.collectAsStateWithLifecycle()
    val appStrings = remember(appSettings.languageCode) {
        stringsForLanguage(appSettings.languageCode)
    }

    val chatViewModel: ChatViewModel = viewModel(factory = ChatViewModel.Factory(context, container))

    LaunchedEffect(openChatSignal) {
        if (openChatSignal > 0L) {
            navController.popBackStack(ChatRoute, inclusive = false)
        }
    }

    CompositionLocalProvider(LocalAppStrings provides appStrings) {
        fun navigateTo(route: Any) {
            navController.navigate(route) {
                launchSingleTop = true
            }
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                NavHost(
                    navController = navController,
                    startDestination = ChatRoute
                ) {
                    composable<ChatRoute> {
                        ChatScreen(
                            viewModel = chatViewModel,
                            onNavigateToModels = { navigateTo(ModelsRoute()) },
                            onNavigateToModelsTab = { tab -> navigateTo(ModelsRoute(tab.name)) },
                            onNavigateToSettings = { navigateTo(SettingsRoute) }
                        )
                    }
                    composable<ModelsRoute> { backStackEntry ->
                        val route = backStackEntry.toRoute<ModelsRoute>()
                        val initialTab = route.initialTab?.let { name ->
                            runCatching { ModelsTab.valueOf(name) }.getOrNull()
                        }
                        val modelsViewModel: ModelsViewModel = viewModel(
                            factory = ModelsViewModel.Factory(context, container)
                        )
                        ModelsScreen(
                            viewModel = modelsViewModel,
                            initialTab = initialTab,
                            onOpenPlugins = { navigateTo(PluginsRoute) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<PluginsRoute> { backStackEntry ->
                        val modelsEntry = remember(backStackEntry) {
                            runCatching { navController.getBackStackEntry<ModelsRoute>() }.getOrNull()
                        }
                        val modelsViewModel: ModelsViewModel = if (modelsEntry != null) {
                            viewModel(
                                viewModelStoreOwner = modelsEntry,
                                factory = ModelsViewModel.Factory(context, container)
                            )
                        } else {
                            viewModel(factory = ModelsViewModel.Factory(context, container))
                        }
                        val modelsUiState by modelsViewModel.uiState.collectAsStateWithLifecycle()
                        PluginsScreen(
                            googlePluginEnabled = modelsUiState.googlePluginEnabled,
                            googleClientId = modelsUiState.googleClientId,
                            googleClientSecret = modelsUiState.googleClientSecret,
                            googleAccountEmail = modelsUiState.googleAccountEmail,
                            googleHasToken = modelsUiState.googleHasToken,
                            googleGmailEnabled = modelsUiState.googleGmailEnabled,
                            googleDriveEnabled = modelsUiState.googleDriveEnabled,
                            googleCalendarEnabled = modelsUiState.googleCalendarEnabled,
                            isGoogleAuthInProgress = modelsUiState.isGoogleAuthInProgress,
                            onToggleGooglePlugin = modelsViewModel::toggleGooglePlugin,
                            onUpdateGoogleCapabilities = modelsViewModel::updateGoogleCapabilities,
                            onConnectGoogleOAuth = modelsViewModel::connectGoogleOAuth,
                            onSaveGoogleManualToken = modelsViewModel::saveGoogleManualToken,
                            onDisconnectGoogle = modelsViewModel::disconnectGoogleAccount,
                            superPermissionsEnabled = modelsUiState.superPermissionsPluginEnabled,
                            searchFolders = modelsUiState.superPermSearchFolders,
                            onToggleSuperPermissions = modelsViewModel::toggleSuperPermissionsPlugin,
                            onAddSearchFolder = modelsViewModel::addSuperPermSearchFolder,
                            onRemoveSearchFolder = modelsViewModel::removeSuperPermSearchFolder,
                            isCubaDetected = modelsUiState.isCubaDetected,
                            cubaDetectedNumber = modelsUiState.cubaDetectedNumber,
                            cubaCarrierLabel = modelsUiState.cubaCarrierLabel,
                            etecsaPluginEnabled = modelsUiState.etecsaPluginEnabled,
                            etecsaMyNumber = modelsUiState.etecsaMyNumber,
                            etecsaTransferPin = modelsUiState.etecsaTransferPin,
                            etecsaSpecialNumbers = modelsUiState.etecsaSpecialNumbers,
                            etecsaUssdCodes = modelsUiState.etecsaUssdCodes,
                            onToggleEtecsaPlugin = modelsViewModel::toggleEtecsaPlugin,
                            onSaveEtecsaMyNumber = modelsViewModel::saveEtecsaMyNumber,
                            onSaveEtecsaTransferPin = modelsViewModel::saveEtecsaTransferPin,
                            onAddEtecsaSpecialNumber = modelsViewModel::addEtecsaSpecialNumber,
                            onRemoveEtecsaSpecialNumber = modelsViewModel::removeEtecsaSpecialNumber,
                            onSaveEtecsaUssdCode = modelsViewModel::saveEtecsaUssdCode,
                            onDeleteEtecsaUssdCode = modelsViewModel::deleteEtecsaUssdCode,
                            onRestoreDefaultEtecsaUssdCodes = modelsViewModel::restoreDefaultEtecsaUssdCodes,
                            onLaunchEtecsaUssd = modelsViewModel::launchEtecsaUssd,
                            onOpenEtecsaChat = modelsViewModel::openEtecsaChat,
                            onRefreshCubaDetection = modelsViewModel::refreshCubaDetection,
                            bancaPluginEnabled = modelsUiState.bancaPluginEnabled,
                            bancaSelectedBank = modelsUiState.bancaSelectedBank,
                            bancaPersonalCards = modelsUiState.bancaPersonalCards,
                            bancaTrustedCards = modelsUiState.bancaTrustedCards,
                            bancaUssdCodes = modelsUiState.bancaUssdCodes,
                            onToggleBancaPlugin = modelsViewModel::toggleBancaPlugin,
                            onSetBancaSelectedBank = modelsViewModel::setBancaSelectedBank,
                            onAddBancaPersonalCard = modelsViewModel::addBancaPersonalCard,
                            onRemoveBancaPersonalCard = modelsViewModel::removeBancaPersonalCard,
                            onAddBancaTrustedCard = modelsViewModel::addBancaTrustedCard,
                            onRemoveBancaTrustedCard = modelsViewModel::removeBancaTrustedCard,
                            onSaveBancaUssdCode = modelsViewModel::saveBancaUssdCode,
                            onDeleteBancaUssdCode = modelsViewModel::deleteBancaUssdCode,
                            onRestoreDefaultBancaUssdCodes = modelsViewModel::restoreDefaultBancaUssdCodes,
                            onLaunchBancaUssd = modelsViewModel::launchBancaUssd,
                            onCheckBancaCardBalance = modelsViewModel::checkBancaPersonalCardBalance,
                            onOpenBancaChat = modelsViewModel::openBancaChat,
                            snackbarMessage = modelsUiState.snackbarMessage,
                            onClearSnackbar = modelsViewModel::clearMessage,
                            onDismiss = { navController.popBackStack() }
                        )
                    }
                    composable<SettingsRoute> {
                        val settingsViewModel: SettingsViewModel = viewModel(
                            factory = SettingsViewModel.Factory(context, container)
                        )
                        SettingsScreen(
                            viewModel = settingsViewModel,
                            onOpenParametersOptimization = { navigateTo(ParametersOptimizationRoute) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable<ParametersOptimizationRoute> { backStackEntry ->
                        val settingsEntry = remember(backStackEntry) {
                            navController.getBackStackEntry<SettingsRoute>()
                        }
                        val settingsViewModel: SettingsViewModel = viewModel(
                            viewModelStoreOwner = settingsEntry,
                            factory = SettingsViewModel.Factory(context, container)
                        )
                        ParametersOptimizationScreen(
                            viewModel = settingsViewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
