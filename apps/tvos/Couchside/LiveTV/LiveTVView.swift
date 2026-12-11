import CouchsideKit
import SwiftUI

/// Live TV: each source's categories. Selecting one opens its channels.
struct LiveTVView: View {
    @Environment(AppModel.self) private var model
    @State private var categories: [SourceConfig.ID: [XtreamCategory]] = [:]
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
                                Task { await loadCategories() }
                            }
                        } else if let list = categories[source.id] {
                            if list.isEmpty {
                                Text("This source has no live TV categories.")
                                    .foregroundStyle(.secondary)
                            }
                            ForEach(list) { category in
                                NavigationLink(category.name) {
                                    ChannelListView(source: source, category: category)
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
                await loadCategories()
            }
        }
    }

    /// Loads categories for each source that has none yet.
    private func loadCategories() async {
        for source in model.sources where categories[source.id] == nil {
            do {
                categories[source.id] = try await model.liveCategories(in: source)
                problems[source.id] = nil
            } catch {
                problems[source.id] = error.localizedDescription
            }
        }
    }
}
