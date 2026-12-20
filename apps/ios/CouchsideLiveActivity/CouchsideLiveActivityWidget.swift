import ActivityKit
import SwiftUI
import WidgetKit

@main
struct CouchsideLiveActivityBundle: WidgetBundle {
    var body: some Widget {
        CouchsideLiveActivityWidget()
    }
}

struct CouchsideLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: CouchsideActivityAttributes.self) { context in
            LockScreenBannerView(attributes: context.attributes, state: context.state)
                .activityBackgroundTint(
                    context.attributes.leagueTheme
                        ? Color(red: 0.11, green: 0.07, blue: 0.04)
                        : Color(red: 0.05, green: 0.07, blue: 0.11)
                )
                .activitySystemActionForegroundColor(.white)
        } dynamicIsland: { context in
            let accent = context.attributes.leagueTheme
                ? Color(red: 1.0, green: 0.79, blue: 0.24)
                : Color(red: 0.24, green: 0.94, blue: 0.63)
            let oppColor = context.attributes.leagueTheme
                ? Color(red: 0.78, green: 0.54, blue: 0.36)
                : Color(red: 1.0, green: 0.56, blue: 0.64)

            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(context.attributes.myTeam)
                            .font(.caption2.bold())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Text(formatPts(context.state.me))
                            .font(.title2.bold().monospacedDigit())
                            .foregroundStyle(accent)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    VStack(alignment: .trailing, spacing: 2) {
                        Text(context.attributes.oppTeam)
                            .font(.caption2.bold())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Text(formatPts(context.state.opp))
                            .font(.title2.bold().monospacedDigit())
                            .foregroundStyle(oppColor)
                    }
                }
                DynamicIslandExpandedRegion(.center) {
                    Text("\(context.state.winChance)% WIN")
                        .font(.caption.bold())
                        .foregroundStyle(accent)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(spacing: 6) {
                        WinChanceBar(winChance: context.state.winChance, accent: accent, oppColor: oppColor)
                        HStack {
                            if let last = context.state.last {
                                Text("\(last.side == "me" ? "▲" : "▼") \(last.text) (+\(formatPts(last.points)))")
                                    .font(.caption2.bold())
                                    .foregroundStyle(last.side == "me" ? accent : oppColor)
                                    .lineLimit(1)
                            } else {
                                Text("Need \(formatPts(context.state.need)) · \(context.state.yetToPlay) left")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                    }
                }
            } compactLeading: {
                Text("\(context.attributes.leagueTheme ? "😂" : "")\(formatPts(context.state.me))")
                    .font(.caption.bold().monospacedDigit())
                    .foregroundStyle(accent)
            } compactTrailing: {
                Text("\(formatPts(context.state.opp)) · \(context.state.winChance)%")
                    .font(.caption2.bold().monospacedDigit())
                    .foregroundStyle(.white)
            } minimal: {
                Text("\(context.state.winChance)%")
                    .font(.caption2.bold().monospacedDigit())
                    .foregroundStyle(accent)
            }
        }
    }
}

private struct LockScreenBannerView: View {
    let attributes: CouchsideActivityAttributes
    let state: CouchsideActivityAttributes.ContentState

    var body: some View {
        let accent = attributes.leagueTheme
            ? Color(red: 1.0, green: 0.79, blue: 0.24)
            : Color(red: 0.24, green: 0.94, blue: 0.63)
        let oppColor = attributes.leagueTheme
            ? Color(red: 0.78, green: 0.54, blue: 0.36)
            : Color(red: 1.0, green: 0.56, blue: 0.64)

        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(attributes.leagueTheme ? "💩😂 \(attributes.leagueName)" : "COUCHSIDE · \(attributes.leagueName)")
                    .font(.caption2.bold())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Spacer()
                Text("\(state.winChance)% WIN")
                    .font(.caption.bold())
                    .foregroundStyle(accent)
            }
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(attributes.myTeam).font(.caption.bold()).foregroundStyle(.white).lineLimit(1)
                    Text(formatPts(state.me)).font(.title2.bold().monospacedDigit()).foregroundStyle(accent)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text(attributes.oppTeam).font(.caption.bold()).foregroundStyle(.white).lineLimit(1)
                    Text(formatPts(state.opp)).font(.title2.bold().monospacedDigit()).foregroundStyle(oppColor)
                }
            }
            WinChanceBar(winChance: state.winChance, accent: accent, oppColor: oppColor)
            HStack {
                if let last = state.last {
                    Text("\(last.side == "me" ? "▲" : "▼") \(last.text) (+\(formatPts(last.points)))")
                        .font(.caption2.bold())
                        .foregroundStyle(last.side == "me" ? accent : oppColor)
                        .lineLimit(1)
                } else {
                    Text("Need \(formatPts(state.need))")
                        .font(.caption2.bold())
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Text("\(state.yetToPlay) yet to play")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(14)
    }
}

private struct WinChanceBar: View {
    let winChance: Int
    let accent: Color
    let oppColor: Color

    var body: some View {
        GeometryReader { geo in
            let frac = max(0.0, min(1.0, Double(winChance) / 100.0))
            ZStack(alignment: .leading) {
                Capsule().fill(oppColor.opacity(0.35))
                Capsule().fill(accent).frame(width: geo.size.width * frac)
            }
        }
        .frame(height: 5)
    }
}

private func formatPts(_ v: Double) -> String {
    String(format: "%.1f", v)
}
