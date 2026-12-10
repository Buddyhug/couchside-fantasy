import Foundation
import Testing
@testable import CouchsideKit

@Suite("Guide cache")
struct GuideCacheTests {
    @Test("A guide is remembered while it's fresh, and fetched again once it's due")
    func remembers() async throws {
        let clock = TestClock(Sunday.at(17, 30))
        let cache = GuideCache<Int>(now: { clock.now })
        let fetches = Counter()
        let programs = [Sunday.pregame, Sunday.game]
        let fetch: @Sendable () async throws -> [GuideProgram] = {
            await fetches.increment()
            return programs
        }

        let first = try await cache.guide(for: 1, fetch: fetch)
        #expect(first.programs == programs)
        #expect(first.refreshAt == Sunday.at(18))

        clock.set(Sunday.at(17, 59))
        _ = try await cache.guide(for: 1, fetch: fetch)
        #expect(await fetches.count == 1)

        clock.set(Sunday.at(18))
        _ = try await cache.guide(for: 1, fetch: fetch)
        #expect(await fetches.count == 2)
    }

    @Test("Each channel has its own guide")
    func perChannel() async throws {
        let cache = GuideCache<Int>(now: { Sunday.at(17, 30) })
        _ = try await cache.guide(for: 1) { return [Sunday.pregame] }
        let second = try await cache.guide(for: 2) { return [Sunday.highlights] }
        #expect(second.programs == [Sunday.highlights])
    }

    @Test("A failed refresh keeps the programs it had and tries again after 5 minutes")
    func failedRefresh() async throws {
        let clock = TestClock(Sunday.at(17, 30))
        let cache = GuideCache<Int>(now: { clock.now })
        let programs = [Sunday.pregame, Sunday.game]
        _ = try await cache.guide(for: 1) { return programs }

        clock.set(Sunday.at(18))
        let kept = try await cache.guide(for: 1) { throw XtreamError.httpStatus(502) }
        #expect(kept.programs == programs)
        #expect(kept.refreshAt == Sunday.at(18, 5))
    }

    @Test("A first fetch that fails gives an empty guide, tried again after 5 minutes")
    func failedFirstFetch() async throws {
        let cache = GuideCache<Int>(now: { Sunday.at(17) })
        let guide = try await cache.guide(for: 1) { throw XtreamError.unexpectedResponse }
        #expect(guide.programs.isEmpty)
        #expect(guide.refreshAt == Sunday.at(17, 5))
    }

    @Test("No more fetches run at once than allowed; the rest wait their turn")
    func concurrencyLimit() async throws {
        let cache = GuideCache<Int>(maxConcurrentRequests: 2)
        let gate = Gate()
        let probe = Probe()
        let programs = [Sunday.pregame]
        let fetch: @Sendable () async throws -> [GuideProgram] = {
            await probe.enter()
            await gate.wait()
            await probe.leave()
            return programs
        }

        try await withThrowingTaskGroup(of: ChannelGuide.self) { group in
            for key in 1...6 {
                group.addTask { try await cache.guide(for: key, fetch: fetch) }
            }
            // Two fetches start and hold their slots; the other four wait.
            try await waitUntil { await gate.arrivals == 2 }
            try await Task.sleep(for: .milliseconds(100))
            #expect(await gate.arrivals == 2)

            await gate.open()
            for try await guide in group {
                #expect(guide.programs == programs)
            }
        }
        #expect(await probe.peak == 2)
        #expect(await gate.arrivals == 6)
    }

    @Test("A caller cancelled while it waits for a slot gives up without fetching")
    func cancelledWhileWaiting() async throws {
        let cache = GuideCache<Int>(maxConcurrentRequests: 1)
        let gate = Gate()
        let programs = [Sunday.pregame]
        let first = Task {
            try await cache.guide(for: 1) {
                await gate.wait()
                return programs
            }
        }
        try await waitUntil { await gate.arrivals == 1 }

        let fetches = Counter()
        let second = Task {
            try await cache.guide(for: 2) {
                await fetches.increment()
                return programs
            }
        }
        try await Task.sleep(for: .milliseconds(50))
        second.cancel()
        await #expect(throws: CancellationError.self) {
            try await second.value
        }

        await gate.open()
        #expect(try await first.value.programs == programs)
        #expect(await fetches.count == 0)
    }

    @Test("A fetch cancelled part-way leaves nothing behind")
    func cancelledFetch() async throws {
        let cache = GuideCache<Int>()
        let started = Counter()
        let task = Task {
            try await cache.guide(for: 1) {
                await started.increment()
                try await Task.sleep(for: .seconds(60))
                return [Sunday.highlights]
            }
        }
        try await waitUntil { await started.count == 1 }
        task.cancel()
        await #expect(throws: CancellationError.self) {
            try await task.value
        }

        // Nothing was remembered, so the next caller fetches.
        let guide = try await cache.guide(for: 1) { return [Sunday.pregame] }
        #expect(guide.programs == [Sunday.pregame])
    }
}
