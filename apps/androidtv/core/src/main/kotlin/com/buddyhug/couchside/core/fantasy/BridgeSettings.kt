package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.sports.ScoreBar
import com.buddyhug.couchside.core.sports.ScoreBarMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The fantasy bridge this TV uses, its sign-in there, and how the overlay looks. Saved on the TV, encrypted. */
@Serializable
data class BridgeSettings(
    /** As typed, such as "http://192.168.1.20:8787". */
    val address: String? = null,
    /**
     * A second address for the same bridge, tried when [address] can't be reached, such as the
     * bridge's Tailscale address while away from home. The TV goes back to [address] when it answers.
     */
    val fallbackAddress: String? = null,
    /** This TV's sign-in at the bridge, from pairing. Never shown or logged. */
    val deviceToken: String? = null,
    val layout: OverlayLayout = OverlayLayout.Overlay,
    /** The Doo Doo & Chuckles look (the mockup's T), off unless turned on. */
    val leagueTheme: Boolean = false,
    val islandSpot: IslandSpot = IslandSpot.TopCenter,
    val islandColumn: IslandColumn = IslandColumn.Left,
    val islandOpen: Boolean = false,
    /** How see-through the island's background is, in percent: 0 is the usual look, up to [MAX_ISLAND_TRANSPARENCY]. */
    val islandTransparency: Int = 0,
    /** Auto-follow red-zone alerts (the mockup's A): switches channels when your starter enters the red zone. */
    val autoFollow: Boolean = false,
    /** Cycle teams (HANDOFF 4.10, the mockup's island setting): every 10 seconds, the next followed team that's playing. Off by default. */
    val cycleTeams: Boolean = false,
    /** A red-zone pop-up with a Watch button over any screen outside the player ([RedZonePopup]). */
    val redZonePopup: Boolean = true,
    /** A Replay card on any screen when your player scores. */
    val scoreReplayCard: Boolean = true,
    /** A card, or a toast in the player, when a starter is listed out or doubtful before kickoff ([StarterOutWatch]). */
    val starterOutAlerts: Boolean = true,
    /** Include high-leverage opponent red-zone drives in alerts and Smart Director auto-follow. */
    val autoFollowOpponents: Boolean = false,
    /** Spoiler shield (HANDOFF 4.5): holds scores, games, plays and chat until your stream catches up. */
    val spoilerShield: Boolean = true,
    /** NFL team codes whose games hide their scores, plays and alerts (spoiler mode per team, [TeamSpoilers]). */
    val hiddenTeams: Set<String> = emptySet(),
    /** NFL team codes that get a Watch toast at kickoff ([GameReminders]). */
    val remindTeams: Set<String> = emptySet(),
    /**
     * The Sports tab's leagues besides the NFL, by the bridge's ids ([SportsLeagueChoices]), or null
     * for whatever the bridge reads by default (its SPORTS_LEAGUES).
     */
    val sportsLeagues: List<String>? = null,
    /** Teams followed on the Sports tab in any league, as "nba:NYK" ([SportsFollows]): first on the tab, and a toast when their games start. */
    val followedTeams: Set<String> = emptySet(),
    /** Teams outside the NFL whose scores are hidden, as "nba:NYK". The NFL's are [hiddenTeams]. */
    val hiddenSportsTeams: Set<String> = emptySet(),
    /** When the player shows the score of the game on screen, in any league ([ScoreBar]). */
    val scoreBar: ScoreBarMode = ScoreBarMode.Changes,
    /** Show the betting line and over/under on games that haven't started. Off: this is a family TV. */
    val showLines: Boolean = false,
    /** A "Catch up" toast with the game's key plays when you tune to a game that's already on ([CatchUp]). */
    val catchUp: Boolean = true,
    /** Show only the game on screen's chat thread, not the whole league's chat ([ChatThreads]). */
    val chatThreadOnly: Boolean = false,
    /** Manual stream-delay override in seconds; 0 means use measured HLS delay or per-source default. */
    val delayOverrideSec: Int = 0,
    /** Family-friendly chat filter: masks profanity in Trash Talk and chat toasts on this TV. */
    val swearFilter: Boolean = false,
    /** Where floating chat & alert bubbles appear over the video. */
    val toastSpot: ToastSpot = ToastSpot.TopCenter,
    /** Stream Guardian backup-channel failover on IPTV buffering spikes. */
    val streamGuardian: StreamGuardianMode = StreamGuardianMode.Prompt,
    /** Shield "Display over other apps" floating mini-island when watching Prime Video / YouTube TV. */
    val floatingIslandOverApps: Boolean = false,
    /** Selected NFL team code (e.g. "KC", "PHI", "DET"), or null for Default Couchside Dark. */
    val nflTeamTheme: String? = null,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    /** The island's background strength, 1.0 (the usual look) down to 0.4, from [islandTransparency]. */
    val islandBackdropAlpha: Float get() = 1f - islandTransparency.coerceIn(0, MAX_ISLAND_TRANSPARENCY) / 100f

    /** Next step of the island's transparency setting, wrapping back to solid. */
    fun nextIslandTransparency(): Int =
        if (islandTransparency >= MAX_ISLAND_TRANSPARENCY) 0 else islandTransparency.coerceAtLeast(0) + ISLAND_TRANSPARENCY_STEP

    companion object {
        const val MAX_ISLAND_TRANSPARENCY = 60
        const val ISLAND_TRANSPARENCY_STEP = 20

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        /** What was saved. A value from a later version takes its default, and a file that can't be read, all of them. */
        fun fromJson(text: String): BridgeSettings = try {
            json.decodeFromString(serializer(), text)
        } catch (e: IllegalArgumentException) {
            BridgeSettings()
        }
    }
}
