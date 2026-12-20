import SwiftUI

struct EspnLeaguesView: View {
    let client: BridgeClient
    @Environment(\.dismiss) private var dismiss

    @State private var leagues: [EspnFollowedLeague] = []
    @State private var maxLeagues = 8
    @State private var leagueInput = ""
    @State private var lookupResult: EspnTeamsResponse?
    @State private var cookieStatus: EspnCookiesStatus?
    @State private var espnS2Input = ""
    @State private var swidInput = ""
    @State private var showPrivateSection = false

    @State private var isLoading = false
    @State private var errorMessage: String?
    @State private var infoMessage: String?

    var body: some View {
        NavigationStack {
            Form {
                if let errorMessage {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
                if let infoMessage {
                    Section {
                        Text(infoMessage)
                            .font(.footnote)
                            .foregroundStyle(.green)
                    }
                }

                Section {
                    if leagues.isEmpty && !isLoading {
                        Text("No ESPN leagues followed yet.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(leagues) { league in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(league.name ?? league.leagueId)
                                    .font(.headline)
                                if let teamName = league.teamName {
                                    Text(teamName)
                                        .font(.subheadline)
                                        .foregroundStyle(.secondary)
                                }
                                if let problem = league.problem {
                                    Text("Issue: \(problem)")
                                        .font(.caption)
                                        .foregroundStyle(.orange)
                                }
                            }
                            .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                                Button(role: .destructive) {
                                    Task { await removeLeague(league.leagueId) }
                                } label: {
                                    Label("Remove", systemImage: "trash")
                                }
                            }
                        }
                    }
                } header: {
                    Text("Followed ESPN Leagues")
                } footer: {
                    Text("\(leagues.count) of \(maxLeagues) followed. Swipe left on a league to remove it.")
                }

                Section {
                    TextField("League ID or espn.com URL", text: $leagueInput)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    Button {
                        Task { await lookupTeams() }
                    } label: {
                        HStack {
                            Text("Look Up Teams")
                            if isLoading {
                                Spacer()
                                ProgressView()
                            }
                        }
                    }
                    .disabled(isLoading || leagueInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                } header: {
                    Text("Add ESPN League")
                } footer: {
                    Text("Paste your ESPN league ID or league URL from espn.com, then pick your team.")
                }

                if let lookup = lookupResult {
                    Section {
                        ForEach(lookup.teams) { team in
                            Button {
                                Task { await saveLeague(leagueId: lookup.leagueId, team: team.team) }
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(team.name)
                                            .font(.subheadline.bold())
                                            .foregroundStyle(.primary)
                                        if let owner = team.owner, !owner.isEmpty {
                                            Text(owner)
                                                .font(.caption)
                                                .foregroundStyle(.secondary)
                                        }
                                    }
                                    Spacer()
                                    if team.mine {
                                        Text("Yours")
                                            .font(.caption2.bold())
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 3)
                                            .background(Color.green.opacity(0.2), in: Capsule())
                                            .foregroundStyle(.green)
                                    }
                                }
                            }
                            .disabled(isLoading)
                        }
                    } header: {
                        Text("\(lookup.name ?? lookup.leagueId) (\(lookup.season)) — Pick Your Team")
                    }
                }

                Section {
                    DisclosureGroup("Private League Cookies", isExpanded: $showPrivateSection) {
                        HStack {
                            Text("Status")
                            Spacer()
                            Text(cookieStatusLabel)
                                .foregroundStyle(cookieStatus?.set == true ? .green : .secondary)
                        }
                        SecureField("espn_s2 cookie", text: $espnS2Input)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        SecureField("SWID ({...})", text: $swidInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button("Save Private Cookies") {
                            Task { await saveCookies() }
                        }
                        .disabled(
                            isLoading
                                || espnS2Input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                || swidInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        )
                        if cookieStatus?.source == "device" {
                            Button("Clear Device Cookies", role: .destructive) {
                                Task { await clearCookies() }
                            }
                            .disabled(isLoading)
                        }
                    }
                } footer: {
                    Text("Only needed for private ESPN leagues. Cookies are sealed on your bridge and never stored on this phone.")
                }
            }
            .navigationTitle("ESPN Leagues")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                }
            }
            .task {
                await loadAll()
            }
        }
    }

    private var cookieStatusLabel: String {
        guard let status = cookieStatus else { return "Checking…" }
        if !status.set { return "Not set" }
        return status.source == "device" ? "Saved for this phone" : "Bridge .env"
    }

    private func loadAll() async {
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            async let leaguesTask = client.fetchEspnLeagues()
            async let cookiesTask = client.fetchEspnCookiesStatus()
            let list = try await leaguesTask
            leagues = list.leagues
            maxLeagues = list.max
            cookieStatus = try? await cookiesTask
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func lookupTeams() async {
        isLoading = true
        errorMessage = nil
        infoMessage = nil
        defer { isLoading = false }
        do {
            lookupResult = try await client.lookupEspnTeams(leagueInput: leagueInput)
        } catch {
            lookupResult = nil
            errorMessage = error.localizedDescription
        }
    }

    private func saveLeague(leagueId: String, team: Int) async {
        isLoading = true
        errorMessage = nil
        infoMessage = nil
        defer { isLoading = false }
        do {
            let updated = try await client.saveEspnLeague(leagueInput: leagueId, team: team)
            leagues = updated.leagues
            maxLeagues = updated.max
            lookupResult = nil
            leagueInput = ""
            infoMessage = "ESPN league added."
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func removeLeague(_ leagueId: String) async {
        isLoading = true
        errorMessage = nil
        infoMessage = nil
        defer { isLoading = false }
        do {
            try await client.removeEspnLeague(leagueId: leagueId)
            leagues.removeAll { $0.leagueId == leagueId }
            infoMessage = "ESPN league removed."
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func saveCookies() async {
        isLoading = true
        errorMessage = nil
        infoMessage = nil
        defer { isLoading = false }
        do {
            let status = try await client.saveEspnCookies(espnS2: espnS2Input, swid: swidInput)
            cookieStatus = status
            espnS2Input = ""
            swidInput = ""
            infoMessage = "Private ESPN cookies saved on your bridge."
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func clearCookies() async {
        isLoading = true
        errorMessage = nil
        infoMessage = nil
        defer { isLoading = false }
        do {
            try await client.clearEspnCookies()
            cookieStatus = try? await client.fetchEspnCookiesStatus()
            infoMessage = "Device ESPN cookies cleared."
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
