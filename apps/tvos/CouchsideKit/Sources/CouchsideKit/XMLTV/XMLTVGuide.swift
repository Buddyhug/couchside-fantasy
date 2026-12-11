import Foundation
#if canImport(FoundationXML)
import FoundationXML
#endif

/// A channel as an XMLTV guide lists it.
public struct XMLTVChannel: Sendable, Hashable, Identifiable {
    /// The id its programs refer to, such as `2.1` or `espn.us`.
    public let id: String
    /// Its `display-name`s, in the guide's order.
    public let names: [String]
    /// Its icon, when it's an http(s) URL.
    public let iconURL: URL?
}

/// An XMLTV guide, such as Channels DVR's `/devices/ANY/guide/xmltv`: the
/// channels it lists and their programs.
public struct XMLTVGuide: Sendable {
    /// The channels, in the guide's order.
    public let channels: [XMLTVChannel]
    private let programsByChannel: [String: [GuideProgram]]
    private let knownIDs: Set<String>
    private let idsByLowercasedID: [String: String]
    private let idsByNameKey: [String: String]

    /// Reads a guide, keeping only the programs that overlap `window` (all of
    /// them when it's nil), so a guide for weeks ahead doesn't fill memory.
    /// A guide cut off partway keeps what came before the break. Throws
    /// `notAGuide` unless the data has a `<tv>` element, and
    /// `compressedGuide` for gzip data.
    public init(data: Data, window: DateInterval? = nil) throws {
        if data.starts(with: [0x1F, 0x8B]) {
            throw M3UError.compressedGuide
        }
        let reader = XMLTVReader(window: window)
        let parser = XMLParser(data: data)
        parser.shouldResolveExternalEntities = false
        parser.delegate = reader
        _ = parser.parse()
        guard reader.sawTV else {
            throw M3UError.notAGuide
        }

        var programsByChannel: [String: [GuideProgram]] = [:]
        for (id, pending) in reader.programs {
            let programs = Self.finished(pending, window: window)
            if !programs.isEmpty {
                programsByChannel[id] = programs
            }
        }
        self.channels = reader.channels
        self.programsByChannel = programsByChannel

        let ids = reader.channels.map(\.id) + programsByChannel.keys.sorted()
        knownIDs = Set(ids)
        var idsByLowercasedID: [String: String] = [:]
        for id in ids where idsByLowercasedID[id.lowercased()] == nil {
            idsByLowercasedID[id.lowercased()] = id
        }
        self.idsByLowercasedID = idsByLowercasedID

        // A name's whole key first, for every channel, so "Big Game Network"
        // keeps its own name even when an earlier "Big Game Network HD" could
        // also answer to it without the HD.
        var idsByNameKey: [String: String] = [:]
        for pass in 0..<2 {
            for channel in reader.channels {
                for name in channel.names {
                    let keys = MatchKey.keys(name)
                    if pass < keys.count, idsByNameKey[keys[pass]] == nil {
                        idsByNameKey[keys[pass]] = channel.id
                    }
                }
            }
        }
        self.idsByNameKey = idsByNameKey
    }

    /// The guide's id for a playlist channel: its `tvg-id` as the guide has
    /// it, then in any case, then by name (`tvg-name`, then the name shown),
    /// ignoring case, spaces, punctuation and a trailing HD, SD, UHD or 4K.
    public func channelID(for channel: M3UChannel) -> String? {
        if let id = channel.guideID {
            if knownIDs.contains(id) {
                return id
            }
            if let found = idsByLowercasedID[id.lowercased()] {
                return found
            }
        }
        for name in [channel.guideName, channel.name].compactMap({ $0 }) {
            for key in MatchKey.keys(name) {
                if let found = idsByNameKey[key] {
                    return found
                }
            }
        }
        return nil
    }

    /// A playlist channel's programs, in start order. Empty when the guide
    /// doesn't list the channel.
    public func programs(for channel: M3UChannel) -> [GuideProgram] {
        channelID(for: channel).map(programs(forChannelID:)) ?? []
    }

