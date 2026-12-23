package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.LeagueMoney
import com.buddyhug.couchside.core.fantasy.LeagueMoneyText
import com.buddyhug.couchside.core.fantasy.MoneyRule
import com.buddyhug.couchside.core.fantasy.MoneyRules
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LeagueMoneyTest {
    private val body = """
        {"leagueId":"demo","leagueName":"Doo Doo & Chuckles","week":8,"isDemo":true,"teamCount":12,
         "future":"field",
         "rules":{"leagueFee":350,"survivorFee":50,"survivorStartWeek":3,"survivorEndWeek":14,"regularSeasonWeeks":14,
                  "transactionFee":5,"transactionCap":2000,"weeklyHighPay":100,"payout1":1125,"payout2":725,"payout3":300},
         "fees":{"leagueFee":350,"survivorFee":50,"leaguePot":4200,"survivorPot":600},
         "payouts":{"first":1125,"second":725,"third":300},
         "survivor":{"status":"running","startWeek":3,"endWeek":14,"pot":600,
            "rounds":[{"week":3,"final":true,"eliminated":{"teamId":"a","teamName":"Taco","points":71.5},"remaining":11},
                      {"week":4,"final":false,"lowest":{"teamId":"b","teamName":"Punt","points":30.2},"remaining":11}],
            "alive":[{"teamId":"b","teamName":"Punt","seasonPoints":500.5,"thisWeek":30.2}]},
         "weeklyHigh":{"pay":100,"weeks":[{"week":1,"final":true,"winners":[{"teamId":"b","teamName":"Punt","points":140.1}],"each":100}]},
         "transactions":{"count":187,"fee":5,"pot":935,"splitPot":935,"eachLeader":467.5,"overflow":0,"recordLeader":{"teamId":"b","teamName":"Punt"}},
         "earned":[{"teamId":"b","teamName":"Punt","weeklyHigh":100}]}
    """.trimIndent()

    @Test
    fun readsTheBridgesAnswerAndIgnoresNewFields() {
        val m = LeagueMoney.fromJson(body)
        assertNotNull(m)
        assertEquals(12, m!!.teamCount)
        assertEquals("Taco", m.survivor.rounds[0].eliminated?.teamName)
        assertNull(m.survivor.rounds[0].lowest)
        assertEquals(30.2, m.survivor.alive[0].thisWeek)
        assertEquals(467.5, m.transactions.eachLeader)
        assertNull(m.transactions.pointsLeader)
        assertNull(LeagueMoney.fromJson("nope"))
    }

    @Test
    fun writesMoneyAndLines() {
        assertEquals("$1,125", LeagueMoneyText.usd(1125.0))
        assertEquals("$467.50", LeagueMoneyText.usd(467.5))
        val m = LeagueMoney.fromJson(body)!!
        assertEquals("1 left · $600 to the last one in", LeagueMoneyText.survivorLine(m))
        assertEquals("Punt", LeagueMoneyText.onTheBubble(m)?.teamName)
        assertEquals("Survivor, pots, payouts", LeagueMoneyText.tileLine(null))
        val decided = m.copy(survivor = m.survivor.copy(status = "decided", winner = com.buddyhug.couchside.core.fantasy.MoneyTeamRef("b", "Punt")))
        assertEquals("Punt wins $600", LeagueMoneyText.survivorLine(decided))
    }

    @Test
    fun stepsRulesAndKeepsThemInRange() {
        val r = MoneyRules()
        assertEquals(360.0, MoneyRule.LEAGUE_FEE.stepped(r, true))
        assertEquals(0.0, MoneyRule.TRANSACTION_FEE.stepped(r.copy(transactionFee = 0.0), false))
        assertEquals(1.0, MoneyRule.SURVIVOR_START.stepped(r.copy(survivorStartWeek = 1), false))
        assertEquals(30.0, MoneyRule.SURVIVOR_END.stepped(r.copy(survivorEndWeek = 30), true))
        assertEquals("week 3", MoneyRule.SURVIVOR_START.show(r))
        assertEquals("$1,125", MoneyRule.PAYOUT_1.show(r))
        assertEquals(4, MoneyRule.SURVIVOR_START.withValue(r, 4.0).survivorStartWeek)
        assertEquals(400.0, MoneyRule.LEAGUE_FEE.withValue(r, 400.0).leagueFee)
    }
}
