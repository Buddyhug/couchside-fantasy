import Foundation

/// One program in a channel's guide.
public struct GuideProgram: Sendable, Hashable {
    public let title: String
    /// What the program is about, when the guide says.
    public let summary: String?
    public let start: Date
    public let end: Date

    public init(title: String, summary: String? = nil, start: Date, end: Date) {
        self.title = title
        self.summary = summary
        self.start = start
        self.end = end
    }

    /// Whether the program is on at `date`.
    public func isOn(at date: Date) -> Bool {
        start <= date && date < end
    }

    /// How much of the program has gone by at `date`, from 0 to 1.
    public func progress(at date: Date) -> Double {
        let length = end.timeIntervalSince(start)
        guard length > 0 else { return 0 }
        return min(1, max(0, date.timeIntervalSince(start) / length))
    }
}

/// What's on a channel now, and what comes on after it.
public struct NowNext: Sendable, Hashable {
    /// The program on at the moment, if the guide knows one.
    public let now: GuideProgram?
    /// The first program that starts after the moment.
    public let next: GuideProgram?

    /// Picks now and next out of a channel's programs, which can be in any order.
    public init(programs: [GuideProgram], at date: Date) {
        let sorted = programs.sorted { $0.start < $1.start }
        // When programs overlap, the one that started last is on.
        now = sorted.last(where: { $0.isOn(at: date) })
        next = sorted.first(where: { $0.start > date })
    }

    /// True when the guide knows neither.
    public var isEmpty: Bool {
        now == nil && next == nil
    }
}
