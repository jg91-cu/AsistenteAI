package com.example.engine

/**
 * Strips valid or malformed plugin tool tags (both double-bracket `[[TOOL:...]]`
 * and hallucinated single-bracket `[TOOL:...]` variants) so raw tags never leak
 * into chat UI, voice TTS output, or conversation history.
 */
object ToolTagSanitizer {

    private val COMPLETE_TAG_REGEX = Regex(
        """\[{1,2}\s*(?:TOOL|GTOOL|ETECSA|BANCA)\s*:[^\]]*]{1,2}""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_UNCLOSED_TAG_REGEX = Regex(
        """\[{1,2}\s*(?:TOOL|GTOOL|ETECSA|BANCA)\s*:[^\]\n]*$""",
        RegexOption.IGNORE_CASE
    )

    private val MULTI_BLANK_LINES_REGEX = Regex("""\n{3,}""")

    fun containsToolTag(text: String): Boolean {
        return COMPLETE_TAG_REGEX.containsMatchIn(text) ||
            TRAILING_UNCLOSED_TAG_REGEX.containsMatchIn(text)
    }

    fun strip(text: String): String {
        if (text.isBlank()) return ""
        return text
            .replace(COMPLETE_TAG_REGEX, "")
            .replace(TRAILING_UNCLOSED_TAG_REGEX, "")
            .replace(MULTI_BLANK_LINES_REGEX, "\n\n")
            .trim()
    }
}
