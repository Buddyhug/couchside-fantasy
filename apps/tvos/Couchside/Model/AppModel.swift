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
    /// Every channel's guide, shared by all the channel lists.
    private let guides = GuideCache<GuideKey>()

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
            priority: (sources.map(\.priority).max() ?? -1) + 1,
            xtream: credentials
        )
        try save(sources + [source])
    }

    /// Forgets a source and its login.
    func remove(_ source: SourceConfig) throws {
        try save(sources.filter { $0.id != source.id })
    }

    func liveCategories(in source: SourceConfig) async throws -> [XtreamCategory] {
        try await client(for: source).liveCategories()
    }

    func liveStreams(in source: SourceConfig, category: XtreamCategory) async throws -> [XtreamLiveStream] {
        try await client(for: source).liveStreams(categoryID: category.id)
    }

    /// What's on a channel: remembered while it's fresh, otherwise fetched,
    /// a few channels at a time. Throws only when the caller is cancelled or
    /// the source has no login.
    func guide(for stream: XtreamLiveStream, in source: SourceConfig) async throws -> ChannelGuide {
        let xtream = try client(for: source)
        let streamID = stream.id
        return try await guides.guide(for: GuideKey(source: source.id, stream: streamID)) {
            try await xtream.shortEPG(streamID: streamID)
        }
    }

    /// Where to play a channel from. It carries the login: don't log it.
    func streamURL(for stream: XtreamLiveStream, in source: SourceConfig) -> URL? {
        source.xtream?.liveStreamURL(streamID: stream.id)
    }

    private func client(for source: SourceConfig) throws -> XtreamClient {
        guard let credentials = source.xtream else {
            throw XtreamError.missingLogin
        }
        return XtreamClient(credentials: credentials)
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

/// Which channel, in which source, a guide belongs to. Nonisolated, unlike the
/// rest of the app, because `GuideCache` uses it off the main actor.
private nonisolated struct GuideKey: Hashable, Sendable {
    let source: SourceConfig.ID
    let stream: XtreamLiveStream.ID
}
