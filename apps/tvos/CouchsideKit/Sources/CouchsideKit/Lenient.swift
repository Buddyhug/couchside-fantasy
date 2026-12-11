import Foundation

// Xtream panels disagree about JSON types: the same field is a number on one
// server and a string on another, and an empty string often stands in for null.
// These read a field whichever way it comes, and return nil when they can't.
extension KeyedDecodingContainer {
    /// A string, or a number written as a string. Trimmed; empty becomes nil.
    func lenientString(_ key: Key) -> String? {
        if let value = try? decodeIfPresent(String.self, forKey: key) {
            let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        if let value = try? decodeIfPresent(Int.self, forKey: key) {
            return String(value)
        }
        return nil
    }

    /// A whole number, given as a number or as a string of digits.
    func lenientInt(_ key: Key) -> Int? {
        if let value = try? decodeIfPresent(Int.self, forKey: key) {
            return value
        }
        if let value = try? decodeIfPresent(String.self, forKey: key) {
            return Int(value.trimmingCharacters(in: .whitespacesAndNewlines))
        }
        if let value = try? decodeIfPresent(Double.self, forKey: key) {
            return Int(exactly: value)
        }
        return nil
    }

    /// true/false, 1/0 or "1"/"0".
    func lenientBool(_ key: Key) -> Bool? {
        if let value = try? decodeIfPresent(Bool.self, forKey: key) {
            return value
        }
        if let value = lenientInt(key) {
            return value != 0
        }
        guard let text = lenientString(key)?.lowercased() else { return nil }
        switch text {
        case "true", "yes": return true
        case "false", "no": return false
        default: return nil
        }
    }

    /// A Unix timestamp, given as a number or a string. Zero means none.
    func lenientDate(_ key: Key) -> Date? {
        guard let seconds = lenientInt(key), seconds > 0 else { return nil }
        return Date(timeIntervalSince1970: TimeInterval(seconds))
    }
}

/// Decodes one array element, or nil if it can't, so one malformed entry
/// doesn't cost the whole list.
struct Lossy<Element: Decodable>: Decodable {
    let value: Element?

    init(from decoder: any Decoder) throws {
        value = try? Element(from: decoder)
    }
}
