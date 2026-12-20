import SwiftUI

struct ContentView: View {
    @State var client: BridgeClient

    var body: some View {
        Group {
            if client.isConfigured {
                TabView {
                    MatchupView(client: client)
                        .tabItem { Label("Matchup", systemImage: "football.fill") }
                    ChatView(client: client)
                        .tabItem { Label("Trash Talk", systemImage: "bubble.left.and.bubble.right.fill") }
                    RemoteView(client: client)
                        .tabItem { Label("TV Remote", systemImage: "appletvremote.gen4.fill") }
                }
                .tint(client.leagueTheme ? Color(red: 1.0, green: 0.79, blue: 0.24) : Color(red: 0.24, green: 0.94, blue: 0.63))
                .onAppear { client.connect() }
            } else {
                ConnectView(client: client)
            }
        }
        .preferredColorScheme(.dark)
    }
}

struct ConnectView: View {
    @Bindable var client: BridgeClient
    @State private var addressInput = ""
    @State private var tokenInput = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("Fantasy Bridge") {
                    TextField("https://bridge.your-tailnet.ts.net", text: $addressInput)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    SecureField("Paired device token", text: $tokenInput)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                Section {
                    Button("Connect to Couchside") {
                        client.saveCredentials(address: addressInput, token: tokenInput)
                    }
                    .disabled(addressInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                              tokenInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                Section {
                    Text("Your device token is stored securely in the iOS Keychain. Pair your TV first, or connect via Tailscale for lock-screen Live Activity updates away from home.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Couchside Companion")
            .onAppear {
                addressInput = client.bridgeAddress
            }
        }
    }
}

struct MatchupView: View {
    @Bindable var client: BridgeClient

    var body: some View {
        let accent = client.leagueTheme
            ? Color(red: 1.0, green: 0.79, blue: 0.24)
            : Color(red: 0.24, green: 0.94, blue: 0.63)

        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    if let banner = client.statusBanner {
                        Text(banner)
                            .font(.caption.bold())
                            .foregroundStyle(accent)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12)
                            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12))
                    }

                    if let m = client.matchup {
                        VStack(spacing: 12) {
                            HStack {
                                Text(client.leagueTheme ? "💩😂 \(m.leagueName)" : m.leagueName)
                                    .font(.caption.bold())
                                    .foregroundStyle(.secondary)
                                Spacer()
                                Text("Week \(m.week) · \(m.winChance)% WIN")
                                    .font(.caption.bold())
                                    .foregroundStyle(accent)
                            }
                            HStack {
                                VStack(alignment: .leading) {
                                    Text(m.me.teamName).font(.subheadline.bold())
                                    Text(String(format: "%.1f", m.me.points))
                                        .font(.system(size: 34, weight: .heavy, design: .rounded).monospacedDigit())
                                        .foregroundStyle(accent)
                                    Text(String(format: "Proj %.1f", m.me.projectedFinal))
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                VStack(alignment: .trailing) {
                                    Text(m.opp.teamName).font(.subheadline.bold())
                                    Text(String(format: "%.1f", m.opp.points))
                                        .font(.system(size: 34, weight: .heavy, design: .rounded).monospacedDigit())
                                        .foregroundStyle(.pink)
                                    Text(String(format: "Proj %.1f", m.opp.projectedFinal))
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                            }
                            HStack {
                                Text(String(format: "Need %.1f pts", m.need))
                                Spacer()
                                Text(String(format: "%.1f remaining", m.myRemaining))
                            }
                            .font(.caption.bold())
                            .foregroundStyle(.secondary)

                            HStack(spacing: 10) {
                                if client.liveActivityActive {
                                    Button(role: .destructive) {
                                        Task { await client.endLiveActivity() }
                                    } label: {
                                        Label("End Live Activity", systemImage: "stop.circle.fill")
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(.borderedProminent)
                                } else {
                                    Button {
                                        client.startLiveActivity()
                                    } label: {
                                        Label("Start Live Activity", systemImage: "bolt.fill")
                                            .frame(maxWidth: .infinity)
                                    }
                                    .buttonStyle(.borderedProminent)
                                }
                            }
                        }
                        .padding(16)
                        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18))

                        VStack(alignment: .leading, spacing: 10) {
                            Text("MY STARTERS")
                                .font(.caption.bold())
                                .foregroundStyle(.secondary)
                            ForEach(m.me.starters) { p in
                                HStack {
                                    Text(p.slot)
                                        .font(.caption2.bold())
                                        .frame(width: 34)
                                        .padding(.vertical, 4)
                                        .background(Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 6))
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(p.name).font(.subheadline.bold())
                                        Text("\(p.nflTeam) · \(p.state.uppercased())")
                                            .font(.caption2)
                                            .foregroundStyle(p.state == "redzone" ? .red : .secondary)
                                    }
                                    Spacer()
                                    Text(String(format: "%.1f", p.points))
                                        .font(.headline.monospacedDigit())
                                        .foregroundStyle(accent)
                                }
                            }
                        }
                        .padding(16)
                        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18))
                    } else {
                        ContentUnavailableView("Waiting for Matchup", systemImage: "antenna.radiowaves.left.and.right", description: Text("Connected to bridge — live matchup data will appear shortly."))
                    }
                }
                .padding()
            }
            .navigationTitle("Couchside")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Toggle("💩😂", isOn: $client.leagueTheme)
                        .labelsHidden()
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Sign Out", role: .destructive) { client.signOut() }
                }
            }
        }
    }
}

