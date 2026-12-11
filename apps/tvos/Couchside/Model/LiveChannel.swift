import CouchsideKit
import Foundation

/// A folder of channels in a source: an Xtream category or an M3U group.
/// Plain data, so it opts out of the app's main-actor default.
nonisolated struct ChannelFolder: Identifiable, Hashable, Sendable {
    /// The category's id, or the group's name ("" for channels without a group).
    let id: String
    let name: String
}

/// A channel from any kind of source, as the channel lists show it.
nonisolated struct LiveChannel: Identifiable, Hashable, Sendable {
    nonisolated enum Origin: Hashable, Sendable {
        case xtream(XtreamLiveStream)
        case m3u(M3UChannel)
    }

    let origin: Origin

    var id: String {
        switch origin {
        case .xtream(let stream):
            return "xtream-\(stream.id)"
        case .m3u(let channel):
            return "m3u-\(channel.id)"
        }
    }

    var name: String {
        switch origin {
        case .xtream(let stream):
            return stream.name
        case .m3u(let channel):
            return channel.name
        }
    }

    /// The channel number the source gives it, such as 4 or 2.1.
    var number: String? {
        switch origin {
        case .xtream(let stream):
            return stream.number.map { String($0) }
        case .m3u(let channel):
            return channel.number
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
}
