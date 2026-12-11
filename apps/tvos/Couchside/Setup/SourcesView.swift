import CouchsideKit
import SwiftUI

/// The saved sources, with a way to add another or remove one.
struct SourcesView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(model.sources) { source in
                        NavigationLink(value: source) {
                            SourceRow(source: source)
                        }
                    }
                }
                Section {
                    NavigationLink("Add an Xtream login") {
                        AddXtreamSourceView()
                    }
                    NavigationLink("Add an M3U playlist") {
                        AddM3USourceView()
                    }
                }
            }
            .navigationTitle("Sources")
            .navigationDestination(for: SourceConfig.self) { source in
                SourceDetailView(source: source)
            }
        }
    }
}

private struct SourceRow: View {
    let source: SourceConfig

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(source.label)
            Text(summary)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    private var summary: String {
        var parts: [String]
        switch source.kind {
        case .xtream:
            parts = ["IPTV (Xtream)"]
        case .m3u:
            parts = [source.m3u?.guide == nil ? "M3U playlist, no guide" : "M3U playlist with a guide"]
        case .app:
            parts = ["Streaming app"]
        }
        if let maxStreams = source.maxStreams {
            parts.append(maxStreams == 1 ? "1 stream at a time" : "\(maxStreams) streams at a time")
        }
        return parts.joined(separator: " · ")
    }
}

private struct SourceDetailView: View {
    let source: SourceConfig

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var confirmingRemoval = false
    @State private var problem: String?

    var body: some View {
        List {
            Section {
                if let m3u = source.m3u {
                    LabeledContent("Playlist server", value: m3u.host)
                    LabeledContent("Guide server", value: m3u.guideHost ?? "No guide")
                } else {
                    LabeledContent("Server", value: source.xtream?.host ?? source.label)
                }
                if let maxStreams = source.maxStreams {
                    LabeledContent("Streams at a time", value: String(maxStreams))
                }
            }
            Section {
                Button("Remove this source", role: .destructive) {
                    confirmingRemoval = true
                }
                if let problem {
                    Text(problem)
                        .foregroundStyle(.red)
                }
            }
        }
        .navigationTitle(source.label)
        .confirmationDialog("Remove this source?", isPresented: $confirmingRemoval, titleVisibility: .visible) {
            Button("Remove", role: .destructive) {
                remove()
            }
        } message: {
            Text(removalMessage)
        }
    }

    private var removalMessage: String {
        let what = source.kind == .xtream ? "login" : "playlist"
        return "Couchside forgets this \(what). You can add it again later."
    }

    private func remove() {
        do {
            try model.remove(source)
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
    }
}
