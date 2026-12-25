package com.example.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ExecutionMode
import com.example.data.local.MessageRole
import com.example.data.local.AsistenteAiDatabase
import com.example.data.prefs.AppSettings
import com.example.data.prefs.BancaUssdEntry
import com.example.data.prefs.BankCardEntry
import com.example.data.prefs.SettingsStore
import com.example.ui.i18n.stringsForLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.Normalizer
import java.util.Locale
import java.util.UUID

data class BancaUssdShortcut(
    val id: String,
    val code: String,
    val titleEs: String,
    val titleEn: String,
    val category: String
)

data class BancaPendingOperation(
    val ussdCode: String,
    val actionDescEs: String,
    val actionDescEn: String,
    val toolUsed: String,
    val selectedCard: BankCardEntry? = null,
    val bank: String = "BANMET",
    val preferInteractiveCall: Boolean = false
)

sealed class BancaWorkflowPhase {
    data object Idle : BancaWorkflowPhase()
    data class AwaitingAccountSelection(
        val cards: List<BankCardEntry>,
        val pendingOperation: BancaPendingOperation
    ) : BancaWorkflowPhase()

    data class WaitingPagoXMovilAuthSms(
        val bank: String,
        val authUssdCode: String,
        val selectedCard: BankCardEntry?,
        val pendingOperation: BancaPendingOperation,
        val startedAtMs: Long
    ) : BancaWorkflowPhase()
}

