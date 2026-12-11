import CouchsideKit
import Foundation
import Observation

/// The app's state: the saved sources, and the calls that load from them.
@Observable
final class AppModel {
    /// The saved sources, in priority order.
    private(set) var sources: [SourceConfig] = []
    /// Set when the saved sources couldn't be read or written.
    private(set) var storeProblem: String?

    private let store = SourceStore()
    /// Xtream channels' guides, shared by all the channel lists.
    private let guides = GuideCache<GuideKey>()
    /// Each M3U source's playlist, for a few minutes after it loads, so
    /// opening one group after another doesn't fetch it every time.
    @ObservationIgnored private var playlists: [SourceConfig.ID: (playlist: M3UPlaylist, loadedAt: Date)] = [:]
    /// Each M3U source's whole XMLTV guide, loaded once for all its channels.
    @ObservationIgnored private var xmltvGuides: [SourceConfig.ID: SharedValue<XMLTVGuide>] = [:]

    init() {
        do {
            sources = try store.load()
        } catch {
            storeProblem = "Couldn't read your saved sources. Add them again."
        }
    }

    /// Checks an Xtream login with its server, then saves it as a new source.
    func addXtreamSource(server: String, username: String, password: String) async throws {
        let credentials = try XtreamCredentials(server: server, username: username, password: password)
        let account = try await XtreamClient(credentials: credentials).account()
        let source = SourceConfig(
            kind: .xtream,
            label: credentials.host,
            maxStreams: account.maxConnections,
            priority: nextPriority,
            xtream: credentials
        )
        try save(sources + [source])
    }

    /// Checks an M3U playlist with its server, and the guide given with it or
    /// one it finds, then saves it as a new source.
    func addM3USource(name: String, playlist: String, guide: String, maxStreams: Int?) async throws {
        let typed = try M3UAddress(playlist: playlist, guide: guide)
        let address = try await M3UClient(address: typed).checkNewSource()
        let label = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let source = SourceConfig(
            kind: .m3u,
            label: label.isEmpty ? address.host : label,
            maxStreams: maxStreams,
            priority: nextPriority,
            m3u: address
        )
        try save(sources + [source])
    }

    /// Forgets a source and its login or addresses.
    func remove(_ source: SourceConfig) throws {
        try save(sources.filter { $0.id != source.id })
        playlists[source.id] = nil
        xmltvGuides[source.id] = nil
    }

    /// A source's folders: Xtream categories, or the playlist's groups.
    func folders(in source: SourceConfig) async throws -> [ChannelFolder] {
        switch source.kind {
        case .xtream:
            let categories = try await xtreamClient(for: source).liveCategories()
            return categories.map { ChannelFolder(id: $0.id, name: $0.name) }
        case .m3u:
            let groups = try await playlist(for: source).groups
            return groups.map { ChannelFolder(id: $0.id, name: $0.name) }
        case .app:
            return []
        }
    }

    /// The channels in one of a source's folders.
    func channels(in source: SourceConfig, folder: ChannelFolder) async throws -> [LiveChannel] {
        switch source.kind {
        case .xtream:
            let streams = try await xtreamClient(for: source).liveStreams(categoryID: folder.id)
            return streams.map { LiveChannel(origin: .xtream($0)) }
        case .m3u:
            let groups = try await playlist(for: source).groups
            let group = groups.first(where: { $0.id == folder.id })
            return (group?.channels ?? []).map { LiveChannel(origin: .m3u($0)) }
        case .app:
            return []
        }
    }

    /// What's on a channel. Xtream guides are remembered while they're fresh
    /// and fetched a few channels at a time; an M3U source's guide is one
    /// download for all its channels. Throws when the caller is cancelled,
    /// or when the source has no login or no guide.
    func guide(for channel: LiveChannel, in source: SourceConfig) async throws -> ChannelGuide {
        switch channel.origin {
        case .xtream(let stream):
            let xtream = try xtreamClient(for: source)
            let streamID = stream.id
            return try await guides.guide(for: GuideKey(source: source.id, stream: streamID)) {
                try await xtream.shortEPG(streamID: streamID)
            }
        case .m3u(let m3uChannel):
            guard let shared = xmltvGuide(for: source) else {
                throw M3UError.noGuide
            }
            let guide = await shared.value()
            try Task.checkCancellation()
            // The shared guide reloads by itself every two hours. Ask it again
            // in half an hour, or in five minutes if it hasn't loaded yet.
            let refreshAt = Date().addingTimeInterval(guide == nil ? 5 * 60 : 30 * 60)
            return ChannelGuide(programs: guide?.programs(for: m3uChannel) ?? [], refreshAt: refreshAt)
        }
    }

    /// Where to play a channel from. It can carry a login: don't log it.
    func streamURL(for channel: LiveChannel, in source: SourceConfig) -> URL? {
        switch channel.origin {
        case .xtream(let stream):
            return source.xtream?.liveStreamURL(streamID: stream.id)
        case .m3u(let m3uChannel):
            return m3uChannel.url
        }
    }

    private var nextPriority: Int {
        (sources.map(\.priority).max() ?? -1) + 1
    }

    private func xtreamClient(for source: SourceConfig) throws -> XtreamClient {
        guard let credentials = source.xtream else {
            throw XtreamError.missingLogin
        }
        return XtreamClient(credentials: credentials)
    }

    private func playlist(for source: SourceConfig) async throws -> M3UPlaylist {
        guard let address = source.m3u else {
            throw M3UError.invalidPlaylistAddress
        }
        if let cached = playlists[source.id], Date().timeIntervalSince(cached.loadedAt) < 10 * 60 {
            return cached.playlist
        }
        let playlist = try await M3UClient(address: address).playlist()
        playlists[source.id] = (playlist: playlist, loadedAt: Date())
        return playlist
    }

    /// The source's shared guide, made the first time it's needed. Nil when
    /// the source has no guide address.
    private func xmltvGuide(for source: SourceConfig) -> SharedValue<XMLTVGuide>? {
        guard let address = source.m3u, address.guide != nil else {
            return nil
        }
        if let shared = xmltvGuides[source.id] {
            return shared
        }
        let client = M3UClient(address: address)
        // Twelve hours of programs from when it loads, reloaded every two hours.
        let shared = SharedValue<XMLTVGuide>(maxAge: 2 * 60 * 60, retryAfter: 5 * 60) {
            try await client.guide(window: DateInterval(start: Date(), duration: 12 * 60 * 60))
        }
        xmltvGuides[source.id] = shared
        return shared
    }

    private func save(_ updated: [SourceConfig]) throws {
        do {
            try store.save(updated)
        } catch {
            storeProblem = "Couldn't save your sources on this Apple TV."
            throw error
        }
        sources = updated
        storeProblem = nil
    }
}

/// Which Xtream channel, in which source, a guide belongs to. Nonisolated,
/// unlike the rest of the app, because `GuideCache` uses it off the main actor.
private nonisolated struct GuideKey: Hashable, Sendable {
    let source: SourceConfig.ID
    let stream: XtreamLiveStream.ID
}
