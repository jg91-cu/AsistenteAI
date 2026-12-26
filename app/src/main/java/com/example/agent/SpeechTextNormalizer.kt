package com.example.agent

/**
 * Formats assistant replies exclusively for natural Text-to-Speech playback
 * without modifying the displayed chat message.
 */
object SpeechTextNormalizer {

    private val fencedCodeRegex = Regex("```[\\s\\S]*?```")
    private val markdownLinkRegex = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val urlRegex = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val markdownCharsRegex = Regex("[*#_`~>|]")

    // International phone numbers starting with '+' (7 to 15 digits total)
    private val intlPhoneRegex = Regex("""\+\d(?:[\s\-.\(\)]{0,3}\d){6,14}""")

    // Domestic spaced/dashed/parenthesized phone numbers (7 to 15 digits total)
    private val groupedPhoneRegex = Regex("""(?<![\d.,])(?:\(\d{2,4}\)[\s\-]?)?\d{1,4}(?:[\s\-]\d{2,4}){1,4}(?![\d%]|[.,]\d)""")

    // Contiguous unseparated phone numbers (8 to 15 digits, e.g. Cuban 52345678 / 78321234)
    private val contiguousPhoneRegex = Regex("""(?<![\d$€£.,:/\-])\d{8,15}(?![\d%/]|[.,]\d)""")

    // ISO or common numeric dates that must NOT be spelled digit-by-digit
    private val dateLikeRegex = Regex("""^(?:\d{4}[-/]\d{2}[-/]\d{2}|\d{1,2}[-/]\d{1,2}[-/]\d{2,4})$""")

    // Classic ASCII emoticons (does not touch times like 09:06 or URLs)
    private val asciiEmoticonRegex = Regex("""(?<!\w)(?:[:;=8][\-^']?[)D(\[\]/\\pPoO*]+|<3)(?!\w)""")

    // Leading list bullet dashes
    private val bulletDashRegex = Regex("""(?m)^\s*[-–—]+\s+""")

    // Spaced dashes used as separators or parentheticals
    private val spacedDashRegex = Regex("""\s+[-–—]+\s+|[–—]+""")

    // Time extraction (e.g. 09:06, 9:06 AM, 14:30)
    private val timeValueRegex = Regex("""\b(\d{1,2}):(\d{2})(\s?(?:a\.?\s?m\.?|p\.?\s?m\.?|AM|PM))?\b""")

    private val whitespaceRegex = Regex("""\s+""")
    private val multiCommaRegex = Regex("""(?:\s*,\s*){2,}""")
    private val spaceBeforePunctRegex = Regex("""\s+([.,;:!?])""")
    private val repeatPeriodRegex = Regex("""\.{2,}""")

    /**
     * Checks whether the prompt asks solely for the local/phone current time
     * (without specifying another city/country or asking for the date too).
     */
    fun isLocalOnlyTimeQuery(rawPrompt: String): Boolean {
        val norm = normalizePrompt(rawPrompt)
        if (norm.isBlank() || norm.length > 68) return false
        if (norm in setOf("hora", "la hora", "time", "the time")) return true
        // Exclude requests asking for date/day too or about scheduled events
        if (norm.contains("fecha") || norm.contains("date") ||
            norm.contains("dia es") || norm.contains("day is") ||
            norm.contains("a que hora") || norm.contains("what time does") || norm.contains("what time is the")
        ) {
            return false
        }
        // Exclude explicit foreign/other city queries ("en madrid", "in tokyo")
        if (hasExternalPlaceQualifier(norm)) return false

        val timePhrases = listOf(
            "que hora es",
            "que hora son",
            "que hora tienes",
            "que hora tenemos",
            "que hora marca",
            "dime la hora",
            "me dices la hora",
            "sabes la hora",
            "tienes la hora",
            "hora actual",
            "cual es la hora",
            "hora del celular",
            "hora del telefono",
            "what time is it",
            "current time",
            "tell me the time"
        )
        return timePhrases.any { it in norm }
    }

    internal fun hasExternalPlaceQualifier(norm: String): Boolean {
        val match = Regex("""\b(?:en|de|in|of|at)\s+(?:el\s+|la\s+|los\s+|las\s+|mi\s+|the\s+|my\s+)?([a-z]{3,})""")
            .find(norm) ?: return false
        val target = match.groupValues[1]
        val localWords = setOf(
            "celular", "telefono", "movil", "dispositivo", "equipo", "reloj",
            "aqui", "aca", "ahora", "este", "esta", "momento", "vivo", "hoy",
            "phone", "device", "clock", "here", "now", "this", "moment", "live", "today",
            "internet", "linea", "red", "sistema", "system", "android"
        )
        return target !in localWords
    }

    fun formatForSpeech(
        rawText: String,
        userPrompt: String? = null,
        languageCode: String = "es",
        isTimeResponse: Boolean = false,
        maxChars: Int = 1200
    ): String {
        val isEs = languageCode.lowercase().startsWith("es")
        val shouldSpeakTimeOnly = isTimeResponse ||
            (userPrompt != null && isLocalOnlyTimeQuery(userPrompt))

        if (shouldSpeakTimeOnly) {
            extractSpokenTimeOnly(rawText, isEs)?.let { return it }
        }

        return normalizeForSpeech(rawText, languageCode = languageCode, maxChars = maxChars)
    }

