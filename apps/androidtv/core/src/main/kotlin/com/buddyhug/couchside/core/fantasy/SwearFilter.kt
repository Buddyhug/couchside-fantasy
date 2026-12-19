package com.buddyhug.couchside.core.fantasy

/**
 * Optional client-side profanity filter for Trash Talk when watching with kids.
 * Masks matched words with `****` while preserving normal football terminology
 * (e.g. "pass", "class", "grass", "sack", "kick"). Pure logic, unit-tested.
 */
object SwearFilter {
    private val pattern = Regex(
        pattern = "\\b(" + listOf(
            "motherfuck\\w*",
            "fuck\\w*",
            "bullshit\\w*",
            "dipshit\\w*",
            "shit\\w*",
            "bitch\\w*",
            "asshole\\w*",
            "dumbass\\w*",
            "jackass\\w*",
            "badass\\w*",
            "bastard\\w*",
            "cunt\\w*",
            "dickhead\\w*",
            "dicks?",
            "cocksuck\\w*",
            "cocks?",
            "puss(?:y|ies)",
            "whore\\w*",
            "sluts?",
            "piss(?:ed|ing)?",
            "damn(?:ed|it)?",
            "goddamn\\w*",
            "hell",
            "crap\\w*",
            "wtf",
            "stfu",
            "lmfao",
            "omfg",
        ).joinToString("|") + ")\\b",
        option = RegexOption.IGNORE_CASE,
    )

    /** Masks profanity in [text] when [enabled] is true. */
    fun clean(text: String, enabled: Boolean): String {
        if (!enabled || text.isEmpty()) return text
        return pattern.replace(text) { "****" }
    }

    /** Returns [messages] with their text masked when [enabled] is true. */
    fun clean(messages: List<ChatMessage>, enabled: Boolean): List<ChatMessage> {
        if (!enabled) return messages
        return messages.map { it.copy(text = clean(it.text, true)) }
    }
}
