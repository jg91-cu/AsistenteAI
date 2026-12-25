package com.example.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ExecutionMode
import com.example.data.local.MessageRole
import com.example.data.local.AsistenteAiDatabase
import com.example.data.prefs.AppSettings
import com.example.data.prefs.EtecsaSpecialNumber
import com.example.data.prefs.EtecsaUssdEntry
import com.example.ui.i18n.stringsForLanguage
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

data class CubaDetectionStatus(
    val isCubaDetected: Boolean = false,
    val detectedNumber: String = "",
    val carrierLabel: String = "",
    val reason: String = ""
)

data class EtecsaUssdShortcut(
    val id: String,
    val code: String,
    val titleEs: String,
    val titleEn: String,
    val category: String
)

class EtecsaPluginExecutor(
    private val context: Context,
    private val database: AsistenteAiDatabase? = null,
    private val localInferenceEngine: LocalInferenceEngine? = null
) {
    companion object {
        const val ETECSA_CHAT_SESSION_ID = "etecsa_services_chat"
        private val ETECSA_TOOL_TAG_REGEX = Regex("""\[{1,2}\s*ETECSA\s*:\s*([A-Za-z_]+)(?:\s*\|\s*([^\]]*))?\s*]{1,2}""", RegexOption.IGNORE_CASE)

        val REGISTERED_USSD_CODES: List<EtecsaUssdShortcut> = listOf(
            EtecsaUssdShortcut("saldo", "*222#", "Saldo principal", "Main balance", "balance"),
            EtecsaUssdShortcut("datos", "*222*328#", "Consultar datos (MB)", "Check data (MB)", "balance"),
            EtecsaUssdShortcut("bono", "*222*266#", "Consultar bono", "Check bonus", "balance"),
            EtecsaUssdShortcut("minutos", "*222*869#", "Consultar voz", "Check voice minutes", "balance"),
            EtecsaUssdShortcut("sms", "*222*767#", "Consultar SMS", "Check SMS balance", "balance"),
            EtecsaUssdShortcut("planes_menu", "*133#", "Planes y paquetes", "Plans & packages", "plans"),
            EtecsaUssdShortcut("planes_datos", "*133*5#", "Planes de datos / Combos", "Data plans / Combos", "plans"),
            EtecsaUssdShortcut("paquetes_datos", "*133*1#", "Paquetes de datos", "Data packages", "plans"),
            EtecsaUssdShortcut("planes_voz", "*133*2#", "Planes de voz", "Voice plans", "plans"),
            EtecsaUssdShortcut("planes_sms", "*133*3#", "Planes de SMS", "SMS plans", "plans"),
            EtecsaUssdShortcut("transfer_menu", "*234#", "Transferir saldo (Menú)", "Transfer balance (Menu)", "transfer")
        )

        fun defaultUssdEntries(isEs: Boolean): List<EtecsaUssdEntry> =
            REGISTERED_USSD_CODES.map { shortcut ->
                EtecsaUssdEntry(
                    id = shortcut.id,
                    code = shortcut.code,
                    functionName = if (isEs) shortcut.titleEs else shortcut.titleEn,
                    category = shortcut.category
                )
            }

        fun effectiveUssdCodes(settings: AppSettings, isEs: Boolean): List<EtecsaUssdEntry> =
            if (settings.etecsaUssdCustomized) settings.etecsaUssdCodes
            else defaultUssdEntries(isEs)
    }

    suspend fun ensureEtecsaChatSession(settings: AppSettings): ChatSessionEntity {
        val dao = database?.chatDao()
            ?: error("Database unavailable for ETECSA chat session")
        val existing = dao.getSessionById(ETECSA_CHAT_SESSION_ID)
        if (existing != null) return existing

        val str = stringsForLanguage(settings.languageCode)
        val created = ChatSessionEntity(
            id = ETECSA_CHAT_SESSION_ID,
            title = str.etecsaChatSessionTitle,
            mode = ExecutionMode.HYBRID.name,
            modelName = "ETECSA USSD • Local AI",
            systemPrompt = buildPromptCapabilitiesBlock(settings).ifBlank {
                "Dedicated Cuban ETECSA services assistant."
            },
            isPinned = true
        )
        dao.upsertSession(created)
        dao.upsertMessage(
            ChatMessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = ETECSA_CHAT_SESSION_ID,
                role = MessageRole.ASSISTANT.name,
                content = str.etecsaChatWelcome,
                modelLabel = "Servicios ETECSA",
                timestamp = System.currentTimeMillis()
            )
        )
        return created
    }

    suspend fun logServiceActionToEtecsaChat(
        userActionText: String,
        assistantResultText: String,
        toolUsed: String,
        settings: AppSettings
    ) {
        val dao = database?.chatDao() ?: return
        val session = ensureEtecsaChatSession(settings)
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

    @SuppressLint("MissingPermission", "HardwareIds")
    fun detectCubanNumberInfo(settings: AppSettings): CubaDetectionStatus {
        val tm = runCatching { context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull()
        val simIso = runCatching { tm?.simCountryIso?.trim()?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")
        val netIso = runCatching { tm?.networkCountryIso?.trim()?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")
        val simOp = runCatching { tm?.simOperator?.trim().orEmpty() }.getOrDefault("")
        val netOp = runCatching { tm?.networkOperator?.trim().orEmpty() }.getOrDefault("")
        val simName = runCatching { tm?.simOperatorName?.trim().orEmpty() }.getOrDefault("")
        val netName = runCatching { tm?.networkOperatorName?.trim().orEmpty() }.getOrDefault("")

        val hasPhoneNumPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_NUMBERS
        ) == PackageManager.PERMISSION_GRANTED
        val hasPhoneStatePerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        var detectedSimNumber = ""
        var subCubaDetected = false
        var subCarrier = ""

        if (hasPhoneNumPerm || hasPhoneStatePerm) {
            runCatching {
                val line1 = tm?.line1Number?.trim().orEmpty()
                if (isExplicitCubanPhone(line1)) {
                    detectedSimNumber = formatCubanDisplayNumber(line1)
                    subCubaDetected = true
                }
            }
            runCatching {
                val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                val subs = sm?.activeSubscriptionInfoList.orEmpty()
                for (sub in subs) {
                    val cIso = sub.countryIso?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val mccStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        sub.mccString.orEmpty()
                    } else {
                        ""
                    }
                    val carrier = sub.carrierName?.toString()?.trim().orEmpty()
                    if (cIso == "cu" || mccStr == "368" ||
                        carrier.contains("cubacel", ignoreCase = true) ||
                        carrier.contains("etecsa", ignoreCase = true)
                    ) {
                        subCubaDetected = true
                        if (subCarrier.isBlank() && carrier.isNotBlank()) subCarrier = carrier
                    }
                    val rawSubNum = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        runCatching { sm?.getPhoneNumber(sub.subscriptionId) }.getOrNull().orEmpty()
                    } else {
                        @Suppress("DEPRECATION")
                        sub.number.orEmpty()
                    }
                    if (isExplicitCubanPhone(rawSubNum)) {
                        subCubaDetected = true
                        if (detectedSimNumber.isBlank()) {
                            detectedSimNumber = formatCubanDisplayNumber(rawSubNum)
                        }
                    }
                }
            }
        }

        val telephonyCuba = simIso == "cu" ||
            netIso == "cu" ||
            simOp.startsWith("368") ||
            netOp.startsWith("368") ||
            simName.contains("cubacel", ignoreCase = true) ||
            simName.contains("etecsa", ignoreCase = true) ||
            netName.contains("cubacel", ignoreCase = true) ||
            netName.contains("etecsa", ignoreCase = true)

        val savedMyNumIsCuba = isExplicitCubanPhone(settings.etecsaMyNumber)
        var contactCubaNum = ""
        val hasContactsPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!telephonyCuba && !subCubaDetected && !savedMyNumIsCuba && hasContactsPerm) {
            contactCubaNum = findFirstCubanContactNumber().orEmpty()
        }

        val isDetected = telephonyCuba || subCubaDetected || savedMyNumIsCuba || contactCubaNum.isNotBlank()
        val bestNumber = when {
            detectedSimNumber.isNotBlank() -> detectedSimNumber
            savedMyNumIsCuba -> formatCubanDisplayNumber(settings.etecsaMyNumber)
            contactCubaNum.isNotBlank() -> formatCubanDisplayNumber(contactCubaNum)
            else -> ""
        }
        val carrier = listOf(subCarrier, simName, netName)
            .firstOrNull { it.isNotBlank() }
            ?: if (isDetected) "Cubacel • ETECSA (+53)" else ""
        val reason = when {
            telephonyCuba -> "SIM/Red Cuba (MCC 368)"
            subCubaDetected -> "Número SIM +53"
            savedMyNumIsCuba -> "Mi Número (+53)"
            contactCubaNum.isNotBlank() -> "Número +53 en dispositivo"
            else -> ""
        }
        return CubaDetectionStatus(
            isCubaDetected = isDetected,
            detectedNumber = bestNumber,
            carrierLabel = carrier,
            reason = reason
        )
    }

    private fun findFirstCubanContactNumber(): String? {
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER)
        return runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { cursor ->
                val idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                var checked = 0
                while (cursor.moveToNext() && checked < 300) {
                    checked++
                    val num = if (idx >= 0) cursor.getString(idx).orEmpty().trim() else ""
                    if (isExplicitCubanPhone(num)) {
                        return@use num
                    }
                }
                null
            }
        }.getOrNull()
    }

    fun isExplicitCubanPhone(raw: String): Boolean {
        val compact = raw.filter { it.isDigit() || it == '+' }
        if (compact.isBlank()) return false
        return when {
            compact.startsWith("+53") -> compact.drop(3).length in 6..8
            compact.startsWith("0053") -> compact.drop(4).length in 6..8
            compact.startsWith("53") && compact.length == 10 &&
                (compact[2] == '5' || compact[2] == '6' || compact[2] == '7') -> true
            else -> false
        }
    }

    fun extractCuban8DigitMobile(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        val local = when {
            digits.startsWith("0053") && digits.length >= 12 -> digits.drop(4)
            digits.startsWith("53") && digits.length == 10 -> digits.drop(2)
            digits.length == 8 -> digits
            else -> return null
        }
        return if (local.length == 8 && (local.startsWith("5") || local.startsWith("6"))) local else null
    }

    fun formatCubanDisplayNumber(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return when {
            digits.startsWith("0053") && digits.length >= 10 -> "+53 ${digits.drop(4)}"
            digits.startsWith("53") && digits.length in 8..10 -> "+53 ${digits.drop(2)}"
            digits.length == 8 -> "+53 $digits"
            else -> raw.trim()
        }
    }

    fun isServiceRequest(rawPrompt: String, settings: AppSettings): Boolean {
        if (!settings.agentEnabled || !settings.etecsaPluginEnabled) return false
        if (!detectCubanNumberInfo(settings).isCubaDetected) return false
        return matchesEtecsaKeywords(rawPrompt, settings)
    }

    fun isPromptRelatedToEtecsa(
        rawPrompt: String,
        settings: AppSettings,
        lastAssistantMessage: String? = null
    ): Boolean {
        if (matchesEtecsaKeywords(rawPrompt, settings)) return true
        val norm = normalize(rawPrompt)
        if (norm.isBlank()) return false

        // Follow-up answers inside the ETECSA chat (e.g., PIN, CUP amount, 8-digit phone, or alias)
        val lastNorm = lastAssistantMessage?.let { normalize(it) }.orEmpty()
        val assistantAskedTransferDetails = lastNorm.contains("234") ||
            lastNorm.contains("clave de 4 digitos") ||
            lastNorm.contains("monto en cup") ||
            lastNorm.contains("destinatario") ||
            lastNorm.contains("transferir")
        if (assistantAskedTransferDetails && rawPrompt.trim().length <= 45) {
            val digitsOnly = rawPrompt.filter { it.isDigit() }
            if (digitsOnly.length == 4 || extractCuban8DigitMobile(rawPrompt) != null ||
                norm.contains("clave") || norm.contains("pin") || norm.contains("cup") || norm.contains("pesos")
            ) {
                return true
            }
            if (settings.etecsaSpecialNumbers.any { sp ->
                    val a = normalize(sp.alias)
                    a.length >= 2 && norm.contains(a)
                }
            ) {
                return true
            }
        }
        return false
    }

    private fun matchesEtecsaKeywords(rawPrompt: String, settings: AppSettings): Boolean {
        val norm = normalize(rawPrompt)
        if (norm.isBlank()) return false
        val aliasHit = settings.etecsaSpecialNumbers.any { sp ->
            val a = normalize(sp.alias)
            a.length >= 2 && norm.contains(a) &&
                (norm.contains("saldo") || norm.contains("transfer") || norm.contains("pasar") ||
                    norm.contains("enviar") || norm.contains("recarg"))
        }
        if (aliasHit) return true

        val customUssdHit = settings.etecsaUssdCustomized && settings.etecsaUssdCodes.any { entry ->
            val fn = normalize(entry.functionName)
            (fn.length >= 4 && norm.contains(fn)) ||
                (entry.code.length >= 4 && norm.contains(entry.code.lowercase(Locale.ROOT)))
        }
        if (customUssdHit) return true

        return norm.contains("etecsa") || norm.contains("cubacel") || norm.contains("nauta") ||
            norm.contains("222") || norm.contains("133") || norm.contains("234") ||
            norm.contains("comprobar saldo") || norm.contains("consultar saldo") ||
            norm.contains("revisar saldo") || norm.contains("cuanto saldo") ||
            norm.contains("cuanto tengo de saldo") || norm.contains("ver saldo") ||
            norm.contains("mi saldo") || norm == "saldo" ||
            norm.contains("transferir saldo") || norm.contains("transfiere saldo") ||
            norm.contains("pasar saldo") || norm.contains("enviar saldo") ||
            norm.contains("plan de datos") || norm.contains("planes de datos") ||
            norm.contains("paquete de datos") || norm.contains("paquetes de datos") ||
            norm.contains("bono etecsa") || norm.contains("consultar bono") ||
            norm.contains("consultar datos") || norm.contains("consultar voz") ||
            norm.contains("consultar minutos") || norm.contains("consultar sms") ||
            norm.contains("numeros especiales") || norm.contains("mi numero") ||
            norm.contains("megas") ||
            ((norm.contains("saldo") || norm.contains("recarg") || norm.contains("bolsa")) &&
                (norm.contains("consult") || norm.contains("transfer") || norm.contains("comprar") ||
                    norm.contains("activar") || norm.contains("revis") || norm.contains("ver")))
    }

    fun buildPromptCapabilitiesBlock(settings: AppSettings): String {
        if (!settings.agentEnabled || !settings.etecsaPluginEnabled) return ""
        val status = detectCubanNumberInfo(settings)
        if (!status.isCubaDetected) return ""

        val isEs = settings.languageCode.lowercase().startsWith("es")
        val myNum = settings.etecsaMyNumber.ifBlank { status.detectedNumber }.ifBlank { "No configurado" }
        val hasSavedPin = settings.etecsaTransferPin.filter { it.isDigit() }.length == 4
        val specialsDesc = if (settings.etecsaSpecialNumbers.isEmpty()) {
            "Ninguno guardado aún"
        } else {
            settings.etecsaSpecialNumbers.joinToString("; ") { "${it.alias} -> ${it.phoneNumber}" }
        }
        val configuredUssds = effectiveUssdCodes(settings, isEs)
        val ussdListDesc = if (configuredUssds.isEmpty()) {
            "None configured"
        } else {
            configuredUssds.joinToString("; ") { "${it.functionName}: ${it.code}" }
        }
        return """
[ACTIVE PLUGIN: SERVICIOS ETECSA (CUBA)]
My Cuban number: $myNum
Saved transfer PIN: ${if (hasSavedPin) "YES (app auto-fills it on transfer, never ask user for PIN)" else "NO"}
Special numbers (alias -> phone): $specialsDesc
Configured USSD codes: $ussdListDesc
Available ETECSA USSD tools (emit ONE tag when requested; app automatically dials USSD, reads response & summarizes):
- Check balance/bonuses/data/minutes/sms: [[ETECSA:BALANCE|saldo|datos|bono|minutos|sms]]
- Buy data plans / combos / packages: [[ETECSA:PLANS|menu|datos|combos|voz|sms]]
- Transfer balance (*234*1*num*pin*amount# using saved PIN automatically if available): [[ETECSA:TRANSFER|alias_or_phone|amount_cup]]
- Execute a specific configured USSD code: [[ETECSA:USSD|code|function_name]]
- Read my saved ETECSA number: [[ETECSA:MY_NUMBER]]
- List ETECSA special numbers/aliases: [[ETECSA:SPECIAL_NUMBERS]]
Keep surrounding text brief; the app executes the tag and appends the real USSD summary.
""".trim()
    }

    suspend fun tryHandleDirectCommand(
        rawPrompt: String,
        settings: AppSettings
    ): PluginExecutionResult {
        if (!settings.agentEnabled || !settings.etecsaPluginEnabled) {
            return PluginExecutionResult(handled = false, message = "")
        }
        val detection = detectCubanNumberInfo(settings)
        if (!detection.isCubaDetected) {
            return PluginExecutionResult(handled = false, message = "")
        }
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return PluginExecutionResult(handled = false, message = "")
        val norm = normalize(trimmed)
        val isEs = settings.languageCode.lowercase().startsWith("es")

        // 1. My Number queries
        if (norm.contains("mi numero") || norm.contains("cual es mi telefono") || norm == "my number" || norm.contains("what is my number")) {
            val num = settings.etecsaMyNumber.ifBlank { detection.detectedNumber }
            val msg = if (num.isNotBlank()) {
                if (isEs) "Tu número registrado en Servicios ETECSA es: $num."
                else "Your registered ETECSA number is: $num."
            } else {
                if (isEs) "Aún no tienes guardado \"Mi Número\" en Servicios ETECSA. Configúralo en Modelos → Plugins → Servicios ETECSA."
                else "You haven't saved \"My Number\" in ETECSA Services yet. Set it in Models → Plugins → ETECSA Services."
            }
            return PluginExecutionResult(handled = true, message = msg, toolUsed = "ETECSA_MY_NUMBER")
        }

        // 2. Special numbers list queries
        if (norm.contains("numeros especiales") || norm.contains("alias de etecsa") || norm.contains("special numbers")) {
            return listSpecialNumbersResult(settings, isEs)
        }

        // 3. Transfer balance (*234*1*dest*pin*amount# or *234#)
        val isTransfer = norm.contains("transfiere") || norm.contains("transferir") ||
            norm.contains("pasar saldo") || norm.contains("enviar saldo") || norm.contains("mandar saldo")
        if (isTransfer && (norm.contains("saldo") || norm.contains("etecsa") || norm.contains("cup") ||
                norm.contains("pesos") || norm.contains("balance") || norm.contains("234") ||
                norm == "transfiere saldo" || norm == "transferir saldo")
        ) {
            return handleTransferCommand(trimmed, settings, isEs)
        }

        // 4. Buy data plans / packages (*133# / *133*5# / *133*1# / *133*2# / *133*3#)
        val wantsBuyPlan = (norm.contains("comprar") || norm.contains("compra") || norm.contains("adquirir") ||
            norm.contains("activar") || norm.contains("ver") || norm.contains("abre") || norm.contains("buy") || norm.contains("open")) &&
            (norm.contains("plan de datos") || norm.contains("planes de datos") || norm.contains("paquete") ||
                norm.contains("bolsa") || norm.contains("combo") || norm.contains("plan de voz") ||
                norm.contains("plan de sms") || norm.contains("etecsa") || norm.contains("datos moviles") || norm.contains("megas"))
        if (wantsBuyPlan || norm.contains("plan de datos") || norm.contains("planes de datos") || norm.contains("paquete de datos")) {
            val type = when {
                norm.contains("voz") || norm.contains("minuto") || norm.contains("voice") -> "voz"
                norm.contains("sms") || norm.contains("mensaj") -> "sms"
                norm.contains("combo") -> "combos"
                norm.contains("dato") || norm.contains("mega") || norm.contains("data") || norm.contains("lte") -> "datos"
                else -> "menu"
            }
            return openPlansUssd(type, settings, isEs)
        }

        // 5. Check balance / data / bonus / minutes / sms (*222# and subcodes)
        val asksBalance = (norm.contains("saldo") || norm.contains("bono") || norm.contains("megas") ||
            norm.contains("etecsa") || norm.contains("222") ||
            ((norm.contains("datos") || norm.contains("minutos") || norm.contains("sms")) &&
                (norm.contains("comprobar") || norm.contains("consultar") || norm.contains("revisar") ||
                    norm.contains("ver") || norm.contains("cuanto") || norm.contains("cuantos") || norm.contains("check"))))
        if (asksBalance) {
            val type = when {
                norm.contains("datos") || norm.contains("mega") || norm.contains("mb") || norm.contains("328") -> "datos"
                norm.contains("bono") || norm.contains("266") -> "bono"
                norm.contains("minuto") || norm.contains("voz") || norm.contains("869") -> "minutos"
                norm.contains("sms") || norm.contains("767") -> "sms"
                else -> "saldo"
            }
            return openBalanceUssd(type, settings, isEs)
        }

        // 6. Match any custom/configured USSD code by function name or explicit code
        val matchedCustom = effectiveUssdCodes(settings, isEs).firstOrNull { entry ->
            val fnNorm = normalize(entry.functionName)
            val codeLower = entry.code.trim().lowercase(Locale.ROOT)
            (codeLower.length >= 4 && trimmed.lowercase(Locale.ROOT).contains(codeLower)) ||
                (entry.category == "custom" && fnNorm.length >= 4 && norm.contains(fnNorm))
        }
        if (matchedCustom != null) {
            return executeUssdAction(matchedCustom.code, matchedCustom.functionName, settings)
        }

        return PluginExecutionResult(handled = false, message = "")
    }

    suspend fun executeToolTagsIfPresent(
        llmOutput: String,
        settings: AppSettings
    ): String {
        if (!settings.agentEnabled || !settings.etecsaPluginEnabled) return llmOutput
        if (!detectCubanNumberInfo(settings).isCubaDetected) return llmOutput
        val matches = ETECSA_TOOL_TAG_REGEX.findAll(llmOutput).toList()
        if (matches.isEmpty()) return llmOutput

        val isEs = settings.languageCode.lowercase().startsWith("es")
        val results = mutableListOf<String>()
        for (m in matches) {
            val cmd = m.groupValues[1].trim().uppercase(Locale.US)
            val args = m.groupValues.getOrNull(2)?.split('|')?.map { it.trim() }.orEmpty()
            val exec = when (cmd) {
                "BALANCE" -> openBalanceUssd(args.firstOrNull().orEmpty(), settings, isEs)
                "PLANS" -> openPlansUssd(args.firstOrNull().orEmpty(), settings, isEs)
                "TRANSFER" -> prepareTransferUssd(
                    recipient = args.firstOrNull().orEmpty(),
                    amount = args.getOrNull(1).orEmpty(),
                    pin = args.getOrNull(2).orEmpty(),
                    settings = settings,
                    isEs = isEs
                )
                "MY_NUMBER" -> {
                    val num = settings.etecsaMyNumber.ifBlank { detectCubanNumberInfo(settings).detectedNumber }
                    PluginExecutionResult(
                        handled = true,
                        message = if (num.isNotBlank()) {
                            if (isEs) "Mi Número ETECSA: $num" else "My ETECSA Number: $num"
                        } else {
                            if (isEs) "No hay Mi Número guardado en Servicios ETECSA." else "No saved My Number in ETECSA Services."
                        },
                        toolUsed = "ETECSA_MY_NUMBER"
                    )
                }
                "SPECIAL_NUMBERS" -> listSpecialNumbersResult(settings, isEs)
                "USSD" -> {
                    val code = args.firstOrNull().orEmpty().trim()
                    val label = args.getOrNull(1)?.trim().orEmpty().ifBlank { code }
                    if (code.isNotBlank() && (code.contains('*') || code.contains('#'))) {
                        executeUssdAction(code, label, settings)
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
        val stripped = llmOutput.replace(ETECSA_TOOL_TAG_REGEX, "").trim()
        return when {
            results.isEmpty() -> stripped
            stripped.isBlank() -> results.joinToString("\n\n")
            else -> "$stripped\n\n${results.joinToString("\n")}"
        }
    }

    suspend fun executeUssdAction(
        ussdCode: String,
        actionDesc: String,
        settings: AppSettings
    ): PluginExecutionResult {
        val isEs = settings.languageCode.lowercase().startsWith("es")
        val toolUsed = when {
            ussdCode.startsWith("*222") -> "ETECSA_BALANCE"
            ussdCode.startsWith("*133") -> "ETECSA_PLANS"
            ussdCode.startsWith("*234") -> "ETECSA_TRANSFER"
            else -> "ETECSA_USSD"
        }
        val isInteractiveMenu = ussdCode == "*133#" || ussdCode == "*234#" ||
            (ussdCode.startsWith("*133*") && ussdCode.count { it == '*' } <= 2)
        return executeUssdAndSummarize(
            ussdCode = ussdCode,
            actionDesc = actionDesc,
            toolUsed = toolUsed,
            settings = settings,
            isEs = isEs,
            preferInteractiveCall = isInteractiveMenu
        )
    }

    suspend fun openBalanceUssd(type: String, settings: AppSettings, isEs: Boolean): PluginExecutionResult {
        val (id, defaultCode, defaultLabelEs, defaultLabelEn) = when (type.lowercase(Locale.ROOT).trim()) {
            "datos", "data", "mb", "megas" -> listOf("datos", "*222*328#", "consulta de datos (MB)", "data balance (MB)")
            "bono", "bonus" -> listOf("bono", "*222*266#", "consulta de bono", "bonus balance")
            "minutos", "voz", "voice", "minutes" -> listOf("minutos", "*222*869#", "consulta de minutos de voz", "voice minutes")
            "sms" -> listOf("sms", "*222*767#", "consulta de paquetes SMS", "SMS balance")
            else -> listOf("saldo", "*222#", "saldo principal ETECSA", "ETECSA main balance")
        }
        val configured = effectiveUssdCodes(settings, isEs).firstOrNull { it.id == id }
        val code = configured?.code?.takeIf { it.isNotBlank() } ?: defaultCode
        val actionDesc = configured?.functionName?.takeIf { it.isNotBlank() } ?: if (isEs) defaultLabelEs else defaultLabelEn
        return executeUssdAndSummarize(
            ussdCode = code,
            actionDesc = actionDesc,
            toolUsed = "ETECSA_BALANCE",
            settings = settings,
            isEs = isEs,
            preferInteractiveCall = false
        )
    }

    suspend fun openPlansUssd(type: String, settings: AppSettings, isEs: Boolean): PluginExecutionResult {
        val (id, defaultCode, defaultLabelEs, defaultLabelEn) = when (type.lowercase(Locale.ROOT).trim()) {
            "combos", "planes_datos" -> listOf("planes_datos", "*133*5#", "compra de planes de datos y combos", "data plans & combos")
            "datos", "data", "paquetes" -> listOf("paquetes_datos", "*133*1#", "paquetes de datos ETECSA", "ETECSA data packages")
            "voz", "voice", "minutos" -> listOf("planes_voz", "*133*2#", "planes de voz ETECSA", "ETECSA voice plans")
            "sms" -> listOf("planes_sms", "*133*3#", "planes de SMS ETECSA", "ETECSA SMS plans")
            else -> listOf("planes_menu", "*133#", "menú de compra de planes y paquetes ETECSA", "ETECSA plans & packages menu")
        }
        val configured = effectiveUssdCodes(settings, isEs).firstOrNull { it.id == id }
        val code = configured?.code?.takeIf { it.isNotBlank() } ?: defaultCode
        val actionDesc = configured?.functionName?.takeIf { it.isNotBlank() } ?: if (isEs) defaultLabelEs else defaultLabelEn
        return executeUssdAndSummarize(
            ussdCode = code,
            actionDesc = actionDesc,
            toolUsed = "ETECSA_PLANS",
            settings = settings,
            isEs = isEs,
            preferInteractiveCall = true
        )
    }

    private suspend fun handleTransferCommand(
        trimmed: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult {
        val pinMatch = Regex("""(?:clave|pin|c[oó]digo)\s*(?:es\s+|:?\s*)(\d{4})""", RegexOption.IGNORE_CASE)
            .find(trimmed)
        val pin = pinMatch?.groupValues?.getOrNull(1).orEmpty()

        val amountMatch = Regex("""(\d+(?:[.,]\d+)?)\s*(?:cup|pesos?|saldo|\$)?""", RegexOption.IGNORE_CASE)
            .findAll(trimmed)
            .mapNotNull { it.groupValues.getOrNull(1) }
            .firstOrNull { candidate ->
                val clean = candidate.filter { it.isDigit() }
                clean.isNotEmpty() && clean != pin && clean.length < 7
            }.orEmpty()

        val destMatch = Regex("""(?:a|para|to)\s+([a-zA-Z0-9áéíóúñÁÉÍÓÚÑ\+\s]{2,40}?)(?=\s+(?:clave|pin|c[oó]digo|de|\d+\s*(?:cup|pesos))|$)""", RegexOption.IGNORE_CASE)
            .find(trimmed)
        val recipient = destMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()

        if (recipient.isBlank() && amountMatch.isBlank() && pin.isBlank()) {
            return executeUssdAndSummarize(
                ussdCode = "*234#",
                actionDesc = if (isEs) "transferencia de saldo ETECSA" else "ETECSA balance transfer",
                toolUsed = "ETECSA_TRANSFER",
                settings = settings,
                isEs = isEs,
                preferInteractiveCall = true
            )
        }

        return prepareTransferUssd(recipient, amountMatch, pin, settings, isEs)
    }

    suspend fun prepareTransferUssd(
        recipient: String,
        amount: String,
        pin: String,
        settings: AppSettings,
        isEs: Boolean
    ): PluginExecutionResult {
        if (recipient.isBlank()) {
            return executeUssdAndSummarize(
                ussdCode = "*234#",
                actionDesc = if (isEs) "transferencia de saldo ETECSA" else "ETECSA balance transfer",
                toolUsed = "ETECSA_TRANSFER",
                settings = settings,
                isEs = isEs,
                preferInteractiveCall = true
            )
        }

        val resolved = resolveRecipientNumber(recipient, settings)
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "No encontré a \"$recipient\" ni en Números Especiales ni en Contactos. Agrégalo en Modelos → Plugins → Servicios ETECSA → Números Especiales o indícame el número de 8 dígitos."
                } else {
                    "Could not find \"$recipient\" in Special Numbers or Contacts. Add it in Models → Plugins → ETECSA Services → Special Numbers or specify the 8-digit number."
                },
                toolUsed = "ETECSA_TRANSFER"
            )

        val cuban8 = extractCuban8DigitMobile(resolved.phone)
            ?: return PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "El número de ${resolved.name} (${resolved.phone}) no tiene formato móvil cubano válido de 8 dígitos (5xxxxxxx / 6xxxxxxx)."
                } else {
                    "The number for ${resolved.name} (${resolved.phone}) is not a valid 8-digit Cuban mobile number."
                },
                toolUsed = "ETECSA_TRANSFER"
            )

        val cleanAmount = amount.filter { it.isDigit() }
        val explicitPin = pin.filter { it.isDigit() }
        val savedPin = settings.etecsaTransferPin.filter { it.isDigit() }.take(4)
        val cleanPin = if (explicitPin.length == 4) explicitPin else savedPin
        if (cleanAmount.isBlank() || cleanPin.length != 4) {
            val missing = buildList {
                if (cleanAmount.isBlank()) add(if (isEs) "el monto en CUP" else "the amount in CUP")
                if (cleanPin.length != 4) {
                    add(
                        if (isEs) "tu clave de 4 dígitos (puedes guardarla en Modelos → Plugins → Servicios ETECSA → Clave de Transferir saldo)"
                        else "your 4-digit PIN (you can save it in Models → Plugins → ETECSA Services → Transfer Balance PIN)"
                    )
                }
            }.joinToString(if (isEs) " y " else " and ")
            return PluginExecutionResult(
                handled = true,
                message = if (isEs) {
                    "Tengo listo el destinatario ${resolved.name} ($cuban8). Indícame $missing para marcar automáticamente *234*1*$cuban8*CLAVE*MONTO# y leer la respuesta de ETECSA."
                } else {
                    "Recipient ${resolved.name} ($cuban8) is ready. Provide $missing to dial *234*1*$cuban8*PIN*AMOUNT# automatically."
                },
                toolUsed = "ETECSA_TRANSFER"
            )
        }

        val ussd = "*234*1*$cuban8*$cleanPin*$cleanAmount#"
        val desc = if (isEs) {
            "transferir $cleanAmount CUP a ${resolved.name} ($cuban8)"
        } else {
            "transfer $cleanAmount CUP to ${resolved.name} ($cuban8)"
        }
        return executeUssdAndSummarize(
            ussdCode = ussd,
            actionDesc = desc,
            toolUsed = "ETECSA_TRANSFER",
            settings = settings,
            isEs = isEs,
            preferInteractiveCall = false
        )
    }

    suspend fun executeCubanUssd(
        ussdCode: String,
        actionDesc: String,
        toolUsed: String,
        settings: AppSettings,
        preferInteractiveCall: Boolean
    ): PluginExecutionResult {
        val isEs = settings.languageCode.lowercase().startsWith("es")
        return executeUssdAndSummarize(
            ussdCode = ussdCode,
            actionDesc = actionDesc,
            toolUsed = toolUsed,
            settings = settings,
            isEs = isEs,
            preferInteractiveCall = preferInteractiveCall
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun executeUssdAndSummarize(
        ussdCode: String,
        actionDesc: String,
        toolUsed: String,
        settings: AppSettings,
        isEs: Boolean,
        preferInteractiveCall: Boolean
    ): PluginExecutionResult {
        val hasCallPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCallPerm && !preferInteractiveCall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ussdResult = sendUssdAndAwaitResponse(ussdCode)
            ussdResult.onSuccess { rawUssd ->
                val summary = summarizeUssdResponseWithLocalAi(
                    ussdCode = ussdCode,
                    actionDesc = actionDesc,
                    rawUssd = rawUssd,
                    settings = settings,
                    isEs = isEs
                )
                return PluginExecutionResult(
                    handled = true,
                    message = summary,
                    toolUsed = toolUsed
                )
            }
            // If sendUssdRequest failed (e.g. interactive menu or dual-SIM/carrier restriction), fall back to auto-call
            return launchDirectCallOrDialer(
                ussdCode = ussdCode,
                actionDesc = actionDesc,
                toolUsed = toolUsed,
                hasCallPerm = true,
                isEs = isEs,
                fallbackReason = ussdResult.exceptionOrNull()?.message
            )
        }

        return launchDirectCallOrDialer(
            ussdCode = ussdCode,
            actionDesc = actionDesc,
            toolUsed = toolUsed,
            hasCallPerm = hasCallPerm,
            isEs = isEs,
            fallbackReason = null
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendUssdAndAwaitResponse(ussdCode: String): Result<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return Result.failure(IllegalStateException("Android 8+ required for sendUssdRequest"))
        }
        val tm = resolveCubanTelephonyManager()
            ?: return Result.failure(IllegalStateException("TelephonyManager unavailable"))

        val result = withTimeoutOrNull(25_000L) {
            suspendCancellableCoroutine<Result<String>> { cont ->
                val callback = object : TelephonyManager.UssdResponseCallback() {
                    override fun onReceiveUssdResponse(
                        telephonyManager: TelephonyManager,
                        request: String,
                        response: CharSequence
                    ) {
                        if (cont.isActive) {
                            cont.resume(Result.success(response.toString().trim()))
                        }
                    }

                    override fun onReceiveUssdResponseFailed(
                        telephonyManager: TelephonyManager,
                        request: String,
                        failureCode: Int
                    ) {
                        if (cont.isActive) {
                            cont.resume(Result.failure(IllegalStateException("USSD_FAILURE_$failureCode")))
                        }
                    }
                }
                try {
                    tm.sendUssdRequest(ussdCode, callback, Handler(Looper.getMainLooper()))
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resume(Result.failure(t))
                }
            }
        }
        return result ?: Result.failure(IllegalStateException("Tiempo de espera agotado ($ussdCode)"))
    }

    @SuppressLint("MissingPermission")
    private fun resolveCubanTelephonyManager(): TelephonyManager? {
        val baseTm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val hasPhoneState = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_PHONE_STATE
            ) == PackageManager.PERMISSION_GRANTED
            if (sm != null && hasPhoneState) {
                val cubaSub = runCatching { sm.activeSubscriptionInfoList }.getOrNull()?.firstOrNull { sub ->
                    val cIso = sub.countryIso?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) sub.mccString.orEmpty() else ""
                    val carrier = sub.carrierName?.toString().orEmpty()
                    cIso == "cu" || mcc == "368" ||
                        carrier.contains("cubacel", ignoreCase = true) ||
                        carrier.contains("etecsa", ignoreCase = true)
                }
                if (cubaSub != null) {
                    return runCatching { baseTm.createForSubscriptionId(cubaSub.subscriptionId) }
                        .getOrDefault(baseTm)
                }
            }
        }
        return baseTm
    }

    private suspend fun summarizeUssdResponseWithLocalAi(
        ussdCode: String,
        actionDesc: String,
        rawUssd: String,
        settings: AppSettings,
        isEs: Boolean
    ): String {
        val cleanedRaw = rawUssd.trim()
        if (cleanedRaw.isBlank()) {
            return if (isEs) {
                "Se ejecutó $ussdCode ($actionDesc), pero ETECSA devolvió una respuesta vacía."
            } else {
                "Executed $ussdCode ($actionDesc), but ETECSA returned an empty response."
            }
        }

        val hasLocalModel = localInferenceEngine?.state?.value?.loadedChatModel != null
        val aiSummary: String? = if (hasLocalModel) {
            runCatching {
                val sysPrompt = if (isEs) {
                    "Eres un asistente de Servicios ETECSA en Cuba. Lee el mensaje exacto devuelto por el USSD y resúmelo en 1 o 2 oraciones claras (ejemplo: 'El saldo es de 245.50 CUP...' o 'Los datos disponibles son...'). Conserva exactamente las cifras, unidades y fechas. No inventes nada."
                } else {
                    "You are a Cuban ETECSA Services assistant. Read the exact USSD message returned by ETECSA and summarize it in 1-2 clear sentences preserving all exact amounts, MB/GB, minutes, and dates."
                }
                val userPrompt = "Código USSD marcado: $ussdCode ($actionDesc)\nMensaje exacto de ETECSA:\n\"$cleanedRaw\""
                withTimeoutOrNull(14_000L) {
                    localInferenceEngine!!.streamChat(
                        systemPrompt = sysPrompt,
                        conversationContext = "",
                        userPrompt = userPrompt,
                        settings = settings.copy(maxTokens = 160, temperature = 0.2f)
                    ).toList().joinToString("").trim()
                }
            }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }

        val summaryLine = aiSummary ?: buildDeterministicUssdSummary(ussdCode, cleanedRaw, isEs)
        return if (isEs) {
            "$summaryLine\n\nMensaje USSD ($ussdCode):\n\"$cleanedRaw\""
        } else {
            "$summaryLine\n\nUSSD message ($ussdCode):\n\"$cleanedRaw\""
        }
    }

    private fun buildDeterministicUssdSummary(
        ussdCode: String,
        rawUssd: String,
        isEs: Boolean
    ): String {
        val cupMatch = Regex("""([0-9]+(?:[.,][0-9]+)?)\s*(?:CUP|CUC|pesos?)""", RegexOption.IGNORE_CASE).find(rawUssd)
        val dataMatch = Regex("""([0-9]+(?:[.,][0-9]+)?\s*(?:GB|MB|KB))""", RegexOption.IGNORE_CASE).findAll(rawUssd)
            .map { it.groupValues[1] }.toList()
        val expMatch = Regex("""(?:vence|hasta|expira|valido hasta)\s*:?\s*([0-9]{1,2}[/-][0-9]{1,2}(?:[/-][0-9]{2,4})?)""", RegexOption.IGNORE_CASE)
            .find(rawUssd)
        return when {
            ussdCode.startsWith("*222*328") && dataMatch.isNotEmpty() ->
                if (isEs) "Tus datos disponibles según el USSD ($ussdCode) son: ${dataMatch.joinToString(", ")}."
                else "Your available data from USSD ($ussdCode) is: ${dataMatch.joinToString(", ")}."
            ussdCode.startsWith("*234*1*") ->
                if (isEs) "Resultado de transferencia USSD ($ussdCode): $rawUssd"
                else "USSD transfer result ($ussdCode): $rawUssd"
            ussdCode.startsWith("*444*46") ->
                if (isEs) "Respuesta de consulta bancaria ($ussdCode): $rawUssd"
                else "Bank balance USSD result ($ussdCode): $rawUssd"
            ussdCode.startsWith("*444*") ->
                if (isEs) "Respuesta de Banca Remota ($ussdCode): $rawUssd"
                else "Remote Banking USSD result ($ussdCode): $rawUssd"
            cupMatch != null -> {
                val exp = expMatch?.groupValues?.getOrNull(1)?.let {
                    if (isEs) " (vence $it)" else " (expires $it)"
                }.orEmpty()
                if (isEs) "El saldo según el USSD ($ussdCode) es de ${cupMatch.groupValues[1]} CUP$exp."
                else "Your balance from USSD ($ussdCode) is ${cupMatch.groupValues[1]} CUP$exp."
            }
            else ->
                if (isEs) "Resumen de respuesta USSD ($ussdCode): $rawUssd"
                else "USSD response summary ($ussdCode): $rawUssd"
        }
    }

    @SuppressLint("MissingPermission")
    private fun launchDirectCallOrDialer(
        ussdCode: String,
        actionDesc: String,
        toolUsed: String,
        hasCallPerm: Boolean,
        isEs: Boolean,
        fallbackReason: String?
    ): PluginExecutionResult {
        if (hasCallPerm) {
            val callRes = runCatching {
                val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(ussdCode)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(callIntent)
            }
            if (callRes.isSuccess) {
                val note = if (!fallbackReason.isNullOrBlank()) {
                    if (isEs) " (el operador requirió ventana interactiva)" else " (carrier required interactive window)"
                } else ""
                return PluginExecutionResult(
                    handled = true,
                    message = if (isEs) {
                        "Marcando automáticamente $ussdCode para $actionDesc$note."
                    } else {
                        "Automatically dialing $ussdCode for $actionDesc$note."
                    },
                    toolUsed = toolUsed
                )
            }
        }

        return dialUssd(ussdCode).fold(
            onSuccess = {
                val permTip = if (!hasCallPerm) {
                    if (isEs) "\n\nConsejo: concede el permiso \"Llamadas\" dentro de Modelos → Plugins → Servicios ETECSA para marcar automáticamente y que la IA lea y resuma tu saldo."
                    else "\n\nTip: grant the \"Calls\" permission in Models → Plugins → ETECSA Services to auto-dial and let the AI read & summarize your balance."
                } else ""
                PluginExecutionResult(
                    handled = true,
                    message = if (isEs) {
                        "Abriendo el marcador con el código USSD $ussdCode para $actionDesc.$permTip"
                    } else {
                        "Opening phone dialer with USSD code $ussdCode for $actionDesc.$permTip"
                    },
                    toolUsed = toolUsed
                )
            },
            onFailure = { err ->
                PluginExecutionResult(
                    handled = true,
                    message = if (isEs) {
                        "No se pudo abrir el marcador con $ussdCode (${err.message})."
                    } else {
                        "Could not open the phone dialer for $ussdCode (${err.message})."
                    },
                    toolUsed = toolUsed
                )
            }
        )
    }

    fun resolveSpecialNumberByAlias(query: String, settings: AppSettings): EtecsaSpecialNumber? {
        val q = normalize(query)
        if (q.isBlank()) return null
        return settings.etecsaSpecialNumbers.firstOrNull { normalize(it.alias) == q }
            ?: settings.etecsaSpecialNumbers.firstOrNull { normalize(it.alias).contains(q) || q.contains(normalize(it.alias)) }
    }

    private fun resolveRecipientNumber(recipient: String, settings: AppSettings): ContactMatch? {
        val special = resolveSpecialNumberByAlias(recipient, settings)
        if (special != null) {
            return ContactMatch(name = special.alias, phone = special.phoneNumber)
        }
        val literalDigits = recipient.filter { it.isDigit() }
        if (literalDigits.length in 8..12 && recipient.count { it.isLetter() } == 0) {
            return ContactMatch(name = recipient.trim(), phone = recipient.trim())
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            val normQuery = normalize(recipient)
            runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null,
                    null,
                    "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
                )?.use { c ->
                    val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (c.moveToNext()) {
                        val name = if (nameIdx >= 0) c.getString(nameIdx).orEmpty().trim() else ""
                        val num = if (numIdx >= 0) c.getString(numIdx).orEmpty().trim() else ""
                        if (name.isNotBlank() && num.isNotBlank() && normalize(name).contains(normQuery)) {
                            return ContactMatch(name, num)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun listSpecialNumbersResult(settings: AppSettings, isEs: Boolean): PluginExecutionResult {
        val msg = if (settings.etecsaSpecialNumbers.isEmpty()) {
            if (isEs) "No tienes Números Especiales guardados en Servicios ETECSA."
            else "No Special Numbers saved in ETECSA Services."
        } else {
            val list = settings.etecsaSpecialNumbers.joinToString("\n") { "• ${it.alias}: ${it.phoneNumber}" }
            if (isEs) "Tus Números Especiales en Servicios ETECSA:\n$list"
            else "Your ETECSA Special Numbers:\n$list"
        }
        return PluginExecutionResult(handled = true, message = msg, toolUsed = "ETECSA_SPECIAL_NUMBERS")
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
