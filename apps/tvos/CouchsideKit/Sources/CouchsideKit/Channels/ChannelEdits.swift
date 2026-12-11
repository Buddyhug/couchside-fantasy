import Foundation

/// What the person changed about a source's channels in Couchside: folders
/// and channels hidden, renamed, renumbered, reordered or moved, favorites,
/// and guides picked by hand. They're saved on the Apple TV by the keys in
/// `ChannelList`, so they apply again each time the source's list loads.
/// Edits for folders and channels the source drops are kept, in case they
/// come back. `EditedChannelList` applies them.
public struct ChannelEdits: Sendable, Hashable {
    public private(set) var hiddenFolders: Set<String> = []
    public private(set) var hiddenChannels: Set<String> = []
    /// Folder names given in Couchside, by folder id.
    public private(set) var folderNames: [String: String] = [:]
    /// Channel names given in Couchside, by channel key.
    public private(set) var channelNames: [String: String] = [:]
    /// Channel numbers given in Couchside, by channel key.
    public private(set) var channelNumbers: [String: String] = [:]
    /// The folders' order. Folders it leaves out follow, in the source's order.
    public private(set) var folderOrder: [String] = []
    /// Each folder's order for its channels, by folder id.
    public private(set) var channelOrders: [String: [String]] = [:]
    /// The folder each moved channel is in now, by channel key.
    public private(set) var channelFolders: [String: String] = [:]
    /// The favorite channels' keys, in order.
    public private(set) var favorites: [String] = []
    /// Guides picked by hand, by channel key.
    public private(set) var guides: [String: GuideChoice] = [:]

    public init() {}

    /// True when nothing has been changed.
    public var isEmpty: Bool {
        self == ChannelEdits()
    }
}

/// The guide to show for a channel in place of the one its source matches.
public enum GuideChoice: Codable, Hashable, Sendable {
    /// Another channel's guide in the same source, by its key. For Xtream
    /// sources, which give each channel a guide of its own.
    case channel(id: String)
    /// A channel in the source's XMLTV guide, by its id there. For M3U
    /// sources.
    case guideChannel(id: String)
    /// No guide: the source's match is wrong, and there's no right one.
    case noGuide
}

/// Why an edit couldn't be made. The messages are written for the person at
/// the TV.
public enum ChannelEditError: Error, Equatable, Sendable {
    /// A channel number has to be up to nine digits, with one dot at most.
    case invalidNumber
    /// The edits would take more room than the Apple TV keeps for them.
    case tooLarge
}

extension ChannelEditError: LocalizedError {
    public var errorDescription: String? {
        switch self {
        case .invalidNumber:
            return "A channel number is up to nine digits, with one dot at most, such as 4 or 2.1."
        case .tooLarge:
            return "That's more changes than this Apple TV can keep. Hide whole folders rather than their channels one by one, or undo changes you don't need, here or in another source."
        }
    }
}

// MARK: - Making edits

extension ChannelEdits {
    /// The longest name kept. Longer ones are cut.
    public static let maxNameLength = 60
    /// The highest channel number, nine digits.
    static let maxNumber = 999_999_999

    /// Hides a folder, or shows it again.
    public mutating func setFolder(_ id: String, hidden: Bool) {
        if hidden {
            hiddenFolders.insert(id)
        } else {
            hiddenFolders.remove(id)
        }
    }

    /// Hides these folders.
    public mutating func hideFolders(_ ids: [String]) {
        hiddenFolders.formUnion(ids)
    }

    /// Shows every folder again.
    public mutating func showAllFolders() {
        hiddenFolders.removeAll()
    }

    /// Names a folder. An empty name, or the source's own, goes back to the
    /// source's.
    public mutating func rename(_ folder: EditedFolder, to name: String) {
        folderNames[folder.id] = Self.customName(name, sourceName: folder.sourceName)
    }

    /// Puts the folders in this order. Ones it leaves out follow, in the
    /// source's order.
    public mutating func orderFolders(_ ids: [String]) {
        folderOrder = Self.unique(ids)
    }

    /// Undoes a folder's changes: its name, whether it's hidden, and its
    /// channels' order. Its channels keep their own changes.
    public mutating func reset(_ folder: EditedFolder) {
        hiddenFolders.remove(folder.id)
        folderNames[folder.id] = nil
        channelOrders[folder.id] = nil
    }

