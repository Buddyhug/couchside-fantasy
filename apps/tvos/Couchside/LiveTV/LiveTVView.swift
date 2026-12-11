import CouchsideKit
import SwiftUI

/// Live TV: each source's favorites and folders, which are Xtream categories
/// or M3U groups, as the person has edited them. Selecting one opens its
/// channels.
struct LiveTVView: View {
    @Environment(AppModel.self) private var model
    @State private var folders: [SourceConfig.ID: [SourceFolder]] = [:]
    @State private var problems: [SourceConfig.ID: String] = [:]

    var body: some View {
        NavigationStack {
            List {
                ForEach(model.sources) { source in
                    Section(source.label) {
                        if let problem = problems[source.id] {
                            Text(problem)
                                .foregroundStyle(.secondary)
                            Button("Try again") {
                                problems[source.id] = nil
                                Task { await loadFolders() }
                            }
                        } else if let list = folders[source.id] {
                            SourceFolders(source: source, folders: list)
                        } else {
                            ProgressView()
                        }
                    }
                }
            }
            .navigationTitle("Live TV")
            .task(id: model.sources.map(\.id)) {
                await loadFolders()
            }
        }
    }

    /// Loads folders for each source that has none yet.
    private func loadFolders() async {
        for source in model.sources where folders[source.id] == nil {
            do {
                folders[source.id] = try await model.folders(in: source)
                problems[source.id] = nil
            } catch {
                problems[source.id] = error.localizedDescription
            }
        }
    }
}

/// One source's favorites and the folders it shows, and the way into its
/// editor. Holding a folder down offers to hide it.
private struct SourceFolders: View {
    let source: SourceConfig
    let folders: [SourceFolder]

    @Environment(AppModel.self) private var model
    @State private var problem: String?

    var body: some View {
        let edited = EditedChannelList(ChannelList(folders: folders), edits: model.edits(for: source))
        let shown = edited.shownFolders
        if !edited.edits.favorites.isEmpty {
            NavigationLink {
                ChannelListView(source: source, content: .favorites)
            } label: {
                Label("Favorites", systemImage: "star.fill")
            }
        }
        if folders.isEmpty {
            Text("This source has no live TV channels.")
                .foregroundStyle(.secondary)
        } else if shown.isEmpty {
            Text("Every folder is hidden. Edit folders and channels to show some.")
                .foregroundStyle(.secondary)
        }
        ForEach(shown) { folder in
            NavigationLink(folder.name) {
                ChannelListView(source: source, content: .folder(id: folder.id, name: folder.name))
            }
            .contextMenu {
                Button {
                    hide(folder)
                } label: {
                    Label("Hide this folder", systemImage: "eye.slash")
                }
            }
        }
        if let problem {
            Text(problem)
                .foregroundStyle(.red)
        }
        if !folders.isEmpty {
            NavigationLink {
                SourceEditorView(source: source, folders: folders)
            } label: {
                Label("Edit folders and channels", systemImage: "slider.horizontal.3")
            }
        }
    }

    private func hide(_ folder: EditedFolder) {
        do {
            try model.edit(source) { $0.setFolder(folder.id, hidden: true) }
            problem = nil
        } catch {
            problem = error.localizedDescription
        }
    }
}
