import ActivityKit
import Foundation
import Observation
import Security

enum ConnectionState: Equatable, Sendable {
    case disconnected
    case connecting
    case connected
    case error(String)
}

enum BridgeRequestError: LocalizedError, Sendable {
    case notConfigured
    case invalidURL
    case server(String)

    var errorDescription: String? {
        switch self {
        case .notConfigured:
            return "Pair with the Fantasy Bridge first."
        case .invalidURL:
            return "Invalid bridge address."
        case .server(let message):
            return message
        }
    }
}

@MainActor
@Observable
final class BridgeClient {
    var bridgeAddress: String {
        didSet { UserDefaults.standard.set(bridgeAddress, forKey: Self.addressKey) }
    }
    var leagueTheme: Bool {
        didSet { UserDefaults.standard.set(leagueTheme, forKey: Self.themeKey) }
    }
    private(set) var deviceToken: String?
    private(set) var connectionState: ConnectionState = .disconnected
    private(set) var matchup: Matchup?
    /// Every followed team with its matchup (HANDOFF 4.10), in the order they were added.
    private(set) var teams: [FollowedTeam] = []
    /// The team the Matchup tab, chat, presence and Live Activity are about.
    private(set) var activeTeamKey: String?
    /// Chat from the other followed leagues, counted by league until that team is opened.
    private(set) var unreadByLeague: [String: Int] = [:]
    private(set) var games: [NFLGame] = []
    private(set) var messages: [ChatMessage] = []
    private(set) var presence: [PresenceMember] = []
    private(set) var lastPlay: PlayEvent?
    private(set) var liveActivityActive = false
    private(set) var statusBanner: String?

    private var socketTask: URLSessionWebSocketTask?
    private var receiveLoop: Task<Void, Never>?
    private var pushTokenTask: Task<Void, Never>?
    private var currentActivity: Activity<CouchsideActivityAttributes>?

    private static let addressKey = "couchside_bridge_address"
    private static let themeKey = "couchside_league_theme"
    private static let keychainService = "com.buddyhug.couchside.companion"
    private static let keychainAccount = "device_token"

    init() {
        self.bridgeAddress = UserDefaults.standard.string(forKey: Self.addressKey) ?? ""
        self.leagueTheme = UserDefaults.standard.bool(forKey: Self.themeKey)
        self.deviceToken = Self.loadTokenFromKeychain()
        self.currentActivity = Activity<CouchsideActivityAttributes>.activities.first
        self.liveActivityActive = self.currentActivity != nil
    }

    var isConfigured: Bool {
        normalizedBaseURL != nil && !(deviceToken ?? "").isEmpty
    }

    var normalizedBaseURL: URL? {
        let trimmed = bridgeAddress.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let withScheme = trimmed.contains("://") ? trimmed : "http://\(trimmed)"
        let clean = withScheme.hasSuffix("/") ? String(withScheme.dropLast()) : withScheme
        return URL(string: clean)
    }

    func saveCredentials(address: String, token: String) {
        bridgeAddress = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanToken = token.trimmingCharacters(in: .whitespacesAndNewlines)
        deviceToken = cleanToken.isEmpty ? nil : cleanToken
        if let cleanToken = deviceToken {
            Self.saveTokenToKeychain(cleanToken)
            connect()
        } else {
            Self.deleteTokenFromKeychain()
            disconnect()
        }
    }

    func signOut() {
        disconnect()
        Task { await endLiveActivity() }
        deviceToken = nil
        Self.deleteTokenFromKeychain()
        matchup = nil
        teams = []
        activeTeamKey = nil
        unreadByLeague = [:]
        games = []
        messages = []
        presence = []
    }

