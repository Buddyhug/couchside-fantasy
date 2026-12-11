import Foundation
import Testing
@testable import CouchsideKit

/// Hands out results in order: a number to return, or nil to fail.
private actor Loads {
    private var results: [Int?]
    private(set) var count = 0

    init(_ results: [Int?]) {
        self.results = results
    }

    func next() throws -> Int {
        count += 1
        guard !results.isEmpty, let value = results.removeFirst() else {
            throw LoadFailed()
        }
        return value
    }
}

private struct LoadFailed: Error {}

@Suite("Shared values")
struct SharedValueTests {
    @Test("Loads once, keeps the value for maxAge, then loads again")
    func keepsForMaxAge() async {
        let clock = TestClock(Sunday.at(18))
        let loads = Loads([1, 2])
        let shared = SharedValue(maxAge: 600, now: { clock.now }) { try await loads.next() }

        #expect(await shared.value() == 1)
        clock.set(Sunday.at(18, 9))
        #expect(await shared.value() == 1)
        #expect(await loads.count == 1)

        clock.set(Sunday.at(18, 10))
        #expect(await shared.value() == 2)
        #expect(await loads.count == 2)
    }

    @Test("Callers who ask while it loads wait for that load instead of starting their own")
    func oneLoadAtATime() async throws {
        let gate = Gate()
        let loads = Counter()
        let shared = SharedValue(maxAge: 600) { () async throws -> Int in
            await loads.increment()
            await gate.wait()
            return 7
        }

        let results = await withTaskGroup(of: Int?.self) { group in
            for _ in 0..<5 {
                group.addTask { await shared.value() }
            }
            try? await waitUntil { await gate.arrivals == 1 }
            // Give the other callers time to reach the shared value too.
            try? await Task.sleep(for: .milliseconds(50))
            await gate.open()
            var results: [Int?] = []
            for await result in group {
                results.append(result)
            }
            return results
        }
        #expect(results == Array(repeating: 7, count: 5))
        #expect(await loads.count == 1)
    }

    @Test("A failed load keeps the last value, and is tried again only after retryAfter")
    func failures() async {
        let clock = TestClock(Sunday.at(18))
        let loads = Loads([nil, 1, nil, 2])
        let shared = SharedValue(maxAge: 600, retryAfter: 60, now: { clock.now }) { try await loads.next() }

        // Never loaded: nothing to give, and no new try for a minute.
        #expect(await shared.value() == nil)
        clock.set(Sunday.at(18, 0) + 59)
        #expect(await shared.value() == nil)
        #expect(await loads.count == 1)

        clock.set(Sunday.at(18, 1))
        #expect(await shared.value() == 1)

        // Old now, and the next load fails: the old value stays.
        clock.set(Sunday.at(18, 11))
        #expect(await shared.value() == 1)
        #expect(await loads.count == 3)

        clock.set(Sunday.at(18, 12))
        #expect(await shared.value() == 2)
    }
}
