package com.example.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import com.example.data.prefs.AppSettings
import com.example.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

class GoogleWorkspacePluginExecutor(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val settingsStore: SettingsStore
) {
    private val jsonParser = Json { ignoreUnknownKeys = true }

    companion object {
        private val GOOGLE_TOOL_TAG_REGEX = Regex("""\[{1,2}\s*GTOOL\s*:\s*([A-Za-z_]+)(?:\s*\|\s*([^\]]*))?\s*]{1,2}""", RegexOption.IGNORE_CASE)
        private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        private const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v2/userinfo"
    }

    fun isServiceRequest(rawPrompt: String, settings: AppSettings): Boolean {
        if (!settings.agentEnabled || !settings.googlePluginEnabled) return false
        val norm = normalize(rawPrompt)
        if (norm.isBlank()) return false
        val gmailReq = settings.googleGmailEnabled && (
            norm.contains("gmail") ||
                Regex("""\b(correo|correos|email|emails|mail)\b""").containsMatchIn(norm)
            )
        val driveReq = settings.googleDriveEnabled && (
            norm.contains("google drive") ||
                Regex("""\bdrive\b""").containsMatchIn(norm) ||
                norm.contains("guardar en la nube") || norm.contains("subir a la nube") ||
                norm.contains("save to cloud")
            )
        val calReq = settings.googleCalendarEnabled && (
            norm.contains("google calendar") ||
                Regex("""\b(calendario|calendar|agenda)\b""").containsMatchIn(norm) ||
                ((norm.contains("evento") || norm.contains("eventos") || norm.contains("events")) &&
                    (norm.contains("hoy") || norm.contains("manana") || norm.contains("semana") ||
                        norm.contains("proxim") || norm.contains("tengo") || norm.contains("calendar") || norm.contains("calendario")))
            )
        return gmailReq || driveReq || calReq
    }

    fun buildPromptCapabilitiesBlock(settings: AppSettings): String {
        if (!settings.agentEnabled || !settings.googlePluginEnabled) return ""
        val lines = mutableListOf<String>()
        if (settings.googleGmailEnabled) {
            lines.add("- Read recent/matching Gmail emails: [[GTOOL:GMAIL_READ|optional search query]]")
            lines.add("- Create Gmail draft: [[GTOOL:GMAIL_DRAFT|to_email|subject|body]]")
            lines.add("- Send Gmail email: [[GTOOL:GMAIL_SEND|to_email|subject|body]]")
        }
        if (settings.googleDriveEnabled) {
            lines.add("- Save a note/text file to Google Drive: [[GTOOL:DRIVE_SAVE|filename.txt|text content]]")
            lines.add("- List recent Google Drive files: [[GTOOL:DRIVE_LIST|optional query]]")
        }
        if (settings.googleCalendarEnabled) {
            lines.add("- Read upcoming Google Calendar events: [[GTOOL:CALENDAR_READ|days_ahead]]")
        }
        if (lines.isEmpty()) return ""
        return """
[ACTIVE PLUGIN: GOOGLE WORKSPACE (PER-USER ACCOUNT)]
Connected Google account: ${settings.googleAccountEmail.ifBlank { "Not signed in yet" }}
You can perform real actions on the user's Google account by emitting ONE tool tag:
${lines.joinToString("\n")}
Keep surrounding text concise; the app executes the tool tag and appends the real result.
""".trim()
    }

    suspend fun startInteractiveOAuthSignIn(
        clientId: String,
        clientSecret: String,
        includeGmail: Boolean,
        includeDrive: Boolean,
        includeCalendar: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanClientId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        if (cleanClientId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter your Google OAuth Client ID first"))
        }

        val scopes = buildList {
            add("https://www.googleapis.com/auth/userinfo.email")
            if (includeGmail) {
                add("https://www.googleapis.com/auth/gmail.readonly")
                add("https://www.googleapis.com/auth/gmail.compose")
                add("https://www.googleapis.com/auth/gmail.send")
            }
            if (includeDrive) {
                add("https://www.googleapis.com/auth/drive.file")
            }
            if (includeCalendar) {
                add("https://www.googleapis.com/auth/calendar.readonly")
            }
        }

        val codeVerifier = generateCodeVerifier()
        val codeChallenge = generateCodeChallenge(codeVerifier)
        val state = UUID.randomUUID().toString()

        var serverSocket: ServerSocket? = null
        try {
            serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 180_000
            }
            val port = serverSocket.localPort
            val redirectUri = "http://127.0.0.1:$port/oauth2redirect"

            val authUrl = buildString {
                append(AUTH_ENDPOINT)
                append("?client_id=").append(urlEnc(cleanClientId))
                append("&redirect_uri=").append(urlEnc(redirectUri))
                append("&response_type=code")
                append("&scope=").append(urlEnc(scopes.joinToString(" ")))
                append("&code_challenge=").append(urlEnc(codeChallenge))
                append("&code_challenge_method=S256")
                append("&access_type=offline")
                append("&prompt=").append(urlEnc("consent select_account"))
                append("&state=").append(urlEnc(state))
            }

            withContext(Dispatchers.Main) {
                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(browserIntent)
            }

            // Wait for the browser to redirect to 127.0.0.1 with ?code=...
            var authCode: String? = null
            var oauthError: String? = null
            var attempts = 0
            while (authCode == null && oauthError == null && attempts < 5) {
                attempts++
                val client = serverSocket.accept()
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val requestLine = reader.readLine().orEmpty()
                    // Drain headers
                    while (true) {
                        val h = reader.readLine()
                        if (h.isNullOrEmpty()) break
                    }
                    val pathPart = requestLine.split(" ").getOrNull(1).orEmpty()
                    if (pathPart.contains("favicon.ico")) {
                        val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        sock.getOutputStream().write(notFound.toByteArray())
                        sock.getOutputStream().flush()
                    } else {
                        val queryStr = pathPart.substringAfter('?', "")
                        val params = parseQueryParams(queryStr)
                        val returnedState = params["state"]
                        if (returnedState != null && returnedState != state) {
                            oauthError = "OAuth state mismatch"
                        } else if (!params["error"].isNullOrBlank()) {
                            oauthError = params["error"]
                        } else if (!params["code"].isNullOrBlank()) {
                            authCode = params["code"]
                        }
                        val html = if (authCode != null) {
                            "<html><body style='font-family:sans-serif;text-align:center;padding:40px;'>" +
                                "<h2>Google conectado</h2><p>Ya puedes volver a AsistenteAI.</p></body></html>"
                        } else {
                            "<html><body style='font-family:sans-serif;text-align:center;padding:40px;'>" +
                                "<h2>Autenticación cancelada</h2><p>${oauthError ?: "No se recibió código"}</p></body></html>"
                        }
                        val bodyBytes = html.toByteArray(StandardCharsets.UTF_8)
                        val responseHeader = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/html; charset=UTF-8\r\n" +
                            "Content-Length: ${bodyBytes.size}\r\nConnection: close\r\n\r\n"
                        sock.getOutputStream().write(responseHeader.toByteArray())
                        sock.getOutputStream().write(bodyBytes)
                        sock.getOutputStream().flush()
                    }
                }
            }

            if (oauthError != null) {
                return@withContext Result.failure(IllegalStateException("Google OAuth error: $oauthError"))
            }
            val code = authCode ?: return@withContext Result.failure(IllegalStateException("No authorization code received"))

            val tokenResult = exchangeCodeForTokens(
                clientId = cleanClientId,
                clientSecret = cleanSecret,
                code = code,
                redirectUri = redirectUri,
                codeVerifier = codeVerifier
            ).getOrElse { return@withContext Result.failure(it) }

            val email = fetchUserEmail(tokenResult.accessToken).getOrDefault("")
            settingsStore.update { current ->
                current.copy(
                    googlePluginEnabled = true,
                    googleClientId = cleanClientId,
                    googleClientSecret = cleanSecret,
                    googleAccessToken = tokenResult.accessToken,
                    googleRefreshToken = tokenResult.refreshToken.ifBlank { current.googleRefreshToken },
                    googleTokenExpiryMs = tokenResult.expiryMs,
                    googleAccountEmail = email
                )
            }
            Result.success(email.ifBlank { "Google Account" })
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { serverSocket?.close() }
        }
    }

    suspend fun saveManualAccessToken(
        clientId: String,
        clientSecret: String,
        accessToken: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanToken = accessToken.trim()
        if (cleanToken.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Access token is empty"))
        }
        val email = fetchUserEmail(cleanToken).getOrElse { err ->
            return@withContext Result.failure(IllegalStateException("Token validation failed: ${err.message}"))
        }
        settingsStore.update {
            it.copy(
                googlePluginEnabled = true,
                googleClientId = clientId.trim(),
                googleClientSecret = clientSecret.trim(),
                googleAccessToken = cleanToken,
                googleTokenExpiryMs = System.currentTimeMillis() + 55 * 60_000L,
                googleAccountEmail = email
            )
        }
        Result.success(email)
    }

    suspend fun disconnectAccount() {
        settingsStore.update {
            it.copy(
                googleAccessToken = "",
                googleRefreshToken = "",
                googleTokenExpiryMs = 0L,
                googleAccountEmail = ""
            )
        }
    }

    suspend fun tryHandleDirectCommand(
        rawPrompt: String,
        settings: AppSettings
    ): PluginExecutionResult {
        if (!settings.agentEnabled || !settings.googlePluginEnabled) {
            return PluginExecutionResult(handled = false, message = "")
        }
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return PluginExecutionResult(handled = false, message = "")
        val norm = normalize(trimmed)
        val isEs = settings.languageCode.lowercase().startsWith("es")

        // 1. Read Google Calendar
        val mentionsCalendar = norm.contains("calendario") || norm.contains("calendar") ||
            norm.contains("agenda") || norm.contains("eventos de hoy") || norm.contains("reuniones de hoy") ||
            norm.contains("upcoming events")
        if (settings.googleCalendarEnabled && mentionsCalendar) {
            val days = when {
                norm.contains("hoy") || norm.contains("today") -> 1
                norm.contains("mañana") || norm.contains("manana") || norm.contains("tomorrow") -> 2
                norm.contains("mes") || norm.contains("month") -> 30
                else -> 7
            }
            return readCalendarEvents(days, settings, isEs)
        }

        // 2. Save to Google Drive / Cloud
        val driveSaveEs = Regex("""^(?:por\s+favor\s+)?(?:guarda|guardar|sube|subir|almacena|anota)\s+(?:en\s+)?(?:la\s+nube(?:\s+de\s+google)?|google\s+drive|mi\s+drive|drive)\s*[:\-]?\s*(.+)$""", RegexOption.IGNORE_CASE)
        val driveSaveEn = Regex("""^(?:please\s+)?(?:save|upload|store)\s+(?:to|on|in)\s+(?:google\s+drive|my\s+drive|the\s+cloud)\s*[:\-]?\s*(.+)$""", RegexOption.IGNORE_CASE)
        val dsMatch = driveSaveEs.find(trimmed) ?: driveSaveEn.find(trimmed)
        if (settings.googleDriveEnabled && dsMatch != null) {
            val content = dsMatch.groupValues[1].trim()
            if (content.isNotBlank()) {
                val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm").format(ZonedDateTime.now())
                return saveNoteToDrive("Nota_AsistenteAI_$stamp.txt", content, settings, isEs)
            }
        }

        // List Google Drive files
        if (settings.googleDriveEnabled && (norm.contains("google drive") || norm.contains("mi drive") || norm.contains("en la nube")) &&
            (norm.contains("archivos") || norm.contains("lista") || norm.contains("que tengo") || norm.contains("files") || norm.contains("list"))
        ) {
            return listDriveFiles("", settings, isEs)
        }

        // 3. Send or Draft Gmail email
        val gmailSendEs = Regex("""^(?:por\s+favor\s+)?(?:env[ií]a|enviar|manda|mandar)\s+(?:un\s+)?(?:correo|email|mail|gmail)\s+(?:a|para)\s+(\S+@\S+)\s+(?:con\s+)?(?:asunto|titulo|t[ií]tulo)\s+(.+?)\s+(?:mensaje|cuerpo|texto|diciendo|:\s*)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val gmailSendSimpleEs = Regex("""^(?:por\s+favor\s+)?(?:env[ií]a|enviar|manda|mandar)\s+(?:un\s+)?(?:correo|email|mail|gmail)\s+(?:a|para)\s+(\S+@\S+)\s+(?:diciendo|que\s+diga|con\s+el\s+mensaje|mensaje|:\s*)\s+(.+)$""", RegexOption.IGNORE_CASE)
        val gmailSendEn = Regex("""^(?:please\s+)?(?:send)\s+(?:an?\s+)?(?:email|gmail|mail)\s+to\s+(\S+@\S+)\s+(?:subject\s+(.+?)\s+(?:body|message|saying)\s+|saying\s+)(.+)$""", RegexOption.IGNORE_CASE)

        val gsFull = gmailSendEs.find(trimmed)
        if (settings.googleGmailEnabled && gsFull != null) {
            return sendOrDraftEmail(
                to = gsFull.groupValues[1].trim(),
                subject = gsFull.groupValues[2].trim(),
                body = gsFull.groupValues[3].trim(),
                sendNow = true,
                settings = settings,
                isEs = isEs
            )
        }
        val gsSimple = gmailSendSimpleEs.find(trimmed)
        if (settings.googleGmailEnabled && gsSimple != null) {
            return sendOrDraftEmail(
                to = gsSimple.groupValues[1].trim(),
                subject = if (isEs) "Mensaje desde AsistenteAI" else "Message from AsistenteAI",
                body = gsSimple.groupValues[2].trim(),
                sendNow = true,
                settings = settings,
                isEs = isEs
            )
        }
        val gsEn = gmailSendEn.find(trimmed)
        if (settings.googleGmailEnabled && gsEn != null) {
            return sendOrDraftEmail(
                to = gsEn.groupValues[1].trim(),
                subject = gsEn.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() } ?: "Message from AsistenteAI",
                body = gsEn.groupValues[3].trim(),
                sendNow = true,
                settings = settings,
                isEs = isEs
            )
        }

        val gmailDraftEs = Regex("""^(?:por\s+favor\s+)?(?:escribe|escribir|prepara|crear|haz|redacta)\s+(?:un\s+)?(?:borrador(?:\s+de\s+correo)?|correo|email)\s+(?:a|para)\s+(\S+@\S+)\s+(?:asunto\s+(.+?)\s+(?:mensaje|texto|diciendo)\s+|diciendo\s+|:\s*)?(.+)?$""", RegexOption.IGNORE_CASE)
        val gdMatch = gmailDraftEs.find(trimmed)
        if (settings.googleGmailEnabled && gdMatch != null && norm.contains("borrador")) {
            return sendOrDraftEmail(
                to = gdMatch.groupValues[1].trim(),
                subject = gdMatch.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
                    ?: if (isEs) "Borrador desde AsistenteAI" else "Draft from AsistenteAI",
                body = gdMatch.groupValues.getOrNull(3)?.trim().orEmpty(),
                sendNow = false,
                settings = settings,
                isEs = isEs
            )
        }

        // 4. Read Gmail messages
        val asksReadGmail = settings.googleGmailEnabled &&
            (norm.contains("correo") || norm.contains("correos") || norm.contains("gmail") || norm.contains("email") || norm.contains("emails") || norm.contains("bandeja")) &&
            (norm.contains("lee") || norm.contains("leer") || norm.contains("revisa") || norm.contains("ultimos") || norm.contains("dime") ||
                norm.contains("tengo") || norm.contains("read") || norm.contains("check") || norm.contains("latest") || norm.contains("inbox"))
        if (asksReadGmail) {
            return readGmailMessages("", settings, isEs)
        }

        return PluginExecutionResult(handled = false, message = "")
    }

    suspend fun executeToolTagsIfPresent(
        llmOutput: String,
        settings: AppSettings
    ): String {
        if (!settings.agentEnabled || !settings.googlePluginEnabled) return llmOutput
        val matches = GOOGLE_TOOL_TAG_REGEX.findAll(llmOutput).toList()
        if (matches.isEmpty()) return llmOutput

        val isEs = settings.languageCode.lowercase().startsWith("es")
        val results = mutableListOf<String>()
        for (m in matches) {
            val cmd = m.groupValues[1].trim().uppercase(Locale.US)
            val args = m.groupValues.getOrNull(2)?.split('|')?.map { it.trim() }.orEmpty()
            val exec = when (cmd) {
                "GMAIL_READ" -> if (settings.googleGmailEnabled) {
                    readGmailMessages(args.firstOrNull().orEmpty(), settings, isEs)
                } else PluginExecutionResult(false, "")
                "GMAIL_SEND" -> if (settings.googleGmailEnabled) {
                    sendOrDraftEmail(
                        to = args.getOrNull(0).orEmpty(),
                        subject = args.getOrNull(1).orEmpty(),
                        body = args.getOrNull(2).orEmpty(),
                        sendNow = true,
                        settings = settings,
                        isEs = isEs
                    )
                } else PluginExecutionResult(false, "")
                "GMAIL_DRAFT" -> if (settings.googleGmailEnabled) {
                    sendOrDraftEmail(
                        to = args.getOrNull(0).orEmpty(),
                        subject = args.getOrNull(1).orEmpty(),
                        body = args.getOrNull(2).orEmpty(),
                        sendNow = false,
                        settings = settings,
                        isEs = isEs
                    )
                } else PluginExecutionResult(false, "")
                "DRIVE_SAVE" -> if (settings.googleDriveEnabled) {
                    saveNoteToDrive(
                        fileName = args.getOrNull(0).orEmpty().ifBlank { "Nota_AsistenteAI.txt" },
                        content = args.getOrNull(1).orEmpty(),
                        settings = settings,
                        isEs = isEs
                    )
                } else PluginExecutionResult(false, "")
                "DRIVE_LIST" -> if (settings.googleDriveEnabled) {
                    listDriveFiles(args.firstOrNull().orEmpty(), settings, isEs)
                } else PluginExecutionResult(false, "")
                "CALENDAR_READ" -> if (settings.googleCalendarEnabled) {
                    readCalendarEvents(args.firstOrNull()?.toIntOrNull() ?: 7, settings, isEs)
                } else PluginExecutionResult(false, "")
                else -> PluginExecutionResult(false, "")
            }
            if (exec.handled && exec.message.isNotBlank()) {
                results.add(exec.message)
            }
        }
        val stripped = llmOutput.replace(GOOGLE_TOOL_TAG_REGEX, "").trim()
        return when {
            results.isEmpty() -> stripped
            stripped.isBlank() -> results.joinToString("\n\n")
            else -> "$stripped\n\n${results.joinToString("\n")}"
        }
    }

    private suspend fun ensureValidAccessToken(settings: AppSettings): Result<String> {
        val currentSettings = settingsStore.settings.first()
        val token = currentSettings.googleAccessToken.trim()
        if (token.isBlank()) {
            return Result.failure(IllegalStateException("Google account not connected"))
        }
        val expired = currentSettings.googleTokenExpiryMs > 0L &&
            System.currentTimeMillis() >= currentSettings.googleTokenExpiryMs - 60_000L
        if (!expired) {
            return Result.success(token)
        }
        val refresh = currentSettings.googleRefreshToken.trim()
        val clientId = currentSettings.googleClientId.trim()
        if (refresh.isBlank() || clientId.isBlank()) {
            return Result.success(token)
        }
        return refreshAccessToken(clientId, currentSettings.googleClientSecret, refresh).map { refreshed ->
            refreshed.accessToken
        }.recover { token }
    }

    private suspend fun readGmailMessages(
        query: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        val token = ensureValidAccessToken(settings).getOrElse {
            return@withContext notConnectedResult("GMAIL", isEs)
        }
        val url = buildString {
            append("https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=5")
            if (query.isNotBlank()) append("&q=").append(urlEnc(query))
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string()?.take(180)}")
                val root = jsonParser.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val ids = root["messages"]?.jsonArray?.mapNotNull {
                    it.jsonObject["id"]?.jsonPrimitive?.content
                }.orEmpty()
                if (ids.isEmpty()) {
                    return@runCatching PluginExecutionResult(
                        handled = true,
                        message = if (isEs) "No hay correos recientes${if (query.isNotBlank()) " para \"$query\"" else ""}."
                        else "No recent emails found${if (query.isNotBlank()) " for \"$query\"" else ""}.",
                        toolUsed = "GMAIL"
                    )
                }
                val summaries = ids.take(5).mapNotNull { id ->
                    val detailReq = Request.Builder()
                        .url("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject")
                        .addHeader("Authorization", "Bearer $token")
                        .get()
                        .build()
                    okHttpClient.newCall(detailReq).execute().use { dResp ->
                        if (!dResp.isSuccessful) return@use null
                        val dJson = jsonParser.parseToJsonElement(dResp.body?.string().orEmpty()).jsonObject
                        val headers = dJson["payload"]?.jsonObject?.get("headers")?.jsonArray.orEmpty()
                        val from = headers.firstOrNull {
                            it.jsonObject["name"]?.jsonPrimitive?.content.equals("From", ignoreCase = true)
                        }?.jsonObject?.get("value")?.jsonPrimitive?.content.orEmpty()
                        val subject = headers.firstOrNull {
                            it.jsonObject["name"]?.jsonPrimitive?.content.equals("Subject", ignoreCase = true)
                        }?.jsonObject?.get("value")?.jsonPrimitive?.content.orEmpty()
                        val snippet = dJson["snippet"]?.jsonPrimitive?.content.orEmpty().take(90)
                        "• ${subject.ifBlank { "(Sin asunto)" }} — ${from.substringBefore('<').trim().ifBlank { from }}\n  $snippet"
                    }
                }
                val msg = if (summaries.isEmpty()) {
                    if (isEs) "No se pudieron leer los detalles de los correos." else "Could not read email details."
                } else {
                    val header = if (isEs) "Últimos correos en Gmail:" else "Latest Gmail messages:"
                    "$header\n${summaries.joinToString("\n")}"
                }
                PluginExecutionResult(handled = true, message = msg, toolUsed = "GMAIL")
            }
        }.getOrElse { err ->
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Error al leer Gmail: ${err.message}" else "Error reading Gmail: ${err.message}",
                toolUsed = "GMAIL"
            )
        }
    }

    private suspend fun sendOrDraftEmail(
        to: String,
        subject: String,
        body: String,
        sendNow: Boolean,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        if (to.isBlank() || !to.contains("@")) {
            return@withContext PluginExecutionResult(
                handled = true,
                message = if (isEs) "Indica un correo electrónico válido como destinatario." else "Please specify a valid recipient email address.",
                toolUsed = "GMAIL"
            )
        }
        val token = ensureValidAccessToken(settings).getOrElse {
            return@withContext notConnectedResult("GMAIL", isEs)
        }
        val rfc2822 = buildString {
            append("To: ").append(to).append("\r\n")
            append("Subject: ").append(encodeMimeHeader(subject.ifBlank { "AsistenteAI" })).append("\r\n")
            append("Content-Type: text/plain; charset=\"UTF-8\"\r\n")
            append("MIME-Version: 1.0\r\n\r\n")
            append(body)
        }
        val rawEncoded = Base64.encodeToString(
            rfc2822.toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payloadJson = if (sendNow) {
            buildJsonObject { put("raw", rawEncoded) }.toString()
        } else {
            buildJsonObject {
                put("message", buildJsonObject { put("raw", rawEncoded) })
            }.toString()
        }
        val endpoint = if (sendNow) {
            "https://gmail.googleapis.com/gmail/v1/users/me/messages/send"
        } else {
            "https://gmail.googleapis.com/gmail/v1/users/me/drafts"
        }
        val req = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $token")
            .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string()?.take(180)}")
                val msg = if (sendNow) {
                    if (isEs) "Correo enviado por Gmail a $to (Asunto: \"$subject\")."
                    else "Gmail sent to $to (Subject: \"$subject\")."
                } else {
                    if (isEs) "Borrador guardado en Gmail para $to (Asunto: \"$subject\")."
                    else "Gmail draft saved for $to (Subject: \"$subject\")."
                }
                PluginExecutionResult(handled = true, message = msg, toolUsed = "GMAIL")
            }
        }.getOrElse { err ->
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Error en Gmail: ${err.message}" else "Gmail error: ${err.message}",
                toolUsed = "GMAIL"
            )
        }
    }

    private suspend fun saveNoteToDrive(
        fileName: String,
        content: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        val token = ensureValidAccessToken(settings).getOrElse {
            return@withContext notConnectedResult("DRIVE", isEs)
        }
        val safeName = fileName.ifBlank { "Nota_AsistenteAI.txt" }
        val boundary = "asistenteai_${UUID.randomUUID().toString().take(8)}"
        val metadataJson = buildJsonObject {
            put("name", safeName)
            put("mimeType", "text/plain")
        }.toString()

        val multipartBody = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadataJson).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n\r\n")
            append(content).append("\r\n")
            append("--").append(boundary).append("--")
        }
        val req = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
            .addHeader("Authorization", "Bearer $token")
            .post(multipartBody.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
            .build()
        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string()?.take(180)}")
                PluginExecutionResult(
                    handled = true,
                    message = if (isEs) "Guardado en Google Drive como \"$safeName\"."
                    else "Saved to Google Drive as \"$safeName\".",
                    toolUsed = "DRIVE"
                )
            }
        }.getOrElse { err ->
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Error al guardar en Google Drive: ${err.message}" else "Google Drive save error: ${err.message}",
                toolUsed = "DRIVE"
            )
        }
    }

    private suspend fun listDriveFiles(
        query: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        val token = ensureValidAccessToken(settings).getOrElse {
            return@withContext notConnectedResult("DRIVE", isEs)
        }
        val url = buildString {
            append("https://www.googleapis.com/drive/v3/files?pageSize=8&fields=files(id,name,mimeType)")
            if (query.isNotBlank()) {
                val safeQ = query.replace("'", "\\'")
                append("&q=").append(urlEnc("name contains '$safeQ' and trashed = false"))
            }
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string()?.take(180)}")
                val root = jsonParser.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val files = root["files"]?.jsonArray.orEmpty()
                val msg = if (files.isEmpty()) {
                    if (isEs) "No se encontraron archivos en tu Google Drive." else "No files found in your Google Drive."
                } else {
                    val list = files.joinToString("\n") { f ->
                        val name = f.jsonObject["name"]?.jsonPrimitive?.content.orEmpty()
                        "• $name"
                    }
                    if (isEs) "Archivos en tu Google Drive:\n$list" else "Files in your Google Drive:\n$list"
                }
                PluginExecutionResult(handled = true, message = msg, toolUsed = "DRIVE")
            }
        }.getOrElse { err ->
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Error al consultar Google Drive: ${err.message}" else "Google Drive error: ${err.message}",
                toolUsed = "DRIVE"
            )
        }
    }

    private suspend fun readCalendarEvents(
        daysAhead: Int,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult = withContext(Dispatchers.IO) {
        val token = ensureValidAccessToken(settings).getOrElse {
            return@withContext notConnectedResult("CALENDAR", isEs)
        }
        val now = Instant.now()
        val end = now.plus(daysAhead.coerceIn(1, 30).toLong(), ChronoUnit.DAYS)
        val url = "https://www.googleapis.com/calendar/v3/calendars/primary/events" +
            "?timeMin=${urlEnc(now.toString())}&timeMax=${urlEnc(end.toString())}" +
            "&singleEvents=true&orderBy=startTime&maxResults=10"
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()
        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string()?.take(180)}")
                val root = jsonParser.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val items = root["items"]?.jsonArray.orEmpty()
                val msg = if (items.isEmpty()) {
                    if (isEs) "No tienes eventos programados en los próximos $daysAhead días."
                    else "You have no scheduled events in the next $daysAhead days."
                } else {
                    val outFmt = DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.getDefault())
                    val list = items.joinToString("\n") { ev ->
                        val obj = ev.jsonObject
                        val summary = obj["summary"]?.jsonPrimitive?.content ?: "(Sin título)"
                        val startObj = obj["start"]?.jsonObject
                        val dtRaw = startObj?.get("dateTime")?.jsonPrimitive?.content
                            ?: startObj?.get("date")?.jsonPrimitive?.content
                            ?: ""
                        val formattedStart = runCatching {
                            ZonedDateTime.parse(dtRaw).withZoneSameInstant(ZoneId.systemDefault()).format(outFmt)
                        }.getOrDefault(dtRaw)
                        val loc = obj["location"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                        if (loc != null) "• $formattedStart — $summary ($loc)" else "• $formattedStart — $summary"
                    }
                    if (isEs) "Eventos en tu Google Calendar:\n$list" else "Upcoming Google Calendar events:\n$list"
                }
                PluginExecutionResult(handled = true, message = msg, toolUsed = "CALENDAR")
            }
        }.getOrElse { err ->
            PluginExecutionResult(
                handled = true,
                message = if (isEs) "Error al leer Google Calendar: ${err.message}" else "Google Calendar error: ${err.message}",
                toolUsed = "CALENDAR"
            )
        }
    }

    private fun notConnectedResult(tool: String, isEs: Boolean): PluginExecutionResult =
        PluginExecutionResult(
            handled = true,
            message = if (isEs) {
                "El Plugin de Google está activo, pero falta conectar la cuenta de Google del usuario. Configúralo en Modelos → Plugins → Google."
            } else {
                "Google Plugin is enabled, but no Google account is signed in yet. Connect your Google account in Models → Plugins → Google."
            },
            toolUsed = tool
        )

    private data class OAuthTokens(
        val accessToken: String,
        val refreshToken: String,
        val expiryMs: Long
    )

    private fun exchangeCodeForTokens(
        clientId: String,
        clientSecret: String,
        code: String,
        redirectUri: String,
        codeVerifier: String
    ): Result<OAuthTokens> {
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("code", code)
            .add("code_verifier", codeVerifier)
            .add("redirect_uri", redirectUri)
            .add("grant_type", "authorization_code")
            .apply {
                if (clientSecret.isNotBlank()) add("client_secret", clientSecret)
            }
            .build()
        val req = Request.Builder().url(TOKEN_ENDPOINT).post(form).build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Token error HTTP ${resp.code}: ${raw.take(200)}")
                val obj = jsonParser.parseToJsonElement(raw).jsonObject
                val access = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
                val refresh = obj["refresh_token"]?.jsonPrimitive?.content.orEmpty()
                val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 3600
                if (access.isBlank()) error("Empty access_token")
                OAuthTokens(access, refresh, System.currentTimeMillis() + expiresIn * 1000L)
            }
        }
    }

    private suspend fun refreshAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String
    ): Result<OAuthTokens> = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .apply {
                if (clientSecret.isNotBlank()) add("client_secret", clientSecret)
            }
            .build()
        val req = Request.Builder().url(TOKEN_ENDPOINT).post(form).build()
        runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Refresh failed HTTP ${resp.code}")
                val obj = jsonParser.parseToJsonElement(raw).jsonObject
                val access = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
                val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 3600
                if (access.isBlank()) error("Empty access_token")
                val expiry = System.currentTimeMillis() + expiresIn * 1000L
                settingsStore.update {
                    it.copy(googleAccessToken = access, googleTokenExpiryMs = expiry)
                }
                OAuthTokens(access, refreshToken, expiry)
            }
        }
    }

    private fun fetchUserEmail(accessToken: String): Result<String> {
        val req = Request.Builder()
            .url(USERINFO_ENDPOINT)
            .addHeader("Authorization", "Bearer $accessToken")
            .get()
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val obj = jsonParser.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                obj["email"]?.jsonPrimitive?.content.orEmpty()
            }
        }
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(48)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun generateCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    private fun encodeMimeHeader(text: String): String {
        return if (text.all { it.code < 128 }) text
        else "=?UTF-8?B?${Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)}?="
    }

    private fun urlEnc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9\\s@]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
