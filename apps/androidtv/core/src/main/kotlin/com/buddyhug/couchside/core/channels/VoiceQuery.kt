package com.buddyhug.couchside.core.channels

/**
 * Turns what the speech recognizer heard into what to search for: "Search for
 * Batman." becomes "Batman". Only a leading command and the full stop the
 * recognizer adds are removed; a name that starts with one of the words
 * ("Watch Dogs" alone, "Find Me") is kept, because a command needs something
 * after it.
 */
object VoiceQuery {
    private val commands = listOf(
        "search for", "search", "look for", "look up", "find me", "find", "show me", "show", "watch", "play",
        "go to", "put on", "turn on", "open", "tune to", "switch to",
    )

    fun clean(heard: String): String {
        var text = heard.trim().trimEnd('.', '!', '?', ',').trim()
        // "Hey Google, ..." style openers aren't passed on, but "please" can trail or lead.
        text = text.replace(Regex("^please\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+please$", RegexOption.IGNORE_CASE), "")
        for (command in commands) {
            val prefix = Regex("^${Regex.escape(command)}\\s+(.+)$", RegexOption.IGNORE_CASE)
            val rest = prefix.find(text)?.groupValues?.get(1)?.trim()
            if (!rest.isNullOrEmpty()) {
                return rest.replace(Regex("^(the|channel)\\s+(?=\\S)", RegexOption.IGNORE_CASE), "")
                    .ifEmpty { rest }
            }
        }
        return text
    }
}