    func connect() {
        guard let base = normalizedBaseURL, let token = deviceToken, !token.isEmpty else {
            connectionState = .disconnected
            return
        }
        disconnect()
        guard var comps = URLComponents(url: base, resolvingAgainstBaseURL: false) else { return }
        comps.scheme = comps.scheme == "https" ? "wss" : "ws"
        comps.path = (comps.path.hasSuffix("/") ? String(comps.path.dropLast()) : comps.path) + "/ws"
        guard let wsURL = comps.url else { return }

        var request = URLRequest(url: wsURL)
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        let task = URLSession.shared.webSocketTask(with: request)
        socketTask = task
        connectionState = .connecting
        task.resume()

        // `teams: true`: send every followed team's matchups and plays, tagged with `teamKey`,
        // and chat from all their leagues (docs/bridge-api.md, Multiple teams).
        let hello = #"{"t":"hello","v":1,"device":"phone","appVersion":"0.1.0","teams":true}"#
        task.send(.string(hello)) { _ in }

        receiveLoop = Task { [weak self] in
            await self?.listen(task: task)
        }
    }

    func disconnect() {
        receiveLoop?.cancel()
        receiveLoop = nil
        socketTask?.cancel(with: .goingAway, reason: nil)
        socketTask = nil
        connectionState = .disconnected
    }

    func sendChat(_ text: String, kind: String = "text") {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let task = socketTask else { return }
        let payload: [String: Any] = ["t": "chat.send", "v": 1, "text": String(trimmed.prefix(140)), "kind": kind]
        sendJSON(payload, on: task)
    }

    func react(messageId: String, emoji: String) {
        guard let task = socketTask else { return }
        sendJSON(["t": "chat.react", "v": 1, "messageId": messageId, "emoji": emoji], on: task)
    }

    func sendRemote(action: String, gameId: String? = nil, delayDeltaSec: Int? = nil, delaySec: Int? = nil) {
        guard let task = socketTask else { return }
        var payload: [String: Any] = ["t": "remote.command", "v": 1, "action": action]
        if let gameId { payload["gameId"] = gameId }
        if let delayDeltaSec { payload["delayDeltaSec"] = delayDeltaSec }
        if let delaySec { payload["delaySec"] = delaySec }
        sendJSON(payload, on: task)
    }

    // MARK: - Followed teams (HANDOFF 4.10)

    var activeTeam: FollowedTeam? { teams.first { $0.teamKey == activeTeamKey } }

    func unread(for team: FollowedTeam) -> Int {
        team.teamKey == activeTeamKey ? 0 : unreadByLeague[team.leagueId] ?? 0
    }

    /// Switches at once from the matchup already in hand, then tells the bridge, which
    /// keeps the choice and answers with the new league's chat and presence (`team`).
    /// A running Live Activity is about the old team, so it's replaced by one for the new one.
    func selectTeam(_ teamKey: String) {
        guard teamKey != activeTeamKey, let team = teams.first(where: { $0.teamKey == teamKey }) else { return }
        activeTeamKey = teamKey
        matchup = team.matchup
        lastPlay = nil
        unreadByLeague[team.leagueId] = nil
        if let task = socketTask {
            sendJSON(["t": "team.select", "v": 1, "teamKey": teamKey], on: task)
        }
        if liveActivityActive {
            Task {
                await endLiveActivity()
                startLiveActivity()
            }
        }
    }

    private func teamName(_ teamKey: String) -> String {
        teams.first { $0.teamKey == teamKey }?.name ?? "another team"
    }

    // MARK: - ActivityKit Live Activity + APNs token registration

    func startLiveActivity() {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else {
            statusBanner = "Enable Live Activities for Couchside in iOS Settings."
            return
        }
        guard let m = matchup else {
            statusBanner = "Wait for your matchup snapshot before starting the Live Activity."
            return
        }
        let attributes = CouchsideActivityAttributes(
            leagueName: m.leagueName,
            myTeam: m.me.teamName,
            oppTeam: m.opp.teamName,
            leagueTheme: leagueTheme
        )
        let state = makeContentState(from: m)
        do {
            let activity = try Activity<CouchsideActivityAttributes>.request(
                attributes: attributes,
                content: ActivityContent(state: state, staleDate: nil),
                pushType: .token
            )
            currentActivity = activity
            liveActivityActive = true
            statusBanner = "Live Activity started!"
            observePushTokens(for: activity)
        } catch {
            statusBanner = "Couldn't start Live Activity: \(error.localizedDescription)"
        }
    }

