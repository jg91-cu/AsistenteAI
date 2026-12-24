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

import com.example.ui.models.ModelsTab
import androidx.navigation.toRoute

@Serializable object ChatRoute
@Serializable data class ModelsRoute(val initialTab: String? = null)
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
                            onBack = { navController.popBackStack() }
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
