package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.sports.EspnSportsParser
import com.buddyhug.couchside.core.sports.MatchableChannel
import com.buddyhug.couchside.core.sports.MatchedSportsChannel
import com.buddyhug.couchside.core.sports.SportGame
import com.buddyhug.couchside.core.sports.SportLeague
import com.buddyhug.couchside.core.sports.SportsCardModel
import com.buddyhug.couchside.core.sports.SportsChannelMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant

/**
 * Fetches multi-sport live scoreboards directly from ESPN's public JSON endpoints,
 * matches them against the user's configured IPTV sources, and enriches NFL games
 * with live Fantasy Stakes whenever the Bridge is paired.
 */
object SportsRepository {
    suspend fun fetchAllLeagues(
        http: OkHttpClient,
        leagues: List<SportLeague> = SportLeague.entries,
    ): List<SportGame> = withContext(Dispatchers.IO) {
        coroutineScope {
            leagues.map { league ->
                async { fetchLeague(http, league) }
            }.awaitAll().flatten()
        }
    }

    private fun fetchLeague(http: OkHttpClient, league: SportLeague): List<SportGame> =
        runCatching {
            val req = Request.Builder()
                .url(league.scoreboardUrl)
                .header("Accept", "application/json")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                EspnSportsParser.parse(body, league).games
            }
        }.getOrDefault(emptyList())

    /** Builds a snapshot of matchable channels from all loaded playable IPTV sources. */
    suspend fun buildMatchableChannels(model: AppModel, now: Instant = Instant.now()): List<MatchableChannel> =
        withContext(Dispatchers.Default) {
            val playable = model.sources
                .filter { it.kind != SourceKind.APP }
                .sortedBy { it.priority }
            val out = ArrayList<MatchableChannel>()
            for (source in playable) {
                val loaded = model.cachedWholeList(source) ?: continue
                val edits = model.edits(source)
                val editedList = EditedChannelList(loaded.list, edits)
                val xmltv = if (source.kind == SourceKind.M3U) runCatching { model.fullGuide(source) }.getOrNull() else null
                for (ch in loaded.allLiveChannels()) {
                    val edited = editedList.channel(ch.id)
                    val displayName = edited?.name ?: ch.name
                    val isFav = ch.id in edits.favorites
                    var progTitle: String? = null
                    var progDesc: String? = null
                    if (xmltv != null && ch.origin is LiveChannel.Origin.M3U) {
                        val current = xmltv.programs(ch.origin.channel).lastOrNull { it.isOn(now) }
                        progTitle = current?.title
                        progDesc = current?.summary
                    }
                    out += MatchableChannel(
                        sourceId = source.id,
                        channelId = ch.id,
                        channelName = displayName,
                        sourcePriority = source.priority,
                        isFavorite = isFav,
                        currentProgramTitle = progTitle,
                        currentProgramDescription = progDesc,
                    )
                }
            }
            out
        }

    /** Enriches raw multi-sport games with IPTV channel matches and optional NFL fantasy stakes. */
    fun buildCards(
        games: List<SportGame>,
        channels: List<MatchableChannel>,
        fantasyState: FantasyState,
    ): List<SportsCardModel> {
        val allTeams = fantasyState.teams.ifEmpty {
            fantasyState.matchup?.let { m ->
                listOf(
                    com.buddyhug.couchside.core.fantasy.FollowedTeam(
                        teamKey = m.me.teamId,
                        leagueId = m.leagueId,
                        teamId = m.me.teamId,
                        matchup = m,
                    ),
                )
            }.orEmpty()
        }

        return games.map { rawGame ->
            val isNfl = rawGame.league == SportLeague.NFL
            val bridgeGame = if (isNfl) fantasyState.games[rawGame.id] else null
            val effectiveGame = if (bridgeGame != null && bridgeGame.redZone && !rawGame.redZone) {
                rawGame.copy(redZone = true)
            } else {
                rawGame
            }

            val myStarters = if (isNfl) {
                val seen = HashSet<String>()
                val list = ArrayList<FantasyPlayer>()
                for (team in allTeams) {
                    val starters = team.matchup?.me?.startersIn(rawGame.id).orEmpty()
                    for (p in starters) {
                        val dedupKey = p.pid ?: "${p.name}|${p.nflTeam}"
                        if (seen.add(dedupKey)) list += p
                    }
                }
                list
            } else {
                emptyList()
            }

            val oppStarters = if (isNfl) {
                fantasyState.matchup?.opponent?.startersIn(rawGame.id).orEmpty()
            } else {
                emptyList()
            }

            val myRedZone = myStarters.any { it.state == PlayerState.RedZone }
            val bridgeMatches = if (isNfl) fantasyState.matchesFor(rawGame.id) else emptyList()
            val matches = SportsChannelMatch.match(effectiveGame, channels, bridgeMatches)

            SportsCardModel(
                game = effectiveGame,
                matches = matches,
                myStarters = myStarters,
                oppStarters = oppStarters,
                myRedZone = myRedZone,
            )
        }
    }

    /** Resolves a [MatchedSportsChannel] to a playable `(SourceConfig, LiveChannel)`. */
    suspend fun resolveMatchedChannel(
        match: MatchedSportsChannel,
        model: AppModel,
    ): Pair<SourceConfig, LiveChannel>? {
        val source = model.source(match.sourceId) ?: return null
        val loaded = model.cachedWholeList(source) ?: runCatching { model.wholeList(source) }.getOrNull() ?: return null
        val found = loaded.channel(match.channelId)
            ?: loaded.allLiveChannels().firstOrNull { it.name.equals(match.channelName, ignoreCase = true) }
            ?: return null
        val edited = EditedChannelList(loaded.list, model.edits(source)).channel(found.id)
        return source to (edited?.let { found.withEdits(it) } ?: found)
    }
}