    func endLiveActivity() async {
        pushTokenTask?.cancel()
        pushTokenTask = nil
        if let activity = currentActivity {
            let finalState = matchup.map(makeContentState(from:)) ?? activity.content.state
            let activityID = activity.id
            currentActivity = nil
            await Self.endActivity(id: activityID, state: finalState, immediately: true)
        }
        liveActivityActive = false
        await deletePushTokenOnBridge()
    }

    private func observePushTokens(for activity: Activity<CouchsideActivityAttributes>) {
        pushTokenTask?.cancel()
        pushTokenTask = Task { [weak self] in
            for await tokenData in activity.pushTokenUpdates {
                let hex = tokenData.map { String(format: "%02x", $0) }.joined()
                await self?.uploadPushToken(hex: hex)
            }
        }
    }

    private func updateLiveActivityIfNeeded() {
        guard let activity = currentActivity, let m = matchup else { return }
        let state = makeContentState(from: m)
        let activityID = activity.id
        if m.status == "final" {
            currentActivity = nil
            liveActivityActive = false
            Task { await Self.endActivity(id: activityID, state: state, immediately: false) }
        } else if state != activity.content.state {
            // Many matchups change nothing the Live Activity shows (a player's state or
            // projection, a snapshot after a reconnect), so those send no update. It's compared
            // with what the activity shows now, which takes in the bridge's pushes too.
            Task { await Self.updateActivity(id: activityID, state: state) }
        }
    }

    // `Activity` isn't Sendable, so the main actor can't hand one to ActivityKit's
    // async calls (Swift 6 rejects it as a data race). These look the activity up
    // by id off the main actor and only the id and the Sendable state cross over.
    nonisolated private static func activity(id: String) -> Activity<CouchsideActivityAttributes>? {
        Activity<CouchsideActivityAttributes>.activities.first { $0.id == id }
    }

    nonisolated private static func endActivity(
        id: String,
        state: CouchsideActivityAttributes.ContentState,
        immediately: Bool
    ) async {
        guard let activity = activity(id: id) else { return }
        await activity.end(
            ActivityContent(state: state, staleDate: nil),
            dismissalPolicy: immediately ? .immediate : .default
        )
    }

    nonisolated private static func updateActivity(
        id: String,
        state: CouchsideActivityAttributes.ContentState
    ) async {
        guard let activity = activity(id: id) else { return }
        await activity.update(ActivityContent(state: state, staleDate: nil))
    }

    private func makeContentState(from m: Matchup) -> CouchsideActivityAttributes.ContentState {
        let yetToPlay = m.me.starters.filter { $0.state == "pre" }.count
        let last: CouchsideActivityAttributes.ContentState.LastPlay? = lastPlay.flatMap { play in
            guard let side = play.side, let pts = play.fantasyPoints else { return nil }
            return .init(side: side, text: play.text, points: pts)
        }
        return .init(
            me: m.me.points,
            opp: m.opp.points,
            winChance: m.winChance,
            need: m.need,
            yetToPlay: yetToPlay,
            last: last
        )
    }

