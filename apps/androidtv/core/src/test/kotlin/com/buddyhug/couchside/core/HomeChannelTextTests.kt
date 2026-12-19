package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.HomeChannelText
import com.buddyhug.couchside.core.fantasy.LeagueInfo
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MatchupStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeChannelTextTest {
    @Test
    fun `formats live and final matchup text for the Shield Home Screen`() {
        val live = Snapshot.matchup
        assertEquals("Couch Potatoes 85.9 – 79.4 Taco <Tuesday> & Co", HomeChannelText.title(live))
        val liveSub = HomeChannelText.subtitle(live)
        assertTrue(liveSub.contains("Made-up Main League"))
        assertTrue(liveSub.contains("71% win"))

        val finalMatchup = Matchup(
            week = 15,
            status = MatchupStatus.Final,
            leagueName = "Main League",
            me = FantasyTeam("1", "Couch Potatoes", 112.5, 112.5),
            opp = FantasyTeam("2", "Taco Co", 98.3, 98.3),
        )
        assertTrue(HomeChannelText.subtitle(finalMatchup).contains("Week 15 victory by 14.2"))
    }

    @Test
    fun `labels Yahoo and Sleeper leagues distinctly`() {
        val yahoo = LeagueInfo("470.l.1", "Main", "2026", "½-PPR Superflex", "470.l.1.t.1")
        val sleeper = LeagueInfo("sleeper:99", "Side", "2026", "PPR", "sleeper:99.r.1")
        assertEquals("Main (Yahoo · ½-PPR Superflex)", HomeChannelText.leagueLabel(yahoo))
        assertEquals("Side (Sleeper · PPR)", HomeChannelText.leagueLabel(sleeper))
    }
}
