import Foundation

/// One value that many callers share, such as a source's whole guide. It's
/// loaded once and kept for `maxAge`, then loaded again by the first caller
/// to ask after that. Callers who ask while it loads wait for that load
/// instead of starting their own. When a load fails, the last good value
/// stays, and loading is tried again after `retryAfter`.
public actor SharedValue<Value: Sendable> {
    private let maxAge: TimeInterval
    private let retryAfter: TimeInterval
    private let now: @Sendable () -> Date
    private let load: @Sendable () async throws -> Value

    private var kept: Value?
    private var loadAgainAt: Date?
    private var loading: Task<Value?, Never>?

    /// - Parameters:
    ///   - maxAge: How long a loaded value is kept before it's loaded again.
    ///   - retryAfter: How long after a failed load to try again.
    ///   - now: The clock. Tests pass their own.
    ///   - load: Loads the value.
    public init(
        maxAge: TimeInterval,
        retryAfter: TimeInterval = 60,
        now: @escaping @Sendable () -> Date = { Date() },
        load: @escaping @Sendable () async throws -> Value
    ) {
        self.maxAge = maxAge
        self.retryAfter = retryAfter
        self.now = now
        self.load = load
    }

    /// The value, loaded first if it's missing or old. Nil only while it has
    /// never loaded. A caller's cancellation doesn't stop a load others may
    /// be waiting on.
    public func value() async -> Value? {
        if let loadAgainAt, now() < loadAgainAt {
            return kept
        }
        if let loading {
            return await loading.value ?? kept
        }
        let load = self.load
        let task = Task { try? await load() }
        loading = task
        let loaded = await task.value
        loading = nil
        if let loaded {
            kept = loaded
            loadAgainAt = now().addingTimeInterval(maxAge)
        } else {
            loadAgainAt = now().addingTimeInterval(retryAfter)
        }
        return kept
    }
}
