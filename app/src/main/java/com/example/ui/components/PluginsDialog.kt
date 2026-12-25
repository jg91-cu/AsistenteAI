package com.example.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.prefs.BancaUssdEntry
import com.example.data.prefs.BankCardEntry
import com.example.data.prefs.EtecsaSpecialNumber
import com.example.data.prefs.EtecsaUssdEntry
import com.example.data.prefs.SearchFolderEntry
import com.example.engine.BancaRemotaPluginExecutor
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PluginsScreen(
    googlePluginEnabled: Boolean,
    googleClientId: String,
    googleClientSecret: String,
    googleAccountEmail: String,
    googleHasToken: Boolean,
    googleGmailEnabled: Boolean,
    googleDriveEnabled: Boolean,
    googleCalendarEnabled: Boolean,
    isGoogleAuthInProgress: Boolean,
    onToggleGooglePlugin: (Boolean) -> Unit,
    onUpdateGoogleCapabilities: (Boolean, Boolean, Boolean) -> Unit,
    onConnectGoogleOAuth: (String, String, Boolean, Boolean, Boolean) -> Unit,
    onSaveGoogleManualToken: (String, String, String) -> Unit,
    onDisconnectGoogle: () -> Unit,
    superPermissionsEnabled: Boolean,
    searchFolders: List<SearchFolderEntry>,
    onToggleSuperPermissions: (Boolean) -> Unit,
    onAddSearchFolder: (Uri) -> Unit,
    onRemoveSearchFolder: (String) -> Unit,
    isCubaDetected: Boolean,
    cubaDetectedNumber: String,
    cubaCarrierLabel: String,
    etecsaPluginEnabled: Boolean,
    etecsaMyNumber: String,
    etecsaTransferPin: String,
    etecsaSpecialNumbers: List<EtecsaSpecialNumber>,
    etecsaUssdCodes: List<EtecsaUssdEntry>,
    onToggleEtecsaPlugin: (Boolean) -> Unit,
    onSaveEtecsaMyNumber: (String) -> Unit,
    onSaveEtecsaTransferPin: (String) -> Unit,
    onAddEtecsaSpecialNumber: (String, String) -> Unit,
    onRemoveEtecsaSpecialNumber: (String) -> Unit,
    onSaveEtecsaUssdCode: (String?, String, String, String) -> Unit,
    onDeleteEtecsaUssdCode: (String) -> Unit,
    onRestoreDefaultEtecsaUssdCodes: () -> Unit,
    onLaunchEtecsaUssd: (String, String) -> Unit,
    onOpenEtecsaChat: () -> Unit,
    onRefreshCubaDetection: () -> Unit,
    bancaPluginEnabled: Boolean,
    bancaSelectedBank: String,
    bancaPersonalCards: List<BankCardEntry>,
    bancaTrustedCards: List<BankCardEntry>,
    bancaUssdCodes: List<BancaUssdEntry>,
    onToggleBancaPlugin: (Boolean) -> Unit,
    onSetBancaSelectedBank: (String) -> Unit,
    onAddBancaPersonalCard: (String, String, String) -> Unit,
    onRemoveBancaPersonalCard: (String) -> Unit,
    onAddBancaTrustedCard: (String, String, String) -> Unit,
    onRemoveBancaTrustedCard: (String) -> Unit,
    onSaveBancaUssdCode: (String?, String, String, String, String) -> Unit,
    onDeleteBancaUssdCode: (String) -> Unit,
    onRestoreDefaultBancaUssdCodes: () -> Unit,
    onLaunchBancaUssd: (String, String) -> Unit,
    onCheckBancaCardBalance: (BankCardEntry) -> Unit,
    onOpenBancaChat: () -> Unit,
    snackbarMessage: String? = null,
    onClearSnackbar: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val isEsUi = remember(strings.googlePluginTitle) {
        strings.googlePluginTitle == "Plugin de Google" ||
            java.util.Locale.getDefault().language.lowercase().startsWith("es")
    }
    var permRefreshTick by remember { mutableIntStateOf(0) }
    var showGoogleInfoDialog by remember { mutableStateOf(false) }
    var showEtecsaUssdEditor by remember { mutableStateOf(false) }
    var showBancaUssdEditor by remember { mutableStateOf(false) }

    LaunchedEffect(snackbarMessage) {
        if (!snackbarMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(snackbarMessage)
            onClearSnackbar()
        }
    }

    var draftClientId by remember(googleClientId) { mutableStateOf(googleClientId) }
    var draftClientSecret by remember(googleClientSecret) { mutableStateOf(googleClientSecret) }
    var showManualToken by remember { mutableStateOf(false) }
    var draftAccessToken by remember { mutableStateOf("") }

    var draftEtecsaMyNumber by remember(etecsaMyNumber, cubaDetectedNumber) {
        mutableStateOf(etecsaMyNumber.ifBlank { cubaDetectedNumber })
    }
    var draftSpecialAlias by remember { mutableStateOf("") }
    var draftSpecialPhone by remember { mutableStateOf("") }
    var draftTransferPin by remember(etecsaTransferPin) { mutableStateOf(etecsaTransferPin) }

    var draftPersonalCardAlias by remember { mutableStateOf("") }
    var draftPersonalCardNumber by remember { mutableStateOf("") }
    var draftPersonalCardBank by remember(bancaSelectedBank) { mutableStateOf(bancaSelectedBank) }
    var draftTrustedCardAlias by remember { mutableStateOf("") }
    var draftTrustedCardNumber by remember { mutableStateOf("") }
    var draftTrustedCardBank by remember(bancaSelectedBank) { mutableStateOf(bancaSelectedBank) }
    var draftBancaTransferDest by remember { mutableStateOf("") }
    var draftBancaTransferAmount by remember { mutableStateOf("") }

    val contactsGranted = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }
    val locationGranted = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    val cameraGranted = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }
    val callPhoneGranted = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
    }
    val smsGranted = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        permRefreshTick++
        onRefreshCubaDetection()
    }

    val multiPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        permRefreshTick++
        onRefreshCubaDetection()
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            onAddSearchFolder(uri)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .testTag("plugins_fullscreen_page"),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("plugins_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = if (isEsUi) "Volver" else "Back"
                        )
                    }
                },
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Extension,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = strings.pluginsTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = strings.pluginsSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 1. Google Workspace Plugin (Per-user credentials & sign-in)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (googlePluginEnabled) 1.5.dp else 1.dp,
                            color = if (googlePluginEnabled) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(16.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.googlePluginTitle,
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = if (googleHasToken) {
                                        String.format(
                                            strings.googleConnectedAs,
                                            googleAccountEmail.ifBlank { "Google" }
                                        )
                                    } else {
                                        strings.googleNotConnectedLabel
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (googleHasToken) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            IconButton(
                                onClick = { showGoogleInfoDialog = true },
                                modifier = Modifier.testTag("google_plugin_info_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = if (isEsUi) {
                                        "Cómo obtener los datos de Google"
                                    } else {
                                        "How to get Google credentials"
                                    },
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Switch(
                                checked = googlePluginEnabled,
                                onCheckedChange = onToggleGooglePlugin,
                                modifier = Modifier.testTag("google_plugin_switch")
                            )
                        }

                        Text(
                            text = strings.googlePluginSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        AnimatedVisibility(visible = googlePluginEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                GoogleCapabilityToggleRow(
                                    icon = Icons.Rounded.Mail,
                                    label = strings.googleGmailToggle,
                                    checked = googleGmailEnabled,
                                    onCheckedChange = {
                                        onUpdateGoogleCapabilities(it, googleDriveEnabled, googleCalendarEnabled)
                                    }
                                )
                                GoogleCapabilityToggleRow(
                                    icon = Icons.Rounded.CloudUpload,
                                    label = strings.googleDriveToggle,
                                    checked = googleDriveEnabled,
                                    onCheckedChange = {
                                        onUpdateGoogleCapabilities(googleGmailEnabled, it, googleCalendarEnabled)
                                    }
                                )
                                GoogleCapabilityToggleRow(
                                    icon = Icons.Rounded.CalendarMonth,
                                    label = strings.googleCalendarToggle,
                                    checked = googleCalendarEnabled,
                                    onCheckedChange = {
                                        onUpdateGoogleCapabilities(googleGmailEnabled, googleDriveEnabled, it)
                                    }
                                )

                                OutlinedTextField(
                                    value = draftClientId,
                                    onValueChange = { draftClientId = it },
                                    label = { Text(strings.googleClientIdLabel) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("google_client_id_input")
                                )

                                OutlinedTextField(
                                    value = draftClientSecret,
                                    onValueChange = { draftClientSecret = it },
                                    label = { Text(strings.googleClientSecretLabel) },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("google_client_secret_input")
                                )

                                Text(
                                    text = strings.googleSetupHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            onConnectGoogleOAuth(
                                                draftClientId,
                                                draftClientSecret,
                                                googleGmailEnabled,
                                                googleDriveEnabled,
                                                googleCalendarEnabled
                                            )
                                        },
                                        enabled = !isGoogleAuthInProgress && draftClientId.isNotBlank(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("google_connect_oauth_btn")
                                    ) {
                                        if (isGoogleAuthInProgress) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.size(8.dp))
                                            Text(strings.googleConnectingLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        } else {
                                            Text(strings.googleConnectBtn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    if (googleHasToken) {
                                        OutlinedButton(
                                            onClick = onDisconnectGoogle,
                                            modifier = Modifier.testTag("google_disconnect_btn")
                                        ) {
                                            Text(strings.googleDisconnectBtn)
                                        }
                                    }
                                }

                                TextButton(
                                    onClick = { showManualToken = !showManualToken },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(strings.googleManualTokenToggle, style = MaterialTheme.typography.labelSmall)
                                }

                                AnimatedVisibility(visible = showManualToken) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = draftAccessToken,
                                            onValueChange = { draftAccessToken = it },
                                            label = { Text(strings.googleAccessTokenLabel) },
                                            singleLine = true,
                                            visualTransformation = PasswordVisualTransformation(),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("google_manual_token_input")
                                        )
                                        FilledTonalButton(
                                            onClick = {
                                                onSaveGoogleManualToken(draftClientId, draftClientSecret, draftAccessToken)
                                                draftAccessToken = ""
                                            },
                                            enabled = !isGoogleAuthInProgress && draftAccessToken.isNotBlank(),
                                            modifier = Modifier.testTag("google_verify_token_btn")
                                        ) {
                                            Text(strings.googleVerifyTokenBtn)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Super Permissions Plugin
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (superPermissionsEnabled) 1.5.dp else 1.dp,
                            color = if (superPermissionsEnabled) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(16.dp)
                        )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AdminPanelSettings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.superPermissionsPluginTitle,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            Switch(
                                checked = superPermissionsEnabled,
                                onCheckedChange = onToggleSuperPermissions,
                                modifier = Modifier.testTag("super_permissions_switch")
                            )
                        }

                        Text(
                            text = strings.superPermissionsPluginSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                        PluginPermissionRow(
                            icon = Icons.Rounded.Contacts,
                            label = strings.pluginContactsLabel,
                            granted = contactsGranted,
                            grantedText = strings.pluginGrantedBadge,
                            grantBtnText = strings.pluginGrantBtn,
                            testTag = "grant_contacts_perm_btn",
                            onRequest = { permissionLauncher.launch(Manifest.permission.READ_CONTACTS) }
                        )

                        PluginPermissionRow(
                            icon = Icons.Rounded.LocationOn,
                            label = strings.pluginLocationLabel,
                            granted = locationGranted,
                            grantedText = strings.pluginGrantedBadge,
                            grantBtnText = strings.pluginGrantBtn,
                            testTag = "grant_location_perm_btn",
                            onRequest = { permissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
                        )

                        PluginPermissionRow(
                            icon = Icons.Rounded.FlashlightOn,
                            label = strings.pluginFlashlightLabel,
                            granted = cameraGranted,
                            grantedText = strings.pluginGrantedBadge,
                            grantBtnText = strings.pluginGrantBtn,
                            testTag = "grant_camera_perm_btn",
                            onRequest = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = strings.pluginFilesFolderLabel,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            if (searchFolders.isEmpty()) {
                                Text(
                                    text = strings.pluginFolderNotSelected,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                searchFolders.forEachIndexed { idx, folder ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.FolderOpen,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = folder.label,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = { onRemoveSearchFolder(folder.uri) },
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("remove_plugin_folder_btn_$idx")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = strings.pluginRemoveFolderCd,
                                                    tint = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = { folderPickerLauncher.launch(null) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("select_plugin_folder_btn")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(strings.pluginSelectFolderBtn)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = strings.pluginComplianceNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                // 3. Servicios ETECSA Plugin (visible ONLY when a Cuban number/SIM is detected)
                if (isCubaDetected) {
                    val isEs = java.util.Locale.getDefault().language.lowercase().startsWith("es") ||
                        strings.etecsaPluginTitle == "Servicios ETECSA"
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (etecsaPluginEnabled) 1.5.dp else 1.dp,
                                color = if (etecsaPluginEnabled) {
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(16.dp)
                            )
                            .testTag("etecsa_plugin_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CellTower,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(26.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.etecsaPluginTitle,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    val detectedDisplay = cubaDetectedNumber.ifBlank {
                                        cubaCarrierLabel.ifBlank { "Cuba (+53)" }
                                    }
                                    Text(
                                        text = String.format(strings.etecsaDetectedBadge, detectedDisplay),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Switch(
                                    checked = etecsaPluginEnabled,
                                    onCheckedChange = onToggleEtecsaPlugin,
                                    modifier = Modifier.testTag("etecsa_plugin_switch")
                                )
                            }

                            Text(
                                text = strings.etecsaPluginSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            AnimatedVisibility(visible = etecsaPluginEnabled) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                    FilledTonalButton(
                                        onClick = {
                                            onDismiss()
                                            onOpenEtecsaChat()
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("etecsa_open_chat_btn")
                                    ) {
                                        Icon(
                                            Icons.Rounded.CellTower,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.size(8.dp))
                                        Text(strings.etecsaOpenChatBtn)
                                    }

                                    PluginPermissionRow(
                                        icon = Icons.Rounded.Phone,
                                        label = strings.etecsaCallPermissionLabel,
                                        granted = callPhoneGranted,
                                        grantedText = strings.pluginGrantedBadge,
                                        grantBtnText = strings.pluginGrantBtn,
                                        testTag = "grant_call_phone_perm_btn",
                                        onRequest = { permissionLauncher.launch(Manifest.permission.CALL_PHONE) }
                                    )

                                    // My Number section
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = draftEtecsaMyNumber,
                                            onValueChange = { draftEtecsaMyNumber = it },
                                            label = { Text(strings.etecsaMyNumberLabel) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("etecsa_my_number_input")
                                        )
                                        FilledTonalButton(
                                            onClick = { onSaveEtecsaMyNumber(draftEtecsaMyNumber) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            modifier = Modifier.testTag("etecsa_save_my_number_btn")
                                        ) {
                                            Text(strings.etecsaSaveNumberBtn)
                                        }
                                    }

                                    // ETECSA USSD Codes -> Single "Editar USSD" button
                                    FilledTonalButton(
                                        onClick = { showEtecsaUssdEditor = true },
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("etecsa_edit_ussd_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Dialpad,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.size(8.dp))
                                        Text(
                                            text = if (isEs) "Editar USSD" else "Edit USSD",
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = etecsaUssdCodes.size.toString(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    // Clave de Transferir saldo (saved PIN used automatically when transferring via chat)
                                    Text(
                                        text = if (isEs) "Clave de Transferir saldo" else "Transfer Balance PIN",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = if (isEs) {
                                            "Se guarda en tu dispositivo y se usa automáticamente al pedir transferir saldo en el chat."
                                        } else {
                                            "Saved on your device and used automatically when you ask to transfer balance in chat."
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = draftTransferPin,
                                            onValueChange = { draftTransferPin = it.filter { c -> c.isDigit() }.take(4) },
                                            label = { Text(strings.etecsaTransferPinHint) },
                                            singleLine = true,
                                            visualTransformation = PasswordVisualTransformation(),
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("etecsa_transfer_pin_input")
                                        )
                                        FilledTonalButton(
                                            onClick = { onSaveEtecsaTransferPin(draftTransferPin) },
                                            enabled = draftTransferPin.isEmpty() || draftTransferPin.length == 4,
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("etecsa_save_transfer_pin_btn")
                                        ) {
                                            Text(strings.etecsaSaveNumberBtn)
                                        }
                                    }
                                    if (etecsaTransferPin.length == 4) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.secondary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = if (isEs) "Clave guardada (4 dígitos)" else "PIN saved (4 digits)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                    // Special Numbers with Aliases
                                    Text(
                                        text = strings.etecsaSpecialNumbersTitle,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = strings.etecsaSpecialNumbersHint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = draftSpecialAlias,
                                            onValueChange = { draftSpecialAlias = it },
                                            label = { Text(strings.etecsaAliasInputLabel) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("etecsa_special_alias_input")
                                        )
                                        OutlinedTextField(
                                            value = draftSpecialPhone,
                                            onValueChange = { draftSpecialPhone = it },
                                            label = { Text(strings.etecsaPhoneInputLabel) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                            modifier = Modifier
                                                .weight(1.1f)
                                                .testTag("etecsa_special_number_input")
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            onAddEtecsaSpecialNumber(draftSpecialAlias, draftSpecialPhone)
                                            draftSpecialAlias = ""
                                            draftSpecialPhone = ""
                                        },
                                        enabled = draftSpecialAlias.isNotBlank() && draftSpecialPhone.isNotBlank(),
                                        modifier = Modifier.testTag("etecsa_add_special_btn")
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text(strings.etecsaAddSpecialBtn)
                                    }

                                    if (etecsaSpecialNumbers.isEmpty()) {
                                        Text(
                                            text = strings.etecsaNoSpecialNumbers,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            etecsaSpecialNumbers.forEach { entry ->
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = entry.alias,
                                                                style = MaterialTheme.typography.labelLarge
                                                            )
                                                            Text(
                                                                text = entry.phoneNumber,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                onLaunchEtecsaUssd(entry.phoneNumber, entry.alias)
                                                            },
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.Phone,
                                                                contentDescription = entry.alias,
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.secondary
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { onRemoveEtecsaSpecialNumber(entry.id) },
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.DeleteOutline,
                                                                contentDescription = "Delete",
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.error
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 4. Banca Remota Plugin (visible ONLY when a Cuban number/SIM is detected)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (bancaPluginEnabled) 1.5.dp else 1.dp,
                                color = if (bancaPluginEnabled) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(16.dp)
                            )
                            .testTag("banca_plugin_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AccountBalance,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = strings.bancaPluginTitle,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    val detectedDisplay = cubaDetectedNumber.ifBlank {
                                        cubaCarrierLabel.ifBlank { "Cuba (+53)" }
                                    }
                                    Text(
                                        text = String.format(strings.etecsaDetectedBadge, detectedDisplay),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                Switch(
                                    checked = bancaPluginEnabled,
                                    onCheckedChange = onToggleBancaPlugin,
                                    modifier = Modifier.testTag("banca_plugin_switch")
                                )
                            }

                            Text(
                                text = strings.bancaPluginSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            AnimatedVisibility(visible = bancaPluginEnabled) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                    FilledTonalButton(
                                        onClick = {
                                            onDismiss()
                                            onOpenBancaChat()
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("banca_open_chat_btn")
                                    ) {
                                        Icon(
                                            Icons.Rounded.AccountBalance,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.size(8.dp))
                                        Text(strings.bancaOpenChatBtn)
                                    }

                                    PluginPermissionRow(
                                        icon = Icons.Rounded.Mail,
                                        label = strings.bancaSmsPermissionLabel,
                                        granted = smsGranted,
                                        grantedText = strings.pluginGrantedBadge,
                                        grantBtnText = strings.pluginGrantBtn,
                                        testTag = "grant_banca_sms_perm_btn",
                                        onRequest = {
                                            multiPermissionLauncher.launch(
                                                arrayOf(
                                                    Manifest.permission.RECEIVE_SMS,
                                                    Manifest.permission.READ_SMS
                                                )
                                            )
                                        }
                                    )

                                    PluginPermissionRow(
                                        icon = Icons.Rounded.Phone,
                                        label = strings.bancaCallPermissionLabel,
                                        granted = callPhoneGranted,
                                        grantedText = strings.pluginGrantedBadge,
                                        grantBtnText = strings.pluginGrantBtn,
                                        testTag = "grant_banca_call_perm_btn",
                                        onRequest = { permissionLauncher.launch(Manifest.permission.CALL_PHONE) }
                                    )

                                    // Default Bank Selector
                                    Text(
                                        text = strings.bancaDefaultBankLabel,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        listOf("BANMET", "BPA", "BANDEC").forEach { bank ->
                                            FilterChip(
                                                selected = bancaSelectedBank == bank,
                                                onClick = { onSetBancaSelectedBank(bank) },
                                                label = { Text(bank) }
                                            )
                                        }
                                    }

                                    // Bank USSD Codes -> Single "Editar USSD Bancarios" button
                                    FilledTonalButton(
                                        onClick = { showBancaUssdEditor = true },
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("banca_edit_ussd_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Dialpad,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.size(8.dp))
                                        Text(
                                            text = if (isEs) "Editar USSD Bancarios" else "Edit Bank USSD",
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(
                                                text = bancaUssdCodes.size.toString(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                    // Personal Cards (Check Balance *444*46#)
                                    Text(
                                        text = strings.bancaPersonalCardsTitle,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = draftPersonalCardAlias,
                                            onValueChange = { draftPersonalCardAlias = it },
                                            label = { Text(strings.bancaCardAliasHint) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("banca_personal_alias_input")
                                        )
                                        OutlinedTextField(
                                            value = draftPersonalCardNumber,
                                            onValueChange = { draftPersonalCardNumber = it.filter { c -> c.isDigit() }.take(16) },
                                            label = { Text(strings.bancaCardNumberHint) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier
                                                .weight(1.2f)
                                                .testTag("banca_personal_number_input")
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        listOf("BANMET", "BPA", "BANDEC").forEach { bank ->
                                            FilterChip(
                                                selected = draftPersonalCardBank == bank,
                                                onClick = { draftPersonalCardBank = bank },
                                                label = { Text(bank, style = MaterialTheme.typography.labelSmall) }
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = {
                                                onAddBancaPersonalCard(
                                                    draftPersonalCardAlias,
                                                    draftPersonalCardNumber,
                                                    draftPersonalCardBank
                                                )
                                                draftPersonalCardAlias = ""
                                                draftPersonalCardNumber = ""
                                            },
                                            enabled = draftPersonalCardAlias.isNotBlank() && draftPersonalCardNumber.length >= 4,
                                            modifier = Modifier.testTag("banca_add_personal_card_btn")
                                        ) {
                                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.size(4.dp))
                                            Text(strings.bancaAddCardBtn)
                                        }
                                    }

                                    if (bancaPersonalCards.isEmpty()) {
                                        Text(
                                            text = strings.bancaNoPersonalCards,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            bancaPersonalCards.forEach { card ->
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Rounded.CreditCard,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = "${card.alias} (${card.bank})",
                                                                style = MaterialTheme.typography.labelLarge
                                                            )
                                                            Text(
                                                                text = BancaRemotaPluginExecutor.maskCardNumber(card.cardNumber),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                onCheckBancaCardBalance(card)
                                                            },
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.Dialpad,
                                                                contentDescription = strings.bancaCheckMoneyDesc,
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.secondary
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { onRemoveBancaPersonalCard(card.id) },
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.DeleteOutline,
                                                                contentDescription = "Delete",
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.error
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                    // Trusted Cards with Aliases (Transfer *444*45#)
                                    Text(
                                        text = strings.bancaTrustedCardsTitle,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Text(
                                        text = strings.bancaTrustedCardsHint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = draftTrustedCardAlias,
                                            onValueChange = { draftTrustedCardAlias = it },
                                            label = { Text(strings.bancaCardAliasHint) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("banca_trusted_alias_input")
                                        )
                                        OutlinedTextField(
                                            value = draftTrustedCardNumber,
                                            onValueChange = { draftTrustedCardNumber = it.filter { c -> c.isDigit() }.take(16) },
                                            label = { Text(strings.bancaCardNumberHint) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier
                                                .weight(1.2f)
                                                .testTag("banca_trusted_number_input")
                                        )
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        listOf("BANMET", "BPA", "BANDEC").forEach { bank ->
                                            FilterChip(
                                                selected = draftTrustedCardBank == bank,
                                                onClick = { draftTrustedCardBank = bank },
                                                label = { Text(bank, style = MaterialTheme.typography.labelSmall) }
                                            )
                                        }
                                        FilledTonalButton(
                                            onClick = {
                                                onAddBancaTrustedCard(
                                                    draftTrustedCardAlias,
                                                    draftTrustedCardNumber,
                                                    draftTrustedCardBank
                                                )
                                                draftTrustedCardAlias = ""
                                                draftTrustedCardNumber = ""
                                            },
                                            enabled = draftTrustedCardAlias.isNotBlank() && draftTrustedCardNumber.length >= 4,
                                            modifier = Modifier.testTag("banca_add_trusted_card_btn")
                                        ) {
                                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.size(4.dp))
                                            Text(strings.bancaAddCardBtn)
                                        }
                                    }

                                    // Quick Card Transfer USSD Builder
                                    Text(
                                        text = strings.bancaTransferSectionLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = draftBancaTransferDest,
                                            onValueChange = { draftBancaTransferDest = it },
                                            label = { Text(strings.bancaTransferDestHint) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .weight(1.2f)
                                                .testTag("banca_transfer_dest_input")
                                        )
                                        OutlinedTextField(
                                            value = draftBancaTransferAmount,
                                            onValueChange = { draftBancaTransferAmount = it.filter { c -> c.isDigit() } },
                                            label = { Text(strings.bancaTransferAmountHint) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier
                                                .weight(0.8f)
                                                .testTag("banca_transfer_amount_input")
                                        )
                                    }
                                    val destClean = draftBancaTransferDest.trim()
                                    val resolvedCard = (bancaTrustedCards + bancaPersonalCards).firstOrNull {
                                        it.alias.equals(destClean, ignoreCase = true)
                                    }
                                    val cardDigits = (resolvedCard?.cardNumber ?: destClean).filter { it.isDigit() }
                                    val transferUssd = when {
                                        cardDigits.length >= 16 && draftBancaTransferAmount.isNotBlank() ->
                                            "*444*45*${cardDigits.take(16)}*$draftBancaTransferAmount#"
                                        cardDigits.length >= 16 ->
                                            "*444*45*${cardDigits.take(16)}#"
                                        else -> "*444*45#"
                                    }
                                    Button(
                                        onClick = { onLaunchBancaUssd(transferUssd, strings.bancaTransferSectionLabel) },
                                        modifier = Modifier.testTag("banca_transfer_ussd_btn")
                                    ) {
                                        Icon(Icons.Rounded.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text(transferUssd, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }

                                    if (bancaTrustedCards.isEmpty()) {
                                        Text(
                                            text = strings.bancaNoTrustedCards,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            bancaTrustedCards.forEach { card ->
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Icon(
                                                            Icons.Rounded.CreditCard,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.secondary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = "${card.alias} (${card.bank})",
                                                                style = MaterialTheme.typography.labelLarge
                                                            )
                                                            Text(
                                                                text = BancaRemotaPluginExecutor.maskCardNumber(card.cardNumber),
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { draftBancaTransferDest = card.alias },
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.Send,
                                                                contentDescription = strings.bancaTransferSectionLabel,
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.primary
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { onRemoveBancaTrustedCard(card.id) },
                                                            modifier = Modifier.size(48.dp)
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.DeleteOutline,
                                                                contentDescription = "Delete",
                                                                modifier = Modifier.size(18.dp),
                                                                tint = MaterialTheme.colorScheme.error
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGoogleInfoDialog) {
        GooglePluginInfoDialog(
            onDismiss = { showGoogleInfoDialog = false }
        )
    }

    if (showEtecsaUssdEditor) {
        EtecsaUssdEditorDialog(
            ussdCodes = etecsaUssdCodes,
            isEs = isEsUi,
            onExecuteUssd = onLaunchEtecsaUssd,
            onSaveUssd = onSaveEtecsaUssdCode,
            onDeleteUssd = onDeleteEtecsaUssdCode,
            onRestoreDefaults = onRestoreDefaultEtecsaUssdCodes,
            onDismiss = { showEtecsaUssdEditor = false }
        )
    }

    if (showBancaUssdEditor) {
        BancaUssdEditorDialog(
            ussdCodes = bancaUssdCodes,
            isEs = isEsUi,
            onExecuteUssd = onLaunchBancaUssd,
            onSaveUssd = onSaveBancaUssdCode,
            onDeleteUssd = onDeleteBancaUssdCode,
            onRestoreDefaults = onRestoreDefaultBancaUssdCodes,
            onDismiss = { showBancaUssdEditor = false }
        )
    }
}

@Composable
private fun GoogleCapabilityToggleRow(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun PluginPermissionRow(
    icon: ImageVector,
    label: String,
    granted: Boolean,
    grantedText: String,
    grantBtnText: String,
    testTag: String,
    onRequest: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (granted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        if (granted) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.secondaryContainer
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = grantedText,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = grantedText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        } else {
            FilledTonalButton(
                onClick = onRequest,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.testTag(testTag)
            ) {
                Text(grantBtnText, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
