import Foundation

/// The account behind an Xtream login, from `player_api.php` with no action.
public struct XtreamAccount: Sendable, Equatable {
    /// `user_info.auth`: whether the server accepted the login.
    public let isAuthorized: Bool
    /// `user_info.status`, such as Active, Expired, Banned or Disabled.
    public let status: String?
    /// `user_info.exp_date`. Nil when the server gives no end date.
    public let expiresAt: Date?
    public let isTrial: Bool
    public let activeConnections: Int?
    /// `user_info.max_connections`: how many streams can play at once.
    public let maxConnections: Int?
    /// `user_info.allowed_output_formats`, such as m3u8 and ts.
    public let allowedOutputFormats: [String]
    /// `server_info.timezone`, which guide times are given in.
    public let serverTimeZone: String?

    /// Whether streams can come as HLS (.m3u8), which Apple's player needs.
    /// A server that doesn't list its formats usually allows it.
    public var supportsHLS: Bool {
        allowedOutputFormats.isEmpty || allowedOutputFormats.contains { $0.lowercased() == "m3u8" }
    }
}

extension XtreamAccount: Decodable {
    private enum Keys: String, CodingKey {
        case userInfo = "user_info"
        case serverInfo = "server_info"
    }

    private enum UserKeys: String, CodingKey {
        case auth
        case status
        case expDate = "exp_date"
        case isTrial = "is_trial"
        case activeConnections = "active_cons"
        case maxConnections = "max_connections"
        case allowedOutputFormats = "allowed_output_formats"
    }

    private enum ServerKeys: String, CodingKey {
        case timezone
    }

    public init(from decoder: any Decoder) throws {
        let root = try decoder.container(keyedBy: Keys.self)
        let user = try root.nestedContainer(keyedBy: UserKeys.self, forKey: .userInfo)
        isAuthorized = user.lenientBool(.auth) ?? false
        status = user.lenientString(.status)
        expiresAt = user.lenientDate(.expDate)
        isTrial = user.lenientBool(.isTrial) ?? false
        activeConnections = user.lenientInt(.activeConnections)
        maxConnections = user.lenientInt(.maxConnections)
        allowedOutputFormats = (try? user.decodeIfPresent([String].self, forKey: .allowedOutputFormats)) ?? []
        let server = try? root.nestedContainer(keyedBy: ServerKeys.self, forKey: .serverInfo)
        serverTimeZone = server?.lenientString(.timezone)
    }
}

/// A live TV category, from `get_live_categories`.
public struct XtreamCategory: Sendable, Hashable, Identifiable {
    /// `category_id`. Kept as text: servers send it as either text or a number.
    public let id: String
    public let name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

extension XtreamCategory: Decodable {
    private enum CodingKeys: String, CodingKey {
        case id = "category_id"
        case name = "category_name"
    }

    public init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        guard let id = container.lenientString(.id) else {
            throw DecodingError.dataCorruptedError(
                forKey: .id, in: container, debugDescription: "A category needs a category_id."
            )
        }
        self.id = id
        self.name = container.lenientString(.name) ?? "Untitled"
    }
}

/// A live channel, from `get_live_streams`.
public struct XtreamLiveStream: Sendable, Hashable, Identifiable {
    /// `stream_id`, which goes into the stream's URL.
    public let id: Int
    public let name: String
    /// `num`: the channel number the provider gives it.
    public let number: Int?
    /// `stream_icon`, when it's an http(s) URL.
    public let iconURL: URL?
    /// `epg_channel_id`: the channel's id in the XMLTV guide.
    public let epgChannelID: String?
    public let categoryID: String?
}

extension XtreamLiveStream: Decodable {
    private enum CodingKeys: String, CodingKey {
        case id = "stream_id"
        case name
        case number = "num"
        case icon = "stream_icon"
        case epgChannelID = "epg_channel_id"
        case categoryID = "category_id"
    }

    public init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        guard let id = container.lenientInt(.id) else {
            throw DecodingError.dataCorruptedError(
                forKey: .id, in: container, debugDescription: "A stream needs a stream_id."
            )
        }
        self.id = id
        self.name = container.lenientString(.name) ?? "Channel \(id)"
        self.number = container.lenientInt(.number)
        self.iconURL = container.lenientString(.icon).flatMap(Self.webURL)
        self.epgChannelID = container.lenientString(.epgChannelID)
        self.categoryID = container.lenientString(.categoryID)
    }

    /// Only http(s) URLs. Relative paths and other schemes are dropped.
    static func webURL(_ text: String) -> URL? {
        guard let url = URL(string: text),
              let scheme = url.scheme?.lowercased(),
              scheme == "http" || scheme == "https"
        else { return nil }
        return url
    }
}
