import Foundation

/// Where a source's channels come from (HANDOFF 4.2).
public enum SourceKind: String, Codable, Sendable {
    /// An Xtream Codes login.
    case xtream
    /// An M3U playlist, usually with an XMLTV guide, such as Channels DVR.
    case m3u
    /// A streaming app that keeps its video to itself: listed, never played. Not built yet.
    case app
}

/// One place channels come from, as the app saves it. It holds the login, so the
/// app keeps the whole list in the Keychain.
public struct SourceConfig: Codable, Sendable, Hashable, Identifiable {
    public var id: UUID
    public var kind: SourceKind
    /// What the app shows for this source.
    public var label: String
    /// How many streams the source allows at once (for Xtream, `max_connections`).
    public var maxStreams: Int?
    /// Which source wins when several carry the same game. Lower goes first.
    public var priority: Int
    /// The login, for an Xtream source.
    public var xtream: XtreamCredentials?
    /// The playlist and guide addresses, for an M3U source.
    public var m3u: M3UAddress?

    public init(
        id: UUID = UUID(),
        kind: SourceKind,
        label: String,
        maxStreams: Int? = nil,
        priority: Int = 0,
        xtream: XtreamCredentials? = nil,
        m3u: M3UAddress? = nil
    ) {
        self.id = id
        self.kind = kind
        self.label = label
        self.maxStreams = maxStreams
        self.priority = priority
        self.xtream = xtream
        self.m3u = m3u
    }
}
