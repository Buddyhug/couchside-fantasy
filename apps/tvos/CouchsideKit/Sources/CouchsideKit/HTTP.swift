import Foundation

/// Fetches a URL. The app uses `URLSessionHTTP`; tests use a fake.
public protocol HTTPGetting: Sendable {
    /// Returns the response body and its HTTP status code.
    func get(_ url: URL) async throws -> (body: Data, status: Int)
}

#if canImport(Darwin)
/// `HTTPGetting` over `URLSession`.
public struct URLSessionHTTP: HTTPGetting {
    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public func get(_ url: URL) async throws -> (body: Data, status: Int) {
        var request = URLRequest(url: url)
        request.timeoutInterval = 30
        let (data, response) = try await session.data(for: request)
        return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
    }
}
#endif

/// Percent-encodes everything outside RFC 3986's unreserved characters, so a
/// password with &, +, / or = reaches the server intact. Works on raw UTF-8 so
/// the result is the same on every platform.
enum PercentEncoding {
    static func encode(_ text: String) -> String {
        let hex = Array("0123456789ABCDEF")
        var encoded = ""
        for byte in text.utf8 {
            switch byte {
            case UInt8(ascii: "A")...UInt8(ascii: "Z"),
                 UInt8(ascii: "a")...UInt8(ascii: "z"),
                 UInt8(ascii: "0")...UInt8(ascii: "9"),
                 UInt8(ascii: "-"), UInt8(ascii: "."), UInt8(ascii: "_"), UInt8(ascii: "~"):
                encoded.unicodeScalars.append(Unicode.Scalar(byte))
            default:
                encoded.append("%")
                encoded.append(hex[Int(byte >> 4)])
                encoded.append(hex[Int(byte & 0x0F)])
            }
        }
        return encoded
    }
}
