import Foundation
import Synchronization
import Testing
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

/// Sunday 2026-12-13, the day the guide fixtures are set on, and a few of its
/// programs. All times are UTC.
enum Sunday {
    static let midnight = Date(timeIntervalSince1970: 1_797_120_000)

    static func at(_ hour: Int, _ minute: Int = 0) -> Date {
        midnight.addingTimeInterval(TimeInterval(hour * 3600 + minute * 60))
    }

    static let pregame = GuideProgram(title: "Pregame Show", start: at(17), end: at(18))
    static let game = GuideProgram(title: "Football: Hawks at Owls", start: at(18), end: at(21, 15))
    static let highlights = GuideProgram(title: "Late Highlights", start: at(21, 15), end: at(22))
}

/// A clock that moves only when a test moves it.
final class TestClock: Sendable {
    private let current: Mutex<Date>

    init(_ start: Date) {
        current = Mutex(start)
    }

    var now: Date {
        current.withLock { $0 }
    }

    func set(_ date: Date) {
        current.withLock { $0 = date }
    }
}

/// Counts calls, such as fetches.
actor Counter {
    private(set) var count = 0

    func increment() {
        count += 1
    }
}

/// Holds whoever waits on it until the test opens it.
actor Gate {
    private var isOpen = false
    private var held: [CheckedContinuation<Void, Never>] = []
    /// How many have arrived, held or not.
    private(set) var arrivals = 0

    func wait() async {
        arrivals += 1
        guard !isOpen else { return }
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            held.append(continuation)
        }
    }

    func open() {
        isOpen = true
        for continuation in held {
            continuation.resume()
        }
        held.removeAll()
    }
}

/// Tracks how many things run at once, and the most there ever were.
actor Probe {
    private(set) var running = 0
    private(set) var peak = 0

    func enter() {
        running += 1
        peak = max(peak, running)
    }

    func leave() {
        running -= 1
    }
}

/// Waits until `condition` holds, checking every 10 ms for up to 5 seconds.
func waitUntil(_ condition: @Sendable () async -> Bool) async throws {
    for _ in 0..<500 {
        if await condition() {
            return
        }
        try await Task.sleep(for: .milliseconds(10))
    }
    Issue.record("Timed out waiting for a condition")
}

/// Answers each URL with its own body and status, 404 for any other, and
/// remembers the URLs asked for.
actor RoutedHTTP: HTTPGetting {
    private(set) var requests: [URL] = []
    private let routes: [String: (body: Data, status: Int)]

    init(_ routes: [String: (body: Data, status: Int)]) {
        self.routes = routes
    }

    func get(_ url: URL) async throws -> (body: Data, status: Int) {
        requests.append(url)
        return routes[url.absoluteString] ?? (Data("Not found".utf8), 404)
    }
}
