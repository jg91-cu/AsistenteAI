package com.example.engine

import com.example.data.prefs.AppSettings
import java.text.Normalizer

data class DetectedMemoryResult(
    val instructions: List<String> = emptyList(),
    val preferences: List<String> = emptyList()
)

object CustomInstructionsHelper {

    private val explicitPrefixRegexes = listOf(
        Regex("^(?:por favor[,\\s]+)?(?:recuerda|acuerdate|acuérdate|ten presente|ten en cuenta|no olvides)\\s+(?:que\\s+|de\\s+que\\s+|de\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:por favor[,\\s]+)?(?:guarda|anota|apunta|memoriza)(?:\\s+(?:esta\\s+)?instrucci[oó]n)?\\s*[:\\-]?\\s*(?:que\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:a partir de ahora|de ahora en adelante|desde ahora|en adelante)[,\\s]+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:quiero que siempre|necesito que siempre|debes siempre|tienes que siempre)[,\\s]+(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:instrucci[oó]n personalizada|custom instruction|instrucci[oó]n)\\s*[:\\-]\\s*(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:please\\s+)?(?:remember|keep in mind|don't forget|do not forget)\\s+(?:that\\s+|to\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:please\\s+)?(?:save|store|note)(?:\\s+this)?(?:\\s+instruction)?\\s*[:\\-]?\\s*(?:that\\s+)?(.+)$", RegexOption.IGNORE_CASE),
        Regex("^(?:from now on|starting now|going forward)[,\\s]+(.+)$", RegexOption.IGNORE_CASE)
    )

