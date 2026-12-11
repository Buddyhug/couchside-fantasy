import Foundation

/// Move mode for a list (HANDOFF 4.4): one item picked up, and the list's
/// order while it moves. The Siri Remote can't drag, so the item follows
/// focus, as apps do on the Apple TV's Home Screen: when focus lands on
/// another row, the picked-up item takes that row's place.
public struct MoveMode: Sendable, Hashable {
    /// The item picked up.
    public let id: String
    /// The order, with the item where it is now.
    public private(set) var order: [String]
    /// The order before the item was picked up.
    public let original: [String]

    public init(picking id: String, from order: [String]) {
        self.id = id
        self.order = order
        original = order
    }

    /// Whether the item is somewhere other than where it started.
    public var hasMoved: Bool {
        order != original
    }

    /// Moves the item to the place of `target`, the row focus landed on.
    /// Returns false, changing nothing, when `target` is the item itself or
    /// isn't in the list.
    @discardableResult
    public mutating func move(toPlaceOf target: String) -> Bool {
        guard target != id,
              let to = order.firstIndex(of: target),
              let from = order.firstIndex(of: id)
        else { return false }
        order = order.moving(id, by: to - from)
        return true
    }

    /// The items in the order shown while the item moves. Items the order
    /// doesn't have come last, as they were.
    public func arranged<Item: Identifiable>(_ items: [Item]) -> [Item] where Item.ID == String {
        var ranks: [String: Int] = [:]
        for (index, id) in order.enumerated() where ranks[id] == nil {
            ranks[id] = index
        }
        return items.enumerated()
            .sorted { a, b in
                let rankA = ranks[a.element.id] ?? Int.max
                let rankB = ranks[b.element.id] ?? Int.max
                return rankA != rankB ? rankA < rankB : a.offset < b.offset
            }
            .map { $0.element }
    }
}
