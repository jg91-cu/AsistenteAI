package com.example.engine

import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.MessageRole
import com.example.data.prefs.AppSettings

object ConversationMemoryHelper {

    fun filterUsableHistory(messages: List<ChatMessageEntity>): List<ChatMessageEntity> {
        return messages.mapNotNull { msg ->
            if (msg.isError || msg.content.isBlank()) return@mapNotNull null
            if (msg.content == "(Empty response)" || msg.content == "No response received.") return@mapNotNull null
            val cleaned = if (msg.role == MessageRole.ASSISTANT.name) {
                ToolTagSanitizer.strip(msg.content)
            } else {
                msg.content.trim()
            }
            if (cleaned.isBlank()) null else msg.copy(content = cleaned)
        }
    }

    fun buildLocalConversationContext(
        session: ChatSessionEntity?,
        previousMessages: List<ChatMessageEntity>,
        settings: AppSettings,
        currentUserPrompt: String = ""
    ): String {
        val usable = filterUsableHistory(previousMessages)
        val savedSummary = session?.topicSummary?.trim()?.let { ToolTagSanitizer.strip(it) }.orEmpty()
        if (usable.isEmpty() && savedSummary.isBlank()) return ""

        // Budget ~55% of n_ctx tokens for conversation history (~3.2 chars/token), leaving room for system prompt + reply
        val tokenBudget = (settings.contextSize * 0.55f).toInt().coerceIn(450, 4500)
        val maxChars = (tokenBudget * 3.2f).toInt().coerceIn(1400, 14400)

        val selectedReversed = mutableListOf<String>()
        var usedChars = 0
        var includedCount = 0

        for (msg in usable.asReversed()) {
            val role = if (msg.role == MessageRole.USER.name) "User" else "Assistant"
            val perMessageCap = if (usable.size <= 4) maxChars else (maxChars / 2).coerceAtLeast(600)
            val body = msg.content.trim().let { raw ->
                if (raw.length > perMessageCap) raw.take(perMessageCap) + "…" else raw
            }
            val line = "$role: $body"
            val cost = line.length + 1
            if (includedCount >= 2 && usedChars + cost > maxChars) {
                break
            }
            selectedReversed.add(line)
            usedChars += cost
            includedCount++
            if (includedCount >= 32) break
        }

        val droppedCount = (usable.size - includedCount).coerceAtLeast(0)
        val overflowSummary = if (droppedCount > 0) {
            distillTurnsSummary(usable.take(droppedCount), existingSummary = savedSummary)
        } else {
            ""
        }

        val isShortFollowUp = usable.isNotEmpty() && isLikelyContinuationReply(currentUserPrompt)
        val lastUserTurn = usable.lastOrNull { it.role == MessageRole.USER.name }?.content?.let { compactLine(it, 180) }.orEmpty()
        val lastAssistantTurn = usable.lastOrNull { it.role == MessageRole.ASSISTANT.name }?.content?.let { compactLine(it, 220) }.orEmpty()

        return buildString {
            if (overflowSummary.isNotBlank()) {
                append("[EARLIER IN THIS CHAT]\n")
                append(overflowSummary)
                append("\n\n")
            }
            append("[ACTIVE CONVERSATION HISTORY]\n")
            append(selectedReversed.asReversed().joinToString("\n"))
            if (isShortFollowUp) {
                append("\n\n[CONTINUATION GUIDE]\n")
                append("The user's new message is a short follow-up/clarification directly answering the previous exchange above.")
                if (lastUserTurn.isNotBlank()) {
                    append(" Original user request: \"").append(lastUserTurn).append("\".")
                }
                if (lastAssistantTurn.isNotBlank()) {
                    append(" Your previous reply: \"").append(lastAssistantTurn).append("\".")
                }
                append(" Answer the combined request directly now in the same language. Do NOT repeat the question you just asked.")
            }
        }.trim()
    }

    fun isLikelyContinuationReply(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || trimmed.length > 90) return false
        val wordCount = trimmed.split(Regex("\\s+")).count { it.isNotBlank() }
        if (wordCount > 14) return false
        // Explicit new greetings are not continuations
        val lower = trimmed.lowercase()
        if (lower in setOf("hola", "buenas", "buenos dias", "buenos días", "buenas tardes", "buenas noches", "hello", "hi", "hey")) {
            return false
        }
        return true
    }

    fun buildCloudHistory(
        session: ChatSessionEntity?,
        fullHistory: List<ChatMessageEntity>
    ): Pair<String, List<ChatMessageEntity>> {
        val lastMsg = fullHistory.lastOrNull()
        val prior = if (lastMsg != null) filterUsableHistory(fullHistory.dropLast(1)) else emptyList()
        val usable = if (lastMsg != null) prior + lastMsg else emptyList()
        val savedSummary = session?.topicSummary?.trim()?.let { ToolTagSanitizer.strip(it) }.orEmpty()

        val maxDirectTurns = 28
        if (usable.size <= maxDirectTurns) {
            return savedSummary to usable
        }

        val overflowCount = usable.size - maxDirectTurns
        val trimmedSummary = distillTurnsSummary(usable.take(overflowCount), existingSummary = savedSummary)
        return trimmedSummary to usable.takeLast(maxDirectTurns)
    }

    fun updateSessionWithTopicSummary(
        session: ChatSessionEntity,
        allMessages: List<ChatMessageEntity>,
        modeName: String? = null,
        modelLabel: String? = null
    ): ChatSessionEntity {
        val usable = filterUsableHistory(allMessages)
        if (usable.isEmpty()) {
            return session.copy(
                mode = modeName ?: session.mode,
                modelName = modelLabel ?: session.modelName,
                updatedAt = System.currentTimeMillis()
            )
        }

        val firstUser = usable.firstOrNull { it.role == MessageRole.USER.name }?.content?.trim().orEmpty()
        val newTitle = if (
            firstUser.isNotBlank() &&
            (session.title == "New Private Chat" || session.title.equals(session.modelName, ignoreCase = true))
        ) {
            firstUser.take(36)
        } else {
            session.title
        }

        val summary = distillTurnsSummary(usable, existingSummary = "")
        return session.copy(
            title = newTitle,
            mode = modeName ?: session.mode,
            modelName = modelLabel ?: session.modelName,
            topicSummary = summary,
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun distillTurnsSummary(
        messages: List<ChatMessageEntity>,
        existingSummary: String
    ): String {
        val userPoints = messages
            .filter { it.role == MessageRole.USER.name }
            .map { compactLine(it.content, 110) }
            .filter { it.isNotBlank() }

        val lastAssistant = messages
            .lastOrNull { it.role == MessageRole.ASSISTANT.name }
            ?.let { compactLine(ToolTagSanitizer.strip(it.content), 130) }
            .orEmpty()

        if (userPoints.isEmpty() && lastAssistant.isBlank()) {
            return existingSummary.take(450)
        }

        return buildString {
            val topic = userPoints.firstOrNull()
            if (!topic.isNullOrBlank()) {
                append("Topic: ").append(topic)
            }
            val midPoints = userPoints.drop(1).takeLast(3)
            if (midPoints.isNotEmpty()) {
                if (isNotEmpty()) append(" | ")
                append("User points: ").append(midPoints.joinToString("; "))
            }
            if (lastAssistant.isNotBlank()) {
                if (isNotEmpty()) append(" | ")
                append("Last reply covered: ").append(lastAssistant)
            }
        }.take(480)
    }

    private fun compactLine(text: String, maxLen: Int): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= maxLen) clean else clean.take(maxLen - 1).trimEnd() + "…"
    }
}
