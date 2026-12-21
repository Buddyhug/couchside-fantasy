package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.ChatKind
import com.buddyhug.couchside.core.fantasy.ChatMessage
import com.buddyhug.couchside.core.fantasy.Fantasy
import com.buddyhug.couchside.core.fantasy.FantasyLayout
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.Play
import com.buddyhug.couchside.core.fantasy.PlayKind
import com.buddyhug.couchside.core.fantasy.PresenceDevice
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.SpoilerShield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class ChatAndSpoilerTest {
    private val at = Instant.parse("2026-12-20T18:30:00Z")

    @Test
    fun `decodes chat, react, presence, and play messages and reduces into FantasyState`() {
        val chatJson = """
            {"t":"chat","v":1,"message":{"id":"m1","leagueId":"L1","userId":"u2","userName":"Mike","teamName":"Taco Co","text":"BOOM!","wallTime":"2026-12-20T18:30:00Z","kind":"taunt","reactions":{}}}
        """.trimIndent()
        val reactJson = """{"t":"react","v":1,"messageId":"m1","reactions":{"🔥":2}}"""
        val presenceJson = """
            {"t":"presence","v":1,"presence":[{"userId":"u2","name":"Mike","teamName":"Taco Co","gameId":"g1","channelLabel":"CBS HD","delaySec":20,"device":"web"}]}
        """.trimIndent()
        val playJson = """
            {"t":"play","v":1,"play":{"id":"p1","gameId":"g1","wallTime":"2026-12-20T18:30:00Z","kind":"score","playerId":"pl1","side":"me","text":"Chase +6.5","fantasyPoints":6.5}}
        """.trimIndent()

        var state = FantasyState()
        state = Fantasy.reduce(state, BridgeProtocol.decode(chatJson), at)
        assertEquals(1, state.chat.size)
        assertEquals(ChatKind.Taunt, state.chat[0].kind)
        assertEquals(1, state.unreadChat)

        state = Fantasy.reduce(state, BridgeProtocol.decode(reactJson), at)
        assertEquals(mapOf("🔥" to 2), state.chat[0].reactions)

        state = Fantasy.reduce(state, BridgeProtocol.decode(presenceJson), at)
        assertEquals(1, state.presence.size)
        assertEquals(PresenceDevice.Web, state.presence[0].device)
        assertEquals(1, state.watchersOf("g1").size)

        state = Fantasy.reduce(state, BridgeProtocol.decode(playJson), at)
        assertEquals(1, state.plays.size)
        assertEquals(PlayKind.Score, state.plays[0].kind)
    }

    @Test
    fun `encodes watching, chatSend, and chatReact`() {
        val watch = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.watching("g1", "CBS HD", 35)) as JsonObject
        assertEquals("watching", watch["t"]?.jsonPrimitive?.content)
        assertEquals("g1", watch["gameId"]?.jsonPrimitive?.content)
        assertEquals(35, watch["delaySec"]?.jsonPrimitive?.int)

        val send = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.chatSend("Boom!", "gloat", "p1")) as JsonObject
        assertEquals("chat.send", send["t"]?.jsonPrimitive?.content)
        assertEquals("gloat", send["kind"]?.jsonPrimitive?.content)
        assertEquals("p1", send["refPlayId"]?.jsonPrimitive?.content)

        val react = BridgeProtocol.json.parseToJsonElement(BridgeProtocol.chatReact("m1", "😂")) as JsonObject
        assertEquals("chat.react", react["t"]?.jsonPrimitive?.content)
        assertEquals("m1", react["messageId"]?.jsonPrimitive?.content)
        assertEquals("😂", react["emoji"]?.jsonPrimitive?.content)
    }

    @Test
    fun `spoiler shield holds plays and refPlayId messages until stream catches up, never own messages`() {
        val play = Play("p1", "g1", "2026-12-20T18:30:00Z", PlayKind.Score, text = "TD")
        val otherMsg = ChatMessage("m1", "L1", "u2", "Mike", "Taco", "TD!!", "2026-12-20T18:30:00Z", ChatKind.Gloat, refPlayId = "p1")
        val ownMsg = ChatMessage("m2", "L1", "u1", "Me", "Couch", "Yes!", "2026-12-20T18:30:00Z", ChatKind.Gloat, refPlayId = "p1")
        val regularMsg = ChatMessage("m3", "L1", "u2", "Mike", "Taco", "Hey", "2026-12-20T18:30:00Z", ChatKind.Text)

        // At +10s with 35s delay: play and otherMsg are held; ownMsg and regularMsg show.
        val t10 = at.plusSeconds(10)
        assertEquals(emptyList<Play>(), SpoilerShield.visiblePlays(listOf(play), delaySec = 35, now = t10))
        assertEquals(
            listOf("m2", "m3"),
            SpoilerShield.visibleMessages(listOf(otherMsg, ownMsg, regularMsg), myTeamId = "u1", delaySec = 35, now = t10).map { it.id },
        )

        // At +35s: everything is released.
        val t35 = at.plusSeconds(35)
        assertEquals(listOf(play), SpoilerShield.visiblePlays(listOf(play), delaySec = 35, now = t35))
        assertEquals(3, SpoilerShield.visibleMessages(listOf(otherMsg, ownMsg, regularMsg), myTeamId = "u1", delaySec = 35, now = t35).size)

        // Effective delay priority and presence deltas.
        assertEquals(35, SpoilerShield.effectiveDelaySec(true, 0, null, SourceKind.XTREAM))
        assertEquals(5, SpoilerShield.effectiveDelaySec(true, 0, null, SourceKind.M3U))
        assertEquals(18, SpoilerShield.effectiveDelaySec(true, 0, 18, SourceKind.XTREAM))
        assertEquals(25, SpoilerShield.effectiveDelaySec(true, 25, 18, SourceKind.XTREAM))
        assertEquals(0, SpoilerShield.effectiveDelaySec(false, 25, 18, SourceKind.XTREAM))

        assertEquals("15 s ahead of you", SpoilerShield.presenceDelta(35, 20))
        assertEquals("10 s behind you", SpoilerShield.presenceDelta(10, 20))
        assertNull(SpoilerShield.presenceDelta(20, 19))
    }

    @Test
    fun `places docked chat in left column below island`() {
        val bare = FantasyLayout.dockedChat(null)
        assertEquals(FantasyLayout.MARGIN, bare.x)
        assertEquals(FantasyLayout.TOP, bare.y)

        val underIsland = FantasyLayout.dockedChat(80f)
        assertEquals(FantasyLayout.TOP + 80f + FantasyLayout.UNDER_ISLAND, underIsland.y)
        assertFalse(underIsland.height <= 0f)
        assertTrue(underIsland.width == FantasyLayout.COLUMN)
    }
}

