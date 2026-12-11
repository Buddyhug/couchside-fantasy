import CouchsideKit
import SwiftUI

/// Picks the guide to show for a channel when its source's match is wrong:
/// a channel in the source's XMLTV guide for an M3U source, another
/// channel's guide for an Xtream one, or none.
struct GuidePickerView: View {
    let source: SourceConfig
    let channelID: String

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var options: [GuideOption]?
    @State private var automatic: String?
    @State private var search = ""
    @State private var problem: String?

    /// The most choices listed at once, which keeps a long list quick.
    /// Searching finds the others.
    private let limit = 300

    var body: some View {
        let choice = model.edits(for: source).guides[channelID]
        List {
            Section {
                ChoiceRow(title: "Automatic", subtitle: automatic, isChosen: choice == nil) {
                    pick(nil)
                }
                ChoiceRow(title: "No guide", subtitle: "Show nothing for this channel.", isChosen: choice == .noGuide) {
                    pick(.noGuide)
                }
                if let problem {
                    Text(problem)
                        .foregroundStyle(.secondary)
                }
            }
            if let options {
                let matches = filtered(options)
                Section {
                    ForEach(Array(matches.prefix(limit))) { option in
                        ChoiceRow(title: option.title, subtitle: option.subtitle, isChosen: choice == option.choice) {
                            pick(option.choice)
                        }
                    }
                } header: {
                    Text(verbatim: optionsHeader)
                } footer: {
                    if matches.count > limit {
                        Text("Showing \(limit) of \(matches.count). Search to find the others.")
                    }
                }
            } else if problem == nil {
                ProgressView()
            }
        }
        .navigationTitle("Guide")
        .searchable(text: $search)
        .task {
            if options == nil {
                await load()
            }
        }
    }

    private var optionsHeader: String {
        source.kind == .m3u ? "Channels in the guide" : "Other channels' guides"
    }

    private func filtered(_ options: [GuideOption]) -> [GuideOption] {
        let text = search.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return options }
        return options.filter { option in
            option.title.localizedCaseInsensitiveContains(text)
                || (option.subtitle?.localizedCaseInsensitiveContains(text) ?? false)
        }
    }

    private func load() async {
        do {
            let loaded = try await model.channelList(for: source)
            switch source.kind {
            case .m3u:
                guard let guide = await model.fullGuide(for: source) else {
                    problem = source.m3u?.guide == nil
                        ? "This source has no guide to pick from."
                        : "The guide hasn't loaded. Try again in a few minutes."
                    options = []
                    return
                }
                if case .m3u(let m3uChannel)? = loaded.channels[channelID]?.origin,
                   let matched = guide.channelID(for: m3uChannel) {
                    let name = guide.channels.first { $0.id == matched }?.names.first ?? matched
                    automatic = "Matched to " + name
                } else {
                    automatic = "The guide has no match for this channel."
                }
                // A guide can list a channel twice; the list needs each once.
                var seen = Set<String>()
                options = guide.channels.compactMap { channel -> GuideOption? in
                    guard seen.insert(channel.id).inserted else { return nil }
                    return GuideOption(
                        id: channel.id,
                        title: channel.names.first ?? channel.id,
                        subtitle: channel.id,
                        choice: .guideChannel(id: channel.id)
                    )
                }
            case .xtream:
                automatic = "This channel's own guide."
                let edited = EditedChannelList(loaded.list, edits: model.edits(for: source))
                options = loaded.list.channels
                    .filter { $0.id != channelID }
                    .map { channel -> GuideOption in
                        GuideOption(
                            id: channel.id,
                            title: edited.channel(channel.id)?.name ?? channel.name,
                            subtitle: edited.folder(channel.folderID)?.name,
                            choice: .channel(id: channel.id)
                        )
                    }
            case .app:
                options = []
            }
        } catch {
            problem = error.localizedDescription
        }
    }

    private func pick(_ choice: GuideChoice?) {
        do {
            try model.edit(source) { $0.setGuide(choice, for: channelID) }
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
    }
}

/// A guide that can be picked for a channel.
private nonisolated struct GuideOption: Identifiable, Hashable {
    let id: String
    let title: String
    let subtitle: String?
    let choice: GuideChoice
}
