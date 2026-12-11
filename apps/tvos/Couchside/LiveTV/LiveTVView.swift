import CouchsideKit
import SwiftUI

/// Live TV: each source's folders, which are Xtream categories or M3U groups.
/// Selecting one opens its channels.
struct LiveTVView: View {
    @Environment(AppModel.self) private var model
    @State private var folders: [SourceConfig.ID: [ChannelFolder]] = [:]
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
                            if list.isEmpty {
                                Text("This source has no live TV channels.")
                                    .foregroundStyle(.secondary)
                            }
                            ForEach(list) { folder in
                                NavigationLink(folder.name) {
                                    ChannelListView(source: source, folder: folder)
                                }
                            }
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
