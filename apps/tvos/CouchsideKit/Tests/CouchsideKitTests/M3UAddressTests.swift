import Foundation
import Testing
@testable import CouchsideKit

@Suite("M3U addresses")
struct M3UAddressTests {
    @Test("Adds http:// when there's no scheme, and asks Channels DVR for HLS")
    func channelsDVRPlaylist() throws {
        let address = try M3UAddress(playlist: " dvr.example.com:8089/devices/ANY/channels.m3u ")
        #expect(address.playlist.absoluteString == "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=hls")
        #expect(address.guide == nil)
        #expect(address.host == "dvr.example.com")
    }

    @Test("Keeps a format Channels DVR was already asked for")
    func keepsFormat() throws {
        let address = try M3UAddress(playlist: "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=ts")
        #expect(address.playlist.absoluteString == "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=ts")
    }

    @Test("Leaves other playlists' addresses as they are")
    func otherPlaylists() throws {
        let text = "https://iptv.example.com/get.php?username=alice&password=not-a-real-password&type=m3u_plus"
        #expect(try M3UAddress(playlist: text).playlist.absoluteString == text)
    }

    @Test("An empty guide means none; a guide that isn't http(s) is turned down")
    func guides() throws {
        #expect(try M3UAddress(playlist: "a.example.com/list.m3u", guide: "  ").guide == nil)
        let address = try M3UAddress(playlist: "a.example.com/list.m3u", guide: "epg.example.com/guide.xml")
        #expect(address.guide?.absoluteString == "http://epg.example.com/guide.xml")
        #expect(address.guideHost == "epg.example.com")
        #expect(throws: M3UError.invalidGuideAddress) {
            try M3UAddress(playlist: "a.example.com/list.m3u", guide: "ftp://epg.example.com/guide.xml")
        }
    }

    @Test("Turns down a playlist address that isn't http(s)", arguments: ["", "   ", "rtmp://a.example.com/live", "http://"])
    func invalidPlaylist(_ text: String) {
        #expect(throws: M3UError.invalidPlaylistAddress) {
            try M3UAddress(playlist: text)
        }
    }

    @Test("Knows where Channels DVR keeps the guide for its playlist")
    func channelsDVRGuide() throws {
        let address = try M3UAddress(playlist: "http://dvr.example.com:8089/devices/ANY/channels.m3u")
        #expect(address.channelsDVRGuide?.absoluteString == "http://dvr.example.com:8089/devices/ANY/guide/xmltv")
        #expect(try M3UAddress(playlist: "http://a.example.com/list.m3u").channelsDVRGuide == nil)
    }

    @Test("Shows only hosts in descriptions and dumps, never the addresses")
    func redacted() throws {
        let address = try M3UAddress(
            playlist: "https://iptv.example.com/get.php?username=alice&password=not-a-real-password",
            guide: "https://iptv.example.com/xmltv.php?username=alice&password=not-a-real-password"
        )
        var dumped = ""
        dump(address, to: &dumped)
        for text in [String(describing: address), String(reflecting: address), "\(address)", dumped] {
            #expect(text.contains("iptv.example.com"))
            #expect(!text.contains("alice"))
            #expect(!text.contains("not-a-real-password"))
        }
    }

    @Test("Saves and reads back as JSON")
    func codable() throws {
        let address = try M3UAddress(playlist: "dvr.example.com:8089/devices/ANY/channels.m3u", guide: "dvr.example.com:8089/devices/ANY/guide/xmltv")
        let decoded = try JSONDecoder().decode(M3UAddress.self, from: JSONEncoder().encode(address))
        #expect(decoded == address)
    }
}
