package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.ChannelQuality
import com.buddyhug.couchside.core.guide.GuideProgram
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** A channel on one of this TV's sources, as [SportsChannels] looks at it. [id] is the app's own key for it. */
data class SportsChannel(val id: String, val name: String, val number: String? = null, val group: String? = null)

/** Programs that the guide lists for one or more channels, by [SportsChannel.id]. */
data class SportsListing(val channelIds: List<String>, val programs: List<GuideProgram>)

/**
 * One source's channels, read once for every game: a source can have tens of thousands, and
 * reading a name takes a few patterns. Keep it for as long as the channel list it came from.
 */
class SportsChannelIndex(val sourceId: String, channels: List<SportsChannel>) {
    internal class Named(val channel: SportsChannel, val bare: Set<String>)

    internal val byId: Map<String, Named>

    /** Channels by each name a network could be called ("espn"). */
    internal val byBare: Map<String, List<Named>>

    /** Home-market channels with an over-the-air network's name in theirs: "FOX 5 New York". */
    internal val homeStations: List<Named>

    /** Channels named for a game: two sides around "vs" or "@". */
    internal val events: List<Named>

    init {
        val all = channels.map { Named(it, SportsChannels.bareNames(it.name)) }
        byId = all.associateBy { it.channel.id }
        val bare = HashMap<String, MutableList<Named>>()
        for (c in all) for (name in c.bare) bare.getOrPut(name) { ArrayList(1) } += c
        byBare = bare
        homeStations = all.filter { c -> c.bare.any(SportsChannels.STATION::containsMatchIn) && HomeMarket.has(c.channel) }
        events = all.filter { SportsChannels.EVENT_SHAPE.containsMatchIn(it.channel.name) }
    }
}

/** A source's channels with what the guide lists on them. [listings] can be empty, or cover some channels only. */
class SportsSource(val index: SportsChannelIndex, val listings: List<SportsListing> = emptyList())

/**
 * Finds which of this TV's own channels show each game, so the Sports tab has channels without
 * pairing and without the bridge having the TV's sources. A port of the bridge's matcher
 * (bridge/src/match/sports.ts), with the same three tiers: the guide's listings, channels named
 * for the game, then the network ESPN lists. It differs where the TV has less to go on:
 *
 * - It covers the NFL too: the bridge sends the NFL's channels only to a paired TV.
 * - The TV's guide keeps no categories, so the sport can also be said by the channel's name or group.
 * - A network channel whose listing is about the sport but names no teams ("NBA Basketball") counts.
 * - An over-the-air network with several of a league's games on at once ("FOX" on an NFL Sunday)
 *   counts only when a listing names the teams: your station shows one of them.
 * - It reads more ways of writing a name: "US ★ ESPN ᴴᴰ", "USA ESPN (H)".
 */
object SportsChannels {
    private const val ACCEPT_AT = 3
    private const val TOP_SCORE = 6.0
    private const val MAX_PER_GAME = 10

    /** A network match's confidence: a guess from the channel's name, below any listing's. */
    private const val NETWORK_CONFIDENCE = 0.35
    private val BEFORE_START: Duration = Duration.ofMinutes(30)

    private fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    internal val EVENT_SHAPE = words("""\S\s+(?:vs\.?|v\.?|@|at)\s+\S""")
    internal val STATION = Regex("""\b(?:abc|cbs|fox|nbc)\b""")
    private val NOT_THE_GAME = words("""\b(?:pre-?game|post-?game|pre-?match|post-?match|highlights?|replay|classic|encore|recap|preview|in 60|condensed|red ?zone|whip-?around)\b""")
    private val SPORTS_GROUP = words("""\bsports?\b""")
    private val UHD = words("""\b(?:4K|UHD)\b""")
    private val HD = words("""\b(?:FHD|HD|1080[pi]?|720p)\b""")
    private val FULL_HD = words("""\b(?:FHD|1080[pi]?)\b""")
    private val SD = words("""\bSD\b""")
    private val HIGH_FRAME_RATE = words("""\b(?:60|50)\s?FPS\b""")
    private val SPARE = words("""\b(?:backup|alt(?:ernate)?|feed\s?2|secondary)\b""")