struct ChatView: View {
    let client: BridgeClient
    @State private var draft = ""
    private let taunts = ["BOOM! 💥", "Pain. 😭", "Bench points 😂", "Red zone! 🔴"]

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if !client.presence.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(client.presence) { p in
                                Text("👀 \(p.teamName)\(p.channelLabel.map { " · \($0)" } ?? "")")
                                    .font(.caption2.bold())
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .background(Color.green.opacity(0.16), in: Capsule())
                            }
                        }
                        .padding(.horizontal)
                        .padding(.vertical, 8)
                    }
                }
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 10) {
                        ForEach(client.messages) { msg in
                            VStack(alignment: .leading, spacing: 6) {
                                Text(msg.teamName.isEmpty ? msg.userName : msg.teamName)
                                    .font(.caption.bold())
                                    .foregroundStyle(.secondary)
                                Text(msg.text)
                                    .font(.body)
                                HStack(spacing: 6) {
                                    ForEach(["🔥", "😂", "💩", "😭"], id: \.self) { emoji in
                                        let count = msg.reactions[emoji] ?? 0
                                        Button {
                                            client.react(messageId: msg.id, emoji: emoji)
                                        } label: {
                                            Text(count > 0 ? "\(emoji) \(count)" : emoji)
                                                .font(.caption2)
                                                .padding(.horizontal, 8)
                                                .padding(.vertical, 3)
                                                .background(Color.white.opacity(0.08), in: Capsule())
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(12)
                            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
                        }
                    }
                    .padding()
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(taunts, id: \.self) { t in
                            Button(t) { client.sendChat(t, kind: "taunt") }
                                .buttonStyle(.bordered)
                                .font(.caption)
                        }
                    }
                    .padding(.horizontal)
                    .padding(.vertical, 6)
                }
                HStack(spacing: 8) {
                    TextField("Talk your trash (140 chars)…", text: $draft)
                        .textFieldStyle(.roundedBorder)
                    Button("Send") {
                        client.sendChat(draft)
                        draft = ""
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                .padding()
            }
            .navigationTitle("Trash Talk")
        }
    }
}

struct RemoteView: View {
    let client: BridgeClient

    var body: some View {
        NavigationStack {
            List {
                Section("Quick Controls") {
                    Button("🔴 Tune NFL RedZone") { client.sendRemote(action: "tune_redzone") }
                    Button("📺 Toggle Multiview") { client.sendRemote(action: "toggle_multiview") }
                    Button("📊 Toggle Fantasy Panel") { client.sendRemote(action: "toggle_panel") }
                    Button("💬 Toggle Trash Talk") { client.sendRemote(action: "toggle_chat") }
                    Button("🗺 Toggle Fantasy Guide") { client.sendRemote(action: "toggle_guide") }
                    Button("⬛ Toggle Side-by-Side") { client.sendRemote(action: "toggle_layout") }
                    Button("🏝 Expand / Collapse Island") { client.sendRemote(action: "toggle_island") }
                }
                Section("Spoiler Shield Sync") {
                    HStack {
                        Button("-5s") { client.sendRemote(action: "adjust_delay", delayDeltaSec: -5) }.buttonStyle(.bordered)
                        Spacer()
                        Button("Live (0s)") { client.sendRemote(action: "set_delay", delaySec: 0) }.buttonStyle(.bordered)
                        Spacer()
                        Button("+5s") { client.sendRemote(action: "adjust_delay", delayDeltaSec: 5) }.buttonStyle(.bordered)
                    }
                }
                if !client.games.isEmpty {
                    Section("Tune Game on Shield") {
                        ForEach(client.games) { g in
                            Button {
                                client.sendRemote(action: "tune_game", gameId: g.id)
                            } label: {
                                HStack {
                                    Text("\(g.away.abbr) \(g.awayScore) @ \(g.home.abbr) \(g.homeScore)")
                                        .font(.subheadline.bold())
                                    Spacer()
                                    Text(g.redZone ? "🔴 RZ" : g.status.uppercased())
                                        .font(.caption.bold())
                                        .foregroundStyle(g.redZone ? .red : .secondary)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("TV Remote")
        }
    }
}
