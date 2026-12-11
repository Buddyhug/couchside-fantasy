import Foundation

/// `get_short_epg`'s answer: `{"epg_listings": [...]}`.
struct XtreamShortEPG: Decodable {
    let listings: [XtreamEPGListing]

    private enum CodingKeys: String, CodingKey {
        case listings = "epg_listings"
    }

    init(from decoder: any Decoder) throws {
        if let container = try? decoder.container(keyedBy: CodingKeys.self) {
            // A channel without a guide comes back with an empty list, null,
            // false or no list at all.
            let list = try? container.decodeIfPresent([Lossy<XtreamEPGListing>].self, forKey: .listings)
            listings = list?.compactMap(\.value) ?? []
        } else {
            // Some panels send a bare list instead.
            listings = try [Lossy<XtreamEPGListing>](from: decoder).compactMap(\.value)
        }
    }

    /// The listings as programs, in start order. Listings without a title or
    /// usable times are dropped.
    var programs: [GuideProgram] {
        let texts = listings.flatMap { listing in [listing.title, listing.summary].compactMap { $0 } }
        let encoded = GuideText.isBase64(texts)
        func readable(_ raw: String?) -> String? {
            guard let raw else { return nil }
            let text = (encoded ? GuideText.base64Decoded(raw) : nil) ?? raw
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        return listings
            .compactMap { listing -> GuideProgram? in
                guard let title = readable(listing.title),
                      let start = listing.start,
                      let end = listing.end(from: start),
                      end > start
                else { return nil }
                return GuideProgram(title: title, summary: readable(listing.summary), start: start, end: end)
            }
            .sorted { $0.start < $1.start }
    }
}

/// One entry in `epg_listings`, as the server sends it.
struct XtreamEPGListing: Decodable {
    /// `title` and `description`, which may be base64 (see `GuideText`).
    let title: String?
    let summary: String?
    /// `start_timestamp` and `stop_timestamp`, as Unix times.
    let start: Date?
    let stop: Date?
    /// `start` and `end`: wall-clock times in the server's time zone, such as
    /// "2026-12-13 13:00:00".
    let startText: String?
    let endText: String?

    private enum CodingKeys: String, CodingKey {
        case title
        case summary = "description"
        case start = "start_timestamp"
        case stop = "stop_timestamp"
        case startText = "start"
        case endText = "end"
    }

    init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        title = container.lenientString(.title)
        summary = container.lenientString(.summary)
        start = container.lenientDate(.start)
        stop = container.lenientDate(.stop)
        startText = container.lenientString(.startText)
        endText = container.lenientString(.endText)
    }

    /// When the program ends: `stop_timestamp`, or, from a panel that leaves
    /// that out, `start` plus the gap between the `start` and `end` texts.
    func end(from start: Date) -> Date? {
        if let stop {
            return stop
        }
        guard let startText, let endText,
              let from = Self.wallClock(startText),
              let to = Self.wallClock(endText)
        else { return nil }
        return start.addingTimeInterval(to.timeIntervalSince(from))
    }

    /// Reads "2026-12-13 16:15:00" as if it were UTC. Only the gap between two
    /// of these is used, so the server's real time zone doesn't matter.
    static func wallClock(_ text: String) -> Date? {
        let numbers = text
            .split(whereSeparator: { !("0"..."9").contains($0) })
            .compactMap { Int($0) }
        guard numbers.count >= 5 else { return nil }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        let components = DateComponents(
            year: numbers[0], month: numbers[1], day: numbers[2],
            hour: numbers[3], minute: numbers[4], second: numbers.count > 5 ? numbers[5] : 0
        )
        return calendar.date(from: components)
    }
}

/// Xtream panels send guide titles and descriptions either as base64 or as
/// plain text, and don't say which.
enum GuideText {
    /// Whether to read a whole answer's texts as base64: only if every one of
    /// them decodes. Panels encode all of an answer or none of it, so a single
    /// plain title (one with a space, say) means none are encoded, even though
    /// a plain word such as "Kids" happens to be valid base64 too.
    static func isBase64(_ texts: [String]) -> Bool {
        !texts.isEmpty && texts.allSatisfy { base64Decoded($0) != nil }
    }

    /// `text` decoded from base64, or nil unless it's well-formed base64 of
    /// readable UTF-8 text.
    static func base64Decoded(_ text: String) -> String? {
        let bytes = Array(text.utf8)
        guard !bytes.isEmpty, bytes.count % 4 == 0 else { return nil }
        let padding = bytes.reversed().prefix(while: { $0 == UInt8(ascii: "=") }).count
        guard padding <= 2, bytes.dropLast(padding).allSatisfy(isBase64Letter) else { return nil }
        guard let data = Data(base64Encoded: text),
              let decoded = String(validating: data, as: UTF8.self),
              !decoded.unicodeScalars.contains(where: isUnreadable)
        else { return nil }
        return decoded
    }

    private static func isBase64Letter(_ byte: UInt8) -> Bool {
        switch byte {
        case UInt8(ascii: "A")...UInt8(ascii: "Z"),
             UInt8(ascii: "a")...UInt8(ascii: "z"),
             UInt8(ascii: "0")...UInt8(ascii: "9"),
             UInt8(ascii: "+"), UInt8(ascii: "/"):
            return true
        default:
            return false
        }
    }

    /// Control characters, apart from tabs and line breaks. Real titles and
    /// descriptions don't have them; plain words misread as base64 often do.
    private static func isUnreadable(_ scalar: Unicode.Scalar) -> Bool {
        let allowed: Set<Unicode.Scalar> = ["\t", "\n", "\r"]
        return scalar.properties.generalCategory == .control && !allowed.contains(scalar)
    }
}