    /// The programs for a guide channel id, in start order.
    public func programs(forChannelID id: String) -> [GuideProgram] {
        programsByChannel[id] ?? []
    }

    /// One channel's programs, sorted, with a missing stop time taken from the
    /// next program's start, and trimmed to the window.
    private static func finished(_ pending: [XMLTVReader.Program], window: DateInterval?) -> [GuideProgram] {
        let sorted = pending.sorted { $0.start < $1.start }
        var programs: [GuideProgram] = []
        for (index, program) in sorted.enumerated() {
            let following = index + 1 < sorted.count ? sorted[index + 1].start : nil
            guard let title = program.title,
                  let end = program.stop ?? following,
                  end > program.start
            else { continue }
            if let window, !(end > window.start && program.start < window.end) {
                continue
            }
            programs.append(GuideProgram(title: title, summary: program.summary, start: program.start, end: end))
        }
        return programs
    }
}

/// Names cut down for matching a playlist's channels to a guide's.
enum MatchKey {
    private static let qualityWords: Set<String> = ["hd", "fhd", "uhd", "sd", "4k"]

    /// The keys a name answers to: its letters and digits in lowercase, then
    /// the same without a last word such as HD. "ESPN HD" gives espnhd and
    /// espn; "WSD" gives only wsd.
    static func keys(_ name: String) -> [String] {
        let words = name.lowercased().split { !($0.isLetter || $0.isNumber) }.map(String.init)
        guard !words.isEmpty else { return [] }
        var keys = [words.joined()]
        if words.count > 1, let last = words.last, qualityWords.contains(last) {
            keys.append(words.dropLast().joined())
        }
        return keys
    }
}

/// XMLTV's times, such as `20261213180000 +0000`. Seconds and the zone are
/// optional; with no zone, the time is UTC.
enum XMLTVTime {
    static func date(_ text: String) -> Date? {
        let bytes = Array(text.utf8)
        var index = 0
        func isDigit(_ byte: UInt8) -> Bool {
            byte >= UInt8(ascii: "0") && byte <= UInt8(ascii: "9")
        }
        func number(_ count: Int) -> Int? {
            guard index + count <= bytes.count else { return nil }
            var value = 0
            for byte in bytes[index..<index + count] {
                guard isDigit(byte) else { return nil }
                value = value * 10 + Int(byte - UInt8(ascii: "0"))
            }
            index += count
            return value
        }
        guard let year = number(4), let month = number(2), let day = number(2),
              let hour = number(2), let minute = number(2),
              (1...12).contains(month), (1...31).contains(day), hour < 24, minute < 60
        else { return nil }
        var second = 0
        if index + 2 <= bytes.count, isDigit(bytes[index]), isDigit(bytes[index + 1]) {
            second = number(2) ?? 0
        }
        guard second <= 60 else { return nil }
        guard let offset = zoneOffset(String(decoding: bytes[index...], as: UTF8.self)) else {
            return nil
        }
        let days = daysFromCivil(year: year, month: month, day: day)
        let seconds = days * 86_400 + hour * 3_600 + minute * 60 + second - offset
        return Date(timeIntervalSince1970: TimeInterval(seconds))
    }

    /// Seconds east of UTC for `+0100`, `-05:00`, `+01`, `Z`, `UTC`, `GMT` or
    /// nothing. Other names go through `TimeZone(abbreviation:)`, and an
    /// unknown name counts as UTC. Nil when the text is malformed.
    static func zoneOffset(_ text: String) -> Int? {
        let zone = text.trimmingCharacters(in: .whitespaces)
        if zone.isEmpty || ["Z", "UTC", "GMT"].contains(zone.uppercased()) {
            return 0
        }
        let bytes = Array(zone.utf8)
        guard let sign = bytes.first, sign == UInt8(ascii: "+") || sign == UInt8(ascii: "-") else {
            guard zone.allSatisfy(\.isLetter) else { return nil }
            return TimeZone(abbreviation: zone.uppercased())?.secondsFromGMT() ?? 0
        }
        let digits = bytes.dropFirst().filter { $0 != UInt8(ascii: ":") }
        guard digits.count == 2 || digits.count == 4,
              digits.allSatisfy({ $0 >= UInt8(ascii: "0") && $0 <= UInt8(ascii: "9") })
        else { return nil }
        let values = digits.map { Int($0 - UInt8(ascii: "0")) }
        let hours = values[0] * 10 + values[1]
        let minutes = values.count == 4 ? values[2] * 10 + values[3] : 0
        guard hours <= 14, minutes < 60 else { return nil }
        let total = hours * 3_600 + minutes * 60
        return sign == UInt8(ascii: "-") ? -total : total
    }

