import CouchsideKit
import SwiftUI

/// Asks for an Xtream login, checks it with the server, and saves it.
struct AddXtreamSourceView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss

    @State private var link = ""
    @State private var server = ""
    @State private var username = ""
    @State private var password = ""
    @State private var isChecking = false
    @State private var problem: String?

    var body: some View {
        Form {
            Section {
                TextField("Paste the M3U link from your provider", text: $link)
                    .textContentType(.URL)
                    .keyboardType(.URL)
                    .onChange(of: link) { _, newValue in
                        fill(from: newValue)
                    }
            } header: {
                Text("Quickest")
            } footer: {
                Text("Paste with your iPhone's keyboard. If the link has a username and password in it, the fields below fill themselves in.")
            }

            Section {
                TextField("Server, such as http://example.com:8080", text: $server)
                    .textContentType(.URL)
                    .keyboardType(.URL)
                TextField("Username", text: $username)
                    .textContentType(.username)
                SecureField("Password", text: $password)
                    .textContentType(.password)
            } header: {
                Text("Or type the login")
            } footer: {
                Text("Couchside keeps the login in this Apple TV's Keychain and sends it only to that server.")
            }

            Section {
                Button(isChecking ? "Checking…" : "Connect") {
                    Task { await connect() }
                }
                .disabled(isChecking || server.isEmpty || username.isEmpty || password.isEmpty)

                if let problem {
                    Text(problem)
                        .foregroundStyle(.red)
                }
            }
        }
        .navigationTitle("Add an Xtream login")
    }

    private func fill(from link: String) {
        guard let login = XtreamCredentials.fromLink(link) else { return }
        server = login.server.absoluteString
        username = login.username
        password = login.password
    }

    private func connect() async {
        isChecking = true
        problem = nil
        defer { isChecking = false }
        do {
            try await model.addXtreamSource(server: server, username: username, password: password)
            dismiss()
        } catch {
            problem = error.localizedDescription
        }
    }
}
