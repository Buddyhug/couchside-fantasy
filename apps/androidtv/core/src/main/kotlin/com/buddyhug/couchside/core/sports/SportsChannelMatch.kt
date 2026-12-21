package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import java.util.Locale

/** A channel from a user's configured IPTV source, with optional currently airing EPG text. */
data class MatchableChannel(
    val sourceId: String,
    val channelId: String,
    val channelName: String,
    val sourcePriority: Int = 0,
    val isFavorite: Boolean = false,
    val currentProgramTitle: String? = null,
    val currentProgramDescription: String? = null,
)

enum class SportsMatchReason {
    BRIDGE,
    EPG_TEAMS,
    BROADCAST_NETWORK,
}

data class MatchedSportsChannel(
    val sourceId: String,
    val channelId: String,
    val channelName: String,
    val reason: SportsMatchReason,
    val score: Int,
)

/**
 * 3-tier multi-sport IPTV channel matcher:
 * 1. Bridge-resolved NFL matches (highest trust when paired).
 * 2. EPG program title/description naming both teams (nickname or full display name).
 * 3. National broadcast network name fallback (e.g. CBS, FOX, ESPN, TNT, NBA TV).
 */
object SportsChannelMatch {
    private val nonAlphaNum = Regex("[^\\p{L}\\p{N}+]+")

    /** Broadcast labels from ESPN mapped to normalized channel-name aliases. */
    private val networkAliases: Map<String, List<String>> = mapOf(
        "espn" to listOf("espn", "espn hd", "espn us"),
        "espn2" to listOf("espn2", "espn 2"),
        "espnu" to listOf("espnu", "espn u"),
        "espnews" to listOf("espnews", "espn news"),
        "espn+" to listOf("espn+", "espn plus"),
        "tnt" to listOf("tnt"),
        "tbs" to listOf("tbs"),
        "trutv" to listOf("trutv", "tru tv"),
        "cbs" to listOf("cbs"),
        "cbssn" to listOf("cbssn", "cbs sports", "cbs sports network"),
        "cbs sports network" to listOf("cbs sports network", "cbs sports", "cbssn"),
        "fox" to listOf("fox"),
        "fs1" to listOf("fs1", "fox sports 1"),
        "fs2" to listOf("fs2", "fox sports 2"),
        "nbc" to listOf("nbc"),
        "nbcsn" to listOf("nbcsn", "nbc sports"),
        "abc" to listOf("abc"),
        "nfl net" to listOf("nfl network", "nfl net", "nfln"),
        "nfl network" to listOf("nfl network", "nfl net", "nfln"),
        "nfln" to listOf("nfl network", "nfl net", "nfln"),
        "nba tv" to listOf("nba tv", "nbatv"),
        "nbatv" to listOf("nba tv", "nbatv"),
        "nhl net" to listOf("nhl network", "nhl net"),
        "nhl network" to listOf("nhl network", "nhl net"),
        "mlb net" to listOf("mlb network", "mlb net"),
        "mlb network" to listOf("mlb network", "mlb net"),
        "usa" to listOf("usa network", "usa"),
        "usa net" to listOf("usa network", "usa"),
        "peacock" to listOf("peacock"),
        "btn" to listOf("big ten network", "btn"),
        "secn" to listOf("sec network", "secn"),
        "sec network" to listOf("sec network", "secn"),
        "accn" to listOf("acc network", "accn"),
        "acc network" to listOf("acc network", "accn"),
        "paramount+" to listOf("paramount+", "paramount plus"),
        "apple tv" to listOf("apple tv", "mls season pass"),
        "mls season pass" to listOf("mls season pass", "apple tv"),
    )

    /** Words that disqualify a generic network match (e.g. FOX News != FOX Sports/local FOX). */
    private val networkExclusions: Map<String, List<String>> = mapOf(
        "fox" to listOf("news", "business", "weather", "soul", "movies", "deportes"),
        "cbs" to listOf("news", "reality"),
        "nbc" to listOf("news", "msnbc", "cnbc", "universo", "telemundo"),
        "abc" to listOf("news", "spark", "family"),
        "espn" to listOf("espn2", "espn 2", "espnu", "espnews", "espn+", "deportes", "play"),
        "usa" to listOf("today"),
    )

