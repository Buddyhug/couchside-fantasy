import Foundation
@testable import CouchsideKit

/// Files in Tests/CouchsideKitTests/Fixtures. They're read straight from the
/// source tree, which is where `swift test` runs.
enum Fixture {
    static func data(_ path: String) throws -> Data {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .appendingPathComponent("Fixtures")
            .appendingPathComponent(path)
        return try Data(contentsOf: url)
    }
}

/// Answers every request with the same body and status, and remembers the URLs.
actor FakeHTTP: HTTPGetting {
    private(set) var requests: [URL] = []
    private let body: Data
    private let status: Int

    init(body: Data, status: Int = 200) {
        self.body = body
        self.status = status
    }

    func get(_ url: URL) async throws -> (body: Data, status: Int) {
        requests.append(url)
        return (body, status)
    }
}
