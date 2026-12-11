import Foundation

/// One channel in an M3U playlist.
///
/// Its stream URL can carry a login (some servers put one in it), so it doesn't
/// show up in `description`, `dump` or string interpolation. Don't log it either.
public struct M3UChannel: Sendable, Hashable, Identifiable {
    /// Its place in the playlist, from 0.
    public let id: Int
    public let name: String
    /// Where the channel plays from.
    public let url: URL
    /// `tvg-id`: the channel's id in the XMLTV guide.
    public let guideID: String?
    /// `tvg-name`: the name the guide may know the channel by.
    public let guideName: String?
    /// `tvg-logo`, when it's an http(s) URL.
    public let logoURL: URL?
    /// `group-title`, or the `#EXTGRP` line before the channel.
    public let group: String?
    /// `tvg-chno` or `channel-number`, such as 2.1.
    public let number: String?

    public init(
        id: Int,
        name: String,
        url: URL,
        guideID: String? = nil,
        guideName: String? = nil,
        logoURL: URL? = nil,
        group: String? = nil,
        number: String? = nil
    ) {
        self.id = id
        self.name = name
        self.url = url
        self.guideID = guideID
        self.guideName = guideName
        self.logoURL = logoURL
        self.group = group
        self.number = number
    }
}

extension M3UChannel: CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    public var description: String {
        "M3UChannel(\(id): \(name))"
    }

    public var debugDescription: String {
        description
    }

    public var customMirror: Mirror {
        Mirror(self, children: ["id": id, "name": name, "guideID": guideID as Any], displayStyle: .struct)
    }
}

/// A playlist's channels that share a `group-title`, in playlist order.
public struct M3UGroup: Sendable, Hashable, Identifiable {
    /// The group's name, or "" for the channels that have none.
    public let id: String
    /// What to show for the group.
    public let name: String
    public let channels: [M3UChannel]
}

/// An M3U playlist, such as Channels DVR's `channels.m3u`.
public struct M3UPlaylist: Sendable {
    /// The channels with an http(s) stream, in playlist order.
    public let channels: [M3UChannel]
    /// The guide the playlist names in its header (`url-tvg` or `x-tvg-url`), if any.
    public let guideURL: URL?
    /// Entries left out because their stream isn't an http(s) URL.
    public let skipped: Int

    /// Reads a playlist. Relative stream and logo addresses are resolved
    /// against `baseURL`, the playlist's own address. Throws `notAPlaylist`
    /// unless the text starts with `#EXTM3U` or has `#EXTINF` entries.
    public init(data: Data, baseURL: URL? = nil) throws {
        var text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .isoLatin1) ?? ""
        if text.unicodeScalars.first == "\u{FEFF}" {
            text.unicodeScalars.removeFirst()
        }
        let lines = text
            .split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
        guard let first = lines.first,
              first.hasPrefix("#EXTM3U") || lines.contains(where: { $0.hasPrefix("#EXTINF") })
        else { throw M3UError.notAPlaylist }

        var channels: [M3UChannel] = []
        var guideURL: URL?
        var skipped = 0
        var entry: (attributes: [String: String], name: String?)?
        var extGroup: String?