    /// Hides a channel, or shows it again.
    public mutating func setChannel(_ id: String, hidden: Bool) {
        if hidden {
            hiddenChannels.insert(id)
        } else {
            hiddenChannels.remove(id)
        }
    }

    /// Hides these channels.
    public mutating func hideChannels(_ ids: [String]) {
        hiddenChannels.formUnion(ids)
    }

    /// Shows these channels again.
    public mutating func showChannels(_ ids: [String]) {
        hiddenChannels.subtract(ids)
    }

    /// Names a channel. An empty name, or the source's own, goes back to the
    /// source's.
    public mutating func rename(_ channel: EditedChannel, to name: String) {
        channelNames[channel.id] = Self.customName(name, sourceName: channel.sourceName)
    }

    /// Gives a channel a number: up to nine digits, with one dot at most,
    /// such as 4 or 2.1. An empty number, or the source's own, goes back to
    /// the source's. Throws `invalidNumber` for anything else.
    public mutating func renumber(_ channel: EditedChannel, to number: String) throws {
        let trimmed = number.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty || trimmed == channel.sourceNumber {
            channelNumbers[channel.id] = nil
            return
        }
        guard Self.isValidNumber(trimmed) else {
            throw ChannelEditError.invalidNumber
        }
        channelNumbers[channel.id] = trimmed
    }

    /// Numbers channels in their order, counting up from `start`. Throws
    /// `invalidNumber` if a number would be negative or over nine digits.
    public mutating func renumber(_ channels: [EditedChannel], from start: Int) throws {
        guard start >= 0, start <= Self.maxNumber - max(channels.count - 1, 0) else {
            throw ChannelEditError.invalidNumber
        }
        for (offset, channel) in channels.enumerated() {
            try renumber(channel, to: String(start + offset))
        }
    }

    /// Moves a channel to another folder. Moving it back to the source's
    /// folder undoes the move.
    public mutating func move(_ channel: EditedChannel, to folderID: String) {
        channelFolders[channel.id] = folderID == channel.sourceFolderID ? nil : folderID
    }

    /// Puts a folder's channels in this order. Ones it leaves out follow: the
    /// source's in its order, then the ones moved in.
    public mutating func orderChannels(_ ids: [String], in folderID: String) {
        let order = Self.unique(ids)
        channelOrders[folderID] = order.isEmpty ? nil : order
    }

    /// Makes a channel a favorite, last in the list, or stops it being one.
    public mutating func setFavorite(_ id: String, _ isFavorite: Bool) {
        if !isFavorite {
            favorites.removeAll { $0 == id }
        } else if !favorites.contains(id) {
            favorites.append(id)
        }
    }

    /// Puts the favorites in this order. Favorites it leaves out, such as
    /// ones the source has dropped for now, follow.
    public mutating func orderFavorites(_ ids: [String]) {
        let current = Set(favorites)
        let ordered = Self.unique(ids.filter { current.contains($0) })
        let placed = Set(ordered)
        favorites = ordered + favorites.filter { !placed.contains($0) }
    }

    /// Picks the guide to show for a channel, or nil for the source's own.
    public mutating func setGuide(_ choice: GuideChoice?, for id: String) {
        guides[id] = choice
    }

    /// Undoes a channel's changes: its name, number, folder, guide and
    /// whether it's hidden. It stays a favorite if it is one.
    public mutating func reset(_ channel: EditedChannel) {
        hiddenChannels.remove(channel.id)
        channelNames[channel.id] = nil
        channelNumbers[channel.id] = nil
        channelFolders[channel.id] = nil
        guides[channel.id] = nil
    }

    /// A name to keep, trimmed and cut to `maxNameLength`, or nil when it's
    /// empty or the source's own.
    static func customName(_ name: String, sourceName: String) -> String? {
        let trimmed = String(name.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxNameLength))
        let source = sourceName.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty || trimmed == source ? nil : trimmed
    }

    /// Up to nine digits, with one dot at most between digits.
    static func isValidNumber(_ text: String) -> Bool {
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        return text.count <= 9
            && (1...2).contains(parts.count)
            && parts.allSatisfy { part in
                !part.isEmpty && part.allSatisfy { $0.isASCII && $0.isNumber }
            }
    }

    /// The ids without repeats, each where it first appears.
    static func unique(_ ids: [String]) -> [String] {
        var seen = Set<String>()
        return ids.filter { seen.insert($0).inserted }
    }
}

