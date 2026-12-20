import SwiftUI

@main
struct CouchsideCompanionApp: App {
    @State private var client = BridgeClient()

    var body: some Scene {
        WindowGroup {
            ContentView(client: client)
        }
    }
}
