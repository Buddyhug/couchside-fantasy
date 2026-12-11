import Foundation

/// The keys channels go by in a `ChannelList`, which their edits are saved
/// by. A key stays the same for as long as the source keeps the channel, and
/// never holds a login.
public enum ChannelKey {
    /// An Xtream channel's key: its stream id, which the provider keeps for
    /// the life of the stream.
    public static func xtream(_ stream: XtreamLiveStream) -> String {
        String(stream.id)
    }

    /// A playlist's channels' keys, in its order. A playlist numbers its
    /// channels by place, which shifts when one is added, so a key comes from
    /// the channel's stream instead: a hash of its path, which stays put when
    /// the server's address changes, or a token in the query does. Channels
    /// that share a path add their query to it, and any that still match are
    /// told apart by order (#2, #3…). Hashed, because a path can carry a
    /// login. Don't change how: saved edits would no longer match.
    public static func m3u(_ channels: [M3UChannel]) -> [String] {
        let paths = channels.map { path(of: $0.url) }
        var pathCounts: [String: Int] = [:]
        for path in paths {
            pathCounts[path, default: 0] += 1
        }
        var seen: [String: Int] = [:]
        var keys: [String] = []
        keys.reserveCapacity(channels.count)
        for (channel, path) in zip(channels, paths) {
            let text = pathCounts[path] == 1 ? path : path + "?" + (query(of: channel.url) ?? "")
            let key = "u" + hex(fnv1a(text))
            let count = (seen[key] ?? 0) + 1
            seen[key] = count
            keys.append(count == 1 ? key : key + "#" + String(count))
        }
        return keys
    }

    private static func path(of url: URL) -> String {
        URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedPath ?? url.path
    }

    private static func query(of url: URL) -> String? {
        URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedQuery
    }

    /// 64-bit FNV-1a: short, and the same on every device and every run,
    /// unlike Swift's `Hasher`.
    static func fnv1a(_ text: String) -> UInt64 {
        var hash: UInt64 = 0xcbf2_9ce4_8422_2325
        for byte in text.utf8 {
            hash ^= UInt64(byte)
            hash = hash &* 0x0000_0100_0000_01b3
        }
        return hash
    }

    /// Sixteen hex digits.
    static func hex(_ value: UInt64) -> String {
        let digits = String(value, radix: 16)
        return String(repeating: "0", count: 16 - digits.count) + digits
    }
}