    private class Sport(says: String, other: String, minutes: Long) {
        /** Says the sport or league. */
        val says = words("""\b(?:$says)\b""")

        /** Says another level of it: not this league's game. */
        val other = words("""\b(?:$other)\b""")

        /** How long a game usually runs, for which listings are candidates. */
        val length: Duration = Duration.ofMinutes(minutes)
    }

    private val SOCCER = Sport("soccer|futbol|fútbol|football|Premier League|EPL|MLS|Champions League|UEFA|UCL", "NFL|college|NCAA|American football", 150)
    private val SPORTS = mapOf(
        "nfl" to Sport("NFL|football", "college|NCAA|CFL|soccer", 210),
        "nba" to Sport("NBA|basketball", "college|NCAA|WNBA|G League", 180),
        "nhl" to Sport("NHL|hockey", "college|NCAA|AHL", 180),
        "mlb" to Sport("MLB|baseball", "college|NCAA", 240),
        "ncaaf" to Sport("college football|NCAA|CFB|bowl|football", "NFL|basketball", 270),
        "ncaab" to Sport("college basketball|NCAA|basketball", "NBA|WNBA|women'?s", 150),
        "epl" to SOCCER,
        "mls" to SOCCER,
        "ucl" to SOCCER,
    )

    /** Any sport's words, to put most of a big guide aside before looking for teams. */
    private val ANY_SPORT = words("""\b(?:NFL|football|NBA|basketball|NHL|hockey|MLB|baseball|NCAA|CFB|bowl|soccer|futbol|fútbol|Premier League|EPL|MLS|Champions League|UEFA|UCL)\b""")

    /** Club names too common to settle which team a listing means on their own. */
    private val COMMON_NAMES = setOf("united", "city", "fc", "sc", "cf", "club", "athletic", "real", "sporting", "inter", "state", "town", "county", "rovers", "wanderers")

    /** How listings name a team: its full name or nickname is sure; its place or abbreviation (capitals only) could be another's. */
    private class TeamWords(team: SportsTeam) {
        private val sure: Regex?
        private val unsure: List<Regex>

        init {
            val place = team.location?.trim().orEmpty()
            val names = listOf(team.displayName, team.name, if (place.isNotEmpty() && team.name != team.displayName) "$place ${team.name}" else "")
                .map { it.trim() }.filter { it.length >= 3 && it.lowercase() !in COMMON_NAMES }.distinct()
            sure = names.takeIf { it.isNotEmpty() }?.let { all -> words("""\b(?:${all.joinToString("|", transform = Regex::escape)})\b""") }
            unsure = buildList {
                if (place.length >= 3 && names.none { it.equals(place, ignoreCase = true) }) add(words("""\b${Regex.escape(place)}\b"""))
                val abbr = team.abbr.trim()
                if (abbr.length >= 2) add(Regex("""\b${Regex.escape(abbr)}\b"""))
            }
        }

        fun isIn(text: String): Boolean = sure?.containsMatchIn(text) == true || unsure.any { it.containsMatchIn(text) }
    }

    /**
     * ESPN's network names, as channel names write them. A name not here stands for itself
     * ("MSG", "YES", "Sportsnet"). Streaming services aren't channels and are left out.
     */
    private val NETWORKS: Map<String, List<String>> = listOf(
        listOf("espn2", "espn 2"),
        listOf("espnu", "espn u"),
        listOf("espnews", "espn news"),
        listOf("nbcsn", "nbc sports network"),
        listOf("trutv", "tru tv"),
        listOf("fs1", "fox sports 1"),
        listOf("fs2", "fox sports 2"),
        listOf("cbssn", "cbs sports network", "cbs sports net", "cbs sports"),
        listOf("nfl network", "nfl net", "nfln"),
        listOf("nba tv", "nbatv"),
        listOf("nhl network", "nhl net"),
        listOf("mlb network", "mlb net"),
        listOf("usa network", "usa net", "usa"),
        listOf("big ten network", "btn", "big ten"),
        listOf("sec network", "secn"),
        listOf("acc network", "accn"),
        listOf("universo", "nbc universo"),
    ).flatMap { names -> names.map { it to names } }.toMap()
    private val STREAMING = words("""\b(?:peacock|prime video|apple tv|mls season pass|league pass|max|youtube|dazn|fubo|\w+\+)""")
    private val OVER_THE_AIR = setOf("abc", "cbs", "fox", "nbc")

