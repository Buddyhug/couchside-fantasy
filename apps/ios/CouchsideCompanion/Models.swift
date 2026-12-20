import Foundation

struct FantasyPlayer: Codable, Identifiable, Sendable {
    let id: String
    let name: String
    let pos: String
    let slot: String
    let nflTeam: String
    let gameId: String?
    let points: Double
    let projected: Double?
    let remaining: Double?
    let injuryStatus: String?
    let state: String
}

struct FantasyTeam: Codable, Sendable {
    let teamId: String
    let teamName: String
    let points: Double
    let projectedFinal: Double
    let roster: [FantasyPlayer]

    var starters: [FantasyPlayer] {
        roster.filter { $0.slot != "BN" && $0.slot != "IR" }
    }
}

struct Matchup: Codable, Sendable {
    let week: Int
    let status: String
    let isPlayoffs: Bool
    let leagueName: String
    let scoring: String
    let me: FantasyTeam
    let opp: FantasyTeam
    let winChance: Int
    let need: Double
    let myRemaining: Double
}

struct TeamRef: Codable, Sendable {
    let abbr: String
    let name: String
}

struct NFLGame: Codable, Identifiable, Sendable {
    let id: String
    let week: Int
    let kickoff: String
    let home: TeamRef
    let away: TeamRef
    let status: String
    let quarter: Int?
    let clock: String?
    let redZone: Bool
    let homeScore: Int
    let awayScore: Int
}

struct PlayEvent: Codable, Identifiable, Sendable {
    let id: String
    let gameId: String
    let wallTime: String
    let kind: String
    let playerId: String?
    let side: String?
    let text: String
    let fantasyPoints: Double?
}

struct ChatMessage: Codable, Identifiable, Sendable {
    let id: String
    let leagueId: String
    let userId: String
    let userName: String
    let teamName: String
    let text: String
    let wallTime: String
    let kind: String
    var reactions: [String: Int]
}

struct PresenceMember: Codable, Identifiable, Sendable {
    var id: String { "\(userId)-\(device)" }
    let userId: String
    let name: String
    let teamName: String
    let gameId: String?
    let channelLabel: String?
    let delaySec: Int?
    let device: String
}

struct ChatSnapshot: Codable, Sendable {
    let recent: [ChatMessage]
}

struct ServerEnvelope: Decodable, Sendable {
    let t: String
    let matchup: Matchup?
    let games: [NFLGame]?
    let game: NFLGame?
    let play: PlayEvent?
    let message: ChatMessage?
    let chat: ChatSnapshot?
    let presence: [PresenceMember]?
    let messageId: String?
    let reactions: [String: Int]?
    let code: String?
    let errorMessage: String?

    enum CodingKeys: String, CodingKey {
        case t, matchup, games, game, play, message, chat, presence, messageId, reactions, code
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        t = try c.decode(String.self, forKey: .t)
        matchup = try? c.decodeIfPresent(Matchup.self, forKey: .matchup)
        games = try? c.decodeIfPresent([NFLGame].self, forKey: .games)
        game = try? c.decodeIfPresent(NFLGame.self, forKey: .game)
        play = try? c.decodeIfPresent(PlayEvent.self, forKey: .play)
        message = try? c.decodeIfPresent(ChatMessage.self, forKey: .message)
        chat = try? c.decodeIfPresent(ChatSnapshot.self, forKey: .chat)
        presence = try? c.decodeIfPresent([PresenceMember].self, forKey: .presence)
        messageId = try? c.decodeIfPresent(String.self, forKey: .messageId)
        reactions = try? c.decodeIfPresent([String: Int].self, forKey: .reactions)
        code = try? c.decodeIfPresent(String.self, forKey: .code)
        errorMessage = try? c.decodeIfPresent(String.self, forKey: .message)
    }
}
