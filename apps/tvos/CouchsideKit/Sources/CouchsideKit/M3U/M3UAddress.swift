import Foundation

/// Where an M3U source's playlist and guide are.
///
/// Either address can carry a login (some servers put one in the query), so
/// neither shows up in `description`, `dump` or string interpolation, only
/// their hosts. Don't log them either.
public struct M3UAddress: Sendable, Hashable, Codable {
    public let playlist: URL
    /// The XMLTV guide, when the source has one.
    public let guide: URL?

    /// Checks and tidies addresses as someone typed them: `http://` is added
    /// when there's no scheme, and an empty guide means none. A Channels DVR
    /// playlist is asked for HLS streams, which Apple's player needs.
    public init(playlist: String, guide: String? = nil) throws {
        guard let playlistURL = Self.webURL(playlist) else {
            throw M3UError.invalidPlaylistAddress
        }
        var guideURL: URL?
        if let guide, nonEmpty(guide) != nil {
            guard let url = Self.webURL(guide) else {
                throw M3UError.invalidGuideAddress
            }
            guideURL = url
        }
        self.init(playlist: Self.askingForHLS(playlistURL), guide: guideURL)
    }

    init(playlist: URL, guide: URL?) {
        self.playlist = playlist
        self.guide = guide
    }

    /// The same playlist with another guide, or none.
    public func withGuide(_ guide: URL?) -> M3UAddress {
        M3UAddress(playlist: playlist, guide: guide)
    }

    /// The playlist's host, for showing which server a source uses.
    public var host: String {
        Self.host(of: playlist)
    }

    /// The guide's host, if there's a guide.
    public var guideHost: String? {
        guide.map(Self.host(of:))
    }

    /// Where Channels DVR serves the guide for one of its playlists:
    /// `/devices/ANY/guide/xmltv` for `/devices/ANY/channels.m3u`. Nil for
    /// other playlists.
    public var channelsDVRGuide: URL? {
        guard var components = URLComponents(url: playlist, resolvingAgainstBaseURL: false),
              let device = Self.channelsDVRDevice(components.path)
        else { return nil }
        components.path = "/devices/\(device)/guide/xmltv"
        components.query = nil
        components.fragment = nil
        return components.url
    }

    /// Channels DVR's playlist sends MPEG-TS streams unless asked for HLS, and
    /// Apple's player needs HLS. Adds `format=hls` to one of its playlists
    /// when the address doesn't pick a format. Other addresses stay as they are.
    static func askingForHLS(_ url: URL) -> URL {
        guard var components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              channelsDVRDevice(components.path) != nil
        else { return url }
        var items = components.queryItems ?? []
        guard !items.contains(where: { $0.name.lowercased() == "format" }) else {
            return url
        }
        items.append(URLQueryItem(name: "format", value: "hls"))
        components.queryItems = items
        return components.url ?? url
    }

    /// The device in a Channels DVR playlist's path, `/devices/<device>/channels.m3u`.
    private static func channelsDVRDevice(_ path: String) -> Substring? {
        let parts = path.split(separator: "/")
        guard parts.count == 3,
              parts[0].lowercased() == "devices",
              parts[2].lowercased() == "channels.m3u"
        else { return nil }
        return parts[1]
    }

    /// An http(s) URL with a host, from text that may lack the scheme.
    static func webURL(_ text: String) -> URL? {
        guard var text = nonEmpty(text) else { return nil }
        if !text.contains("://") {
            text = "http://" + text
        }
        return httpURL(text)
    }

    private static func host(of url: URL) -> String {
        URLComponents(url: url, resolvingAgainstBaseURL: false)?.host ?? "unknown server"
    }
}

extension M3UAddress: CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    public var description: String {
        "M3UAddress(playlist: \(host), guide: \(guideHost ?? "none"))"
    }

    public var debugDescription: String {
        description
    }

    public var customMirror: Mirror {
        Mirror(self, children: ["playlist": host, "guide": guideHost ?? "none"], displayStyle: .struct)
    }
}
