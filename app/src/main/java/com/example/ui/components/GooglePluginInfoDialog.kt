package com.example.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Token
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.i18n.LocalAppStrings
import java.util.Locale

private data class GoogleGuideLink(
    val title: String,
    val subtitle: String,
    val url: String,
    val icon: ImageVector,
    val testTag: String
)

@Composable
fun GooglePluginInfoDialog(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val isEs = remember(strings.googlePluginTitle) {
        strings.googlePluginTitle == "Plugin de Google" ||
            Locale.getDefault().language.lowercase().startsWith("es")
    }

    val openLink: (String) -> Unit = { url ->
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            val msg = if (isEs) {
                "No se pudo abrir el enlace en el navegador."
            } else {
                "Could not open the link in the browser."
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val links = remember(isEs) {
        if (isEs) {
            listOf(
                GoogleGuideLink(
                    title = "1. Crear proyecto en Google Cloud",
                    subtitle = "console.cloud.google.com/projectcreate",
                    url = "https://console.cloud.google.com/projectcreate",
                    icon = Icons.Rounded.CloudQueue,
                    testTag = "google_info_link_project"
                ),
                GoogleGuideLink(
                    title = "2. Habilitar Gmail API",
                    subtitle = "Activar lectura, borradores y envío",
                    url = "https://console.cloud.google.com/apis/library/gmail.googleapis.com",
                    icon = Icons.Rounded.Mail,
                    testTag = "google_info_link_gmail_api"
                ),
                GoogleGuideLink(
                    title = "2. Habilitar Google Drive API",
                    subtitle = "Activar guardar y listar archivos",
                    url = "https://console.cloud.google.com/apis/library/drive.googleapis.com",
                    icon = Icons.Rounded.CloudUpload,
                    testTag = "google_info_link_drive_api"
                ),
                GoogleGuideLink(
                    title = "2. Habilitar Google Calendar API",
                    subtitle = "Activar consulta de eventos",
                    url = "https://console.cloud.google.com/apis/library/calendar-json.googleapis.com",
                    icon = Icons.Rounded.CalendarMonth,
                    testTag = "google_info_link_calendar_api"
                ),
                GoogleGuideLink(
                    title = "3. Pantalla de consentimiento OAuth",
                    subtitle = "Configurar como Externo y añadir tu correo de prueba",
                    url = "https://console.cloud.google.com/apis/credentials/consent",
                    icon = Icons.Rounded.AdminPanelSettings,
                    testTag = "google_info_link_consent"
                ),
                GoogleGuideLink(
                    title = "4. Credenciales (Client ID y Secret)",
                    subtitle = "Crear ID de cliente OAuth → App de escritorio",
                    url = "https://console.cloud.google.com/apis/credentials",
                    icon = Icons.Rounded.Key,
                    testTag = "google_info_link_credentials"
                ),
                GoogleGuideLink(
                    title = "Opcional: OAuth 2.0 Playground",
                    subtitle = "Obtener un token de acceso manual temporal",
                    url = "https://developers.google.com/oauthplayground/",
                    icon = Icons.Rounded.Token,
                    testTag = "google_info_link_playground"
                )
            )
        } else {
            listOf(
                GoogleGuideLink(
                    title = "1. Create Google Cloud Project",
                    subtitle = "console.cloud.google.com/projectcreate",
                    url = "https://console.cloud.google.com/projectcreate",
                    icon = Icons.Rounded.CloudQueue,
                    testTag = "google_info_link_project"
                ),
                GoogleGuideLink(
                    title = "2. Enable Gmail API",
                    subtitle = "Enable read, draft & send access",
                    url = "https://console.cloud.google.com/apis/library/gmail.googleapis.com",
                    icon = Icons.Rounded.Mail,
                    testTag = "google_info_link_gmail_api"
                ),
                GoogleGuideLink(
                    title = "2. Enable Google Drive API",
                    subtitle = "Enable saving & listing files",
                    url = "https://console.cloud.google.com/apis/library/drive.googleapis.com",
                    icon = Icons.Rounded.CloudUpload,
                    testTag = "google_info_link_drive_api"
                ),
                GoogleGuideLink(
                    title = "2. Enable Google Calendar API",
                    subtitle = "Enable reading upcoming events",
                    url = "https://console.cloud.google.com/apis/library/calendar-json.googleapis.com",
                    icon = Icons.Rounded.CalendarMonth,
                    testTag = "google_info_link_calendar_api"
                ),
                GoogleGuideLink(
                    title = "3. OAuth Consent Screen",
                    subtitle = "Choose External and add your Gmail as test user",
                    url = "https://console.cloud.google.com/apis/credentials/consent",
                    icon = Icons.Rounded.AdminPanelSettings,
                    testTag = "google_info_link_consent"
                ),
                GoogleGuideLink(
                    title = "4. Credentials (Client ID & Secret)",
                    subtitle = "Create OAuth client ID → Desktop app",
                    url = "https://console.cloud.google.com/apis/credentials",
                    icon = Icons.Rounded.Key,
                    testTag = "google_info_link_credentials"
                ),
                GoogleGuideLink(
                    title = "Optional: OAuth 2.0 Playground",
                    subtitle = "Generate a temporary manual access token",
                    url = "https://developers.google.com/oauthplayground/",
                    icon = Icons.Rounded.Token,
                    testTag = "google_info_link_playground"
                )
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("google_plugin_info_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (isEs) "Cómo configurar Google" else "How to set up Google",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isEs) {
                        "Para conectar Gmail, Drive y Calendar necesitas crear tus propias credenciales OAuth en Google Cloud. El proceso es gratuito y solo se hace una vez:"
                    } else {
                        "To connect Gmail, Drive, and Calendar you need to create your own OAuth credentials in Google Cloud. It is free and only takes a few minutes once:"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isEs) {
                            "Importante: En el paso 4 elige tipo de aplicación «App de escritorio» (Desktop app). Esta app recibe el inicio de sesión en 127.0.0.1 con PKCE. Copia el Client ID (y el Client Secret si Google lo muestra) y pégalos en el plugin."
                        } else {
                            "Important: In step 4 pick application type “Desktop app”. This app handles OAuth loopback redirect via 127.0.0.1 with PKCE. Copy the Client ID (and Client Secret if shown) and paste them into the plugin."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Text(
                    text = if (isEs) "Enlaces directos" else "Direct links",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    links.forEach { link ->
                        GoogleGuideLinkRow(
                            link = link,
                            openLinkCd = if (isEs) "Abrir ${link.title}" else "Open ${link.title}",
                            onClick = { openLink(link.url) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("google_plugin_info_close_btn")
            ) {
                Text(strings.workflowCloseBtn)
            }
        }
    )
}

@Composable
private fun GoogleGuideLinkRow(
    link: GoogleGuideLink,
    openLinkCd: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(link.testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = link.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = link.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = link.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = openLinkCd,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