// MARK: - Keeping edits on the device

extension ChannelEdits: Codable {
    private enum CodingKeys: String, CodingKey {
        case hiddenFolders, hiddenChannels, folderNames, channelNames, channelNumbers
        case folderOrder, channelOrders, channelFolders, favorites, guides
    }

    /// Reads edits, with anything missing taken as unchanged, so edits saved
    /// before a field existed still read.
    public init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        hiddenFolders = try container.decodeIfPresent(Set<String>.self, forKey: .hiddenFolders) ?? []
        hiddenChannels = try container.decodeIfPresent(Set<String>.self, forKey: .hiddenChannels) ?? []
        folderNames = try container.decodeIfPresent([String: String].self, forKey: .folderNames) ?? [:]
        channelNames = try container.decodeIfPresent([String: String].self, forKey: .channelNames) ?? [:]
        channelNumbers = try container.decodeIfPresent([String: String].self, forKey: .channelNumbers) ?? [:]
        folderOrder = try container.decodeIfPresent([String].self, forKey: .folderOrder) ?? []
        channelOrders = try container.decodeIfPresent([String: [String]].self, forKey: .channelOrders) ?? [:]
        channelFolders = try container.decodeIfPresent([String: String].self, forKey: .channelFolders) ?? [:]
        favorites = try container.decodeIfPresent([String].self, forKey: .favorites) ?? []
        guides = try container.decodeIfPresent([String: GuideChoice].self, forKey: .guides) ?? [:]
    }

    /// Writes edits, leaving out what's unchanged so a source with few edits
    /// takes little room.
    public func encode(to encoder: any Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        if !hiddenFolders.isEmpty {
            try container.encode(hiddenFolders.sorted(), forKey: .hiddenFolders)
        }
        if !hiddenChannels.isEmpty {
            try container.encode(hiddenChannels.sorted(), forKey: .hiddenChannels)
        }
        if !folderNames.isEmpty {
            try container.encode(folderNames, forKey: .folderNames)
        }
        if !channelNames.isEmpty {
            try container.encode(channelNames, forKey: .channelNames)
        }
        if !channelNumbers.isEmpty {
            try container.encode(channelNumbers, forKey: .channelNumbers)
        }
        if !folderOrder.isEmpty {
            try container.encode(folderOrder, forKey: .folderOrder)
        }
        if !channelOrders.isEmpty {
            try container.encode(channelOrders, forKey: .channelOrders)
        }
        if !channelFolders.isEmpty {
            try container.encode(channelFolders, forKey: .channelFolders)
        }
        if !favorites.isEmpty {
            try container.encode(favorites, forKey: .favorites)
        }
        if !guides.isEmpty {
            try container.encode(guides, forKey: .guides)
        }
    }
}

extension ChannelEdits {
    /// The most room one source's edits may take. They're kept in the app's
    /// settings, and tvOS allows an app about a megabyte for all of those.
    public static let storageLimit = 256 * 1024

    /// The edits as they're kept on the device. Throws `tooLarge` past
    /// `storageLimit`.
    public func storageData() throws -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        let data = try encoder.encode(self)
        guard data.count <= Self.storageLimit else {
            throw ChannelEditError.tooLarge
        }
        return data
    }

    /// Edits as they were kept on the device.
    public init(storageData data: Data) throws {
        self = try JSONDecoder().decode(ChannelEdits.self, from: data)
    }
}

extension Array where Element: Equatable {
    /// The array with `element` moved `offset` places later, or earlier when
    /// it's negative, stopping at either end. Unchanged when it isn't there.
    public func moving(_ element: Element, by offset: Int) -> [Element] {
        guard let from = firstIndex(of: element) else { return self }
        var moved = self
        moved.remove(at: from)
        moved.insert(element, at: Swift.min(Swift.max(from + offset, 0), moved.count))
        return moved
    }
}
