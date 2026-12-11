import CouchsideKit
import SwiftUI

/// The channels in one folder, or the favorites, with what's on now and next.
/// Selecting one plays it full screen. Holding one down offers to favorite,
/// hide or edit it.
struct ChannelListView: View {
    let source: SourceConfig
    let content: ChannelListContent

    @Environment(AppModel.self) private var model
    @State private var loaded: LoadedChannelList?
    @State private var problem: String?
    @State private var editProblem: String?
    @State private var playing: Playback?
    @State private var editing: String?

    var body: some View {
        List {
            if let editProblem {
                Text(editProblem)
                    .foregroundStyle(.red)
            }
            if let problem {
                Text(problem)
                    .foregroundStyle(.secondary)
                Button("Try again") {
                    Task { await load() }
                }
            } else if let loaded {
                let channels = shownChannels(in: loaded)
                if channels.isEmpty {
                    Text(emptyMessage)
                        .foregroundStyle(.secondary)
                }
                ForEach(channels) { channel in
                    Button {
                        play(channel)
                    } label: {
                        ChannelRow(source: source, channel: channel)
                    }
                    .contextMenu {
                        channelActions(channel)
                    }
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(title)
        .navigationDestination(item: $editing) { channelID in
            ChannelEditorView(source: source, channelID: channelID)
        }
        .task {
            if loaded == nil {
                await load()
            }
        }
        .fullScreenCover(item: $playing) { playback in
            PlayerView(url: playback.url)
                .ignoresSafeArea()
        }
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
            return "No favorites to show. Hold a channel down to add it."
        case .folder:
            return "No channels here."
        }
    }

    @ViewBuilder
    private func channelActions(_ channel: LiveChannel) -> some View {
        if model.edits(for: source).favorites.contains(channel.id) {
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
            apply { $0.setChannel(channel.id, hidden: true) }
        } label: {
            Label("Hide this channel", systemImage: "eye.slash")
        }
        Button {
            editing = channel.id
        } label: {
            Label("Edit this channel", systemImage: "pencil")
        }
    }

    /// The channels to list, with the person's edits.
    private func shownChannels(in loaded: LoadedChannelList) -> [LiveChannel] {
        let edited = EditedChannelList(loaded.list, edits: model.edits(for: source))
        switch content {
        case .favorites:
            return loaded.live(edited.shownFavorites)
        case .folder(let id, _):
            return loaded.live(edited.shownChannels(in: id))
        }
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

    private func play(_ channel: LiveChannel) {
        guard let url = model.streamURL(for: channel, in: source) else {
            editProblem = "Couldn't make a stream address for this channel."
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
                Text(verbatim: channel.name)
                if let guide {
                    TimelineView(.everyMinute) { context in
                        GuideLines(nowNext: guide.nowNext(at: context.date), date: context.date)
                    }
                }
            }
        }
        // Starts again when the person picks another guide for the channel.
        .task(id: GuideRequest(channel: channel.id, choice: model.edits(for: source).guides[channel.id])) {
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

/// Which guide a row shows: its channel's, and the one picked for it. Plain
/// data, so it opts out of the app's main-actor default.
private nonisolated struct GuideRequest: Hashable, Sendable {
    let channel: String
    let choice: GuideChoice?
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