    private val behavioralDirectivePatterns = listOf(
        // Spanish persistent style / language / persona commands
        Regex("(?:^|[,.!?]\\s*)(?:siempre\\s+(?:habla(?:me)?|responde(?:me)?|contesta(?:me)?|explica(?:me)?|escribe(?:me)?|actua|actúa|usa|di(?:me)?|llama(?:me)?)\\b.+)", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!?]\\s*)(?:(?:habla(?:me)?|responde(?:me)?|contesta(?:me)?|explica(?:me)?|escribe(?:me)?|trata(?:me)?|llama(?:me)?)\\s+siempre\\b.+)", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!?]\\s*)(?:(?:habla(?:me)?|responde(?:me)?|contesta(?:me)?|explica(?:me)?|escribe(?:me)?|actua|actúa|comportate|compórtate)\\s+(?:como|en)\\s+[\\p{L}0-9_\\s]{2,50})", RegexOption.IGNORE_CASE),
        // English persistent style / language / persona commands
        Regex("(?:^|[,.!?]\\s*)(?:always\\s+(?:speak|talk|reply|answer|explain|respond|write|act|use|call me)\\b.+)", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!?]\\s*)(?:(?:speak|talk|reply|answer|explain|respond|write)\\s+to\\s+me\\s+(?:like|in|as)\\s+.+)", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!?]\\s*)(?:(?:speak|talk|act|behave)\\s+(?:like|as)\\s+(?:a|an)?\\s*[\\p{L}0-9_\\s]{2,50})", RegexOption.IGNORE_CASE)
    )

    private val spanishPreferenceRegexes = listOf(
        // "Me gusta...", "Me encantan...", "No me gusta...", "Prefiero...", "Odio...", "Mi X favorito es..."
        Regex("(?:^|[,.!;\\n]\\s*|(?:y|pero|ademas|además|por cierto|oye|mira|a mi|a mí|la verdad es que|sabes que)\\s+)(no\\s+me\\s+(?:gusta|gustan|encanta|encantan|agrada|agradan)(?:\\s+nada)?\\s+[^.!?;\\n]{3,160})", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!;\\n]\\s*|(?:y|pero|ademas|además|por cierto|oye|mira|a mi|a mí|la verdad es que|sabes que)\\s+)(me\\s+(?:gusta|gustan|encanta|encantan|fascina|fascinan|chifla|chiflan|agrada|agradan)(?:\\s+mucho|\\s+bastante)?\\s+[^.!?;\\n]{3,160})", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!;\\n]\\s*|(?:y|pero|ademas|además|por cierto|oye|mira|yo|la verdad es que|sabes que)\\s+)((?:prefiero|suelo preferir|odio|detesto)\\s+[^.!?;\\n]{3,160})", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!;\\n]\\s*|(?:y|por cierto|oye|sabes que)\\s+)(mi\\s+[\\p{L}0-9_\\s]{2,40}\\s+(?:favorit[oa]s?|preferid[oa]s?)\\s+(?:es|son)\\s+[^.!?;\\n]{2,120})", RegexOption.IGNORE_CASE)
    )

    private val englishPreferenceRegexes = listOf(
        Regex("(?:^|[,.!;\\n]\\s*|(?:and|but|also|btw|by the way)\\s+)(i\\s+(?:really\\s+)?(?:don't like|do not like|dislike|hate|like|love|enjoy|prefer)\\s+[^.!?;\\n]{3,160})", RegexOption.IGNORE_CASE),
        Regex("(?:^|[,.!;\\n]\\s*|(?:and|btw|by the way)\\s+)(my\\s+favo(?:u)?rite\\s+[\\p{L}0-9_\\s]{2,40}\\s+(?:is|are)\\s+[^.!?;\\n]{2,120})", RegexOption.IGNORE_CASE)
    )

    private val preferenceQuestionOrHypotheticalGuards = listOf(
        "?", "¿",
        "te gusta", "te encanta", "te gustaria", "me gustaria", "si me gusta", "si te gusta",
        "no se si me gusta", "que me gusta", "cual es mi", "sabes que me gusta", "recuerdas que me gusta",
        "do you like", "would you like", "i would like", "i'd like", "if i like", "what do i like",
        "do you remember what i like", "me gusta saber", "i like to know"
    )

    private val trivialPronounOnlyObjects = setOf(
        "eso", "esto", "aquello", "asi", "así", "it", "that", "this", "mucho", "nada"
    )

    fun extractInstruction(rawUserMessage: String): String? {
        val trimmed = rawUserMessage.trim()
        if (trimmed.length < 6 || trimmed.length > 260) return null
        val norm = normalizeForMatching(trimmed)

        val endsWithQuestion = trimmed.endsWith("?")
        if (endsWithQuestion && !norm.startsWith("recuerda") && !norm.startsWith("a partir de ahora") &&
            !norm.startsWith("remember") && !norm.startsWith("from now on")
        ) {
            return null
        }

        if (norm.startsWith("do you remember") || norm.startsWith("te acuerdas") || norm.startsWith("recuerdas ")) {
            return null
        }

        for (regex in explicitPrefixRegexes) {
            val match = regex.find(trimmed)
            if (match != null) {
                val extracted = cleanExtracted(match.groupValues[1])
                if (extracted.length >= 4) return extracted
            }
        }

        for (regex in behavioralDirectivePatterns) {
            if (regex.containsMatchIn(norm)) {
                val cleaned = cleanExtracted(trimmed)
                if (cleaned.length >= 4) return cleaned
            }
        }

        return null
    }

    fun extractPreferences(rawUserMessage: String): List<String> {
        val trimmed = rawUserMessage.trim()
        if (trimmed.length < 7 || trimmed.length > 480) return emptyList()

        // Split into clauses so a user message with a greeting or a request alongside a stated preference works
        val clauses = trimmed.split(Regex("[.!?;\\n]+"))
            .map { it.trim() }
            .filter { it.length >= 7 }

        val found = mutableListOf<String>()
        val originalHasQuestionEnd = trimmed.endsWith("?")

        for (clause in clauses) {
            val clauseNorm = normalizeForMatching(clause)
            if (clause.contains("?") || clause.contains("¿")) continue
            if (originalHasQuestionEnd && clauses.size == 1 && !clauseNorm.startsWith("recuerda") && !clauseNorm.startsWith("remember")) {
                continue
            }
            if (preferenceQuestionOrHypotheticalGuards.any { guard ->
                    guard != "?" && guard != "¿" && clauseNorm.contains(guard)
                }
            ) {
                continue
            }

            // Strip explicit memory intro prefixes like "Recuerda que me gusta..."
            var candidateClause = clause
            for (prefixRegex in explicitPrefixRegexes) {
                val m = prefixRegex.find(candidateClause)
                if (m != null && m.groupValues[1].isNotBlank()) {
                    candidateClause = m.groupValues[1].trim()
                    break
                }
            }

            val allRegexes = spanishPreferenceRegexes + englishPreferenceRegexes
            for (regex in allRegexes) {
                regex.findAll(candidateClause).forEach { match ->
                    val rawCaptured = match.groupValues.getOrNull(1)?.trim().orEmpty()
                    val cleaned = cleanExtracted(rawCaptured)
                    if (isValidPreference(cleaned)) {
                        val normCleaned = normalizeForMatching(cleaned)
                        if (found.none { normalizeForMatching(it) == normCleaned }) {
                            found.add(cleaned)
                        }
                    }
                }
            }
        }
        return found
    }

    fun detectMemoryUpdates(rawUserMessage: String): DetectedMemoryResult {
        val preferences = extractPreferences(rawUserMessage)
        val rawInstruction = extractInstruction(rawUserMessage)
        val filteredInstructions = if (rawInstruction != null) {
            val instNorm = normalizeForMatching(rawInstruction)
            val alreadyCapturedAsPreference = preferences.any { pref ->
                val prefNorm = normalizeForMatching(pref)
                instNorm == prefNorm || instNorm.contains(prefNorm) && instNorm.length <= prefNorm.length + 12
            }
            if (alreadyCapturedAsPreference) emptyList() else listOf(rawInstruction)
        } else {
            emptyList()
        }
        return DetectedMemoryResult(
            instructions = filteredInstructions,
            preferences = preferences
        )
    }

    private fun isValidPreference(cleaned: String): Boolean {
        if (cleaned.length < 8 || cleaned.length > 180) return false
        val norm = normalizeForMatching(cleaned)
        if (norm.startsWith("me gustaria") || norm.startsWith("i would like") || norm.startsWith("i'd like")) {
            return false
        }
        val words = norm.split(' ').filter { it.isNotBlank() }
        if (words.size < 3) return false
        val lastWord = words.last()
        if (words.size <= 3 && lastWord in trivialPronounOnlyObjects) return false
        return true
    }

    fun mergeInstruction(existing: List<String>, newInstruction: String): Pair<List<String>, Boolean> {
        val cleanedNew = cleanExtracted(newInstruction)
        if (cleanedNew.isBlank()) return existing to false
        val newNorm = normalizeForMatching(cleanedNew)
        val alreadyExists = existing.any { normalizeForMatching(it) == newNorm }
        if (alreadyExists) return existing to false
        return (existing + cleanedNew).takeLast(40) to true
    }

    fun mergePreference(existing: List<String>, newPreference: String): Pair<List<String>, Boolean> {
        val cleanedNew = cleanExtracted(newPreference)
        if (cleanedNew.isBlank()) return existing to false
        val newNorm = normalizeForMatching(cleanedNew)
        val alreadyExists = existing.any { normalizeForMatching(it) == newNorm }
        if (alreadyExists) return existing to false
        return (existing + cleanedNew).takeLast(50) to true
    }

    fun composeSystemPrompt(
        baseSystemPrompt: String,
        settings: AppSettings,
        sessionTopicSummary: String = "",
        pluginCapabilitiesBlock: String = ""
    ): String {
        val base = baseSystemPrompt.trim()
        val activeRules = if (settings.customInstructionsEnabled) {
            settings.customInstructions.map { it.trim() }.filter { it.isNotBlank() }
        } else emptyList()

        val activePreferences = if (settings.userMemoryEnabled) {
            settings.userPreferences.map { it.trim() }.filter { it.isNotBlank() }
        } else emptyList()

        val summary = sessionTopicSummary.trim()

        return buildString {
            if (base.isNotBlank()) {
                append(base)
                append("\n\n")
            }
            append("[CHAT TOPIC CONTINUITY]\n")
            append("Each chat is an ongoing topic. Resolve short follow-up replies (e.g., a currency, option, name, or \"yes\") using the previous User and Assistant messages so the user never has to repeat themselves. Never re-ask a question the user just answered. Respond directly in the user's language.\n")
            append("When the user asks for steps, instructions, how to do something, or more detail, write out the actual numbered steps (1., 2., 3...) directly with concrete actions, menu names, or examples. Never answer with vague placeholders such as 'follow the security steps for your account' or 'sigue los pasos de seguridad'.\n")

            if (summary.isNotBlank()) {
                append("\n[CURRENT CHAT TOPIC & EARLIER SUMMARY]\n")
                append(summary).append('\n')
            }

            if (activeRules.isNotEmpty()) {
                append("\n[CUSTOM INSTRUCTIONS — MANDATORY USER PREFERENCES]\n")
                append("Follow every instruction below strictly across all responses:\n")
                activeRules.forEach { rule ->
                    append("- ").append(rule).append('\n')
                }
            }

            if (activePreferences.isNotEmpty()) {
                append("\n[INTERNAL USER MEMORY — USER LIKES & PREFERENCES]\n")
                append("Remembered likes, dislikes, and preferences of this user:\n")
                activePreferences.forEach { pref ->
                    append("- ").append(pref).append('\n')
                }
                append("PROACTIVE CONFIRMATION RULE: Whenever the user asks for something related to one of these saved preferences (and did not already specify whether they want it that way in their current message), explicitly ask if they prefer it in the way you know they like while helping them.\n")
            }

            if (pluginCapabilitiesBlock.isNotBlank()) {
                append('\n').append(pluginCapabilitiesBlock.trim()).append('\n')
            } else {
                append("\nRespond in plain conversational text. Do not output [TOOL:...] or [[TOOL:...]] tags.\n")
            }
        }.trim()
    }

    private fun cleanExtracted(text: String): String {
        val cleaned = text
            .trim()
            .trimEnd('.', '!', ',', ';', ' ')
            .replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return ""
        return cleaned.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase() else ch.toString()
        }
    }

    private fun normalizeForMatching(input: String): String {
        val decomposed = Normalizer.normalize(input.lowercase(), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
