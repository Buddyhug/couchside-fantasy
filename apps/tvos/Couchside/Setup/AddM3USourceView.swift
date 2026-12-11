import CouchsideKit
import SwiftUI

/// Asks for an M3U playlist and its XMLTV guide, checks them with the server,
/// and saves them as a source. Channels DVR is the usual case.
struct AddM3USourceView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    @State private var playlist = ""
    @State private var guide = ""
    @State private var name = ""
    @State private var maxStreams: Int?
    @State private var isChecking = false
    @State private var problem: String?

    var body: some View {
        Form {
            Section {
                TextField("Playlist address (.m3u)", text: $playlist)
                    .textContentType(.URL)
                    .keyboardType(.URL)
                TextField("Guide address (XMLTV), if you have one", text: $guide)
                    .textContentType(.URL)
                    .keyboardType(.URL)
            } header: {
                Text("Addresses")
            } footer: {
                // Verbatim, so the address isn't read as Markdown.
                Text(verbatim: "For Channels DVR, the playlist address ends in :8089/devices/ANY/channels.m3u. Couchside finds the guide by itself on Channels DVR, and when the playlist names one. Paste with your iPhone's keyboard.")
            }

            Section {
                TextField("Name, such as Channels DVR", text: $name)
                Picker("Streams at a time", selection: $maxStreams) {
                    Text("Not sure").tag(Int?.none)
                    ForEach(1...8, id: \.self) { count in
                        Text(verbatim: String(count)).tag(Int?.some(count))
                    }
                }
            } footer: {
                Text("Leave the name empty to use the server's. For Channels DVR, streams at a time is how many tuners it has.")
            }

            Section {
                Button(isChecking ? "Checking…" : "Connect") {
                    Task { await connect() }
                }
                .disabled(isChecking || playlist.isEmpty)

                if let problem {
                    Text(problem)
                        .foregroundStyle(.red)
                }
            }
        }
        .navigationTitle("Add an M3U playlist")
    }

    private func connect() async {
        isChecking = true
        problem = nil
        defer { isChecking = false }
        do {
            try await model.addM3USource(name: name, playlist: playlist, guide: guide, maxStreams: maxStreams)
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
    }
}
