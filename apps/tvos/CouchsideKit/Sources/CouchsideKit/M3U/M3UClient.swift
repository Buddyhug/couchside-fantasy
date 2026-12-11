import Foundation

/// Fetches an M3U source's playlist and XMLTV guide.
public struct M3UClient: Sendable {
    public let address: M3UAddress
    private let http: any HTTPGetting

    public init(address: M3UAddress, http: any HTTPGetting) {
        self.address = address
        self.http = http
    }

    #if canImport(Darwin)
    public init(address: M3UAddress) {
        self.init(address: address, http: URLSessionHTTP())
    }
    #endif

    /// The playlist. Throws `noChannels` when it has none Couchside can play.
    public func playlist() async throws -> M3UPlaylist {
        let (body, status) = try await http.get(address.playlist)
        guard (200..<300).contains(status) else {
            throw M3UError.playlistHTTPStatus(status)
        }
        let playlist = try M3UPlaylist(data: body, baseURL: address.playlist)
        guard !playlist.channels.isEmpty else {
            throw M3UError.noChannels
        }
        return playlist
    }

    /// The source's guide, with only the programs that overlap `window`. It's
    /// downloaded to a file rather than held in memory, since guides for
    /// weeks ahead run to tens of megabytes. Throws `noGuide` when the source
    /// has no guide address.
    public func guide(window: DateInterval) async throws -> XMLTVGuide {
        guard let url = address.guide else {
            throw M3UError.noGuide
        }
        let (file, status) = try await http.download(url)
        defer { try? FileManager.default.removeItem(at: file) }
        guard (200..<300).contains(status) else {
            throw M3UError.guideHTTPStatus(status)
        }
        let data = try Data(contentsOf: file, options: .mappedIfSafe)
        return try XMLTVGuide(data: data, window: window)
    }

    /// The guide, checked against the playlist: throws `guideMatchesNoChannels`
    /// when it lists none of the playlist's channels.
    public func checkedGuide(for playlist: M3UPlaylist, window: DateInterval) async throws -> XMLTVGuide {
        let guide = try await guide(window: window)
        guard playlist.channels.contains(where: { guide.channelID(for: $0) != nil }) else {
            throw M3UError.guideMatchesNoChannels
        }
        return guide
    }

    /// Looks for a guide when none was given: the one the playlist names in
    /// its header, then Channels DVR's own. Returns the first that reads and
    /// lists some of the playlist's channels, or nil.
    public func findGuide(for playlist: M3UPlaylist, window: DateInterval) async -> URL? {
        var candidates: [URL] = []
        if let url = playlist.guideURL {
            candidates.append(url)
        }
        if let url = address.channelsDVRGuide, !candidates.contains(url) {
            candidates.append(url)
        }
        for url in candidates {
            let client = M3UClient(address: address.withGuide(url), http: http)
            if (try? await client.checkedGuide(for: playlist, window: window)) != nil {
                return url
            }
        }
        return nil
    }

    /// Checks a new source before it's saved. The playlist has to have
    /// channels, and a guide given with it has to read and list some of them.
    /// With no guide given, it looks for one (`findGuide`). Returns the address
    /// to save, with the guide it found, if any.
    public func checkNewSource(now: Date = Date()) async throws -> M3UAddress {
        let playlist = try await playlist()
        let window = DateInterval(start: now, duration: 60 * 60)
        if address.guide != nil {
            _ = try await checkedGuide(for: playlist, window: window)
            return address
        }
        return address.withGuide(await findGuide(for: playlist, window: window))
    }
}
