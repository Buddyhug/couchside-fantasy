import ActivityKit
import Foundation

/// ActivityKit attributes & dynamic content state matching docs/bridge-api.md
/// ("Live Activity (APNs) content state").
public struct CouchsideActivityAttributes: ActivityAttributes, Sendable {
    public struct ContentState: Codable, Hashable, Sendable {
        public struct LastPlay: Codable, Hashable, Sendable {
            public var side: String
            public var text: String
            public var points: Double

            public init(side: String, text: String, points: Double) {
                self.side = side
                self.text = text
                self.points = points
            }
        }

        public var me: Double
        public var opp: Double
        public var winChance: Int
        public var need: Double
        public var yetToPlay: Int
        public var last: LastPlay?

        public init(
            me: Double,
            opp: Double,
            winChance: Int,
            need: Double,
            yetToPlay: Int,
            last: LastPlay? = nil
        ) {
            self.me = me
            self.opp = opp
            self.winChance = winChance
            self.need = need
            self.yetToPlay = yetToPlay
            self.last = last
        }
    }

    public var leagueName: String
    public var myTeam: String
    public var oppTeam: String
    public var leagueTheme: Bool

    public init(leagueName: String, myTeam: String, oppTeam: String, leagueTheme: Bool = false) {
        self.leagueName = leagueName
        self.myTeam = myTeam
        self.oppTeam = oppTeam
        self.leagueTheme = leagueTheme
    }
}