    private func uploadPushToken(hex: String) async {
        guard let base = normalizedBaseURL, let token = deviceToken else { return }
        let url = base.appendingPathComponent("device/push-token")
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["pushToken": hex])
        _ = try? await URLSession.shared.data(for: req)
    }

    private func deletePushTokenOnBridge() async {
        guard let base = normalizedBaseURL, let token = deviceToken else { return }
        let url = base.appendingPathComponent("device/push-token")
        var req = URLRequest(url: url)
        req.httpMethod = "DELETE"
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        _ = try? await URLSession.shared.data(for: req)
    }

    // MARK: - ESPN Leagues (/device/espn)

    private struct SaveEspnLeagueBody: Encodable, Sendable {
        let league: String
        let team: Int
    }

    private struct SaveEspnCookiesBody: Encodable, Sendable {
        let espnS2: String
        let swid: String
    }

    func fetchEspnLeagues() async throws -> EspnLeaguesResponse {
        let (data, _) = try await apiRequest(path: "device/espn")
        return try JSONDecoder().decode(EspnLeaguesResponse.self, from: data)
    }

    func lookupEspnTeams(leagueInput: String) async throws -> EspnTeamsResponse {
        let trimmed = leagueInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let (data, _) = try await apiRequest(
            path: "device/espn/teams",
            queryItems: [URLQueryItem(name: "league", value: trimmed)]
        )
        return try JSONDecoder().decode(EspnTeamsResponse.self, from: data)
    }

    func saveEspnLeague(leagueInput: String, team: Int) async throws -> EspnLeaguesResponse {
        let trimmed = leagueInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalized = trimmed.hasPrefix("espn:") ? String(trimmed.dropFirst(5)) : trimmed
        let body = try JSONEncoder().encode(SaveEspnLeagueBody(league: normalized, team: team))
        let (data, _) = try await apiRequest(path: "device/espn", method: "PUT", body: body)
        return try JSONDecoder().decode(EspnLeaguesResponse.self, from: data)
    }

    func removeEspnLeague(leagueId: String) async throws {
        let raw = leagueId.hasPrefix("espn:") ? String(leagueId.dropFirst(5)) : leagueId
        _ = try await apiRequest(path: "device/espn/\(raw)", method: "DELETE")
    }

    func fetchEspnCookiesStatus() async throws -> EspnCookiesStatus {
        let (data, _) = try await apiRequest(path: "device/espn/cookies")
        return try JSONDecoder().decode(EspnCookiesStatus.self, from: data)
    }

    func saveEspnCookies(espnS2: String, swid: String) async throws -> EspnCookiesStatus {
        let body = try JSONEncoder().encode(
            SaveEspnCookiesBody(
                espnS2: espnS2.trimmingCharacters(in: .whitespacesAndNewlines),
                swid: swid.trimmingCharacters(in: .whitespacesAndNewlines)
            )
        )
        let (data, _) = try await apiRequest(path: "device/espn/cookies", method: "PUT", body: body)
        return try JSONDecoder().decode(EspnCookiesStatus.self, from: data)
    }

    func clearEspnCookies() async throws {
        _ = try await apiRequest(path: "device/espn/cookies", method: "DELETE")
    }

    private func apiRequest(
        path: String,
        queryItems: [URLQueryItem] = [],
        method: String = "GET",
        body: Data? = nil
    ) async throws -> (Data, HTTPURLResponse) {
        guard let base = normalizedBaseURL, let token = deviceToken, !token.isEmpty else {
            throw BridgeRequestError.notConfigured
        }
        guard var comps = URLComponents(url: base.appendingPathComponent(path), resolvingAgainstBaseURL: false) else {
            throw BridgeRequestError.invalidURL
        }
        if !queryItems.isEmpty {
            comps.queryItems = queryItems
        }
        guard let url = comps.url else {
            throw BridgeRequestError.invalidURL
        }

        var req = URLRequest(url: url)
        req.httpMethod = method
        req.cachePolicy = .reloadIgnoringLocalCacheData
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("no-store", forHTTPHeaderField: "Cache-Control")
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = body
        }

        let (data, response) = try await URLSession.shared.data(for: req)
        guard let http = response as? HTTPURLResponse else {
            throw BridgeRequestError.server("Unexpected response from bridge.")
        }
        if http.statusCode >= 400 {
            if let apiErr = try? JSONDecoder().decode(BridgeAPIErrorResponse.self, from: data),
               let msg = apiErr.message, !msg.isEmpty {
                throw BridgeRequestError.server(msg)
            }
            throw BridgeRequestError.server("Bridge returned HTTP \(http.statusCode).")
        }
        return (data, http)
    }

    // MARK: - WebSocket Loop

    private func listen(task: URLSessionWebSocketTask) async {
        while !Task.isCancelled {
            do {
                let message = try await task.receive()
                // Set only when it changes: every set tells the views that read it to
                // redraw, and messages come every few seconds during games.
                if connectionState != .connected { connectionState = .connected }
                switch message {
                case .string(let text):
                    handle(text: text)
                case .data(let data):
                    if let text = String(data: data, encoding: .utf8) {
                        handle(text: text)
                    }
                @unknown default:
                    break
                }
            } catch {
                if Task.isCancelled { return }
                connectionState = .error("Disconnected. Retrying…")
                try? await Task.sleep(for: .seconds(4))
                if !Task.isCancelled {
                    connect()
                }
                return
            }
        }
    }

    private func handle(text: String) {
        guard let data = text.data(using: .utf8),
              let env = try? JSONDecoder().decode(ServerEnvelope.self, from: data) else {
            return
        }
        switch env.t {
        case "snapshot":
            matchup = env.matchup
            teams = env.teams ?? []
            activeTeamKey = env.following?.teamId
            if let league = env.following?.leagueId { unreadByLeague[league] = nil }
            unreadByLeague = unreadByLeague.filter { entry in teams.contains { $0.leagueId == entry.key } }
            games = env.games ?? []
            messages = env.chat?.recent ?? []
            presence = env.presence ?? []
            updateLiveActivityIfNeeded()
        case "matchup":
            if let key = env.teamKey, let idx = teams.firstIndex(where: { $0.teamKey == key }) {
                teams[idx].matchup = env.matchup
            }
            if env.teamKey == nil || env.teamKey == activeTeamKey {
                matchup = env.matchup
                updateLiveActivityIfNeeded()
            }
        case "team":
            if let key = env.teamKey {
                activeTeamKey = key
                if let team = activeTeam {
                    matchup = team.matchup
                    unreadByLeague[team.leagueId] = nil
                }
            }
            messages = env.chat?.recent ?? []
            presence = env.presence ?? []
        case "game":
            if let g = env.game {
                if let idx = games.firstIndex(where: { $0.id == g.id }) {
                    games[idx] = g
                } else {
                    games.append(g)
                }
            }
        case "play":
            // Another team's plays only move its own matchup, which arrives as `matchup`;
            // the Live Activity's last play stays the active team's.
            if let p = env.play, p.teamKey == nil || p.teamKey == activeTeamKey {
                lastPlay = p
                updateLiveActivityIfNeeded()
            }
        case "chat":
            if let msg = env.message, isOtherFollowedLeague(msg.leagueId) {
                if !messages.contains(where: { $0.id == msg.id }) {
                    unreadByLeague[msg.leagueId, default: 0] += 1
                }
            } else if let msg = env.message {
                if let idx = messages.firstIndex(where: { $0.id == msg.id }) {
                    messages[idx] = msg
                } else {
                    messages.append(msg)
                }
            }
        case "react":
            if let id = env.messageId, let rx = env.reactions,
               let idx = messages.firstIndex(where: { $0.id == id }) {
                messages[idx].reactions = rx
            }
        case "presence":
            presence = env.presence ?? []
        case "error":
            if let code = env.code {
                let text = env.errorMessage ?? code
                if let key = env.teamKey, key != activeTeamKey {
                    statusBanner = "\(teamName(key)): \(text)"
                } else {
                    statusBanner = text
                }
            }
        default:
            break
        }
    }

    /// Chat from a league that belongs to another followed team, not the active one's.
    /// Only those count as unread; anything else shows as before.
    private func isOtherFollowedLeague(_ leagueId: String) -> Bool {
        guard let active = activeTeam else { return false }
        return leagueId != active.leagueId && teams.contains { $0.leagueId == leagueId }
    }

    private func sendJSON(_ obj: [String: Any], on task: URLSessionWebSocketTask) {
        guard let data = try? JSONSerialization.data(withJSONObject: obj),
              let text = String(data: data, encoding: .utf8) else { return }
        task.send(.string(text)) { _ in }
    }

    // MARK: - Keychain Storage (never store tokens in UserDefaults)

    private static func saveTokenToKeychain(_ token: String) {
        let data = Data(token.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: keychainAccount,
        ]
        SecItemDelete(query as CFDictionary)
        var item = query
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(item as CFDictionary, nil)
    }

    private static func loadTokenFromKeychain() -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: keychainAccount,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var ref: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &ref) == errSecSuccess,
              let data = ref as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private static func deleteTokenFromKeychain() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: keychainAccount,
        ]
        SecItemDelete(query as CFDictionary)
    }
}