    fun match(
        game: SportGame,
        channels: List<MatchableChannel>,
        bridgeMatches: List<ChannelMatch> = emptyList(),
        maxResults: Int = 6,
    ): List<MatchedSportsChannel> {
        if (channels.isEmpty() && bridgeMatches.isEmpty()) return emptyList()

        val scored = ArrayList<MatchedSportsChannel>()
        val seen = HashSet<String>()

        // Tier 1: Bridge matches (NFL)
        for (bm in bridgeMatches) {
            val resolved = channels.firstOrNull {
                it.channelId == bm.channelId || it.channelName.equals(bm.channelName, ignoreCase = true)
            }
            val sourceId = resolved?.sourceId ?: bm.sourceId
            val channelId = resolved?.channelId ?: bm.channelId
            val key = "$sourceId|$channelId"
            if (seen.add(key)) {
                scored += MatchedSportsChannel(
                    sourceId = sourceId,
                    channelId = channelId,
                    channelName = resolved?.channelName ?: bm.channelName,
                    reason = SportsMatchReason.BRIDGE,
                    score = 1000 + qualityBonus(resolved),
                )
            }
        }

        val awayTerms = teamSearchTerms(game.away)
        val homeTerms = teamSearchTerms(game.home)
        val normalizedBroadcasts = game.broadcasts
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotEmpty() }

        for (ch in channels) {
            val key = "${ch.sourceId}|${ch.channelId}"
            if (key in seen) continue

            // Tier 2: EPG program names both teams
            val epgText = paddedWords(listOfNotNull(ch.currentProgramTitle, ch.currentProgramDescription).joinToString(" "))
            if (epgText.isNotEmpty() && matchesTeam(epgText, awayTerms) && matchesTeam(epgText, homeTerms)) {
                seen += key
                scored += MatchedSportsChannel(
                    sourceId = ch.sourceId,
                    channelId = ch.channelId,
                    channelName = ch.channelName,
                    reason = SportsMatchReason.EPG_TEAMS,
                    score = 500 + qualityBonus(ch),
                )
                continue
            }

            // Tier 3: National broadcast network match against channel name
            if (normalizedBroadcasts.isNotEmpty() && matchesAnyBroadcast(ch.channelName, normalizedBroadcasts)) {
                seen += key
                scored += MatchedSportsChannel(
                    sourceId = ch.sourceId,
                    channelId = ch.channelId,
                    channelName = ch.channelName,
                    reason = SportsMatchReason.BROADCAST_NETWORK,
                    score = 200 + qualityBonus(ch),
                )
            }
        }

        return scored
            .sortedByDescending { it.score }
            .take(maxResults)
    }

    private fun qualityBonus(ch: MatchableChannel?): Int {
        if (ch == null) return 0
        var bonus = 0
        if (ch.isFavorite) bonus += 40
        val upper = ch.channelName.uppercase(Locale.US)
        if ("4K" in upper || "UHD" in upper) bonus += 25
        else if ("FHD" in upper || "1080" in upper || "HD" in upper) bonus += 15
        if ("60FPS" in upper || "RAW" in upper) bonus += 10
        // Lower sourcePriority number means higher priority
        bonus -= (ch.sourcePriority.coerceIn(0, 20) * 2)
        return bonus
    }

    private fun teamSearchTerms(team: SportTeam): List<String> {
        val terms = LinkedHashSet<String>()
        val nameWords = paddedWords(team.name)
        if (nameWords.length >= 5) terms += nameWords
        val displayWords = paddedWords(team.displayName)
        if (displayWords.length >= 5) terms += displayWords
        // Also extract the last word (often the nickname, e.g. "Lakers", "Chiefs", "Bruins")
        val lastWord = team.displayName.trim().split(nonAlphaNum).lastOrNull { it.length >= 4 }
        if (lastWord != null) {
            val padded = paddedWords(lastWord)
            if (padded.isNotEmpty()) terms += padded
        }
        return terms.toList()
    }

    private fun matchesTeam(paddedEpg: String, terms: List<String>): Boolean =
        terms.any { paddedEpg.contains(it) }

    private fun matchesAnyBroadcast(channelName: String, broadcasts: List<String>): Boolean {
        val paddedCh = paddedWords(channelName)
        if (paddedCh.isEmpty()) return false
        for (rawNet in broadcasts) {
            val aliases = networkAliases[rawNet] ?: listOf(rawNet)
            val exclusions = networkExclusions[rawNet].orEmpty()
            if (exclusions.any { paddedCh.contains(paddedWords(it)) }) continue
            if (aliases.any { alias ->
                    val paddedAlias = paddedWords(alias)
                    paddedAlias.isNotEmpty() && paddedCh.contains(paddedAlias)
                }
            ) {
                return true
            }
        }
        return false
    }

    private fun paddedWords(text: String): String {
        val parts = text.lowercase(Locale.US).split(nonAlphaNum).filter { it.isNotEmpty() }
        return if (parts.isEmpty()) "" else parts.joinToString(" ", prefix = " ", postfix = " ")
    }
}
