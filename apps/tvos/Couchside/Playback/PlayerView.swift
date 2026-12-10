import AVFoundation
import AVKit
import SwiftUI

/// Apple's full-screen player for one live stream. Back on the remote closes it.
/// Streams play as HLS; a provider that only sends MPEG-TS needs the VLC
/// fallback, which isn't built yet.
struct PlayerView: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        let player = AVPlayer(url: url)
        controller.player = player
        player.play()
        return controller
    }

    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) {}

    static func dismantleUIViewController(_ controller: AVPlayerViewController, coordinator: ()) {
        controller.player?.pause()
        controller.player = nil
    }
}
