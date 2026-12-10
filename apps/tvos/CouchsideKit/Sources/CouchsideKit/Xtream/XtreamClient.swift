import Foundation

/// Talks to one Xtream Codes server through `player_api.php`.
public struct XtreamClient: Sendable {
    public let credentials: XtreamCredentials
    private let http: any HTTPGetting

    public init(credentials: XtreamCredentials, http: any HTTPGetting) {
        self.credentials = credentials
        self.http = http
    }

    #if canImport(Darwin)
    public init(credentials: XtreamCredentials) {
        self.init(credentials: credentials, http: URLSessionHTTP())
    }
    #endif

    /// Checks the login and returns the account behind it. Throws
    /// `loginRejected` or `accountNotActive` when the login can't be used.
    public func account() async throws -> XtreamAccount {
        let data = try await get([])
        guard let account = try? JSONDecoder().decode(XtreamAccount.self, from: data) else {
            throw XtreamError.unexpectedResponse
        }
        guard account.isAuthorized else {
            throw XtreamError.loginRejected
        }
        if let status = account.status, status.lowercased() != "active" {
            throw XtreamError.accountNotActive(status: status)
        }
        return account
    }

    /// The live TV categories, in the server's order.
    public func liveCategories() async throws -> [XtreamCategory] {
        try await list([("action", "get_live_categories")])
    }

    /// The live channels in one category, or all of them when `categoryID` is
    /// nil. All of them can run to tens of thousands, so prefer a category.
    public func liveStreams(categoryID: String? = nil) async throws -> [XtreamLiveStream] {
        var query = [("action", "get_live_streams")]
        if let categoryID {
            query.append(("category_id", categoryID))
        }
        return try await list(query)
    }

    /// A channel's guide from `get_short_epg`: the program on now and the ones
    /// after it, up to `limit`, in start order. A channel with no guide gives
    /// an empty list.
    public func shortEPG(streamID: Int, limit: Int = 4) async throws -> [GuideProgram] {
        let data = try await get([
            ("action", "get_short_epg"),
            ("stream_id", String(streamID)),
            ("limit", String(limit)),
        ])
        guard let response = try? JSONDecoder().decode(XtreamShortEPG.self, from: data) else {
            throw XtreamError.unexpectedResponse
        }
        return response.programs
    }

    private func list<Item: Decodable & Sendable>(_ query: [(String, String)]) async throws -> [Item] {
        let data = try await get(query)
        guard let items = try? JSONDecoder().decode([Lossy<Item>].self, from: data) else {
            throw XtreamError.unexpectedResponse
        }
        return items.compactMap(\.value)
    }

    private func get(_ query: [(String, String)]) async throws -> Data {
        guard let url = credentials.apiURL(query) else {
            throw XtreamError.invalidServer
        }
        let (body, status) = try await http.get(url)
        switch status {
        case 200..<300:
            return body
        case 401, 403:
            throw XtreamError.loginRejected
        default:
            throw XtreamError.httpStatus(status)
        }
    }
}
