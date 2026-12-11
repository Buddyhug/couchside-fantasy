import Foundation

/// A folder of channels as a source lists it: an Xtream category or an M3U
/// group.
public struct SourceFolder: Sendable, Hashable, Identifiable {
    /// The category's id, or the group's name ("" for a playlist's channels
    /// that have no group).
    public let id: String
    public let name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

/// A channel as a source lists it.
public struct SourceChannel: Sendable, Hashable, Identifiable {
    /// The channel's key (`ChannelKey`), which stays the same for as long as
    /// the source keeps the channel. Edits are saved by it.
    public let id: String
    public let name: String
    /// The number the source gives it, such as 4 or 2.1.
    public let number: String?
    /// The folder the source puts it in.
    public let folderID: String

    public init(id: String, name: String, number: String? = nil, folderID: String) {
        self.id = id
        self.name = name
        self.number = number
        self.folderID = folderID
    }
}

/// A source's folders and channels as the source gives them, before the
/// person's edits (`ChannelEdits`).
public struct ChannelList: Sendable {
    /// The folders, in the source's order.
    public let folders: [SourceFolder]
    /// The channels, in the source's order. A channel whose folder isn't in
    /// `folders` shows in none, unless it's moved into one.
    public let channels: [SourceChannel]

    private let folderPositions: [String: Int]
    private let channelPositions: [String: Int]
    private let positionsByFolder: [String: [Int]]

    /// A list of these folders and channels. Where an id repeats, the first
    /// with it is kept.
    public init(folders: [SourceFolder], channels: [SourceChannel] = []) {
        var keptFolders: [SourceFolder] = []
        var folderPositions: [String: Int] = [:]
        for folder in folders {
            guard folderPositions[folder.id] == nil else { continue }
            folderPositions[folder.id] = keptFolders.count
            keptFolders.append(folder)
        }
        var keptChannels: [SourceChannel] = []
        var channelPositions: [String: Int] = [:]
        var positionsByFolder: [String: [Int]] = [:]
        for channel in channels {
            guard channelPositions[channel.id] == nil else { continue }
            channelPositions[channel.id] = keptChannels.count
            positionsByFolder[channel.folderID, default: []].append(keptChannels.count)
            keptChannels.append(channel)
        }
        self.folders = keptFolders
        self.channels = keptChannels
        self.folderPositions = folderPositions
        self.channelPositions = channelPositions
        self.positionsByFolder = positionsByFolder
    }

    /// The folder with this id, if the source lists it.
    public func folder(_ id: String) -> SourceFolder? {
        folderPositions[id].map { folders[$0] }
    }

    /// The channel with this key, if the source has it.
    public func channel(_ id: String) -> SourceChannel? {
        channelPositions[id].map { channels[$0] }
    }

    /// Where a channel is in `channels`.
    func position(ofChannel id: String) -> Int? {
        channelPositions[id]
    }

    /// Where the channels the source puts in a folder are in `channels`, in
    /// order.
    func positions(inFolder id: String) -> [Int] {
        positionsByFolder[id] ?? []
    }
}

extension ChannelList {
    /// An Xtream source's list: its live categories, and all its live streams
    /// keyed by stream id.
    public init(categories: [XtreamCategory], streams: [XtreamLiveStream]) {
        self.init(
            folders: categories.map { SourceFolder(id: $0.id, name: $0.name) },
            channels: streams.map { stream in
                SourceChannel(
                    id: ChannelKey.xtream(stream),
                    name: stream.name,
                    number: stream.number.map { String($0) },
                    folderID: stream.categoryID ?? ""
                )
            }
        )
    }

    /// An M3U source's list: its playlist's groups, and its channels keyed by
    /// their streams (`ChannelKey.m3u`).
    public init(playlist: M3UPlaylist) {
        let keys = ChannelKey.m3u(playlist.channels)
        self.init(
            folders: playlist.groups.map { SourceFolder(id: $0.id, name: $0.name) },
            channels: zip(keys, playlist.channels).map { key, channel in
                SourceChannel(id: key, name: channel.name, number: channel.number, folderID: channel.group ?? "")
            }
        )
    }
}
