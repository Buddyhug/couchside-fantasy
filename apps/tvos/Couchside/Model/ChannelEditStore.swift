import CouchsideKit
import Foundation

/// Keeps each source's channel edits in the app's settings on this Apple TV.
/// tvOS keeps settings, but may clear an app's files when space runs low. The
/// edits hold no login: channels and folders go by their keys
/// (`ChannelKey`), never by their stream addresses.
struct ChannelEditStore {
    /// tvOS warns an app whose settings pass 512 KB and stops it at 1 MB, so
    /// every source's edits together stay well under that. One source's
    /// alone stay under `ChannelEdits.storageLimit`.
    static let totalLimit = 400 * 1024

    private static let keyPrefix = "channelEdits."
    private let defaults = UserDefaults.standard

    /// The source's saved edits, or nil when it has none or they can't be
    /// read.
    func load(_ source: SourceConfig.ID) -> ChannelEdits? {
        guard let data = defaults.data(forKey: key(source)) else {
            return nil
        }
        return try? ChannelEdits(storageData: data)
    }

    /// Saves the source's edits, or forgets them when there are none. Throws
    /// `ChannelEditError.tooLarge`, saving nothing, when they'd take too much
    /// room, alone or with the other sources' edits.
    func save(_ edits: ChannelEdits, for source: SourceConfig.ID) throws {
        let storageKey = key(source)
        guard !edits.isEmpty else {
            defaults.removeObject(forKey: storageKey)
            return
        }
        let data = try edits.storageData()
        guard data.count + roomUsed(besides: storageKey) <= Self.totalLimit else {
            throw ChannelEditError.tooLarge
        }
        defaults.set(data, forKey: storageKey)
    }

    func remove(_ source: SourceConfig.ID) {
        defaults.removeObject(forKey: key(source))
    }

    /// The room the other sources' edits take.
    private func roomUsed(besides key: String) -> Int {
        var total = 0
        for (otherKey, value) in defaults.dictionaryRepresentation() where otherKey != key && otherKey.hasPrefix(Self.keyPrefix) {
            if let data = value as? Data {
                total += data.count
            }
        }
        return total
    }

    private func key(_ source: SourceConfig.ID) -> String {
        Self.keyPrefix + source.uuidString
    }
}
