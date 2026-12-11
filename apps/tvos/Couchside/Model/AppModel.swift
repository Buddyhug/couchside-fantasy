import CouchsideKit
import Foundation
import Observation

/// The app's state: the saved sources, the person's edits to their channels,
/// and the calls that load from them.
@Observable
final class AppModel {
    /// The saved sources, in priority order.
    private(set) var sources: [SourceConfig] = []
    /// Set when the saved sources couldn't be read or written.
    private(set) var storeProblem: String?
    /// What the person changed about each source's channels, by source.
    private(set) var channelEdits: [SourceConfig.ID: ChannelEdits] = [:]

    private let store = SourceStore()
    private let editStore = ChannelEditStore()
    /// Xtream channels' guides, shared by all the channel lists.
    private let guides = GuideCache<GuideKey>()
    /// Each M3U source's playlist, for a few minutes after it loads, so
    /// opening one group after another doesn't fetch it every time.
    @ObservationIgnored private var playlists: [SourceConfig.ID: (playlist: M3UPlaylist, loadedAt: Date)] = [:]
    /// Each source's whole channel list, for a few minutes after it starts
    /// loading. Whoever asks while it loads waits for that load.
    @ObservationIgnored private var channelLists: [SourceConfig.ID: ChannelListLoad] = [:]
    /// Each M3U source's whole XMLTV guide, loaded once for all its channels.
    @ObservationIgnored private var xmltvGuides: [SourceConfig.ID: SharedValue<XMLTVGuide>] = [:]

    init() {
        do {
            sources = try store.load()
        } catch {
            storeProblem = "Couldn't read your saved sources. Add them again."
        }
        for source in sources {
            channelEdits[source.id] = editStore.load(source.id)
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

    /// Forgets a source, its login or addresses, and the person's edits to
    /// its channels.
    func remove(_ source: SourceConfig) throws {
        try save(sources.filter { $0.id != source.id })
        editStore.remove(source.id)
        channelEdits[source.id] = nil
        playlists[source.id] = nil
        channelLists[source.id] = nil
        xmltvGuides[source.id] = nil
    }

    /// A source's folders as the source lists them: Xtream categories, or the
    /// playlist's groups.
    func folders(in source: SourceConfig) async throws -> [SourceFolder] {
        switch source.kind {
        case .xtream:
            let categories = try await xtreamClient(for: source).liveCategories()
            return categories.map { SourceFolder(id: $0.id, name: $0.name) }
        case .m3u:
            let groups = try await playlist(for: source).groups
            return groups.map { SourceFolder(id: $0.id, name: $0.name) }
        case .app:
            return []
        }
    }

    /// A source's whole channel list, every folder's channels at once, which
    /// moved channels and favorites need. For Xtream that's every live
    /// stream, which can run to tens of thousands, so it's kept for ten
    /// minutes.
    func channelList(for source: SourceConfig) async throws -> LoadedChannelList {
        if let load = channelLists[source.id], Date().timeIntervalSince(load.startedAt) < 10 * 60 {
            return try await result(of: load, for: source)
        }
        let load = ChannelListLoad(task: Task { try await self.loadChannelList(for: source) }, startedAt: Date())
        channelLists[source.id] = load
        return try await result(of: load, for: source)
    }

    /// What the person changed about a source's channels.
    func edits(for source: SourceConfig) -> ChannelEdits {
        channelEdits[source.id] ?? ChannelEdits()
    }

    /// Changes a source's channel edits and saves them on this Apple TV.
    /// Throws, changing nothing, when the change can't be made or saved.
    func edit(_ source: SourceConfig, _ change: (inout ChannelEdits) throws -> Void) throws {
        var updated = edits(for: source)
        try change(&updated)
        try editStore.save(updated, for: source.id)
        channelEdits[source.id] = updated
    }

    /// What's on a channel, from the guide the person picked for it if they
    /// did. Xtream guides are remembered while they're fresh and fetched a
    /// few channels at a time; an M3U source's guide is one download for all
    /// its channels. Throws when the caller is cancelled, or when the source
    /// has no login or no guide.
    func guide(for channel: LiveChannel, in source: SourceConfig) async throws -> ChannelGuide {
        let choice = edits(for: source).guides[channel.id]
        if choice == .noGuide {
            return ChannelGuide(programs: [], refreshAt: Date().addingTimeInterval(60 * 60))
        }
        switch channel.origin {
        case .xtream(let stream):
            let xtream = try xtreamClient(for: source)
            let streamID: Int
            if case .channel(let id)? = choice, let picked = Int(id) {
                streamID = picked
            } else {
                streamID = stream.id
            }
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
            let programs: [GuideProgram]
            if case .guideChannel(let id)? = choice {
                programs = guide?.programs(forChannelID: id) ?? []
            } else {
                programs = guide?.programs(for: m3uChannel) ?? []
            }
            return ChannelGuide(programs: programs, refreshAt: refreshAt)
        }
    }

    /// An M3U source's whole guide, for picking a channel's guide by hand.
    /// Nil when the source has no guide, or it hasn't loaded.
    func fullGuide(for source: SourceConfig) async -> XMLTVGuide? {
        await xmltvGuide(for: source)?.value()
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

    /// Waits for a channel list to load. A failed load isn't kept, so asking
    /// again tries again.
    private func result(of load: ChannelListLoad, for source: SourceConfig) async throws -> LoadedChannelList {
        do {
            return try await load.task.value
        } catch {
            if channelLists[source.id]?.task == load.task {
                channelLists[source.id] = nil
            }
            throw error
        }
    }

    private func loadChannelList(for source: SourceConfig) async throws -> LoadedChannelList {
        switch source.kind {
        case .xtream:
            let client = try xtreamClient(for: source)
            async let categories = client.liveCategories()
            async let streams = client.liveStreams()
            let (loadedCategories, loadedStreams) = try await (categories, streams)
            var channels: [String: LiveChannel] = [:]
            for stream in loadedStreams {
                let key = ChannelKey.xtream(stream)
                if channels[key] == nil {
                    channels[key] = LiveChannel(id: key, origin: .xtream(stream))
                }
            }
            let list = ChannelList(categories: loadedCategories, streams: loadedStreams)
            return LoadedChannelList(list: list, channels: channels)
        case .m3u:
            let loadedPlaylist = try await playlist(for: source)
            var channels: [String: LiveChannel] = [:]
            for (key, channel) in zip(ChannelKey.m3u(loadedPlaylist.channels), loadedPlaylist.channels) {
                channels[key] = LiveChannel(id: key, origin: .m3u(channel))
            }
            return LoadedChannelList(list: ChannelList(playlist: loadedPlaylist), channels: channels)
        case .app:
            return LoadedChannelList(list: ChannelList(folders: []), channels: [:])
        }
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

/// A source's channel list, loading or loaded, and when it started.
private struct ChannelListLoad {
    let task: Task<LoadedChannelList, any Error>
    let startedAt: Date
}
