package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.EspnLeagueHttp
import com.buddyhug.couchside.core.fantasy.EspnLeagueRef
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The TV's side of docs/bridge-api.md's `/device/espn`. */
class EspnLeagueTest {
    @Test
    fun `reads a league number or ESPN's links`() {
        assertEquals(EspnLeagueRef("123456"), EspnLeagueHttp.ref(" 123456 "))
        assertEquals(
            EspnLeagueRef("123456", 4),
            EspnLeagueHttp.ref("https://fantasy.espn.com/football/team?leagueId=123456&teamId=4&seasonId=2026"),
        )
        assertEquals(EspnLeagueRef("99"), EspnLeagueHttp.ref("fantasy.espn.com/football/league?leagueId=99"))
        assertNull(EspnLeagueHttp.ref("https://fantasy.espn.com/football/league"))
        assertNull(EspnLeagueHttp.ref("12 34"))
        assertNull(EspnLeagueHttp.ref("../admin"))
    }

    @Test
    fun `says what's wrong before asking`() {
        assertNotNull(EspnLeagueHttp.problem(""))
        assertNotNull(EspnLeagueHttp.problem("my league"))
        assertNull(EspnLeagueHttp.problem("123456"))
    }

    @Test
    fun `reads the saved leagues, names as text`() {
        val list = EspnLeagueHttp.leagues(
            """{"leagues":[
              {"leagueId":"espn:368876","teamId":"espn:368876.t.2","name":"Couch & Co. League","teamName":"<Draft> Dodgers"},
              {"leagueId":"espn:333","teamId":"espn:333.t.1","name":null,"teamName":null,"problem":"espn_private"}
            ],"max":8}""",
        )
        assertEquals(8, list.max)
        assertEquals("<Draft> Dodgers · Couch & Co. League", list.leagues[0].label)
        assertEquals("ESPN league 333 · private now", list.leagues[1].label)
        assertEquals("368876", list.leagues[0].espnId)
        assertEquals(2, list.leagues[0].teamNumber)
    }

    @Test
    fun `reads a league's teams and starts on the right one`() {
        val league = EspnLeagueHttp.teams(
            """{"leagueId":"espn:368876","name":"Couch & Co. League","season":"2026","teams":[
              {"teamId":"espn:368876.t.1","team":1,"name":"Gridiron Gang","owner":"manager9"},
              {"teamId":"espn:368876.t.2","team":2,"name":"Sofa Kings","owner":null}
            ]}""",
        )
        assertEquals("368876", league.espnId)
        assertEquals(listOf("Gridiron Gang (manager9)", "Sofa Kings"), league.teams.map { it.label })
        assertEquals(1, EspnLeagueHttp.startAt(league.teams, 2))
        assertEquals(0, EspnLeagueHttp.startAt(league.teams, 9))
        assertEquals(0, EspnLeagueHttp.startAt(league.teams, null))
    }

    @Test
    fun `sends the league and team`() {
        assertEquals("""{"league":"368876","team":4}""", EspnLeagueHttp.follow("368876", 4))
        assertEquals("device/espn/368876", EspnLeagueHttp.leaguePath("espn:368876"))
    }
}
