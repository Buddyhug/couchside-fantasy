import SwiftUI

/// The first screen. For now it only proves the app launches. Source setup and the
/// channel list replace it as the rebuild goes on.
struct RootView: View {
    var body: some View {
        VStack(spacing: 32) {
            Text("Couchside")
                .font(.system(size: 96, weight: .bold))
            Text("Live TV from your own sources, with your fantasy matchup on top.")
                .font(.title3)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Text("Version \(AppVersion.current)")
                .font(.caption)
                .foregroundStyle(.tertiary)
        }
        .padding(80)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