    /// Days from 1970-01-01 to a date in the proleptic Gregorian calendar
    /// (Howard Hinnant's days_from_civil).
    static func daysFromCivil(year: Int, month: Int, day: Int) -> Int {
        let y = month <= 2 ? year - 1 : year
        let era = (y >= 0 ? y : y - 399) / 400
        let yearOfEra = y - era * 400
        let shiftedMonth = month > 2 ? month - 3 : month + 9
        let dayOfYear = (153 * shiftedMonth + 2) / 5 + day - 1
        let dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146_097 + dayOfEra - 719_468
    }
}

/// Collects channels and programs as `XMLParser` reads a guide.
private final class XMLTVReader: NSObject, XMLParserDelegate {
    struct Program {
        let start: Date
        let stop: Date?
        var title: String?
        var summary: String?
    }

    private let window: DateInterval?
    private(set) var sawTV = false
    private(set) var channels: [XMLTVChannel] = []
    private(set) var programs: [String: [Program]] = [:]

    private var channel: (id: String, names: [String], icon: URL?)?
    private var program: (channel: String, value: Program)?
    private var text: String?

    init(window: DateInterval?) {
        self.window = window
    }

    func parser(
        _ parser: XMLParser,
        didStartElement elementName: String,
        namespaceURI: String?,
        qualifiedName qName: String?,
        attributes attributeDict: [String: String] = [:]
    ) {
        switch elementName {
        case "tv":
            sawTV = true
        case "channel":
            if let id = nonEmpty(attributeDict["id"]) {
                channel = (id, [], nil)
            }
        case "display-name" where channel != nil:
            text = ""
        case "icon" where channel != nil && program == nil:
            if channel?.icon == nil {
                channel?.icon = attributeDict["src"].flatMap { httpURL($0) }
            }
        case "programme":
            guard let id = nonEmpty(attributeDict["channel"]),
                  let start = attributeDict["start"].flatMap(XMLTVTime.date)
            else { return }
            let stop = attributeDict["stop"].flatMap(XMLTVTime.date)
            program = (id, Program(start: start, stop: stop))
        case "title" where program != nil, "desc" where program != nil:
            text = ""
        default:
            break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        text?.append(string)
    }

    func parser(_ parser: XMLParser, foundCDATA CDATABlock: Data) {
        text?.append(String(decoding: CDATABlock, as: UTF8.self))
    }

    func parser(
        _ parser: XMLParser,
        didEndElement elementName: String,
        namespaceURI: String?,
        qualifiedName qName: String?
    ) {
        switch elementName {
        case "display-name":
            if let name = nonEmpty(text) {
                channel?.names.append(name)
            }
            text = nil
        case "channel":
            if let channel {
                channels.append(XMLTVChannel(id: channel.id, names: channel.names, iconURL: channel.icon))
            }
            channel = nil
        case "title":
            // The first title wins, when a guide gives one in several languages.
            if program?.value.title == nil {
                program?.value.title = nonEmpty(text)
            }
            text = nil
        case "desc":
            if program?.value.summary == nil {
                program?.value.summary = nonEmpty(text)
            }
            text = nil
        case "programme":
            if let program, overlapsWindow(program.value) {
                programs[program.channel, default: []].append(program.value)
            }
            program = nil
        default:
            break
        }
    }

    /// Whether a program might fall in the window. One without a stop time
    /// is kept until its end is known, if it starts before the window ends.
    private func overlapsWindow(_ program: Program) -> Bool {
        guard let window else { return true }
        guard program.start < window.end else { return false }
        guard let stop = program.stop else { return true }
        return stop > window.start
    }
}
