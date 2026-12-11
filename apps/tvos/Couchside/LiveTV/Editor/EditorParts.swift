import CouchsideKit
import SwiftUI

/// One text field and a Save button, for renaming and renumbering. Typing
/// uses the tvOS keyboard, which also offers the iPhone's keyboard and
/// dictation.
struct TextEntryView: View {
    let title: String
    let prompt: String
    let footer: String
    let numeric: Bool
    let save: (String) throws -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var text: String
    @State private var problem: String?

    init(
        title: String,
        prompt: String,
        footer: String,
        initial: String,
        numeric: Bool = false,
        save: @escaping (String) throws -> Void
    ) {
        self.title = title
        self.prompt = prompt
        self.footer = footer
        self.numeric = numeric
        self.save = save
        _text = State(initialValue: initial)
    }

    var body: some View {
        Form {
            Section {
                TextField(prompt, text: $text)
                    .keyboardType(numeric ? .numbersAndPunctuation : .default)
                    .onSubmit {
                        submit()
                    }
            } footer: {
                // Verbatim: it can quote a name from the source.
                Text(verbatim: footer)
            }
            Section {
                Button("Save") {
                    submit()
                }
                if let problem {
                    Text(problem)
                        .foregroundStyle(.red)
                }
            }
        }
        .navigationTitle(title)
    }

    private func submit() {
        do {
            try save(text)
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
    }
}

/// One of a list of choices, with a check mark on the one in use.
struct ChoiceRow: View {
    let title: String
    let subtitle: String?
    let isChosen: Bool
    let action: () -> Void

    var body: some View {
        Button {
            action()
        } label: {
            HStack(spacing: 24) {
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: title)
                    if let subtitle {
                        Text(verbatim: subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if isChosen {
                    Image(systemName: "checkmark")
                }
            }
        }
    }
}

/// A folder in the editor: its name, whether it's hidden or renamed, and in
/// move mode how to put it down.
struct FolderEditorRow: View {
    let folder: EditedFolder
    let isMoving: Bool

    var body: some View {
        HStack(spacing: 24) {
            EditorRowIcon(systemName: folder.isHidden ? "eye.slash" : "folder", isMoving: isMoving)
            VStack(alignment: .leading, spacing: 6) {
                Text(verbatim: folder.name)
                    .foregroundStyle(folder.isHidden ? HierarchicalShapeStyle.secondary : HierarchicalShapeStyle.primary)
                if isMoving {
                    MovingHint()
                } else if folder.name != folder.sourceName {
                    Text(verbatim: "Renamed from " + folder.sourceName)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
            if folder.isHidden {
                Text("Hidden")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }
}

/// A channel in the editor: its number and name, what's changed about it,
/// and in move mode how to put it down.
struct ChannelEditorRow: View {
    let channel: EditedChannel
    /// A line about where it is, such as the folder it was moved from.
    let note: String?
    let isMoving: Bool

    var body: some View {
        HStack(spacing: 24) {
            EditorRowIcon(systemName: channel.isHidden ? "eye.slash" : "tv", isMoving: isMoving)
            Text(verbatim: channel.number ?? "")
                .monospacedDigit()
                .foregroundStyle(.secondary)
                .frame(minWidth: 80, alignment: .trailing)
            VStack(alignment: .leading, spacing: 6) {
                Text(verbatim: channel.name)
                    .foregroundStyle(channel.isHidden ? HierarchicalShapeStyle.secondary : HierarchicalShapeStyle.primary)
                if isMoving {
                    MovingHint()
                } else if let details {
                    Text(verbatim: details)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            Spacer()
            if channel.isFavorite {
                Image(systemName: "star.fill")
                    .foregroundStyle(.secondary)
            }
            if channel.isHidden {
                Text("Hidden")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
    }

    /// What's changed about it, in one line.
    private var details: String? {
        var parts: [String] = []
        if let note {
            parts.append(note)
        }
        if channel.name != channel.sourceName {
            parts.append("Renamed from " + channel.sourceName)
        }
        if channel.number != channel.sourceNumber {
            parts.append("Renumbered")
        }
        if channel.guide != nil {
            parts.append("Guide picked by hand")
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

/// A row's icon in the editor, or in move mode the arrows that show it's
/// picked up.
struct EditorRowIcon: View {
    let systemName: String
    let isMoving: Bool

    var body: some View {
        Group {
            if isMoving {
                Image(systemName: "arrow.up.and.down.circle.fill")
                    .foregroundStyle(Color.couchsideAccent)
            } else {
                Image(systemName: systemName)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(width: 50)
    }
}

/// How to move a row that's picked up, and put it down.
struct MovingHint: View {
    var body: some View {
        Text("Swipe up or down to move it, then click to put it down. Menu puts it back.")
            .font(.caption)
            .foregroundStyle(.secondary)
    }
}