    fun extractSpokenTimeOnly(rawText: String, isEs: Boolean): String? {
        val match = timeValueRegex.find(rawText) ?: return null
        val hourRaw = match.groupValues[1].toIntOrNull() ?: return null
        val minuteStr = match.groupValues[2]
        val meridiem = match.groupValues[3].trim()
        val timeText = buildString {
            append(hourRaw)
            append(':')
            append(minuteStr)
            if (meridiem.isNotEmpty()) {
                append(' ')
                append(meridiem)
            }
        }
        return if (isEs) {
            if (hourRaw == 1 || hourRaw == 13 && meridiem.isNotEmpty()) "Es la $timeText."
            else "Son las $timeText."
        } else {
            "It is $timeText."
        }
    }

    fun normalizeForSpeech(
        rawText: String,
        languageCode: String = "es",
        maxChars: Int = 1200
    ): String {
        if (rawText.isBlank()) return ""
        val isEs = languageCode.lowercase().startsWith("es")
        val plusWord = if (isEs) "más" else "plus"

        var text = rawText
            .replace(fencedCodeRegex, " ")
            .replace(markdownLinkRegex, "$1")
            .replace(urlRegex, " ")
            .replace(markdownCharsRegex, " ")
            .replace(asciiEmoticonRegex, " ")

        text = stripEmojisAndPictographs(text)

        // Spell out phone numbers digit-by-digit BEFORE removing hyphens/dashes
        text = spellPhoneNumbers(text, plusWord)

        // Turn line-leading list bullets ("- Item") into natural sentence pauses
        text = bulletDashRegex.replace(text) { ". " }
        text = text.replace('\n', ' ')

        // Replace spaced dashes / em-dashes / en-dashes with a gentle pause
        text = spacedDashRegex.replace(text, ", ")

        // Remove remaining hyphens except real negative numbers (e.g. -5, -3.2)
        text = removeNonNegativeHyphens(text)

        // Tidy up punctuation and whitespace
        text = text
            .replace(multiCommaRegex, ", ")
            .replace(spaceBeforePunctRegex, "$1")
            .replace(repeatPeriodRegex, ".")
            .replace(Regex("""^\s*[.,;:]+\s*"""), "")
            .replace(Regex("""\.\s*,"""), ".")
            .replace(Regex(""",\s*\."""), ".")
            .replace(whitespaceRegex, " ")
            .trim()

        return text.take(maxChars)
    }

    private fun spellPhoneNumbers(input: String, plusWord: String): String {
        var out = intlPhoneRegex.replace(input) { match ->
            val raw = match.value
            val digits = raw.count { it.isDigit() }
            if (digits !in 7..15) raw else "$plusWord ${spellDigitsGrouped(raw.drop(1))}"
        }
        out = groupedPhoneRegex.replace(out) { match ->
            val raw = match.value
            if (dateLikeRegex.matches(raw.trim())) return@replace raw
            val digits = raw.count { it.isDigit() }
            if (digits !in 7..15) raw else spellDigitsGrouped(raw)
        }
        out = contiguousPhoneRegex.replace(out) { match ->
            val raw = match.value
            raw.toCharArray().joinToString(" ")
        }
        return out
    }

    private fun spellDigitsGrouped(raw: String): String {
        val groups = raw
            .split(Regex("""[\s\-.\(\)]+"""))
            .map { part -> part.filter { it.isDigit() } }
            .filter { it.isNotEmpty() }
        return groups.joinToString(", ") { group ->
            group.toCharArray().joinToString(" ")
        }
    }

    private fun removeNonNegativeHyphens(text: String): String {
        val sb = StringBuilder(text.length)
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '-') {
                val prev = if (i > 0) text[i - 1] else ' '
                val next = if (i + 1 < text.length) text[i + 1] else ' '
                val isNegativeNumber = next.isDigit() &&
                    (i == 0 || prev.isWhitespace() || prev == '(' || prev == ':' || prev == '=' || prev == ',')
                if (isNegativeNumber) {
                    sb.append('-')
                } else {
                    sb.append(' ')
                }
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun stripEmojisAndPictographs(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isEmojiOrSymbol =
                cp in 0x1F000..0x1FAFF ||
                    cp in 0x1F1E6..0x1F1FF ||
                    cp in 0x1F3FB..0x1F3FF ||
                    cp in 0x2600..0x27BF ||
                    cp in 0x2300..0x23FF ||
                    cp in 0x2B00..0x2BFF ||
                    cp in 0xFE00..0xFE0F ||
                    cp == 0x200D ||
                    cp == 0x20E3 ||
                    cp in 0xE0020..0xE007F ||
                    cp == 0x2022 ||
                    cp == 0x25CF ||
                    cp == 0x25AA ||
                    cp == 0x25B6 ||
                    cp == 0x25C0
            if (isEmojiOrSymbol) {
                sb.append(' ')
            } else {
                sb.appendCodePoint(cp)
            }
            i += charCount
        }
        return sb.toString()
    }

    private fun normalizePrompt(text: String): String {
        val decomposed = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[¿?¡!.,;:]+"), " ")
            .replace(whitespaceRegex, " ")
            .lowercase()
            .trim()
    }
}
