import CouchsideKit
import SwiftUI

/// Edits a source's folders: show or hide them, rename them, put them in
/// order, and select one to edit its channels. Edits stay on this Apple TV,
/// and the source's own list never changes.
struct SourceEditorView: View {
    let source: SourceConfig
    let folders: [SourceFolder]

    @Environment(AppModel.self) private var model
    @State private var problem: String?
    @State private var move: MoveMode?
    @State private var destination: SourceEditorDestination?
    @State private var confirmingUndo = false
    @FocusState private var focus: String?

    var body: some View {
        let edited = EditedChannelList(ChannelList(folders: folders), edits: model.edits(for: source))
        let rows = move.map { $0.arranged(edited.folders) } ?? edited.folders
        List {
            Section {
                if !edited.edits.favorites.isEmpty {
                    NavigationLink {
                        FolderEditorView(source: source, content: .favorites)
                    } label: {
                        Label("Favorites", systemImage: "star.fill")
                    }
                }
                Button {
                    apply { $0.showAllFolders() }
                } label: {
                    Label("Show every folder", systemImage: "eye")
                }
                Button {
                    apply { $0.hideFolders(folders.map(\.id)) }
                } label: {
                    Label("Hide every folder", systemImage: "eye.slash")
                }
                Button(role: .destructive) {
                    confirmingUndo = true
                } label: {
                    Label("Undo every change to this source", systemImage: "arrow.uturn.backward")
                }
                if let problem {
                    Text(problem)
                        .foregroundStyle(.red)
                }
            } footer: {
                Text("Changes stay on this Apple TV. The source's own list doesn't change.")
            }
            // While a folder moves, focus stays among the folders.
            .disabled(move != nil)

            Section {
                ForEach(rows) { folder in
                    Button {
                        select(folder)
                    } label: {
                        FolderEditorRow(folder: folder, isMoving: move?.id == folder.id)
                    }
                    .focused($focus, equals: folder.id)
                    .contextMenu {
                        if move == nil {
                            folderActions(folder, order: rows.map(\.id))
                        }
                    }
                    .onExitCommand(perform: move?.id == folder.id ? { move = nil } : nil)
                }
            } header: {
                Text("Folders")
            } footer: {
                Text("Select a folder to edit its channels. Hold one down to hide, rename or move it.")
            }
        }
        .navigationTitle(source.label)
        .navigationDestination(item: $destination) { destination in
            switch destination {
            case .channels(let folder):
                FolderEditorView(source: source, content: .folder(id: folder.id, name: folder.name))
            case .rename(let folder):
                TextEntryView(
                    title: "Rename folder",
                    prompt: "Name",
                    footer: "The source calls it \(folder.sourceName). Leave this empty to use that.",
                    initial: folder.name
                ) { name in
                    try model.edit(source) { $0.rename(folder, to: name) }
                }
            }
        }
        .onChange(of: focus) {
            followFocus()
        }
        .confirmationDialog("Undo every change to this source?", isPresented: $confirmingUndo, titleVisibility: .visible) {
            Button("Undo every change", role: .destructive) {
                apply { $0 = ChannelEdits() }
            }
        } message: {
            Text("Hidden folders and channels show again, names and numbers go back to the source's, and favorites are cleared.")
        }
    }

    @ViewBuilder
    private func folderActions(_ folder: EditedFolder, order: [String]) -> some View {
        if folder.isHidden {
            Button {
                apply { $0.setFolder(folder.id, hidden: false) }
            } label: {
                Label("Show", systemImage: "eye")
            }
        } else {
            Button {
                apply { $0.setFolder(folder.id, hidden: true) }
            } label: {
                Label("Hide", systemImage: "eye.slash")
            }
        }
        Button {
            destination = .rename(folder)
        } label: {
            Label("Rename", systemImage: "pencil")
        }
        Button {
            move = MoveMode(picking: folder.id, from: order)
            focus = folder.id
        } label: {
            Label("Move", systemImage: "arrow.up.arrow.down")
        }
        if folder.isEdited || model.edits(for: source).channelOrders[folder.id] != nil {
            Button(role: .destructive) {
                apply { $0.reset(folder) }
            } label: {
                Label("Undo changes", systemImage: "arrow.uturn.backward")
            }
        }
    }

    /// Opens a folder's channels, or in move mode puts the folder down.
    private func select(_ folder: EditedFolder) {
        if move != nil {
            finishMove()
        } else {
            destination = .channels(folder)
        }
    }

    /// In move mode, the picked-up folder takes the place of the row focus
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
        if current.hasMoved {
            apply { $0.orderFolders(current.order) }
        }
    }

    private func apply(_ change: (inout ChannelEdits) throws -> Void) {
        do {
            try model.edit(source, change)
            problem = nil
        } catch {
            problem = error.localizedDescription
        }
    }
}

/// Where the source editor goes next.
private nonisolated enum SourceEditorDestination: Hashable {
    case channels(EditedFolder)
    case rename(EditedFolder)
}