class BancaRemotaPluginExecutor(
    private val context: Context,
    private val etecsaPluginExecutor: EtecsaPluginExecutor,
    private val database: AsistenteAiDatabase? = null,
    private val settingsStore: SettingsStore? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    companion object {
        const val BANCA_CHAT_SESSION_ID = "banca_remota_chat"
        private const val AUTH_SMS_TIMEOUT_MS = 180_000L
        private val BANCA_TOOL_TAG_REGEX = Regex("""\[{1,2}\s*BANCA\s*:\s*([A-Za-z_]+)(?:\s*\|\s*([^\]]*))?\s*]{1,2}""", RegexOption.IGNORE_CASE)

        val REGISTERED_BANK_USSD_CODES: List<BancaUssdShortcut> = listOf(
            BancaUssdShortcut("menu", "*444#", "Menú Banca Móvil", "Mobile Banking Menu", "menu"),
            BancaUssdShortcut("auth_banmet", "*444*40*03#", "Autenticar Metropolitano", "Login BANMET", "auth"),
            BancaUssdShortcut("auth_bpa", "*444*40*02#", "Autenticar BPA", "Login BPA", "auth"),
            BancaUssdShortcut("auth_bandec", "*444*40*01#", "Autenticar BANDEC", "Login BANDEC", "auth"),
            BancaUssdShortcut("logout", "*444*70#", "Cerrar sesión", "Log out", "auth"),
            BancaUssdShortcut("saldo_tarjeta", "*444*46#", "Consultar saldo tarjeta", "Check card balance", "ops"),
            BancaUssdShortcut("operaciones", "*444*48#", "Últimas operaciones", "Recent transactions", "ops"),
            BancaUssdShortcut("transferir", "*444*45#", "Transferir a tarjeta", "Transfer to card", "ops"),
            BancaUssdShortcut("electricidad", "*444*51#", "Pago electricidad", "Electricity bill", "pay"),
            BancaUssdShortcut("recarga", "*444*54#", "Recarga móvil", "Mobile top-up", "pay"),
            BancaUssdShortcut("telefono", "*444*41#", "Pago teléfono", "Phone bill", "pay")
        )

        private val DEFAULT_KEYWORDS_ES: Map<String, String> = mapOf(
            "menu" to "menu banca, banca remota",
            "auth_banmet" to "autenticar metropolitano, entrar banmet",
            "auth_bpa" to "autenticar bpa, entrar bpa",
            "auth_bandec" to "autenticar bandec, entrar bandec",
            "logout" to "cerrar sesion banca",
            "saldo_tarjeta" to "saldo tarjeta, dinero tarjeta",
            "operaciones" to "ultimas operaciones, movimientos tarjeta",
            "transferir" to "transferir tarjeta",
            "electricidad" to "pagar electricidad, pagar la luz",
            "recarga" to "recarga movil por banca",
            "telefono" to "pagar telefono, factura telefonica"
        )

        private val DEFAULT_KEYWORDS_EN: Map<String, String> = mapOf(
            "menu" to "banking menu, mobile banking",
            "auth_banmet" to "login banmet",
            "auth_bpa" to "login bpa",
            "auth_bandec" to "login bandec",
            "logout" to "bank logout",
            "saldo_tarjeta" to "card balance",
            "operaciones" to "recent transactions",
            "transferir" to "transfer to card",
            "electricidad" to "electricity bill",
            "recarga" to "mobile top-up",
            "telefono" to "phone bill"
        )

        fun defaultUssdEntries(isEs: Boolean): List<BancaUssdEntry> =
            REGISTERED_BANK_USSD_CODES.map { shortcut ->
                BancaUssdEntry(
                    id = shortcut.id,
                    code = shortcut.code,
                    functionName = if (isEs) shortcut.titleEs else shortcut.titleEn,
                    keyword = (if (isEs) DEFAULT_KEYWORDS_ES[shortcut.id] else DEFAULT_KEYWORDS_EN[shortcut.id]).orEmpty(),
                    category = shortcut.category
                )
            }

        fun effectiveUssdCodes(settings: AppSettings, isEs: Boolean): List<BancaUssdEntry> =
            if (settings.bancaUssdCustomized) settings.bancaUssdCodes
            else defaultUssdEntries(isEs)

        fun matchesEntryKeywordOrCode(normPrompt: String, rawPromptLower: String, entry: BancaUssdEntry): Boolean {
            val codeLower = entry.code.trim().lowercase(Locale.ROOT)
            if (codeLower.length >= 4 && rawPromptLower.contains(codeLower)) return true
            val keywords = entry.keyword
                .split(',', ';')
                .map { normalizeText(it) }
                .filter { it.length >= 3 }
            return keywords.any { kw -> normPrompt.contains(kw) }
        }

        private fun normalizeText(input: String): String {
            val decomposed = Normalizer.normalize(input.trim(), Normalizer.Form.NFD)
            return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase(Locale.ROOT)
        }

        fun authCodeForBank(bank: String): String = when (bank.uppercase(Locale.ROOT)) {
            "BANDEC" -> "*444*40*01#"
            "BPA" -> "*444*40*02#"
            else -> "*444*40*03#"
        }

        fun maskCardNumber(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            if (digits.length <= 4) return raw.trim()
            val prefix = if (digits.length >= 8) digits.take(4) + " " else ""
            return "${prefix}•••• ${digits.takeLast(4)}"
        }
    }

    private val _workflowPhase = MutableStateFlow<BancaWorkflowPhase>(BancaWorkflowPhase.Idle)
    val workflowPhase: StateFlow<BancaWorkflowPhase> = _workflowPhase.asStateFlow()

    private var smsWatchJob: Job? = null

    suspend fun ensureBancaChatSession(settings: AppSettings): ChatSessionEntity {
        val dao = database?.chatDao()
            ?: error("Database unavailable for Banca Remota chat session")
        val existing = dao.getSessionById(BANCA_CHAT_SESSION_ID)
        if (existing != null) return existing

        val str = stringsForLanguage(settings.languageCode)
        val created = ChatSessionEntity(
            id = BANCA_CHAT_SESSION_ID,
            title = str.bancaChatSessionTitle,
            mode = ExecutionMode.HYBRID.name,
            modelName = "Banca Remota • *444#",
            systemPrompt = buildPromptCapabilitiesBlock(settings).ifBlank {
                "Dedicated Cuban Remote Banking (*444# / Transfermóvil) assistant."
            },
            isPinned = true
        )
        dao.upsertSession(created)
        dao.upsertMessage(
            ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = BANCA_CHAT_SESSION_ID,
                role = MessageRole.ASSISTANT.name,
                content = str.bancaChatWelcome,
                modelLabel = str.bancaChatSessionTitle,
                timestamp = System.currentTimeMillis()
            )
        )
        return created
    }

    suspend fun logServiceActionToBancaChat(
        userActionText: String,
        assistantResultText: String,
        toolUsed: String,
        settings: AppSettings
    ) {
        val dao = database?.chatDao() ?: return
        val session = ensureBancaChatSession(settings)
        val now = System.currentTimeMillis()
        if (userActionText.isNotBlank()) {
            dao.upsertMessage(
                ChatMessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.id,
                    role = MessageRole.USER.name,
                    content = userActionText.trim(),
                    timestamp = now
                )
            )
        }
        if (assistantResultText.isNotBlank()) {
            dao.upsertMessage(
                ChatMessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = session.id,
                    role = MessageRole.ASSISTANT.name,
                    content = assistantResultText.trim(),
                    modelLabel = "${settings.agentName} • $toolUsed",
                    timestamp = now + 1L
                )
            )
        }
        dao.upsertSession(session.copy(updatedAt = now + 2L))
    }

    private suspend fun postSystemUpdateToBancaChat(
        message: String,
        toolUsed: String,
        settings: AppSettings
    ) {
        val dao = database?.chatDao() ?: return
        val session = ensureBancaChatSession(settings)
        val now = System.currentTimeMillis()
        dao.upsertMessage(
            ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = session.id,
                role = MessageRole.ASSISTANT.name,
                content = message.trim(),
                modelLabel = "${settings.agentName} • $toolUsed",
                timestamp = now
            )
        )
        dao.upsertSession(session.copy(updatedAt = now + 1L))
    }

    fun isServiceRequest(rawPrompt: String, settings: AppSettings): Boolean {
        if (!settings.agentEnabled || !settings.bancaPluginEnabled) return false
        if (!etecsaPluginExecutor.detectCubanNumberInfo(settings).isCubaDetected) return false
        return matchesBancaKeywords(rawPrompt, settings)
    }

    fun isPromptRelatedToBanca(
        rawPrompt: String,
        settings: AppSettings,
        lastAssistantMessage: String? = null
    ): Boolean {
        if (matchesBancaKeywords(rawPrompt, settings)) return true
        val norm = normalize(rawPrompt)
        if (norm.isBlank()) return false

        when (val phase = _workflowPhase.value) {
            is BancaWorkflowPhase.AwaitingAccountSelection -> {
                if (norm == "cancelar" || norm == "cancel") return true
                if (resolveCardFromSelectionInput(rawPrompt, phase.cards) != null) return true
            }
            is BancaWorkflowPhase.WaitingPagoXMovilAuthSms -> {
                if (norm.contains("cancel") || norm.contains("autentic") || norm.contains("listo") ||
                    norm.contains("ya") || norm.contains("reabrir") || norm.contains("ejecutar") ||
                    norm.contains("clave") || norm.contains("sms") || norm.contains("pagoxmovil")
                ) {
                    return true
                }
            }
            BancaWorkflowPhase.Idle -> Unit
        }

        val lastNorm = lastAssistantMessage?.let { normalize(it) }.orEmpty()
        val askedForAccountOrAuth = lastNorm.contains("cuentas bancarias") ||
            lastNorm.contains("tarjetas personales") ||
            lastNorm.contains("pagoxmovil") ||
            lastNorm.contains("444")
        if (askedForAccountOrAuth && rawPrompt.trim().length <= 45) {
            if (resolveCardFromSelectionInput(rawPrompt, settings.bancaPersonalCards) != null) {
                return true
            }
            if (norm.contains("banmet") || norm.contains("bandec") || Regex("""\bbpa\b""").containsMatchIn(norm)) {
                return true
            }
        }
        return false
    }

    private fun matchesBancaKeywords(rawPrompt: String, settings: AppSettings): Boolean {
        val norm = normalize(rawPrompt)
        if (norm.isBlank()) return false

        if (norm.contains("banca remota") || norm.contains("banca movil") || norm.contains("transfermovil") ||
            norm.contains("telebanca") || norm.contains("bandec") || norm.contains("banmet") ||
            norm.contains("banco metropolitano") || norm.contains("banco popular") || norm.contains("444") ||
            norm.contains("tarjeta") || norm.contains("targeta") || norm.contains("personas de confianza") ||
            norm.contains("cuenta bancaria") || norm.contains("cuentas bancarias") ||
            norm.contains("pagoxmovil") || norm.contains("ultimas operaciones") ||
            norm.contains("pagar electricidad") || norm.contains("factura electrica")
        ) {
            return true
        }
        if (Regex("""\bbpa\b""").containsMatchIn(norm)) return true

        if ((norm.contains("dinero") || norm.contains("saldo") || norm.contains("consultar") || norm.contains("comprobar")) &&
            (norm.contains("cuenta") || norm.contains("banco") || norm.contains("banca"))
        ) {
            return true
        }

        if (norm.contains("recarg") && (norm.contains("banca") || norm.contains("tarjeta") || norm.contains("targeta") || norm.contains("cuenta"))) {
            return true
        }

        val cardAliasMatch = (settings.bancaPersonalCards + settings.bancaTrustedCards).any { card ->
            val a = normalize(card.alias)
            a.length >= 2 && norm.contains(a) &&
                (norm.contains("saldo") || norm.contains("dinero") || norm.contains("transfer") ||
                    norm.contains("enviar") || norm.contains("pasar") || norm.contains("consultar") ||
                    norm.contains("comprobar") || norm.contains("pagar") || norm.contains("cuenta") ||
                    norm.contains("recarg"))
        }
        val customUssdMatch = settings.bancaUssdCustomized && settings.bancaUssdCodes.any { entry ->
            matchesEntryKeywordOrCode(norm, rawPrompt.lowercase(Locale.ROOT), entry)
        }
        return cardAliasMatch || customUssdMatch
    }

    fun buildPromptCapabilitiesBlock(settings: AppSettings): String {
        if (!settings.agentEnabled || !settings.bancaPluginEnabled) return ""
        if (!etecsaPluginExecutor.detectCubanNumberInfo(settings).isCubaDetected) return ""

        val personalDesc = if (settings.bancaPersonalCards.isEmpty()) {
            "Ninguna guardada"
        } else {
            settings.bancaPersonalCards.joinToString("; ") { "${it.alias} (${it.bank}, ${maskCardNumber(it.cardNumber)})" }
        }
        val trustedDesc = if (settings.bancaTrustedCards.isEmpty()) {
            "Ninguna guardada"
        } else {
            settings.bancaTrustedCards.joinToString("; ") { "${it.alias} (${it.bank}, ${maskCardNumber(it.cardNumber)})" }
        }
        val isEs = settings.languageCode.lowercase().startsWith("es")
        val configuredUssds = effectiveUssdCodes(settings, isEs)
        val ussdListDesc = if (configuredUssds.isEmpty()) {
            "None configured"
        } else {
            configuredUssds.joinToString("; ") {
                val kw = if (it.keyword.isNotBlank()) " [keyword: ${it.keyword}]" else ""
                "${it.functionName}: ${it.code}$kw"
            }
        }
        return """
[ACTIVE PLUGIN: BANCA REMOTA CUBA (*444#)]
Default bank: ${settings.bancaSelectedBank}
Personal cards: $personalDesc
Trusted cards (alias): $trustedDesc
Configured Bank USSD codes: $ussdListDesc
Available Cuban Banking USSD tools (emit ONE tag when requested; app handles account selection, bank auth + PAGOxMOVIL SMS + USSD):
- Authenticate / log out of bank: [[BANCA:AUTH|BANMET|BPA|BANDEC|LOGOUT]]
- Check personal card money (*444*46#): [[BANCA:CARD_BALANCE|optional_personal_card_alias]]
- Recent card transactions (*444*48#): [[BANCA:OPERATIONS]]
- Transfer money to trusted/personal card (*444*45# or *444*45*card*amount#): [[BANCA:TRANSFER|alias_or_card|amount_cup]]
- Utility / mobile payment (*444*51# electricity, *444*54# mobile top-up, *444*41# phone): [[BANCA:PAY|electricity|mobile|phone]]
- Execute a specific configured bank USSD code: [[BANCA:USSD|code|function_name]]
- List saved personal or trusted cards: [[BANCA:LIST_CARDS]]
Keep surrounding text concise; the app executes the workflow and appends the result.
""".trim()
    }

    suspend fun tryHandleDirectCommand(
        rawPrompt: String,
        settings: AppSettings
    ): PluginExecutionResult {
        if (!settings.agentEnabled || !settings.bancaPluginEnabled) {
            return PluginExecutionResult(handled = false, message = "")
        }
        if (!etecsaPluginExecutor.detectCubanNumberInfo(settings).isCubaDetected) {
            return PluginExecutionResult(handled = false, message = "")
        }
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return PluginExecutionResult(handled = false, message = "")
        val norm = normalize(trimmed)
        val isEs = settings.languageCode.lowercase().startsWith("es")

        // 0. Pending multi-step workflow states inside Banca Remota chat
        when (val phase = _workflowPhase.value) {
            is BancaWorkflowPhase.AwaitingAccountSelection -> {
                if (norm == "cancelar" || norm == "cancel") {
                    cancelPendingWorkflow()
                    return PluginExecutionResult(
                        handled = true,
                        message = if (isEs) "Operación bancaria cancelada." else "Banking operation cancelled.",
                        toolUsed = "BANCA_CANCEL"
                    )
                }
                val chosenCard = resolveCardFromSelectionInput(trimmed, phase.cards)
                if (chosenCard != null) {
                    return startBankAuthenticationForOperation(
                        bank = chosenCard.bank,
                        selectedCard = chosenCard,
                        pendingOp = phase.pendingOperation.copy(selectedCard = chosenCard, bank = chosenCard.bank),
                        settings = settings,
                        isEs = isEs
                    )
                }
                val bankOverride = detectExplicitBank(norm)
                if (bankOverride != null) {
                    val cardOfBank = phase.cards.firstOrNull { it.bank.equals(bankOverride, ignoreCase = true) }
                    return startBankAuthenticationForOperation(
                        bank = bankOverride,
                        selectedCard = cardOfBank,
                        pendingOp = phase.pendingOperation.copy(selectedCard = cardOfBank, bank = bankOverride),
                        settings = settings,
                        isEs = isEs
                    )
                }
                // If the user is asking a brand new banca command instead of selecting a card, fall through and replace
            }
            is BancaWorkflowPhase.WaitingPagoXMovilAuthSms -> {
                if (norm == "cancelar" || norm == "cancel" || norm.contains("cancelar espera")) {
                    cancelPendingWorkflow()
                    return PluginExecutionResult(
                        handled = true,
                        message = if (isEs) "Espera de autenticación PAGOxMOVIL cancelada." else "Cancelled waiting for PAGOxMOVIL SMS.",
                        toolUsed = "BANCA_CANCEL"
                    )
                }
                if (norm.contains("reabrir") || norm.contains("volver a abrir")) {
                    return launchInteractiveSystemUssd(
                        ussdCode = phase.authUssdCode,
                        actionDesc = if (isEs) "autenticación interactiva en ${phase.bank}" else "interactive auth in ${phase.bank}",
                        toolUsed = "BANCA_AUTH",
                        settings = settings,
                        isEs = isEs,
                        extraNoteEs = "\nSigo esperando el SMS de PAGOxMOVIL para ejecutar ${phase.pendingOperation.ussdCode} automáticamente.",
                        extraNoteEn = "\nStill waiting for PAGOxMOVIL SMS to run ${phase.pendingOperation.ussdCode} automatically."
                    )
                }
                if (norm.contains("ya me autentique") || norm.contains("ya autenticado") || norm.contains("ejecutar ahora")) {
                    val pending = phase.pendingOperation
                    cancelPendingWorkflow()
                    return executePendingOperation(pending, settings)
                }
            }
            BancaWorkflowPhase.Idle -> Unit
        }

        // 1. List personal / trusted cards
        if (norm.contains("mis tarjetas") || norm.contains("mis targetas") ||
            norm.contains("tarjetas personales") || norm.contains("targetas personales") ||
            norm.contains("tarjetas de confianza") || norm.contains("targetas de confianza") ||
            norm.contains("personas de confianza") || norm.contains("cuentas bancarias")
        ) {
            return listCardsResult(settings, isEs)
        }

        // 1.5 Custom/edited Bank USSD keyword or explicit code match
        val rawLower = trimmed.lowercase(Locale.ROOT)
        val matchedCustomKeyword = if (settings.bancaUssdCustomized) {
            settings.bancaUssdCodes.firstOrNull { entry ->
                (entry.category == "custom" && matchesEntryKeywordOrCode(norm, rawLower, entry)) ||
                    (entry.code.length >= 4 && rawLower.contains(entry.code.trim().lowercase(Locale.ROOT)))
            } ?: settings.bancaUssdCodes.firstOrNull { entry ->
                val defaultEntry = defaultUssdEntries(isEs).firstOrNull { it.id == entry.id }
                val keywordChanged = defaultEntry != null && entry.keyword.trim() != defaultEntry.keyword.trim()
                keywordChanged && matchesEntryKeywordOrCode(norm, rawLower, entry)
            }
        } else {
            null
        }
        if (matchedCustomKeyword != null) {
            return etecsaPluginExecutor.executeCubanUssd(
                ussdCode = matchedCustomKeyword.code,
                actionDesc = matchedCustomKeyword.functionName,
                toolUsed = "BANCA_USSD",
                settings = settings,
                preferInteractiveCall = true
            )
        }

        // 2. Bank log out / direct authentication request
        val wantsLogout = norm.contains("cerrar sesion") || norm.contains("desconectar banco") || norm.contains("salir de banca")
        if (wantsLogout && (norm.contains("banca") || norm.contains("banco") || norm.contains("transfermovil") || norm.contains("444"))) {
            cancelPendingWorkflow()
            return etecsaPluginExecutor.executeCubanUssd(
                ussdCode = "*444*70#",
                actionDesc = if (isEs) "cerrar sesión bancaria" else "bank logout",
                toolUsed = "BANCA_AUTH",
                settings = settings,
                preferInteractiveCall = true
            )
        }
        val wantsAuthOnly = norm.contains("autenticar") || norm.contains("iniciar sesion") || norm.contains("entrar al banco") ||
            norm.contains("entrar en banca") || norm.contains("abrir banca")
        if (wantsAuthOnly) {
            val bank = detectExplicitBank(norm) ?: settings.bancaSelectedBank
            val code = authCodeForBank(bank)
            return launchInteractiveSystemUssd(
                ussdCode = code,
                actionDesc = if (isEs) "autenticarse en $bank (escribe tu clave en la ventana del sistema)" else "authenticate in $bank (enter your PIN in the system window)",
                toolUsed = "BANCA_AUTH",
                settings = settings,
                isEs = isEs
            )
        }

        // 3. Recent transactions (*444*48#) -> requires bank auth + PAGOxMOVIL SMS
        if ((norm.contains("ultimas operaciones") || norm.contains("movimientos")) &&
            (norm.contains("tarjeta") || norm.contains("targeta") || norm.contains("banca") || norm.contains("banco") || norm.contains("cuenta"))
        ) {
            val op = BancaPendingOperation(
                ussdCode = "*444*48#",
                actionDescEs = "consultar últimas operaciones",
                actionDescEn = "check recent transactions",
                toolUsed = "BANCA_OPS",
                preferInteractiveCall = false
            )
            return beginAuthOrAccountSelection(norm, op, settings, isEs)
        }

        // 4. Utility / mobile top-up payments (*444*51#, *444*54#, *444*41#) -> requires auth + PAGOxMOVIL SMS
        if (norm.contains("pagar electricidad") || norm.contains("factura electrica") || norm.contains("pagar la luz")) {
            val op = BancaPendingOperation(
                ussdCode = "*444*51#",
                actionDescEs = "pago de electricidad",
                actionDescEn = "electricity bill payment",
                toolUsed = "BANCA_PAY",
                preferInteractiveCall = true
            )
            return beginAuthOrAccountSelection(norm, op, settings, isEs)
        }
        if (norm.contains("pagar telefono") || norm.contains("factura telefonica") || norm.contains("linea fija")) {
            val op = BancaPendingOperation(
                ussdCode = "*444*41#",
                actionDescEs = "pago de teléfono",
                actionDescEn = "phone bill payment",
                toolUsed = "BANCA_PAY",
                preferInteractiveCall = true
            )
            return beginAuthOrAccountSelection(norm, op, settings, isEs)
        }
        if (norm.contains("recarga") && (norm.contains("tarjeta") || norm.contains("targeta") || norm.contains("banca") || norm.contains("cuenta") || norm.contains("celular") || norm.contains("movil"))) {
            val op = BancaPendingOperation(
                ussdCode = "*444*54#",
                actionDescEs = "recarga móvil por Banca Remota",
                actionDescEn = "mobile top-up via Remote Banking",
                toolUsed = "BANCA_PAY",
                preferInteractiveCall = true
            )
            return beginAuthOrAccountSelection(norm, op, settings, isEs)
        }

        // 5. Transfer money to trusted/personal card (*444*45# / *444*45*card*amount#) -> auth + PAGOxMOVIL SMS
        val mentionsCardOrBank = norm.contains("tarjeta") || norm.contains("targeta") ||
            norm.contains("banca") || norm.contains("transfermovil") ||
            norm.contains("cuenta") || norm.contains("banco")
        val wantsTransfer = norm.contains("transfer") || norm.contains("enviar dinero") ||
            norm.contains("mandar dinero") || norm.contains("pasar dinero")
        val matchedTrustedAlias = (settings.bancaTrustedCards + settings.bancaPersonalCards).firstOrNull { card ->
            val a = normalize(card.alias)
            a.length >= 2 && norm.contains(a)
        }
        if (wantsTransfer && (mentionsCardOrBank || matchedTrustedAlias != null)) {
            val amountMatch = Regex("""(\d+(?:[.,]\d+)?)\s*(?:cup|mlc|pesos?|dinero|\$)?""", RegexOption.IGNORE_CASE)
                .findAll(trimmed)
                .mapNotNull { it.groupValues.getOrNull(1) }
                .firstOrNull { it.filter { c -> c.isDigit() }.length in 1..6 }
                .orEmpty()
            val destMatch = Regex("""(?:a\s+la\s+tarjeta\s+de|a\s+la\s+targeta\s+de|a\s+tarjeta|a\s+targeta|a|para|to)\s+([a-zA-Z0-9áéíóúñÁÉÍÓÚÑ\s]{2,40}?)(?=\s+(?:por\s+banca|de|\d+\s*(?:cup|mlc|pesos))|$)""", RegexOption.IGNORE_CASE)
                .find(trimmed)
            val recipient = matchedTrustedAlias?.alias
                ?: destMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            return prepareCardTransferWithAuth(recipient, amountMatch, settings, isEs)
        }

        // 6. Check money in personal card / bank account (*444*46#) -> account selection + auth + PAGOxMOVIL SMS
        val asksCardMoney = norm.contains("saldo") || norm.contains("dinero") ||
            norm.contains("cuanto tengo") || norm.contains("consultar") || norm.contains("comprobar")
        if (asksCardMoney && (mentionsCardOrBank || matchedTrustedAlias != null)) {
            val explicitPersonal = settings.bancaPersonalCards.firstOrNull { card ->
                val a = normalize(card.alias)
                a.length >= 2 && norm.contains(a)
            }
            val op = BancaPendingOperation(
                ussdCode = "*444*46#",
                actionDescEs = "consultar dinero de la tarjeta",
                actionDescEn = "check card balance",
                toolUsed = "BANCA_BALANCE",
                preferInteractiveCall = false
            )
            return if (explicitPersonal != null) {
                startBankAuthenticationForOperation(
                    bank = explicitPersonal.bank,
                    selectedCard = explicitPersonal,
                    pendingOp = op.copy(selectedCard = explicitPersonal, bank = explicitPersonal.bank),
                    settings = settings,
                    isEs = isEs
                )
            } else {
                beginAuthOrAccountSelection(norm, op, settings, isEs)
            }
        }

        if (norm == "banca remota" || norm == "abrir banca remota" || norm == "menu banca") {
            val menuEntry = effectiveUssdCodes(settings, isEs).firstOrNull { it.id == "menu" }
            return etecsaPluginExecutor.executeCubanUssd(
                ussdCode = menuEntry?.code ?: "*444#",
                actionDesc = menuEntry?.functionName ?: if (isEs) "menú de Banca Móvil" else "Mobile Banking menu",
                toolUsed = "BANCA_MENU",
                settings = settings,
                preferInteractiveCall = true
            )
        }

        return PluginExecutionResult(handled = false, message = "")
    }

    suspend fun executeToolTagsIfPresent(
        llmOutput: String,
        settings: AppSettings
    ): String {
        if (!settings.agentEnabled || !settings.bancaPluginEnabled) return llmOutput
        if (!etecsaPluginExecutor.detectCubanNumberInfo(settings).isCubaDetected) return llmOutput
        val matches = BANCA_TOOL_TAG_REGEX.findAll(llmOutput).toList()
        if (matches.isEmpty()) return llmOutput

        val isEs = settings.languageCode.lowercase().startsWith("es")
        val results = mutableListOf<String>()
        for (m in matches) {
            val cmd = m.groupValues[1].trim().uppercase(Locale.US)
            val args = m.groupValues.getOrNull(2)?.split('|')?.map { it.trim() }.orEmpty()
            val exec = when (cmd) {
                "AUTH" -> {
                    val b = args.firstOrNull()?.uppercase(Locale.ROOT).orEmpty()
                    if (b == "LOGOUT") {
                        cancelPendingWorkflow()
                        etecsaPluginExecutor.executeCubanUssd("*444*70#", if (isEs) "cerrar sesión bancaria" else "bank logout", "BANCA_AUTH", settings, true)
                    } else {
                        val bank = b.ifBlank { settings.bancaSelectedBank }
                        launchInteractiveSystemUssd(authCodeForBank(bank), if (isEs) "autenticarse en $bank" else "authenticate $bank", "BANCA_AUTH", settings, isEs)
                    }
                }
                "CARD_BALANCE" -> {
                    val aliasArg = args.firstOrNull().orEmpty()
                    val matched = if (aliasArg.isNotBlank()) {
                        resolveCardFromSelectionInput(aliasArg, settings.bancaPersonalCards)
                    } else null
                    val op = BancaPendingOperation("*444*46#", "consultar dinero de la tarjeta", "check card balance", "BANCA_BALANCE", preferInteractiveCall = false)
                    if (matched != null) {
                        startBankAuthenticationForOperation(matched.bank, matched, op.copy(selectedCard = matched, bank = matched.bank), settings, isEs)
                    } else {
                        beginAuthOrAccountSelection(normalize(aliasArg), op, settings, isEs)
                    }
                }
                "OPERATIONS" -> {
                    val op = BancaPendingOperation("*444*48#", "consultar últimas operaciones", "recent transactions", "BANCA_OPS", preferInteractiveCall = false)
                    beginAuthOrAccountSelection("", op, settings, isEs)
                }
                "TRANSFER" -> prepareCardTransferWithAuth(args.firstOrNull().orEmpty(), args.getOrNull(1).orEmpty(), settings, isEs)
                "PAY" -> when (args.firstOrNull()?.lowercase(Locale.ROOT)) {
                    "mobile", "recarga" -> beginAuthOrAccountSelection("", BancaPendingOperation("*444*54#", "recarga móvil", "mobile top-up", "BANCA_PAY", preferInteractiveCall = true), settings, isEs)
                    "phone", "telefono" -> beginAuthOrAccountSelection("", BancaPendingOperation("*444*41#", "pago factura telefónica", "phone bill", "BANCA_PAY", preferInteractiveCall = true), settings, isEs)
                    else -> beginAuthOrAccountSelection("", BancaPendingOperation("*444*51#", "pago electricidad", "electricity payment", "BANCA_PAY", preferInteractiveCall = true), settings, isEs)
                }
                "LIST_CARDS" -> listCardsResult(settings, isEs)
                "USSD" -> {
                    val code = args.firstOrNull().orEmpty().trim()
                    val label = args.getOrNull(1)?.trim().orEmpty().ifBlank { code }
                    if (code.isNotBlank() && (code.contains('*') || code.contains('#'))) {
                        etecsaPluginExecutor.executeCubanUssd(code, label, "BANCA_USSD", settings, true)
                    } else {
                        PluginExecutionResult(false, "")
                    }
                }
                else -> PluginExecutionResult(false, "")
            }
            if (exec.handled && exec.message.isNotBlank()) {
                results.add(exec.message)
            }
        }
        val stripped = llmOutput.replace(BANCA_TOOL_TAG_REGEX, "").trim()
        return when {
            results.isEmpty() -> stripped
            stripped.isBlank() -> results.joinToString("\n\n")
            else -> "$stripped\n\n${results.joinToString("\n")}"
        }
    }

    suspend fun selectPersonalCardForPendingOperation(
        cardId: String,
        settings: AppSettings
    ): PluginExecutionResult {
        val isEs = settings.languageCode.lowercase().startsWith("es")
        val phase = _workflowPhase.value
        val cards = (phase as? BancaWorkflowPhase.AwaitingAccountSelection)?.cards
            ?: settings.bancaPersonalCards
        val selected = cards.firstOrNull { it.id == cardId }
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) "No se encontró la cuenta bancaria seleccionada." else "Selected bank account not found.",
                toolUsed = "BANCA_ERROR"
            )
        val pendingOp = (phase as? BancaWorkflowPhase.AwaitingAccountSelection)?.pendingOperation
            ?: BancaPendingOperation(
                ussdCode = "*444*46#",
                actionDescEs = "consultar dinero de la tarjeta",
                actionDescEn = "check card balance",
                toolUsed = "BANCA_BALANCE",
                preferInteractiveCall = false
            )
        return startBankAuthenticationForOperation(
            bank = selected.bank,
            selectedCard = selected,
            pendingOp = pendingOp.copy(selectedCard = selected, bank = selected.bank),
            settings = settings,
            isEs = isEs
        )
    }

    suspend fun startBalanceCheckForSpecificCard(
        card: BankCardEntry,
        settings: AppSettings
    ): PluginExecutionResult {
        val isEs = settings.languageCode.lowercase().startsWith("es")
        val op = BancaPendingOperation(
            ussdCode = "*444*46#",
            actionDescEs = "consultar dinero de ${card.alias}",
            actionDescEn = "check balance for ${card.alias}",
            toolUsed = "BANCA_BALANCE",
            selectedCard = card,
            bank = card.bank,
            preferInteractiveCall = false
        )
        return startBankAuthenticationForOperation(card.bank, card, op, settings, isEs)
    }

    suspend fun executeShortcutUssd(
        ussdCode: String,
        label: String,
        settings: AppSettings
    ): PluginExecutionResult {
        val isEs = settings.languageCode.lowercase().startsWith("es")
        val isAuthOrMenu = ussdCode == "*444#" || ussdCode.startsWith("*444*40*") || ussdCode == "*444*70#"
        if (isAuthOrMenu) {
            return launchInteractiveSystemUssd(ussdCode, label, "BANCA_AUTH", settings, isEs)
        }
        val op = BancaPendingOperation(
            ussdCode = ussdCode,
            actionDescEs = label,
            actionDescEn = label,
            toolUsed = if (ussdCode.startsWith("*444*46")) "BANCA_BALANCE" else if (ussdCode.startsWith("*444*45")) "BANCA_TRANSFER" else "BANCA_USSD",
            preferInteractiveCall = ussdCode in setOf("*444*45#", "*444*51#", "*444*54#", "*444*41#")
        )
        return beginAuthOrAccountSelection("", op, settings, isEs)
    }

    suspend fun confirmAlreadyAuthenticatedAndExecute(settings: AppSettings): PluginExecutionResult {
        val phase = _workflowPhase.value as? BancaWorkflowPhase.WaitingPagoXMovilAuthSms
            ?: return PluginExecutionResult(false, "")
        cancelPendingWorkflow()
        return executePendingOperation(phase.pendingOperation, settings)
    }

    fun cancelPendingWorkflow() {
        smsWatchJob?.cancel()
        smsWatchJob = null
        _workflowPhase.value = BancaWorkflowPhase.Idle
    }

    private suspend fun beginAuthOrAccountSelection(
        normPrompt: String,
        pendingOp: BancaPendingOperation,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult {
        val explicitBank = detectExplicitBank(normPrompt)
        val personalCards = settings.bancaPersonalCards

        if (personalCards.size > 1 && explicitBank == null) {
            val matched = personalCards.firstOrNull { card ->
                val a = normalize(card.alias)
                a.length >= 2 && normPrompt.contains(a)
            }
            if (matched != null) {
                return startBankAuthenticationForOperation(
                    bank = matched.bank,
                    selectedCard = matched,
                    pendingOp = pendingOp.copy(selectedCard = matched, bank = matched.bank),
                    settings = settings,
                    isEs = isEs
                )
            }

            _workflowPhase.value = BancaWorkflowPhase.AwaitingAccountSelection(
                cards = personalCards,
                pendingOperation = pendingOp
            )
            val listText = personalCards.mapIndexed { idx, card ->
                "${idx + 1}. **${card.alias}** (${card.bank}) • ${maskCardNumber(card.cardNumber)}"
            }.joinToString("\n")
            val msg = if (isEs) {
                "Tienes varias cuentas/tarjetas personales registradas. ¿Con cuál cuenta deseas ${pendingOp.actionDescEs}?\n\n$listText\n\nToca una cuenta abajo o responde con el número o alias para abrir la autenticación en tu banco."
            } else {
                "You have multiple personal bank accounts/cards saved. Which account do you want to use to ${pendingOp.actionDescEn}?\n\n$listText\n\nTap an account below or reply with its number or alias to open bank authentication."
            }
            return PluginExecutionResult(handled = true, message = msg, toolUsed = "BANCA_SELECT_ACCOUNT")
        }

        val singleCard = personalCards.singleOrNull()
        val chosenBank = explicitBank ?: singleCard?.bank ?: settings.bancaSelectedBank
        return startBankAuthenticationForOperation(
            bank = chosenBank,
            selectedCard = singleCard,
            pendingOp = pendingOp.copy(selectedCard = singleCard, bank = chosenBank),
            settings = settings,
            isEs = isEs
        )
    }

    private suspend fun prepareCardTransferWithAuth(
        recipient: String,
        amount: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult {
        val cleanRec = recipient.trim()
        val normRec = normalize(cleanRec)
        val matchedCard: BankCardEntry? = if (normRec.isNotBlank()) {
            settings.bancaTrustedCards.firstOrNull { normalize(it.alias) == normRec }
                ?: settings.bancaTrustedCards.firstOrNull { normalize(it.alias).contains(normRec) || normRec.contains(normalize(it.alias)) }
                ?: settings.bancaPersonalCards.firstOrNull { normalize(it.alias) == normRec }
                ?: settings.bancaPersonalCards.firstOrNull { normalize(it.alias).contains(normRec) }
        } else null

        val literalDigits = cleanRec.filter { it.isDigit() }
        val targetDigits = when {
            matchedCard != null -> matchedCard.cardNumber.filter { it.isDigit() }
            literalDigits.length >= 12 -> literalDigits
            else -> ""
        }
        val cleanAmount = amount.filter { it.isDigit() }

        if (cleanRec.isNotBlank() && matchedCard == null && targetDigits.isBlank()) {
            return PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "No encontré la tarjeta con alias \"$cleanRec\" en Tarjetas de Personas de Confianza. Agrégala en Modelos → Plugins → Banca Remota o indícame los dígitos de la tarjeta."
                } else {
                    "Could not find trusted card alias \"$cleanRec\" in Remote Banking. Add it in Models → Plugins → Banca Remota."
                },
                toolUsed = "BANCA_TRANSFER"
            )
        }

        val ussd = when {
            targetDigits.length >= 16 && cleanAmount.isNotBlank() -> "*444*45*${targetDigits.take(16)}*$cleanAmount#"
            targetDigits.length >= 16 -> "*444*45*${targetDigits.take(16)}#"
            else -> "*444*45#"
        }
        val targetDesc = when {
            matchedCard != null -> "\"${matchedCard.alias}\" (${maskCardNumber(matchedCard.cardNumber)})"
            targetDigits.isNotBlank() -> maskCardNumber(targetDigits)
            else -> if (isEs) "tarjeta destino" else "destination card"
        }
        val amountTxt = if (cleanAmount.isNotBlank()) " $cleanAmount CUP" else ""
        val op = BancaPendingOperation(
            ussdCode = ussd,
            actionDescEs = "transferir$amountTxt a $targetDesc",
            actionDescEn = "transfer$amountTxt to $targetDesc",
            toolUsed = "BANCA_TRANSFER",
            preferInteractiveCall = ussd == "*444*45#" || ussd.count { it == '*' } < 4
        )
        return beginAuthOrAccountSelection("", op, settings, isEs)
    }

    private suspend fun startBankAuthenticationForOperation(
        bank: String,
        selectedCard: BankCardEntry?,
        pendingOp: BancaPendingOperation,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult {
        smsWatchJob?.cancel()
        val authCode = authCodeForBank(bank)
        val startedAt = System.currentTimeMillis()
        _workflowPhase.value = BancaWorkflowPhase.WaitingPagoXMovilAuthSms(
            bank = bank,
            authUssdCode = authCode,
            selectedCard = selectedCard,
            pendingOperation = pendingOp,
            startedAtMs = startedAt
        )

        val hasReceiveSms = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val hasReadSms = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

        startWatchingForPagoXMovilSms(
            bank = bank,
            pendingOp = pendingOp,
            startedAtMs = startedAt,
            hasSmsPerm = hasReceiveSms || hasReadSms
        )

        val cardLabel = selectedCard?.let { "${it.alias} (${maskCardNumber(it.cardNumber)})" }
            ?: bank
        val smsNoteEs = if (hasReceiveSms || hasReadSms) {
            "\n\nIntroduce tu clave de Telebanca en la ventana interactiva del sistema. Estoy escuchando el SMS de **PAGOxMOVIL** para ejecutar automáticamente `${pendingOp.ussdCode}` (${pendingOp.actionDescEs}) en cuanto te autentiques."
        } else {
            "\n\n⚠️ Falta el permiso de **Lectura directa de SMS** para detectar automáticamente el mensaje de **PAGOxMOVIL**. Concedelo en Modelos → Plugins → Banca Remota."
        }
        val smsNoteEn = if (hasReceiveSms || hasReadSms) {
            "\n\nEnter your PIN in the interactive system window. I am listening for the **PAGOxMOVIL** confirmation SMS to automatically run `${pendingOp.ussdCode}` (${pendingOp.actionDescEn})."
        } else {
            "\n\n⚠️ Grant **Direct SMS reader** permission in Models → Plugins → Remote Banking so I can detect the **PAGOxMOVIL** SMS automatically."
        }

        return launchInteractiveSystemUssd(
            ussdCode = authCode,
            actionDesc = if (isEs) "autenticar $cardLabel en $bank" else "authenticate $cardLabel in $bank",
            toolUsed = "BANCA_AUTH",
            settings = settings,
            isEs = isEs,
            extraNoteEs = smsNoteEs,
            extraNoteEn = smsNoteEn
        )
    }

    private fun startWatchingForPagoXMovilSms(
        bank: String,
        pendingOp: BancaPendingOperation,
        startedAtMs: Long,
        hasSmsPerm: Boolean
    ) {
        smsWatchJob = scope.launch {
            val seenSignatures = mutableSetOf<String>()

            suspend fun handleSmsCandidate(sender: String, body: String): Boolean {
                val sig = "${sender.lowercase(Locale.ROOT)}|${body.take(80)}"
                if (!seenSignatures.add(sig)) return false

                val liveSettings = settingsStoreOrDefault()
                val isEs = liveSettings.languageCode.lowercase().startsWith("es")
                when {
                    isPagoXMovilAuthSuccessSms(sender, body) -> {
                        cancelPendingWorkflow()
                        val confirmedMsg = if (isEs) {
                            "✅ SMS de **PAGOxMOVIL** recibido ($bank): autenticación correcta.\n\n\"$body\"\n\nEjecutando automáticamente `${pendingOp.ussdCode}` (${pendingOp.actionDescEs})..."
                        } else {
                            "✅ **PAGOxMOVIL** SMS received ($bank): authenticated successfully.\n\n\"$body\"\n\nAutomatically executing `${pendingOp.ussdCode}` (${pendingOp.actionDescEn})..."
                        }
                        postSystemUpdateToBancaChat(confirmedMsg, "PAGOxMOVIL_AUTH_OK", liveSettings)
                        val opResult = executePendingOperation(pendingOp, liveSettings)
                        postSystemUpdateToBancaChat(opResult.message, opResult.toolUsed, liveSettings)
                        return true
                    }
                    isPagoXMovilAuthFailureSms(sender, body) -> {
                        cancelPendingWorkflow()
                        val errMsg = if (isEs) {
                            "❌ **PAGOxMOVIL** informó un problema en la autenticación ($bank):\n\n\"$body\"\n\nVuelve a intentarlo cuando estés listo."
                        } else {
                            "❌ **PAGOxMOVIL** reported an authentication error ($bank):\n\n\"$body\""
                        }
                        postSystemUpdateToBancaChat(errMsg, "PAGOxMOVIL_AUTH_ERR", liveSettings)
                        return true
                    }
                }
                return false
            }

            val busJob = launch {
                BancaSmsEventBus.events.collect { sms ->
                    if (sms.timestampMs >= startedAtMs - 5_000L) {
                        if (handleSmsCandidate(sms.sender, sms.body)) {
                            smsWatchJob?.cancel()
                        }
                    }
                }
            }

            val pollJob = if (hasSmsPerm) {
                launch {
                    val deadline = startedAtMs + AUTH_SMS_TIMEOUT_MS
                    while (isActive && System.currentTimeMillis() < deadline) {
                        val recent = queryRecentInboxSms(sinceMs = startedAtMs - 3_000L)
                        for (sms in recent) {
                            if (handleSmsCandidate(sms.sender, sms.body)) {
                                smsWatchJob?.cancel()
                                return@launch
                            }
                        }
                        delay(1_500L)
                    }
                }
            } else null

            delay(AUTH_SMS_TIMEOUT_MS)
            busJob.cancel()
            pollJob?.cancel()
            if (_workflowPhase.value is BancaWorkflowPhase.WaitingPagoXMovilAuthSms) {
                _workflowPhase.value = BancaWorkflowPhase.Idle
                val liveSettings = settingsStoreOrDefault()
                val isEs = liveSettings.languageCode.lowercase().startsWith("es")
                postSystemUpdateToBancaChat(
                    if (isEs) "Tiempo de espera agotado para el SMS de **PAGOxMOVIL**. Si ya te autenticaste, puedes pedir la operación o tocar **Ya me autentiqué**."
                    else "Timed out waiting for **PAGOxMOVIL** SMS.",
                    "BANCA_TIMEOUT",
                    liveSettings
                )
            }
        }
    }

    private suspend fun executePendingOperation(
        op: BancaPendingOperation,
        settings: AppSettings
    ): PluginExecutionResult {
        val isEs = settings.languageCode.lowercase().startsWith("es")
        return etecsaPluginExecutor.executeCubanUssd(
            ussdCode = op.ussdCode,
            actionDesc = if (isEs) op.actionDescEs else op.actionDescEn,
            toolUsed = op.toolUsed,
            settings = settings,
            preferInteractiveCall = op.preferInteractiveCall
        )
    }

    @SuppressLint("MissingPermission")
    private fun queryRecentInboxSms(sinceMs: Long): List<IncomingBankSms> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }
        val list = mutableListOf<IncomingBankSms>()
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(sinceMs.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                var count = 0
                while (cursor.moveToNext() && count < 10) {
                    count++
                    val sender = if (addrIdx >= 0) cursor.getString(addrIdx).orEmpty() else ""
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx).orEmpty() else ""
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    if (body.isNotBlank()) {
                        list.add(IncomingBankSms(sender.trim(), body.trim(), date))
                    }
                }
            }
        }
        return list
    }

    private fun isPagoXMovilAuthSuccessSms(sender: String, body: String): Boolean {
        val sNorm = normalize(sender)
        val bNorm = normalize(body)
        val isFromPagoXMovil = sNorm.contains("pagoxmovil") ||
            bNorm.contains("pagoxmovil") ||
            bNorm.contains("transfermovil")
        if (!isFromPagoXMovil) return false
        val hasErrorWord = bNorm.contains("incorrect") || bNorm.contains("error") ||
            bNorm.contains("no se pudo") || bNorm.contains("bloquead") ||
            bNorm.contains("fallo") || bNorm.contains("no autenticad")
        if (hasErrorWord) return false
        return bNorm.contains("autenticad") ||
            bNorm.contains("sesion iniciada") ||
            bNorm.contains("bienvenido") ||
            bNorm.contains("correctamente")
    }

    private fun isPagoXMovilAuthFailureSms(sender: String, body: String): Boolean {
        val sNorm = normalize(sender)
        val bNorm = normalize(body)
        val isFromPagoXMovil = sNorm.contains("pagoxmovil") || bNorm.contains("pagoxmovil")
        if (!isFromPagoXMovil) return false
        return bNorm.contains("incorrect") || bNorm.contains("bloquead") ||
            bNorm.contains("no autenticad") || bNorm.contains("error")
    }

    private suspend fun settingsStoreOrDefault(): AppSettings {
        return settingsStore?.settings?.first() ?: AppSettings()
    }

    @SuppressLint("MissingPermission")
    private suspend fun launchInteractiveSystemUssd(
        ussdCode: String,
        actionDesc: String,
        toolUsed: String,
        settings: AppSettings,
        isEs: Boolean,
        extraNoteEs: String = "",
        extraNoteEn: String = ""
    ): PluginExecutionResult {
        val baseResult = etecsaPluginExecutor.executeCubanUssd(
            ussdCode = ussdCode,
            actionDesc = actionDesc,
            toolUsed = toolUsed,
            settings = settings,
            preferInteractiveCall = true
        )
        val note = if (isEs) extraNoteEs else extraNoteEn
        return baseResult.copy(message = baseResult.message + note)
    }

    private fun resolveCardFromSelectionInput(raw: String, cards: List<BankCardEntry>): BankCardEntry? {
        if (cards.isEmpty()) return null
        val trimmed = raw.trim()
        val norm = normalize(trimmed)
        val idxNum = trimmed.filter { it.isDigit() }.takeIf { it == trimmed && it.isNotEmpty() }?.toIntOrNull()
        if (idxNum != null && idxNum in 1..cards.size) {
            return cards[idxNum - 1]
        }
        val digits = trimmed.filter { it.isDigit() }
        return cards.firstOrNull { normalize(it.alias) == norm }
            ?: cards.firstOrNull {
                val a = normalize(it.alias)
                a.length >= 2 && (norm.contains(a) || a.contains(norm))
            }
            ?: if (digits.length >= 4) {
                cards.firstOrNull { it.cardNumber.endsWith(digits.takeLast(4)) }
            } else {
                cards.firstOrNull { norm == normalize(it.bank) }
            }
    }

    private fun detectExplicitBank(norm: String): String? = when {
        norm.contains("bandec") -> "BANDEC"
        Regex("""\bbpa\b""").containsMatchIn(norm) || norm.contains("banco popular") -> "BPA"
        norm.contains("banmet") || norm.contains("metropolitano") -> "BANMET"
        else -> null
    }

    private fun listCardsResult(settings: AppSettings, isEs: Boolean): PluginExecutionResult {
        val personal = if (settings.bancaPersonalCards.isEmpty()) {
            if (isEs) "• Sin tarjetas personales guardadas." else "• No personal cards saved."
        } else {
            settings.bancaPersonalCards.joinToString("\n") {
                "• ${it.alias} (${it.bank}): ${maskCardNumber(it.cardNumber)}"
            }
        }
        val trusted = if (settings.bancaTrustedCards.isEmpty()) {
            if (isEs) "• Sin tarjetas de personas de confianza guardadas." else "• No trusted cards saved."
        } else {
            settings.bancaTrustedCards.joinToString("\n") {
                "• ${it.alias} (${it.bank}): ${maskCardNumber(it.cardNumber)}"
            }
        }
        val msg = if (isEs) {
            "Tarjetas Personales:\n$personal\n\nTarjetas de Personas de Confianza:\n$trusted"
        } else {
            "Personal Cards:\n$personal\n\nTrusted Cards:\n$trusted"
        }
        return PluginExecutionResult(handled = true, message = msg, toolUsed = "BANCA_CARDS")
    }

    fun dialUssd(ussdCode: String): Result<Unit> = runCatching {
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(ussdCode)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(dialIntent)
    }

    private fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
