package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The league's money rules, as the bridge keeps them (the commissioner's notes). */
@Serializable
data class MoneyRules(
    val leagueFee: Double = 350.0,
    val survivorFee: Double = 50.0,
    val survivorStartWeek: Int = 3,
    val survivorEndWeek: Int = 14,
    val regularSeasonWeeks: Int = 14,
    val transactionFee: Double = 5.0,
    val transactionCap: Double = 2000.0,
    val weeklyHighPay: Double = 100.0,
    val payout1: Double = 1125.0,
    val payout2: Double = 725.0,
    val payout3: Double = 300.0,
)

@Serializable
data class MoneyTeamRef(val teamId: String = "", val teamName: String = "")

@Serializable
data class MoneyTeamPoints(val teamId: String = "", val teamName: String = "", val points: Double = 0.0)

@Serializable
data class SurvivorRound(
    val week: Int = 0,
    val final: Boolean = true,
    val eliminated: MoneyTeamPoints? = null,
    val lowest: MoneyTeamPoints? = null,
    val remaining: Int = 0,
)

@Serializable
data class SurvivorAlive(
    val teamId: String = "",
    val teamName: String = "",
    val seasonPoints: Double = 0.0,
    val thisWeek: Double? = null,
)

@Serializable
data class Survivor(
    val status: String = "notStarted",
    val startWeek: Int = 3,
    val endWeek: Int = 14,
    val pot: Double = 0.0,
    val rounds: List<SurvivorRound> = emptyList(),
    val alive: List<SurvivorAlive> = emptyList(),
    val winner: MoneyTeamRef? = null,
)

@Serializable
data class WeeklyHighWeek(
    val week: Int = 0,
    val final: Boolean = true,
    val winners: List<MoneyTeamPoints> = emptyList(),
    val each: Double = 0.0,
)

@Serializable
data class WeeklyHighBook(val pay: Double = 0.0, val weeks: List<WeeklyHighWeek> = emptyList())

@Serializable
data class TransactionPot(
    val count: Int = 0,
    val fee: Double = 0.0,
    val pot: Double = 0.0,
    val splitPot: Double = 0.0,
    val eachLeader: Double = 0.0,
    val overflow: Double = 0.0,
    val recordLeader: MoneyTeamRef? = null,
    val pointsLeader: MoneyTeamRef? = null,
)

@Serializable
data class MoneyFees(
    val leagueFee: Double = 0.0,
    val survivorFee: Double = 0.0,
    val leaguePot: Double = 0.0,
    val survivorPot: Double = 0.0,
)

@Serializable
data class MoneyPayouts(val first: Double = 0.0, val second: Double = 0.0, val third: Double = 0.0)

@Serializable
data class MoneyEarned(val teamId: String = "", val teamName: String = "", val weeklyHigh: Double = 0.0)

/**
 * `GET /api/league/money`: the survivor pool, weekly high score, transaction pot and payouts.
 * Worked out by the bridge from Yahoo each time. Hold it in memory only; the Yahoo numbers in it
 * are not to be saved (Yahoo's API terms).
 */
@Serializable
data class LeagueMoney(
    val leagueId: String = "",
    val leagueName: String = "",
    val week: Int = 1,
    val isDemo: Boolean = false,
    val rules: MoneyRules = MoneyRules(),
    val teamCount: Int = 0,
    val fees: MoneyFees = MoneyFees(),
    val payouts: MoneyPayouts = MoneyPayouts(),
    val survivor: Survivor = Survivor(),
    val weeklyHigh: WeeklyHighBook = WeeklyHighBook(),
    val transactions: TransactionPot = TransactionPot(),
    val earned: List<MoneyEarned> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        fun fromJson(text: String): LeagueMoney? = try {
            json.decodeFromString(serializer(), text)
        } catch (_: Exception) {
            null
        }
    }
}

