import Foundation

/// An Xtream Codes login: the server's address plus a username and password.
///
/// Neither the username nor the password shows up in `description`, `dump` or
/// string interpolation, so a login can't leak into a log by accident. Stream
/// and API URLs carry both, so never log those either.
public struct XtreamCredentials: Sendable, Hashable, Codable {
    /// `scheme://host[:port][/path]`, with no query and no trailing slash.
    public let server: URL
    public let username: String
    public let password: String

    /// Checks and tidies a login as someone typed it. The server may come
    /// without a scheme (`example.com:8080` means http) and may be a whole link
    /// from the provider; the endpoint and query are dropped.
    public init(server: String, username: String, password: String) throws {
        guard let url = Self.normalizedServer(server) else {
            throw XtreamError.invalidServer
        }
        let username = username.trimmingCharacters(in: .whitespacesAndNewlines)
        let password = password.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !username.isEmpty, !password.isEmpty else {
            throw XtreamError.missingLogin
        }
        self.server = url
        self.username = username
        self.password = password
    }

    /// Reads a login out of a link from the provider, such as
    /// `http://host:port/get.php?username=…&password=…&type=m3u_plus`.
    /// Returns nil unless the link carries both a username and a password.
    public static func fromLink(_ text: String) -> XtreamCredentials? {
        var text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !text.contains("://") {
            text = "http://" + text
        }
        guard let items = URLComponents(string: text)?.queryItems else {
            return nil
        }
        func queryValue(_ name: String) -> String? {
            guard let found = items.first(where: { $0.name.lowercased() == name })?.value,
                  !found.isEmpty
            else { return nil }
            return found
        }
        guard let username = queryValue("username"), let password = queryValue("password") else {
            return nil
        }
        return try? XtreamCredentials(server: text, username: username, password: password)
    }

    /// The server's host name, for showing which server a source uses.
    public var host: String {
        URLComponents(url: server, resolvingAgainstBaseURL: false)?.host ?? server.absoluteString
    }

    /// The address of a live channel's stream. It carries the login: don't log it.
    public func liveStreamURL(streamID: Int, format: XtreamStreamFormat = .hls) -> URL? {
        let user = PercentEncoding.encode(username)
        let pass = PercentEncoding.encode(password)
        return URL(string: "\(server.absoluteString)/live/\(user)/\(pass)/\(streamID).\(format.rawValue)")
    }

    /// `player_api.php` with the login and the given query. It carries the login: don't log it.
    func apiURL(_ query: [(String, String)]) -> URL? {
        let items = [("username", username), ("password", password)] + query
        let encoded = items
            .map { PercentEncoding.encode($0.0) + "=" + PercentEncoding.encode($0.1) }
            .joined(separator: "&")
        return URL(string: server.absoluteString + "/player_api.php?" + encoded)
    }

    static func normalizedServer(_ text: String) -> URL? {
        var text = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return nil }
        if !text.contains("://") {
            text = "http://" + text
        }
        guard var components = URLComponents(string: text),
              let scheme = components.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = components.host,
              !host.isEmpty
        else { return nil }

        components.scheme = scheme
        components.user = nil
        components.password = nil
        components.query = nil
        components.fragment = nil

        var path = components.path
        let lowered = path.lowercased()
        for endpoint in ["/get.php", "/player_api.php", "/xmltv.php", "/panel_api.php"]
        where lowered.hasSuffix(endpoint) {
            path = String(path.dropLast(endpoint.count))
            break
        }
        while path.hasSuffix("/") {
            path.removeLast()
        }
        components.path = path
        return components.url
    }
}

/// How a live stream is delivered. Apple's player needs HLS; MPEG-TS needs VLC.
public enum XtreamStreamFormat: String, Sendable, Codable {
    case hls = "m3u8"
    case mpegTS = "ts"
}

extension XtreamCredentials: CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    public var description: String {
        "XtreamCredentials(server: \(host), login: <redacted>)"
    }

    public var debugDescription: String {
        description
    }

    public var customMirror: Mirror {
        Mirror(self, children: ["server": host], displayStyle: .struct)
    }
}
