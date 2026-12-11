import SwiftUI

/// Sets up a first source, then shows Live TV and Sources as tabs.
struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        if model.sources.isEmpty {
            NavigationStack {
                WelcomeView()
            }
        } else {
            TabView {
                LiveTVView()
                    .tabItem { Label("Live TV", systemImage: "tv") }
                SourcesView()
                    .tabItem { Label("Sources", systemImage: "antenna.radiowaves.left.and.right") }
            }
        }
    }
}

/// The first screen, before any source is set up. Couchside ships empty: the
/// person adds their own sources.
private struct WelcomeView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(spacing: 40) {
            Text("Couchside")
                .font(.system(size: 96, weight: .bold))
            Text("Live TV from your own sources, with your fantasy matchup on top.")
                .font(.title3)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            if let problem = model.storeProblem {
                Text(problem)
                    .foregroundStyle(.red)
            }
            NavigationLink("Add your IPTV login") {
                AddXtreamSourceView()
            }
            NavigationLink("Add an M3U playlist, such as Channels DVR") {
                AddM3USourceView()
            }
            Text("Version \(AppVersion.current)")
                .font(.caption)
                .foregroundStyle(.tertiary)
        }
        .padding(80)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
