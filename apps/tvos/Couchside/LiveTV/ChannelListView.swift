import CouchsideKit
import SwiftUI

/// The channels in one category. Selecting one plays it full screen.
struct ChannelListView: View {
    let source: SourceConfig
    let category: XtreamCategory

    @Environment(AppModel.self) private var model
    @State private var streams: [XtreamLiveStream]?
    @State private var problem: String?
    @State private var playing: Playback?

    var body: some View {
        List {
            if let problem {
                Text(problem)
                    .foregroundStyle(.secondary)
                Button("Try again") {
                    Task { await load() }
                }
            } else if let streams {
                if streams.isEmpty {
                    Text("No channels in this category.")
                        .foregroundStyle(.secondary)
                }
                ForEach(streams) { stream in
                    Button {
                        play(stream)
                    } label: {
                        ChannelRow(stream: stream)
                    }
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(category.name)
        .task {
            if streams == nil {
                await load()
            }
        }
        .fullScreenCover(item: $playing) { playback in
            PlayerView(url: playback.url)
                .ignoresSafeArea()
        }
    }

    private func load() async {
        problem = nil
        do {
            streams = try await model.liveStreams(in: source, category: category)
        } catch {
            problem = error.localizedDescription
        }
    }

    private func play(_ stream: XtreamLiveStream) {
        guard let url = model.streamURL(for: stream, in: source) else {
            problem = "Couldn't make a stream address for this channel."
            return
        }
        playing = Playback(id: stream.id, url: url)
    }
}

/// A channel being played. Its URL carries the login: don't log it.
private struct Playback: Identifiable {
    let id: Int
    let url: URL
}

private struct ChannelRow: View {
    let stream: XtreamLiveStream

    var body: some View {
        HStack(spacing: 30) {
            AsyncImage(url: stream.iconURL) { image in
                image
                    .resizable()
                    .scaledToFit()
            } placeholder: {
                Image(systemName: "tv")
                    .foregroundStyle(.secondary)
            }
            .frame(width: 96, height: 64)

            if let number = stream.number {
                Text(verbatim: String(number))
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 60, alignment: .trailing)
            }
            Text(stream.name)
        }
    }
}
