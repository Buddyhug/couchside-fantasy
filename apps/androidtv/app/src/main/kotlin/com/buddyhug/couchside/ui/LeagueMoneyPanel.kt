package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.LeagueMoney
import com.buddyhug.couchside.core.fantasy.LeagueMoneyText
import com.buddyhug.couchside.core.fantasy.LeagueMoneyText.usd
import com.buddyhug.couchside.core.fantasy.MoneyRule

/**
 * The League money section under the Fantasy page's League row: the survivor pool, weekly high
 * score, pickup pot, payouts and the rules behind them. The numbers come from the bridge, which
 * reads Yahoo again each time; nothing here is saved. Rows take focus so the remote can scroll.
 */
internal fun LazyListScope.leagueMoneyItems(
    money: LeagueMoney?,
    note: String?,
    loading: Boolean,
    onRefresh: () -> Unit,
    onEditRule: (MoneyRule) -> Unit,
) {
    item("money-hdr") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader("${money?.leagueName?.ifBlank { null } ?: "League"} money" + (money?.let { " · week ${it.week}" } ?: ""))
            if (money?.isDemo == true) {
                Text(
                    "DEMO",
                    color = Palette.gold,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(Palette.gold.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            ActionButton(if (loading) "Reading Yahoo…" else "Refresh", onRefresh, enabled = !loading)
        }
    }
    if (money == null) {
        item("money-none") {
            MoneyCard {
                Text(if (loading) "Working out the league money…" else "No league money yet", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    note ?: "The bridge reads each week's scores from Yahoo, so this takes a few seconds.",
                    color = Palette.mute,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }
        }
        return
    }
    if (note != null) item("money-note") { MoneyCard { Text("Showing the last answer. $note", color = Palette.hot, fontSize = 13.sp) } }

    // Survivor pool
    val s = money.survivor
    item("money-surv-hdr") { SectionHeader("Survivor pool · lowest score each week is out") }
    item("money-surv") {
        MoneyRow(
            "Survivor",
            LeagueMoneyText.survivorLine(money),
            when (s.status) {
                "notStarted" -> "Week ${s.startWeek} to ${s.endWeek}"
                "decided" -> "Done"
                else -> "Week ${money.week}"
            },
            highlight = s.status == "decided",
        )
    }
    LeagueMoneyText.onTheBubble(money)?.let { low ->
        item("money-bubble") {
            MoneyRow("On the bubble", "${low.teamName} is lowest right now", FantasyText.points(low.points), danger = true)
        }
    }
    items(s.rounds.filter { it.final && it.eliminated != null }.reversed(), key = { "money-out:${it.week}" }) { r ->
        val out = r.eliminated!!
        MoneyRow("Week ${r.week}", "${out.teamName} is out", FantasyText.points(out.points), note = "${r.remaining} left")
    }
    if (s.status != "decided" && s.alive.isNotEmpty()) {
        item("money-alive-hdr") { SectionHeader("Still in (${s.alive.size})") }
        items(s.alive, key = { "money-in:${it.teamId}" }) { t ->
            MoneyRow(t.teamName, "${FantasyText.points(t.seasonPoints)} on the season", t.thisWeek?.let { FantasyText.points(it) } ?: "")
        }
    }

    // Weekly high score
    item("money-high-hdr") { SectionHeader("Weekly high score · ${usd(money.weeklyHigh.pay)} each week") }
    if (money.weeklyHigh.weeks.isEmpty()) {
        item("money-high-none") { MoneyRow("No weeks yet", "The best score of each regular-season week wins", "") }
    } else {
        items(money.weeklyHigh.weeks.reversed(), key = { "money-hi:${it.week}" }) { w ->
            val names = w.winners.joinToString(" and ") { it.teamName }
            MoneyRow(
                "Week ${w.week}",
                names,
                if (w.final) usd(w.each) else "so far",
                note = w.winners.firstOrNull()?.let { FantasyText.points(it.points) } ?: "",
            )
        }
    }
    if (money.earned.isNotEmpty()) {
        item("money-earned-hdr") { SectionHeader("Won from weekly highs so far") }
        items(money.earned, key = { "money-earn:${it.teamId}" }) { e -> MoneyRow(e.teamName, "", usd(e.weeklyHigh)) }
    }

    // Transaction pot
    val t = money.transactions
    item("money-tx-hdr") { SectionHeader("Pickup pot · ${usd(t.fee)} a pickup") }
    item("money-tx") {
        MoneyRow("${t.count} pickups", "Pot ${usd(t.pot)}", usd(t.pot), note = if (t.overflow > 0) "${usd(t.overflow)} over the cap goes to the champion" else "Split two ways, ${usd(t.eachLeader)} each")
    }
    t.recordLeader?.let { l -> item("money-tx-rec") { MoneyRow("Best record", l.teamName, usd(t.eachLeader), note = "leads now") } }
    t.pointsLeader?.let { l -> item("money-tx-pts") { MoneyRow("Most points", l.teamName, usd(t.eachLeader), note = "leads now") } }

    // Payouts and fees
    item("money-pay-hdr") { SectionHeader("League pot · ${money.teamCount} teams in at ${usd(money.fees.leagueFee)}") }
    item("money-pay-1") { MoneyRow("1st place", "", usd(money.payouts.first)) }
    item("money-pay-2") { MoneyRow("2nd place", "", usd(money.payouts.second)) }
    item("money-pay-3") { MoneyRow("3rd place", "", usd(money.payouts.third)) }
    item("money-pay-pot") { MoneyRow("Collected", "League ${usd(money.fees.leaguePot)} plus survivor ${usd(money.fees.survivorPot)}", usd(money.fees.leaguePot + money.fees.survivorPot)) }

    // Rules
    item("money-rules-hdr") { SectionHeader("The rules (press OK on one to change it)") }
    items(MoneyRule.entries, key = { "money-rule:${it.key}" }) { rule ->
        MoneyRow(rule.label, "", rule.show(money.rules), onClick = { onEditRule(rule) })
    }
    item("money-fine") {
        Text(
            "Fantasy data provided by Yahoo Fantasy. Worked out each time you open this, never saved. Ties for lowest go to the team with fewer points on the season.",
            color = Palette.dim,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

@androidx.compose.runtime.Composable
private fun MoneyCard(content: @androidx.compose.runtime.Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.card).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { content() }
}

/** One line of the money screen. OK does nothing unless [onClick] is given, but the remote can move down the list. */
@androidx.compose.runtime.Composable
private fun MoneyRow(
    title: String,
    detail: String,
    amount: String,
    note: String = "",
    highlight: Boolean = false,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    FocusSurface(onClick = onClick ?: {}, modifier = Modifier.fillMaxWidth(), color = if (highlight) Palette.selected else Palette.card) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, color = if (danger) RowInk.hot else RowInk.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(210.dp))
            Column(Modifier.weight(1f)) {
                if (detail.isNotBlank()) Text(detail, color = RowInk.text, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (note.isNotBlank()) Text(note, color = RowInk.mute, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (amount.isNotBlank()) Text(amount, color = if (highlight) RowInk.gold else RowInk.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}