        for line in lines {
            if line.hasPrefix("#EXTM3U") {
                let header = M3UAttributes.parse(line.dropFirst("#EXTM3U".count)).attributes
                guideURL = guideURL ?? Self.headerGuideURL(header)
            } else if line.hasPrefix("#EXTINF:") {
                let parsed = M3UAttributes.parse(Self.droppingDuration(line.dropFirst("#EXTINF:".count)))
                entry = (parsed.attributes, nonEmpty(parsed.rest))
            } else if line.hasPrefix("#EXTGRP:") {
                extGroup = nonEmpty(line.dropFirst("#EXTGRP:".count))
            } else if line.hasPrefix("#") {
                // #EXTVLCOPT, #KODIPROP and comments.
                continue
            } else {
                let attributes = entry?.attributes ?? [:]
                let name = entry?.name
                let group = nonEmpty(attributes["group-title"]) ?? extGroup
                entry = nil
                extGroup = nil
                guard let url = httpURL(line, relativeTo: baseURL) else {
                    skipped += 1
                    continue
                }
                let guideName = nonEmpty(attributes["tvg-name"])
                channels.append(M3UChannel(
                    id: channels.count,
                    name: name ?? guideName ?? "Channel \(channels.count + 1)",
                    url: url,
                    guideID: nonEmpty(attributes["tvg-id"]),
                    guideName: guideName,
                    logoURL: attributes["tvg-logo"].flatMap { httpURL($0, relativeTo: baseURL) },
                    group: group,
                    number: nonEmpty(attributes["tvg-chno"]) ?? nonEmpty(attributes["channel-number"])
                ))
            }
        }
        self.channels = channels
        self.guideURL = guideURL
        self.skipped = skipped
    }

    /// The channels by group, in the order each group first appears. Channels
    /// without a group come last, as Other channels, or as All channels when
    /// no channel has a group.
    public var groups: [M3UGroup] {
        var names: [String] = []
        var members: [String: [M3UChannel]] = [:]
        var ungrouped: [M3UChannel] = []
        for channel in channels {
            guard let group = channel.group else {
                ungrouped.append(channel)
                continue
            }
            if members[group] == nil {
                names.append(group)
            }
            members[group, default: []].append(channel)
        }
        var groups = names.map { M3UGroup(id: $0, name: $0, channels: members[$0] ?? []) }
        if !ungrouped.isEmpty {
            groups.append(M3UGroup(id: "", name: groups.isEmpty ? "All channels" : "Other channels", channels: ungrouped))
        }
        return groups
    }

    /// Skips `#EXTINF`'s duration, such as `-1`, up to the attributes or the comma.
    private static func droppingDuration(_ text: Substring) -> Substring {
        text.drop { $0 != "," && !$0.isWhitespace }
    }

    /// The first http(s) address in the header's guide attribute. Some
    /// playlists list several, separated by commas.
    private static func headerGuideURL(_ header: [String: String]) -> URL? {
        for key in ["url-tvg", "x-tvg-url", "tvg-url"] {
            guard let value = header[key] else { continue }
            for part in value.split(separator: ",") {
                if let url = httpURL(String(part)) {
                    return url
                }
            }
        }
        return nil
    }
}

/// Reads `key="value"` attributes, as on `#EXTM3U` and `#EXTINF` lines.
enum M3UAttributes {
    /// The attributes up to the first comma outside quotes, and the text
    /// after that comma (the channel's name), if there is one. Keys are
    /// lowercased. Values can be in double quotes, single quotes or bare, and
    /// quoted ones can hold commas. The first of a repeated key wins.
    static func parse(_ text: Substring) -> (attributes: [String: String], rest: Substring?) {
        var attributes: [String: String] = [:]
        var index = text.startIndex
        func advance() {
            index = text.index(after: index)
        }
        while index < text.endIndex {
            let character = text[index]
            if character == "," {
                return (attributes, text[text.index(after: index)...])
            }
            if character.isWhitespace {
                advance()
                continue
            }
            let keyStart = index
            while index < text.endIndex, text[index] != "=", text[index] != ",", !text[index].isWhitespace {
                advance()
            }
            let key = text[keyStart..<index].lowercased()
            guard index < text.endIndex, text[index] == "=" else {
                // A word with no value: skip it.
                continue
            }
            advance()
            let value: Substring
            if index < text.endIndex, text[index] == "\"" || text[index] == "'" {
                let quote = text[index]
                advance()
                let valueStart = index
                while index < text.endIndex, text[index] != quote {
                    advance()
                }
                value = text[valueStart..<index]
                if index < text.endIndex {
                    advance()
                }
            } else {
                let valueStart = index
                while index < text.endIndex, text[index] != ",", !text[index].isWhitespace {
                    advance()
                }
                value = text[valueStart..<index]
            }
            if !key.isEmpty, attributes[key] == nil {
                attributes[key] = String(value)
            }
        }
        return (attributes, nil)
    }
}

/// Text with the spaces around it trimmed, or nil when nothing is left.
func nonEmpty<Text: StringProtocol>(_ text: Text?) -> String? {
    guard let trimmed = text?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
        return nil
    }
    return trimmed
}

/// An http(s) URL, resolved against `base` when it's relative. Other schemes
/// (rtmp, udp, file) give nil: Apple's player can't play them.
func httpURL(_ text: String, relativeTo base: URL? = nil) -> URL? {
    let text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !text.isEmpty,
          let url = URL(string: text, relativeTo: base)?.absoluteURL,
          let scheme = url.scheme?.lowercased(),
          scheme == "http" || scheme == "https",
          let host = URLComponents(url: url, resolvingAgainstBaseURL: false)?.host,
          !host.isEmpty
    else { return nil }
    return url
}