class ChatThreadsTest {
    private fun msg(id: String, gameId: String?) = com.buddyhug.couchside.core.fantasy.ChatMessage(
        id = id, leagueId = "L1", userId = "u", userName = "U", text = id, wallTime = "2026-12-21T18:00:00Z", gameId = gameId,
    )

    @Test
    fun `the thread view keeps only the game's messages`() {
        val all = listOf(msg("a", "g1"), msg("b", null), msg("c", "g2"), msg("d", "g1"))
        assertEquals(listOf("a", "d"), com.buddyhug.couchside.core.fantasy.ChatThreads.view(all, "g1", true).map { it.id })
        assertEquals(all, com.buddyhug.couchside.core.fantasy.ChatThreads.view(all, "g1", false))
        assertEquals(all, com.buddyhug.couchside.core.fantasy.ChatThreads.view(all, null, true))
    }

    @Test
    fun `chat send carries the game id and decodes it back`() {
        val text = BridgeProtocol.chatSend("What a catch", gameId = "401873109")
        assertTrue(text.contains("\"gameId\":\"401873109\""))
        val chatJson = """{"t":"chat","v":1,"message":{"id":"m1","leagueId":"L1","userId":"u2","userName":"Mike","text":"x","wallTime":"2026-12-21T18:00:00Z","kind":"text","gameId":"g1","reactions":{}}}"""
        val state = Fantasy.reduce(FantasyState(), BridgeProtocol.decode(chatJson), Instant.parse("2026-12-21T18:00:00Z"))
        assertEquals("g1", state.chat.single().gameId)
    }
}