    private val COUNTRY = Regex("""^\s*(?:[\[(]\s*(?:us|usa|u\.s\.|ca|uk)\s*[\])]\s*[:|\-–]?|(?:us|usa|u\.s\.|ca|uk)\s*[:|\-–])\s*""")
    private val QUALITY_WORDS = Regex("""\b(?:4k|8k|uhd|fhd|hd|sd|hq|hevc|h\.?26[45]|1080[pi]?|2160p|3840p|720p|60\s?fps|50\s?fps|backup|alt|east|west|feed|raw|vip)\b""")

    /** Small raised letters and digits, which some providers write quality with: "ESPN ᴴᴰ". */
    private val RAISED = Regex("[\u00B2\u00B3\u00B9\u02B0-\u02B8\u1D2C-\u1D6A\u2070-\u209C]+")

    /** A provider's tag for which copy it is: "ESPN (H)". */
    private val COPY_TAG = Regex("""[\[(]\s*[a-z0-9]{1,2}\s*[\])]""")
    private val NOT_NAME = Regex("""[^\p{L}\p{N}+]+""")
    private val LOOSE_COUNTRY = Regex("""^(?:us|usa) (?=\S)""")

    /** A channel name as a network name: no country tag, quality or punctuation. "US: ESPN 4K 60FPS" gives "espn". */
    fun bareName(name: String): String = name.lowercase()
        .replace(COUNTRY, "")
        .replace(RAISED, " ")
        .replace(COPY_TAG, " ")
        .replace(QUALITY_WORDS, " ")
        .replace(NOT_NAME, " ")
        .trim()

    /** [bareName], and the same without a country said with no mark after it: "USA ESPN" could be either. */
    internal fun bareNames(name: String): Set<String> {
        val bare = bareName(name)
        if (bare.isEmpty()) return emptySet()
        val loose = LOOSE_COUNTRY.replace(bare, "")
        return if (loose == bare) setOf(bare) else setOf(bare, loose)
    }

    private class Network(val broadcast: Broadcast, val names: List<String>, /** Finds an over-the-air network in a home station's name. */ val station: Regex?)

    private fun networks(game: SportsGame, games: List<SportsGame>): List<Network> = game.broadcasts.mapNotNull { broadcast ->
        if (STREAMING.containsMatchIn(broadcast.name)) return@mapNotNull null
        val key = bareName(broadcast.name).ifEmpty { return@mapNotNull null }
        if (key in OVER_THE_AIR && isRegional(game, key, games)) return@mapNotNull null
        Network(broadcast, NETWORKS[key] ?: listOf(key), if (key in OVER_THE_AIR) Regex("""\b$key\b""") else null)
    }

    /** Whether the network has another of the league's games on at the same time, so each city's station shows its own. */
    private fun isRegional(game: SportsGame, network: String, games: List<SportsGame>): Boolean {
        val start = game.startTime ?: return false
        return games.any { other ->
            other.league == game.league && other.id != game.id &&
                other.startTime?.let { Duration.between(start, it).abs() < Duration.ofMinutes(150) } == true &&
                other.broadcasts.any { bareName(it.name) == network }
        }
    }

    private fun SportsChannelIndex.on(network: Network): List<SportsChannelIndex.Named> =
        network.names.flatMap { byBare[it].orEmpty() } + network.station?.let { s -> homeStations.filter { c -> c.bare.any(s::containsMatchIn) } }.orEmpty()

