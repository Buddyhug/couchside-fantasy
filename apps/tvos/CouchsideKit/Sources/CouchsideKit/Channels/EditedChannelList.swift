import Foundation

/// A folder with the person's edits applied.
public struct EditedFolder: Sendable, Hashable, Identifiable {
    public let id: String
    /// The name to show: the one given in Couchside, or else the source's.
    public let name: String
    /// The name the source gives it.
    public let sourceName: String
    public let isHidden: Bool

    /// Whether it's renamed or hidden.
    public var isEdited: Bool {
        name != sourceName || isHidden
    }
}

/// A channel with the person's edits applied.
public struct EditedChannel: Sendable, Hashable, Identifiable {
    /// Its key (`ChannelKey`).
    public let id: String
    /// The name to show: the one given in Couchside, or else the source's.
    public let name: String
    /// The name the source gives it.
    public let sourceName: String
    /// The number to show: the one given in Couchside, or else the source's.
    public let number: String?
    /// The number the source gives it.
    public let sourceNumber: String?
    /// The folder it shows in: the one it was moved to, or else the source's.
    public let folderID: String
    /// The folder the source puts it in.
    public let sourceFolderID: String
    public let isHidden: Bool
    public let isFavorite: Bool
    /// The guide picked for it by hand, if one was.
    public let guide: GuideChoice?

    /// Whether anything about it differs from what the source gives, apart
    /// from being a favorite and its place in a list.
    public var isEdited: Bool {
        name != sourceName || number != sourceNumber || folderID != sourceFolderID || isHidden || guide != nil
    }
}

/// A source's channel list with the person's edits applied: what Live TV
/// shows, and what the editor changes.
public struct EditedChannelList: Sendable {
    public let list: ChannelList
    public let edits: ChannelEdits
    private let favoriteIDs: Set<String>

    public init(_ list: ChannelList, edits: ChannelEdits) {
        self.list = list
        self.edits = edits
        favoriteIDs = Set(edits.favorites)
    }

    /// Every folder, hidden ones too, in the order to show them.
    public var folders: [EditedFolder] {
        let ranks = Self.ranks(edits.folderOrder)
        return list.folders.enumerated()
            .sorted { a, b in
                let rankA = ranks[a.element.id] ?? Int.max
                let rankB = ranks[b.element.id] ?? Int.max
                return rankA != rankB ? rankA < rankB : a.offset < b.offset
            }
            .map { editedFolder($0.element) }
    }

    /// The folders to browse: all but the hidden ones.
    public var shownFolders: [EditedFolder] {
        folders.filter { !$0.isHidden }
    }

    /// The folder with this id, if the source lists it.
    public func folder(_ id: String) -> EditedFolder? {
        list.folder(id).map { editedFolder($0) }
    }

    /// A folder's channels, hidden ones too, in the order to show them: the
    /// folder's own order if it has one, then the channels the source puts
    /// there that haven't moved out, then the ones moved in. None for a
    /// folder the source doesn't list.
    public func channels(in folderID: String) -> [EditedChannel] {
        guard list.folder(folderID) != nil else { return [] }
        var members: [(position: Int, movedIn: Bool)] = []
        for position in list.positions(inFolder: folderID) {
            if currentFolderID(of: list.channels[position]) == folderID {
                members.append((position: position, movedIn: false))
            }
        }
        for (channelID, target) in edits.channelFolders where target == folderID {
            if let position = list.position(ofChannel: channelID), list.channels[position].folderID != folderID {
                members.append((position: position, movedIn: true))
            }
        }
        let ranks = Self.ranks(edits.channelOrders[folderID] ?? [])
        members.sort { a, b in
            let rankA = ranks[list.channels[a.position].id] ?? Int.max
            let rankB = ranks[list.channels[b.position].id] ?? Int.max
            if rankA != rankB {
                return rankA < rankB
            }
            if a.movedIn != b.movedIn {
                return !a.movedIn
            }
            return a.position < b.position
        }
        return members.map { editedChannel(list.channels[$0.position]) }
    }

    /// A folder's channels to browse: all but the hidden ones.
    public func shownChannels(in folderID: String) -> [EditedChannel] {
        channels(in: folderID).filter { !$0.isHidden }
    }

    /// The favorites, hidden ones too, in their order. A favorite the source
    /// no longer has is left out, and comes back if the source does.
    /// Favorites show whether or not their folders are hidden.
    public var favorites: [EditedChannel] {
        var seen = Set<String>()
        return edits.favorites.compactMap { id -> EditedChannel? in
            guard seen.insert(id).inserted, let channel = list.channel(id) else { return nil }
            return editedChannel(channel)
        }
    }

    /// The favorites to browse: all but the hidden ones.
    public var shownFavorites: [EditedChannel] {
        favorites.filter { !$0.isHidden }
    }

    /// The channel with this key, if the source has it.
    public func channel(_ id: String) -> EditedChannel? {
        list.channel(id).map { editedChannel($0) }
    }

    /// The folder a channel shows in: the one it was moved to, while the
    /// source still lists that folder, or else the source's.
    private func currentFolderID(of channel: SourceChannel) -> String {
        if let moved = edits.channelFolders[channel.id], list.folder(moved) != nil {
            return moved
        }
        return channel.folderID
    }

    private func editedFolder(_ folder: SourceFolder) -> EditedFolder {
        EditedFolder(
            id: folder.id,
            name: edits.folderNames[folder.id] ?? folder.name,
            sourceName: folder.name,
            isHidden: edits.hiddenFolders.contains(folder.id)
        )
    }

    private func editedChannel(_ channel: SourceChannel) -> EditedChannel {
        EditedChannel(
            id: channel.id,
            name: edits.channelNames[channel.id] ?? channel.name,
            sourceName: channel.name,
            number: edits.channelNumbers[channel.id] ?? channel.number,
            sourceNumber: channel.number,
            folderID: currentFolderID(of: channel),
            sourceFolderID: channel.folderID,
            isHidden: edits.hiddenChannels.contains(channel.id),
            isFavorite: favoriteIDs.contains(channel.id),
            guide: edits.guides[channel.id]
        )
    }

    /// Each id's place in an order, where it first appears.
    private static func ranks(_ ids: [String]) -> [String: Int] {
        var ranks: [String: Int] = [:]
        for (index, id) in ids.enumerated() {
            if ranks[id] == nil {
                ranks[id] = index
            }
        }
        return ranks
    }
}
