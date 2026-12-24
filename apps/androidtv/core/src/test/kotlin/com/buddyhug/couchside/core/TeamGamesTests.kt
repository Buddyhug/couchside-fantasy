package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.sports.TeamGames
import java.time.Instant
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TeamGamesTest {
    private val body = """{"team":"Colombia","kind":"national","updatedAt":"x",
      "games":[
        {"id":"fifa.friendly:3","league":"epl","start":"2026-03-20T11:30:00Z","status":"live","detail":"12'","clock":"12'",
         "home":{"abbr":"BRA","name":"Brazil","displayName":"Brazil","score":1},"away":{"abbr":"COL","name":"Colombia","displayName":"Colombia","score":0},"note":"Friendly"},
        {"id":"fifa.friendly:1","league":"epl","start":"2026-03-24T01:30:00Z","status":"pre","detail":"8:30 PM",
         "home":{"abbr":"COL","name":"Colombia","displayName":"Colombia"},"away":{"abbr":"CHI","name":"Chile","displayName":"Chile"}}],
      "matches":[{"gameId":"fifa.friendly:3","sourceId":"s","channelId":"a","channelName":"Win Sports","confidence":0.7},
                 {"gameId":"fifa.friendly:3","sourceId":"s","channelId":"b","channelName":"Caracol","confidence":0.9},
                 {"gameId":"fifa.friendly:1","sourceId":"s","channelId":"c","channelName":"RCN","confidence":0.8}]}"""
    private val zone = ZoneId.of("America/New_York")

    @Test
    fun `the live game is featured, with its own channels best first`() {
        val t = TeamGames.decode(body)!!
        assertEquals("fifa.friendly:3", t.featured!!.id)
        assertEquals(listOf("Caracol", "Win Sports"), t.channels.map { it.channelName })
    }

    @Test
    fun `it says when in plain words`() {
        val t = TeamGames.decode(body)!!
        val now = Instant.parse("2026-03-20T12:00:00Z")
        assertEquals("LIVE 12' · 1–0", TeamGames.when_(t.games[0], now, zone))
        assertEquals("Mon, Mar 23 · 9:30 PM", TeamGames.when_(t.games[1], now, zone))
        assertEquals("Tonight 9:30 PM", TeamGames.when_(t.games[1], Instant.parse("2026-03-24T00:00:00Z"), zone))
        assertEquals(null, TeamGames.decode("nope"))
    }
}