    /**
     * The channels worth asking the guide about, most useful first, for a source whose guide is
     * read a channel at a time: the best channels of each game's networks, for games on now or
     * within [ahead], then channels named for the league. At most [limit].
     */
    fun worthListing(games: List<SportsGame>, index: SportsChannelIndex, now: Instant, ahead: Duration = Duration.ofHours(8), limit: Int = 60): List<String> {
        val soon = games.filter { g -> !g.isDone && g.league in SPORTS && (g.isOn || g.startTime?.let { it < now + ahead && it > now - Duration.ofHours(5) } == true) }
            .sortedWith(compareBy({ !it.isOn }, { it.startTime ?: Instant.MAX }))
        val picked = LinkedHashSet<String>()
        for (game in soon) for (network in networks(game, emptyList())) {
            index.on(network).distinct().sortedBy { streamRank(it.channel.name) }.take(3).forEach { picked += it.channel.id }
        }
        val leagues = soon.map { it.league }.distinct().mapNotNull { LEAGUE_NAMES[it] }
        if (picked.size < limit && leagues.isNotEmpty()) {
            val named = words("""\b(?:${leagues.joinToString("|")})\b""")
            index.byId.values.asSequence().filter { named.containsMatchIn(it.channel.name) && !NOT_THE_GAME.containsMatchIn(it.channel.name) }
                .take(limit).forEach { picked += it.channel.id }
        }
        return picked.take(limit)
    }

    private val LEAGUE_NAMES = mapOf("nfl" to "NFL", "nba" to "NBA", "nhl" to "NHL", "mlb" to "MLB", "epl" to "EPL|Premier League", "mls" to "MLS", "ucl" to "UCL|Champions League")

    private class Candidate(val source: Int, val channel: SportsChannel, val score: Int, val network: Boolean)

    /** A program with the words the guide has for it, that could be about a sport. */
    private class Program(val source: Int, val channels: List<SportsChannel>, val program: GuideProgram, val said: String)

    /**
     * Each game's channels, best first, by [SportsRow.key]: [sources] in priority order. Games
     * that are over have none, and a game with no channel isn't in the answer.
     */
    suspend fun find(games: List<SportsGame>, sources: List<SportsSource>): Map<String, List<ChannelMatch>> {
        val open = games.filter { !it.isDone && it.startTime != null && it.league in SPORTS }
        if (open.isEmpty() || sources.isEmpty()) return emptyMap()
        val from = open.minOf { it.startTime!! } - BEFORE_START
        val to = open.maxOf { it.startTime!! + SPORTS.getValue(it.league).length }

        val programs = ArrayList<Program>()
        /** Each source's programs by channel, for what's on a network at the start. */
        val listed = sources.map { HashMap<String, List<GuideProgram>>() }
        for ((at, source) in sources.withIndex()) {
            currentCoroutineContext().ensureActive()
            for (listing in source.listings) {
                val channels = listing.channelIds.mapNotNull { source.index.byId[it]?.channel }.ifEmpty { continue }
                val inTime = listing.programs.filter { it.start < to && it.end > from }.ifEmpty { continue }
                for (c in channels) listed[at][c.id] = inTime
                val named = channels.first().let { "${it.name} ${it.group.orEmpty()}" }
                for (p in inTime) {
                    val said = "${p.title} ${p.summary.orEmpty()} $named"
                    if (ANY_SPORT.containsMatchIn(said)) programs += Program(at, channels, p, said)
                }
            }
        }

        val found = LinkedHashMap<String, List<ChannelMatch>>()
        for (game in open) {
            currentCoroutineContext().ensureActive()
            val matches = candidates(game, open, sources, programs, listed)
                .sortedWith(compareBy({ it.network }, { it.source }, { !HomeMarket.has(it.channel) }, { streamRank(it.channel.name) }, { -it.score }, { it.channel.number?.toDoubleOrNull() ?: Double.MAX_VALUE }, { it.channel.name }))
                .take(MAX_PER_GAME)
                .map { it.toMatch(game, sources[it.source].index.sourceId) }
            if (matches.isNotEmpty()) found[ScoreBar.key(game)] = matches
        }
        return found
    }

