package org.example.codexdock

// Keep existing edits; recognition is a draft insertion, never an automatic send.
internal fun appendDictation(draft: String, spoken: String, limit: Int = 16000): String? {
    val text = spoken.trim()
    if (text.isEmpty()) return draft
    val separator = if (draft.isEmpty() || draft.last().isWhitespace()) "" else " "
    val result = draft + separator + text
    return result.takeIf { it.length <= limit }
}
internal fun isSlashCommand(text: String): Boolean = text.trimStart().startsWith("/")
