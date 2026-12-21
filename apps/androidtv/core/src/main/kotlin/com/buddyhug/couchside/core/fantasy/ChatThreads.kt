package com.buddyhug.couchside.core.fantasy

/** Game threads inside the league's chat (borrowed from Sleeper's per-game chat, kept league-only). */
object ChatThreads {
    /** [messages] as they read for the game on screen: just that game's thread when [threadOnly], else all of them. */
    fun view(messages: List<ChatMessage>, gameId: String?, threadOnly: Boolean): List<ChatMessage> =
        if (!threadOnly || gameId == null) messages else messages.filter { it.gameId == gameId }
}