    private fun candidates(game: SportsGame, games: List<SportsGame>, sources: List<SportsSource>, programs: List<Program>, listed: List<Map<String, List<GuideProgram>>>): Collection<Candidate> {
        val sport = SPORTS.getValue(game.league)
        val start = game.startTime!!
        val home = TeamWords(game.home)
        val away = TeamWords(game.away)
        val best = HashMap<Pair<Int, String>, Candidate>()
        fun keep(c: Candidate) {
            val key = c.source to c.channel.id
            val before = best[key]
            if (before == null || (before.network && !c.network) || (before.network == c.network && c.score > before.score)) best[key] = c
        }

        for (p in programs) {
            if (p.program.start >= start + sport.length || p.program.end <= start - BEFORE_START) continue
            val score = programScore(p, sport, home, away) ?: continue
            for (c in p.channels) (score + bonus(c)).let { if (it >= ACCEPT_AT) keep(Candidate(p.source, c, it, network = false)) }
        }
        val networks = networks(game, games)
        for ((at, source) in sources.withIndex()) {
            for (event in source.index.events) {
                val c = event.channel
                val score = eventScore(c, sport, start, home, away) ?: continue
                keep(Candidate(at, c, score + bonus(c), network = false))
            }
            for (network in networks) {
                val carriers = source.index.on(network).distinct()
                // What the guide has at the start, on any copy of the network: it stands for the ones with no listing.
                val on = carriers.mapNotNull { c -> listed[at][c.channel.id]?.filter { it.isOn(start + Duration.ofMinutes(1)) }?.takeIf { it.isNotEmpty() }?.let { c to it } }.toMap()
                val couldBe = on.mapValues { (_, list) -> list.any { couldBeTheGame(it, sport, home, away) } }
                for (c in carriers) if (couldBe[c] ?: (couldBe.isEmpty() || couldBe.values.any { it })) keep(Candidate(at, c.channel, ACCEPT_AT, network = true))
            }
        }
        return best.values
    }

    private fun bonus(c: SportsChannel): Int = (if (c.group?.let(SPORTS_GROUP::containsMatchIn) == true) 1 else 0) + if (UHD.containsMatchIn(c.name)) 1 else 0

    private fun programScore(p: Program, sport: Sport, home: TeamWords, away: TeamWords): Int? {
        val title = p.program.title
        if (NOT_THE_GAME.containsMatchIn(title) || !sport.says.containsMatchIn(p.said) || sport.other.containsMatchIn(title)) return null
        val homeInTitle = home.isIn(title)
        val awayInTitle = away.isIn(title)
        if (homeInTitle && awayInTitle) return 3
        // The guide has no subtitle here: many give the teams in the summary, under "NBA Basketball".
        val summary = p.program.summary ?: return null
        if (!(homeInTitle || home.isIn(summary)) || !(awayInTitle || away.isIn(summary))) return null
        // A show about the sport that talks about both teams isn't the game: its title has to say it's one.
        return if (homeInTitle || awayInTitle || GAME_TITLE.containsMatchIn(title)) 3 else 2
    }

    /** A title that says a game is on without naming it: "NBA Basketball", "NHL Hockey", "College Football", "NFL". */
    private val GAME_TITLE = words("""^\W*(?:live\W+)?(?:\d{4}\W+)?(?:(?:NFL|NBA|NHL|MLB|MLS|NCAA|EPL|college|men's|premier league|champions league|UEFA|English|USA)\W*)*(?:football|basketball|hockey|baseball|soccer)?\W*(?:live)?\W*$""")

    /** Whether what a network has on at the start can be the game: it names the teams, or it's about the sport with no teams named. */
    private fun couldBeTheGame(p: GuideProgram, sport: Sport, home: TeamWords, away: TeamWords): Boolean {
        val said = "${p.title} ${p.summary.orEmpty()}"
        if (NOT_THE_GAME.containsMatchIn(p.title) || sport.other.containsMatchIn(p.title)) return false
        if (home.isIn(said) && away.isIn(said)) return true
        return sport.says.containsMatchIn(p.title) && !EVENT_SHAPE.containsMatchIn(said)
    }

