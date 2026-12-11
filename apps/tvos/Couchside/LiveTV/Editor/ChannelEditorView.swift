import CouchsideKit
import SwiftUI

/// One channel's edits: its name, number, folder and guide, whether it's a
/// favorite or hidden, and undoing them.
struct ChannelEditorView: View {
    let source: SourceConfig
    let channelID: String

    @Environment(AppModel.self) private var model
    @State private var loaded: LoadedChannelList?
    @State private var problem: String?
    @State private var editProblem: String?

    var body: some View {
        Form {
            if let problem {
                Text(problem)
                    .foregroundStyle(.secondary)
                Button("Try again") {
                    Task { await load() }
                }
            } else if let loaded {
                let edited = EditedChannelList(loaded.list, edits: model.edits(for: source))
                if let channel = edited.channel(channelID) {
                    details(of: channel, in: edited)
                } else {
                    Text("The source no longer has this channel.")
                        .foregroundStyle(.secondary)
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle(title)
        .task {
            if loaded == nil {
                await load()
            }
        }
    }

    private var title: String {
        guard let loaded else { return "Channel" }
        return EditedChannelList(loaded.list, edits: model.edits(for: source)).channel(channelID)?.name ?? "Channel"
    }

    @ViewBuilder
    private func details(of channel: EditedChannel, in edited: EditedChannelList) -> some View {
        Section {
            NavigationLink {
                TextEntryView(
                    title: "Rename channel",
                    prompt: "Name",
                    footer: "The source calls it \(channel.sourceName). Leave this empty to use that.",
                    initial: channel.name
                ) { name in
                    try model.edit(source) { $0.rename(channel, to: name) }
                }
            } label: {
                LabeledContent("Name", value: channel.name)
            }
            NavigationLink {
                TextEntryView(
                    title: "Channel number",
                    prompt: "Number, such as 4 or 2.1",
                    footer: numberFooter(for: channel),
                    initial: channel.number ?? "",
                    numeric: true
                ) { number in
                    try model.edit(source) { try $0.renumber(channel, to: number) }
                }
            } label: {
                LabeledContent("Number", value: channel.number ?? "None")
            }
            NavigationLink {
                FolderPickerView(source: source, channel: channel, folders: edited.folders)
            } label: {
                LabeledContent("Folder", value: edited.folder(channel.folderID)?.name ?? "None")
            }
            NavigationLink {
                GuidePickerView(source: source, channelID: channel.id)
            } label: {
                LabeledContent("Guide", value: guideSummary(for: channel, in: edited))
            }
        }
        Section {
            if channel.isFavorite {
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
            if channel.isHidden {
                Button {
                    apply { $0.setChannel(channel.id, hidden: false) }
                } label: {
                    Label("Show this channel", systemImage: "eye")
                }
            } else {
                Button {
                    apply { $0.setChannel(channel.id, hidden: true) }
                } label: {
                    Label("Hide this channel", systemImage: "eye.slash")
                }
            }
            if let editProblem {
                Text(editProblem)
                    .foregroundStyle(.red)
            }
        }
        if channel.isEdited {
            Section {
                Button(role: .destructive) {
                    apply { $0.reset(channel) }
                } label: {
                    Label("Undo changes to this channel", systemImage: "arrow.uturn.backward")
                }
            } footer: {
                Text("Its name, number, folder and guide go back to the source's, and it shows again. It stays a favorite.")
            }
        }
    }

    private func numberFooter(for channel: EditedChannel) -> String {
        let rule = "Up to nine digits, with one dot at most, such as 4 or 2.1."
        guard let sourceNumber = channel.sourceNumber else {
            return rule + " Leave this empty for no number."
        }
        return rule + " The source numbers it \(sourceNumber). Leave this empty to use that."
    }

    private func guideSummary(for channel: EditedChannel, in edited: EditedChannelList) -> String {
        switch channel.guide {
        case nil:
            return "Automatic"
        case .noGuide?:
            return "None"
        case .channel(let id)?:
            if let other = edited.channel(id) {
                return "From " + other.name
            }
            return "Another channel's"
        case .guideChannel(let id)?:
            return id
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
}

/// Picks the folder a channel shows in. Picking its own folder undoes a move.
private struct FolderPickerView: View {
    let source: SourceConfig
    let channel: EditedChannel
    let folders: [EditedFolder]

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var problem: String?

    var body: some View {
        List {
            if let problem {
                Text(problem)
                    .foregroundStyle(.red)
            }
            ForEach(folders) { folder in
                ChoiceRow(
                    title: folder.name,
                    subtitle: subtitle(for: folder),
                    isChosen: folder.id == channel.folderID
                ) {
                    choose(folder)
                }
            }
        }
        .navigationTitle("Move to a folder")
    }

    private func subtitle(for folder: EditedFolder) -> String? {
        var parts: [String] = []
        if folder.id == channel.sourceFolderID {
            parts.append("Where the source puts it")
        }
        if folder.isHidden {
            parts.append("Hidden")
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    private func choose(_ folder: EditedFolder) {
        do {
            try model.edit(source) { $0.move(channel, to: folder.id) }
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
    }
}
