import CouchsideKit
import SwiftUI

/// The channels in one folder, with what's on now and next. Selecting one
/// plays it full screen.
struct ChannelListView: View {
    let source: SourceConfig
    let folder: ChannelFolder

    @Environment(AppModel.self) private var model
    @State private var channels: [LiveChannel]?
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
            } else if let channels {
                if channels.isEmpty {
                    Text("No channels here.")
                        .foregroundStyle(.secondary)
                }
                ForEach(channels) { channel in
                    Button {
                        play(channel)
                    } label: {
                        ChannelRow(source: source, channel: channel)
                    }
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(folder.name)
        .task {
            if channels == nil {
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
            channels = try await model.channels(in: source, folder: folder)
        } catch {
            problem = error.localizedDescription
        }
    }

    private func play(_ channel: LiveChannel) {
        guard let url = model.streamURL(for: channel, in: source) else {
            problem = "Couldn't make a stream address for this channel."
            return
        }
        playing = Playback(id: channel.id, url: url)
    }
}

/// A channel being played. Its URL can carry a login: don't log it.
private struct Playback: Identifiable {
    let id: String
    let url: URL
}

/// A channel: its logo, number and name, and what's on now and next.
private struct ChannelRow: View {
    let source: SourceConfig
    let channel: LiveChannel

    @Environment(AppModel.self) private var model
    @State private var guide: ChannelGuide?

    var body: some View {
        HStack(spacing: 30) {
            AsyncImage(url: channel.iconURL) { image in
                image
                    .resizable()
                    .scaledToFit()
            } placeholder: {
                Image(systemName: "tv")
                    .foregroundStyle(.secondary)
            }
            .frame(width: 96, height: 64)

            if let number = channel.number {
                Text(verbatim: number)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 60, alignment: .trailing)
            }
            VStack(alignment: .leading, spacing: 6) {
                Text(channel.name)
                if let guide {
                    TimelineView(.everyMinute) { context in
                        GuideLines(nowNext: guide.nowNext(at: context.date), date: context.date)
                    }
                }
            }
        }
        .task(id: channel.id) {
            await followGuide()
        }
    }

    /// Loads the channel's guide, then loads it again each time it goes stale,
    /// for as long as the row is on screen. Guides are cached for every list,
    /// so a row that scrolls back into view doesn't ask the server again. A
    /// source without a guide throws, which ends the loop.
    private func followGuide() async {
        while let latest = try? await model.guide(for: channel, in: source) {
            guide = latest
            do {
                try await Task.sleep(for: .seconds(max(60, latest.refreshAt.timeIntervalSinceNow)))
            } catch {
                return
            }
        }
    }
}

/// What's on now, with how far along it is, and what's on next.
private struct GuideLines: View {
    let nowNext: NowNext
    let date: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let now = nowNext.now {
                HStack(spacing: 16) {
                    Text(now.title)
                        .lineLimit(1)
                    ProgressView(value: now.progress(at: date))
                        .tint(.couchsideAccent)
                        .frame(width: 140)
                }
            }
            if let next = nowNext.next {
                HStack(spacing: 12) {
                    Text("Next")
                        .fontWeight(.semibold)
                    Text(next.start, format: .dateTime.hour().minute())
                        .monospacedDigit()
                    Text(next.title)
                        .lineLimit(1)
                }
            }
        }
        .font(.caption)
        .foregroundStyle(.secondary)
    }
}