    private fun eventScore(c: SportsChannel, sport: Sport, start: Instant, home: TeamWords, away: TeamWords): Int? {
        if (NOT_THE_GAME.containsMatchIn(c.name) || sport.other.containsMatchIn(c.name)) return null
        if (!sport.says.containsMatchIn(c.name) && c.group?.let(sport.says::containsMatchIn) != true) return null
        if (!home.isIn(c.name) || !away.isIn(c.name)) return null
        return when (EventTiming.agrees(c.name, start)) {
            false -> null
            true -> 4
            null -> 3
        }
    }

    private fun quality(name: String): ChannelQuality? = when {
        UHD.containsMatchIn(name) -> ChannelQuality.Uhd
        HD.containsMatchIn(name) -> ChannelQuality.Hd
        SD.containsMatchIn(name) -> ChannelQuality.Sd
        else -> null
    }

    /** How good a stream a channel's name promises, lower first: 4K, 1080, HD, nothing said, SD; 60 fps a little ahead, a spare copy a little behind. */
    private fun streamRank(name: String): Int {
        val base = when (quality(name)) {
            ChannelQuality.Uhd -> 0
            ChannelQuality.Hd -> if (FULL_HD.containsMatchIn(name)) 10 else 20
            ChannelQuality.Sd -> 40
            else -> 30
        }
        return base - (if (HIGH_FRAME_RATE.containsMatchIn(name)) 1 else 0) + if (SPARE.containsMatchIn(name)) 5 else 0
    }

    private fun Candidate.toMatch(game: SportsGame, sourceId: String) = ChannelMatch(
        gameId = game.id,
        sourceId = sourceId,
        channelId = channel.id,
        channelNumber = channel.number?.toDoubleOrNull(),
        channelName = channel.name,
        confidence = if (network) NETWORK_CONFIDENCE else (min(1.0, score / TOP_SCORE) * 100).roundToInt() / 100.0,
        quality = quality(channel.name),
    )

    /** What [find]'s answer depends on, scores, clocks and a game's end left out, to know when to look again. */
    fun signature(games: List<SportsGame>): List<Any?> = games.map { listOf(it.league, it.id, it.start, it.broadcasts) }

    /** [state] with [found]'s channels on the games the bridge sent none for. The NFL's go in [fillNfl]. */
    fun fill(state: SportsState, found: Map<String, List<ChannelMatch>>): SportsState {
        if (found.isEmpty()) return state
        return state.copy(leagues = state.leagues.map { league ->
            if (league.league == SportsBoard.NFL) league else league.copy(matches = fill(league, league.matches, found))
        })
    }

    /** The NFL's channels: the bridge's [matches], and [found]'s for the games it sent none for. */
    fun fillNfl(state: SportsState, matches: List<ChannelMatch>, found: Map<String, List<ChannelMatch>>): List<ChannelMatch> =
        state.league(SportsBoard.NFL)?.let { fill(it, matches, found) } ?: matches

    private fun fill(league: SportsLeague, matches: List<ChannelMatch>, found: Map<String, List<ChannelMatch>>): List<ChannelMatch> {
        val have = matches.mapTo(HashSet()) { it.gameId }
        return matches + league.games.filter { it.id !in have && !it.isDone }.flatMap { found[ScoreBar.key(it)].orEmpty() }
    }
}

/**
 * The home market, whose stations come first and are the only cities' stations that count for
 * a network's game: the bridge's default (bridge/src/match/market.ts), New York.
 */
