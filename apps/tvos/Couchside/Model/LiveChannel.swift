import CouchsideKit
import Foundation

/// A channel from any kind of source, as the channel lists show it. Plain
/// data, so it opts out of the app's main-actor default.
nonisolated struct LiveChannel: Identifiable, Hashable, Sendable {
    nonisolated enum Origin: Hashable, Sendable {
        case xtream(XtreamLiveStream)
        case m3u(M3UChannel)
    }

    /// Its key in the source's channel list (`ChannelKey`), which the
    /// person's edits are saved by.
    let id: String
    let origin: Origin
    /// The name to show: the person's, or else the source's.
    private(set) var name: String
    /// The number to show, such as 4 or 2.1: the person's, or else the
    /// source's.
    private(set) var number: String?

    init(id: String, origin: Origin) {
        self.id = id
        self.origin = origin
        switch origin {
        case .xtream(let stream):
            name = stream.name
            number = stream.number.map { String($0) }
        case .m3u(let channel):
            name = channel.name
            number = channel.number
        }
    }

    var iconURL: URL? {
        switch origin {
        case .xtream(let stream):
            return stream.iconURL
        case .m3u(let channel):
            return channel.logoURL
        }
    }

    /// The channel with the person's name and number for it.
    func showing(_ edited: EditedChannel) -> LiveChannel {
        var channel = self
        channel.name = edited.name
        channel.number = edited.number
        return channel
    }
}

/// A source's channel list as it loaded: the list the person's edits apply
/// to, and what each channel plays from, by key.
nonisolated struct LoadedChannelList: Sendable {
    let list: ChannelList
    let channels: [String: LiveChannel]

    /// The channels to show for these edited ones, in the same order.
    func live(_ edited: [EditedChannel]) -> [LiveChannel] {
        edited.compactMap { channel in
            channels[channel.id]?.showing(channel)
        }
    }
}

/// What a channel list shows: one folder's channels, or the favorites.
nonisolated enum ChannelListContent: Hashable, Sendable {
    case folder(id: String, name: String)
    case favorites
}
