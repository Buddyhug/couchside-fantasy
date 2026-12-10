import AVFoundation
import SwiftUI

@main
struct CouchsideApp: App {
    @State private var model = AppModel()

    init() {
        // A video app's audio: plays through the TV and takes the audio route.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
        }
    }
}
