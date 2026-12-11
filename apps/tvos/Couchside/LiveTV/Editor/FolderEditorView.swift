import CouchsideKit
import SwiftUI

/// Edits one folder's channels, or the favorites: show or hide them, put
/// them in order, and select one to rename, renumber or move it, or to pick
/// its guide.
struct FolderEditorView: View {
    let source: SourceConfig
    let content: ChannelListContent

    @Environment(AppModel.self) private var model
    @State private var loaded: LoadedChannelList?
    @State private var problem: String?
    @State private var editProblem: String?
    @State private var move: MoveMode?
    @State private var destination: FolderEditorDestination?
    @FocusState private var focus: String?

    var body: some View {
        List {
            if let problem {
                Text(problem)
                    .foregroundStyle(.secondary)
                Button("Try again") {
                    Task { await load() }
                }
            } else if let loaded {
                let edited = EditedChannelList(loaded.list, edits: model.edits(for: source))
                let all = channels(in: edited)
                let rows = move.map { $0.arranged(all) } ?? all
                Section {
                    if isFolder {
                        Button {
                            apply { $0.showChannels(all.map(\.id)) }
                        } label: {
                            Label("Show every channel here", systemImage: "eye")
                        }
                        Button {
                            apply { $0.hideChannels(all.map(\.id)) }
                        } label: {
                            Label("Hide every channel here", systemImage: "eye.slash")
                        }
                        Button {
                            destination = .numbering
                        } label: {
                            Label("Number the channels in order", systemImage: "number")
                        }
                    }
                    if let editProblem {
                        Text(editProblem)
                            .foregroundStyle(.red)
                    }
                }
                // While a channel moves, focus stays among the channels.
                .disabled(move != nil)
                Section {
                    if rows.isEmpty {
                        Text(emptyMessage)
                            .foregroundStyle(.secondary)
                    }
                    ForEach(rows) { channel in
                        Button {
                            select(channel)
                        } label: {
                            ChannelEditorRow(
                                channel: channel,
                                note: note(for: channel, in: edited),
                                isMoving: move?.id == channel.id
                            )
                        }
                        .focused($focus, equals: channel.id)
                        .contextMenu {
                            if move == nil {
                                channelActions(channel, order: rows.map(\.id))
                            }
                        }
                        .onExitCommand(perform: move?.id == channel.id ? { move = nil } : nil)
                    }
                } footer: {
                    Text("Select a channel to rename, renumber or move it, or to pick its guide. Hold one down to hide or move it.")
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(title)
        .navigationDestination(item: $destination) { destination in
            switch destination {
            case .channel(let id):
                ChannelEditorView(source: source, channelID: id)
            case .numbering:
                TextEntryView(
                    title: "Number the channels",
                    prompt: "First number, such as 100",
                    footer: "Numbers the channels shown here in their order, counting up from this one. Hidden channels keep their numbers.",
                    initial: "",
                    numeric: true
                ) { text in
                    try numberChannels(from: text)
                }
            }
        }
        .onChange(of: focus) {
            followFocus()
        }
        .task {
            if loaded == nil {
                await load()
            }
        }
    }

    private var isFolder: Bool {
        if case .folder = content {
            return true
        }
        return false
    }

    private var title: String {
        switch content {
        case .favorites:
            return "Favorites"
        case .folder(_, let name):
            return name
        }
    }

    private var emptyMessage: String {
        switch content {
        case .favorites:
            return "No favorites yet. Hold a channel down to add it."
        case .folder:
            return "No channels here."
        }
    }

    /// Every channel in the folder, or every favorite, hidden ones too.
    private func channels(in edited: EditedChannelList) -> [EditedChannel] {
        switch content {
        case .favorites:
            return edited.favorites
        case .folder(let id, _):
            return edited.channels(in: id)
        }
    }

    /// For a favorite, the folder it's in. In a folder, where a channel moved
    /// in from.
    private func note(for channel: EditedChannel, in edited: EditedChannelList) -> String? {
        switch content {
        case .favorites:
            return edited.folder(channel.folderID)?.name
        case .folder:
            guard channel.folderID != channel.sourceFolderID else { return nil }
            if let from = edited.folder(channel.sourceFolderID) {
                return "Moved from " + from.name
            }
            return "Moved here"
        }
    }

    @ViewBuilder
    private func channelActions(_ channel: EditedChannel, order: [String]) -> some View {
        if channel.isHidden {
            Button {
                apply { $0.setChannel(channel.id, hidden: false) }
            } label: {
                Label("Show", systemImage: "eye")
            }
        } else {
            Button {
                apply { $0.setChannel(channel.id, hidden: true) }
            } label: {
                Label("Hide", systemImage: "eye.slash")
            }
        }
        if channel.isFavorite {
            Button {
                apply { $0.setFavorite(channel.id, false) }
            } label: {
                Label("Remove from Favorites", systemImage: "star.slash")
            }
        } else {
            Button {
                apply { $0.setFavorite(channel.id, true) }
            } label: {
                Label("Add to Favorites", systemImage: "star")
            }
        }
        Button {
            move = MoveMode(picking: channel.id, from: order)
            focus = channel.id
        } label: {
            Label("Move", systemImage: "arrow.up.arrow.down")
        }
        if channel.isEdited {
            Button(role: .destructive) {
                apply { $0.reset(channel) }
            } label: {
                Label("Undo changes", systemImage: "arrow.uturn.backward")
            }
        }
    }

    /// Opens a channel's edits, or in move mode puts the channel down.
    private func select(_ channel: EditedChannel) {
        if move != nil {
            finishMove()
        } else {
            destination = .channel(channel.id)
        }
    }

    /// In move mode, the picked-up channel takes the place of the row focus
    /// lands on, and keeps the focus. Focus going elsewhere, as it does
    /// while the menu that started the move closes, changes nothing.
    private func followFocus() {
        guard var current = move, let focused = focus else { return }
        if current.move(toPlaceOf: focused) {
            move = current
            focus = current.id
        }
    }

    private func finishMove() {
        guard let current = move else { return }
        move = nil
        guard current.hasMoved else { return }
        switch content {
        case .favorites:
            apply { $0.orderFavorites(current.order) }
        case .folder(let id, _):
            apply { $0.orderChannels(current.order, in: id) }
        }
    }

    /// Numbers the folder's shown channels in order, from the number typed.
    private func numberChannels(from text: String) throws {
        guard let loaded, case .folder(let id, _) = content else { return }
        guard let start = Int(text.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            throw ChannelEditError.invalidNumber
        }
        let shown = EditedChannelList(loaded.list, edits: model.edits(for: source)).shownChannels(in: id)
        try model.edit(source) { try $0.renumber(shown, from: start) }
    }

    private func load() async {
        problem = nil
        do {
            loaded = try await model.channelList(for: source)
        } catch {
            problem = error.localizedDescription
        }
    }

    private func apply(_ change: (inout ChannelEdits) throws -> Void) {
        do {
            try model.edit(source, change)
            editProblem = nil
        } catch {
            editProblem = error.localizedDescription
        }
    }
}

/// Where the folder editor goes next.
private nonisolated enum FolderEditorDestination: Hashable {
    case channel(String)
    case numbering
}