/** One rule the TV can change: its key in `PUT /api/league/money/rules`, and how it steps. */
enum class MoneyRule(val key: String, val label: String, val step: Double, val isWeek: Boolean = false) {
    LEAGUE_FEE("leagueFee", "League fee", 10.0),
    SURVIVOR_FEE("survivorFee", "Survivor pool entry", 10.0),
    SURVIVOR_START("survivorStartWeek", "Survivor starts in week", 1.0, true),
    SURVIVOR_END("survivorEndWeek", "Survivor ends in week", 1.0, true),
    SEASON_WEEKS("regularSeasonWeeks", "Regular season weeks", 1.0, true),
    TRANSACTION_FEE("transactionFee", "Pickup fee", 1.0),
    TRANSACTION_CAP("transactionCap", "Pickup pot cap", 100.0),
    WEEKLY_HIGH("weeklyHighPay", "Weekly high score", 25.0),
    PAYOUT_1("payout1", "1st place", 25.0),
    PAYOUT_2("payout2", "2nd place", 25.0),
    PAYOUT_3("payout3", "3rd place", 25.0),
    ;

    fun valueIn(r: MoneyRules): Double = when (this) {
        LEAGUE_FEE -> r.leagueFee
        SURVIVOR_FEE -> r.survivorFee
        SURVIVOR_START -> r.survivorStartWeek.toDouble()
        SURVIVOR_END -> r.survivorEndWeek.toDouble()
        SEASON_WEEKS -> r.regularSeasonWeeks.toDouble()
        TRANSACTION_FEE -> r.transactionFee
        TRANSACTION_CAP -> r.transactionCap
        WEEKLY_HIGH -> r.weeklyHighPay
        PAYOUT_1 -> r.payout1
        PAYOUT_2 -> r.payout2
        PAYOUT_3 -> r.payout3
    }

    /** The rules with this one set to [v]. */
    fun withValue(r: MoneyRules, v: Double): MoneyRules = when (this) {
        LEAGUE_FEE -> r.copy(leagueFee = v)
        SURVIVOR_FEE -> r.copy(survivorFee = v)
        SURVIVOR_START -> r.copy(survivorStartWeek = v.toInt())
        SURVIVOR_END -> r.copy(survivorEndWeek = v.toInt())
        SEASON_WEEKS -> r.copy(regularSeasonWeeks = v.toInt())
        TRANSACTION_FEE -> r.copy(transactionFee = v)
        TRANSACTION_CAP -> r.copy(transactionCap = v)
        WEEKLY_HIGH -> r.copy(weeklyHighPay = v)
        PAYOUT_1 -> r.copy(payout1 = v)
        PAYOUT_2 -> r.copy(payout2 = v)
        PAYOUT_3 -> r.copy(payout3 = v)
    }

    /** The value after one step up or down, never below 0 (a week never below 1). */
    fun stepped(r: MoneyRules, up: Boolean): Double {
        val next = valueIn(r) + if (up) step else -step
        return maxOf(if (isWeek) 1.0 else 0.0, if (isWeek) minOf(next, 30.0) else next)
    }

    fun show(r: MoneyRules): String = if (isWeek) "week ${valueIn(r).toInt()}" else LeagueMoneyText.usd(valueIn(r))
}

object LeagueMoneyText {
    /** "$1,125", or "$12.50" when it isn't whole. */
    fun usd(amount: Double): String {
        val whole = amount == Math.rint(amount)
        val digits = if (whole) String.format(java.util.Locale.US, "%,d", amount.toLong()) else String.format(java.util.Locale.US, "%,.2f", amount)
        return "$$digits"
    }

    /** The survivor pool in a line, for its tile. */
    fun survivorLine(m: LeagueMoney): String {
        val s = m.survivor
        return when (s.status) {
            "notStarted" -> "Starts in week ${s.startWeek} · ${usd(s.pot)} to the last one in"
            "decided" -> "${s.winner?.teamName ?: "A team"} wins ${usd(s.pot)}"
            "ended" -> "${s.alive.size} teams made it · ${usd(s.pot)}"
            else -> "${s.alive.size} left · ${usd(s.pot)} to the last one in"
        }
    }

    /** The tile's one line: the pool, or the pot, whichever is the news. */
    fun tileLine(m: LeagueMoney?): String =
        if (m == null) "Survivor, pots, payouts" else survivorLine(m)

    /** The week in progress's lowest team, if there is one: who is on the bubble. */
    fun onTheBubble(m: LeagueMoney): MoneyTeamPoints? = m.survivor.rounds.lastOrNull { !it.final }?.lowest
}
