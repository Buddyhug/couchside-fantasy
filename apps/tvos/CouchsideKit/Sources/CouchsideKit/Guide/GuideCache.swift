import Foundation

/// A channel's programs, and when they're worth fetching again.
public struct ChannelGuide: Sendable, Hashable {
    public let programs: [GuideProgram]
    public let refreshAt: Date

    public init(programs: [GuideProgram], refreshAt: Date) {
        self.programs = programs
        self.refreshAt = refreshAt
    }

    /// A guide fetched at `fetchedAt`. It's due again once its last program
    /// starts, since nothing is known to come after that, but no sooner than
    /// `minAge` after the fetch and no later than `maxAge`. An empty guide waits
    /// the full `maxAge`: most channels without one never get one.
    init(programs: [GuideProgram], fetchedAt: Date, minAge: TimeInterval, maxAge: TimeInterval) {
        let latest = fetchedAt.addingTimeInterval(maxAge)
        var refreshAt = latest
        if let lastStart = programs.map(\.start).max() {
            refreshAt = min(latest, max(lastStart, fetchedAt.addingTimeInterval(minAge)))
        }
        self.init(programs: programs, refreshAt: refreshAt)
    }

    /// What's on now and next at `date`.
    public func nowNext(at date: Date) -> NowNext {
        NowNext(programs: programs, at: date)
    }
}

/// Remembers each channel's guide for a while, and lets only a few guide
/// requests run at once, so scrolling a long channel list doesn't flood the
/// server with them.
public actor GuideCache<Key: Hashable & Sendable> {
    private let maxConcurrentRequests: Int
    private let minAge: TimeInterval
    private let maxAge: TimeInterval
    private let now: @Sendable () -> Date

    private var guides: [Key: ChannelGuide] = [:]
    private var running = 0
    private var waiting: [(id: Int, continuation: CheckedContinuation<Void, any Error>)] = []
    private var nextWaiterID = 0

    /// - Parameters:
    ///   - maxConcurrentRequests: The most guide requests that run at once.
    ///     The rest wait their turn.
    ///   - minAge: The shortest time before a guide is fetched again. A failed
    ///     fetch is retried after this long.
    ///   - maxAge: The longest time a guide is kept before it's fetched again.
    ///   - now: The clock. Tests pass their own.
    public init(
        maxConcurrentRequests: Int = 4,
        minAge: TimeInterval = 5 * 60,
        maxAge: TimeInterval = 30 * 60,
        now: @escaping @Sendable () -> Date = { Date() }
    ) {
        self.maxConcurrentRequests = max(1, maxConcurrentRequests)
        self.minAge = minAge
        self.maxAge = max(minAge, maxAge)
        self.now = now
    }

    /// A channel's guide: the remembered one while it's fresh, otherwise what
    /// `fetch` returns. When `fetch` fails, the guide keeps the programs it had
    /// (none, the first time) and is tried again after `minAge`. Throws only
    /// `CancellationError`, when the caller is cancelled; nothing is
    /// remembered then.
    public func guide(
        for key: Key,
        fetch: @Sendable () async throws -> [GuideProgram]
    ) async throws -> ChannelGuide {
        if let fresh = freshGuide(for: key) {
            return fresh
        }
        try await takeSlot()
        defer { releaseSlot() }
        // Another caller may have fetched it while this one waited for a slot.
        if let fresh = freshGuide(for: key) {
            return fresh
        }

        let fetchedAt = now()
        let guide: ChannelGuide
        do {
            let programs = try await fetch()
            guide = ChannelGuide(programs: programs, fetchedAt: fetchedAt, minAge: minAge, maxAge: maxAge)
        } catch {
            if Task.isCancelled {
                throw CancellationError()
            }
            let kept = guides[key]?.programs ?? []
            guide = ChannelGuide(programs: kept, refreshAt: fetchedAt.addingTimeInterval(minAge))
        }
        guides[key] = guide
        return guide
    }

    private func freshGuide(for key: Key) -> ChannelGuide? {
        guard let guide = guides[key], now() < guide.refreshAt else { return nil }
        return guide
    }

    /// Waits for a free request slot. Throws `CancellationError` if the caller
    /// is cancelled before one frees up.
    private func takeSlot() async throws {
        try Task.checkCancellation()
        if running < maxConcurrentRequests {
            running += 1
            return
        }
        let id = nextWaiterID
        nextWaiterID += 1
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
                waiting.append((id: id, continuation: continuation))
            }
        } onCancel: {
            Task { await self.stopWaiting(id) }
        }
    }

    /// Hands the slot straight to the next caller in line, or frees it.
    private func releaseSlot() {
        if waiting.isEmpty {
            running -= 1
        } else {
            waiting.removeFirst().continuation.resume()
        }
    }

    private func stopWaiting(_ id: Int) {
        guard let index = waiting.firstIndex(where: { $0.id == id }) else { return }
        waiting.remove(at: index).continuation.resume(throwing: CancellationError())
    }
}