internal object HomeMarket {
    private val PLACES = Regex("""(?<![\p{L}\p{N}])(?:New York|Manhattan|Brooklyn|Long Island|Newark|Tri-State)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
    private val CALL_SIGNS = Regex("""(?<![\p{L}\p{N}])(?:NYC|NY|WCBS|WNBC|WNYW|WABC|WPIX|WWOR|WNET|WLIW|WNJU|WXTV|WLNY|WMBC|WNJN|WFUT|WPXN|WRNN|SNY|MSG|YES)(?:-(?:TV|DT|HD))?(?![\p{L}\p{N}])""")

    fun has(channel: SportsChannel): Boolean = isIn(channel.name) || channel.group?.let(::isIn) == true

    private fun isIn(text: String) = PLACES.containsMatchIn(text) || CALL_SIGNS.containsMatchIn(text)
}

/** What a channel named for a game says about when it is (a port of bridge/src/match/events.ts), to turn down last week's name. */
internal object EventTiming {
    private const val SLACK_MINUTES = 60
    private val EASTERN: ZoneId = ZoneId.of("America/New_York")
    private val UTC: ZoneId = ZoneId.of("UTC")
    private val ZONES = mapOf(
        "E" to EASTERN, "C" to ZoneId.of("America/Chicago"), "M" to ZoneId.of("America/Denver"), "P" to ZoneId.of("America/Los_Angeles"),
        "GMT" to ZoneId.of("Europe/London"), "BST" to ZoneId.of("Europe/London"), "UK" to ZoneId.of("Europe/London"), "UTC" to UTC,
    )
    private const val MONTHS = "jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec"
    private val TIME = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?\s*\(?(ET|EST|EDT|CT|CST|CDT|MT|MST|MDT|PT|PST|PDT|GMT|BST|UK|UTC)?\)?(?![\d/])""", RegexOption.IGNORE_CASE)
    private val NUMERIC_DATE = Regex("""\b(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\b""")
    private val MONTH_DAY = Regex("""\b($MONTHS)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b""", RegexOption.IGNORE_CASE)
    private val DAY_MONTH = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?\s+($MONTHS)[a-z]*\b""", RegexOption.IGNORE_CASE)

    /** Whether every date and time in [name] agrees with [start]: the day in Eastern time or UTC, the time within an hour. Null when it gives none. */
    fun agrees(name: String, start: Instant): Boolean? {
        val date = date(name)
        val times = times(NUMERIC_DATE.replace(name, " "))
        if (date == null && times.isEmpty()) return null
        if (date != null && listOf(EASTERN, UTC).none { zone -> start.atZone(zone).let { it.monthValue to it.dayOfMonth } == date }) return false
        return times.all { (minutes, zone) ->
            val apart = abs(start.atZone(zone).let { it.hour * 60 + it.minute } - minutes)
            min(apart, 1440 - apart) <= SLACK_MINUTES
        }
    }

    private fun month(name: String) = MONTHS.split("|").indexOf(name.take(3).lowercase()) + 1

    private fun date(name: String): Pair<Int, Int>? {
        NUMERIC_DATE.find(name)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        MONTH_DAY.find(name)?.let { return month(it.groupValues[1]) to it.groupValues[2].toInt() }
        return DAY_MONTH.find(name)?.let { month(it.groupValues[2]) to it.groupValues[1].toInt() }
    }

    /** Times in minutes after midnight, with their zones (Eastern unless said). Only with minutes or am/pm: "NFL 03" isn't 3 o'clock. */
    private fun times(name: String): List<Pair<Int, ZoneId>> = TIME.findAll(name).mapNotNull { m ->
        val (h, minutes, half, zone) = m.destructured
        if (minutes.isEmpty() && half.isEmpty()) return@mapNotNull null
        var hour = h.toInt()
        val minute = minutes.toIntOrNull() ?: 0
        if (hour > 23 || minute > 59) return@mapNotNull null
        if (half.isNotEmpty()) {
            if (hour !in 1..12) return@mapNotNull null
            hour = hour % 12 + if (half.startsWith("p", ignoreCase = true)) 12 else 0
        }
        val at = zone.uppercase()
        (hour * 60 + minute) to if (at.isEmpty()) EASTERN else ZONES[at] ?: ZONES.getValue(at.take(1))
    }.toList()
}
