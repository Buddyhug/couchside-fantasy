import Foundation
import Testing
@testable import CouchsideKit

@Suite("M3U client")
struct M3UClientTests {
    static let playlistURL = "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=hls"
    static let guideURL = "http://dvr.example.com:8089/devices/ANY/guide/xmltv"
    static let window = DateInterval(start: Sunday.at(17), duration: 60 * 60)

    func address(guide: String? = nil) throws -> M3UAddress {
        try M3UAddress(playlist: "http://dvr.example.com:8089/devices/ANY/channels.m3u", guide: guide)
    }

    @Test("Gets the playlist from its address")
    func playlist() async throws {
        let http = try RoutedHTTP([Self.playlistURL: (Fixture.data("m3u/channels-dvr.m3u"), 200)])
        let playlist = try await M3UClient(address: address(), http: http).playlist()
        #expect(playlist.channels.count == 4)
        #expect(await http.requests.map(\.absoluteString) == [Self.playlistURL])
    }

    @Test("Reports the playlist server's HTTP errors")
    func playlistHTTPError() async throws {
        let http = RoutedHTTP([:])
        await #expect(throws: M3UError.playlistHTTPStatus(404)) {
            try await M3UClient(address: address(), http: http).playlist()
        }
    }

    @Test("A web page instead of a playlist is not a playlist; a playlist with nothing playable has no channels")
    func notPlayable() async throws {
        let page = RoutedHTTP([Self.playlistURL: (Data("<html>Sign in</html>".utf8), 200)])
        await #expect(throws: M3UError.notAPlaylist) {
            try await M3UClient(address: address(), http: page).playlist()
        }
        let radio = RoutedHTTP([Self.playlistURL: (Data("#EXTM3U\n#EXTINF:-1,Radio\nrtmp://a.example.com/live\n".utf8), 200)])
        await #expect(throws: M3UError.noChannels) {
            try await M3UClient(address: address(), http: radio).playlist()
        }
    }

    @Test("Gets the guide, keeping the window")
    func guide() async throws {
        let http = try RoutedHTTP([Self.guideURL: (Fixture.data("xmltv/channels-dvr.xml"), 200)])
        let guide = try await M3UClient(address: address(guide: Self.guideURL), http: http).guide(window: Self.window)
        #expect(guide.programs(forChannelID: "4.1") == [Sunday.pregame])
    }

    @Test("A source without a guide address says so; guide servers' HTTP errors are reported")
    func guideErrors() async throws {
        await #expect(throws: M3UError.noGuide) {
            try await M3UClient(address: address(), http: RoutedHTTP([:])).guide(window: Self.window)
        }
        await #expect(throws: M3UError.guideHTTPStatus(404)) {
            try await M3UClient(address: address(guide: Self.guideURL), http: RoutedHTTP([:])).guide(window: Self.window)
        }
    }

    @Test("A new source keeps the guide it was given, once it reads and lists the playlist's channels")
    func newSourceWithGuide() async throws {
        let http = try RoutedHTTP([
            Self.playlistURL: (Fixture.data("m3u/channels-dvr.m3u"), 200),
            "http://epg.example.com/guide.xml": (Fixture.data("xmltv/channels-dvr.xml"), 200),
        ])
        let given = try address(guide: "http://epg.example.com/guide.xml")
        let saved = try await M3UClient(address: given, http: http).checkNewSource(now: Sunday.at(17))
        #expect(saved == given)
    }

    @Test("A new source's guide has to list some of the playlist's channels")
    func newSourceWithWrongGuide() async throws {
        let otherGuide = "<tv><channel id=\"x\"><display-name>Someone Else's</display-name></channel></tv>"
        let http = try RoutedHTTP([
            Self.playlistURL: (Fixture.data("m3u/channels-dvr.m3u"), 200),
            "http://epg.example.com/guide.xml": (Data(otherGuide.utf8), 200),
        ])
        await #expect(throws: M3UError.guideMatchesNoChannels) {
            try await M3UClient(address: address(guide: "http://epg.example.com/guide.xml"), http: http).checkNewSource()
        }
    }

    @Test("With no guide given, a new source takes the one its playlist names")
    func newSourceFindsAdvertisedGuide() async throws {
        let http = try RoutedHTTP([
            Self.playlistURL: (Fixture.data("m3u/channels-dvr.m3u"), 200),
            Self.guideURL: (Fixture.data("xmltv/channels-dvr.xml"), 200),
        ])
        let saved = try await M3UClient(address: address(), http: http).checkNewSource(now: Sunday.at(17))
        #expect(saved.guide?.absoluteString == Self.guideURL)
    }

    @Test("When the playlist names no guide that works, Channels DVR's own is tried")
    func newSourceFindsChannelsDVRGuide() async throws {
        let playlist = "#EXTM3U url-tvg=\"http://gone.example.com/guide.xml\"\n#EXTINF:-1 tvg-id=\"4.1\",KBBB\nhttp://dvr.example.com:8089/devices/ANY/channels/4.1/hls/master.m3u8\n"
        let http = try RoutedHTTP([
            Self.playlistURL: (Data(playlist.utf8), 200),
            Self.guideURL: (Fixture.data("xmltv/channels-dvr.xml"), 200),
        ])
        let saved = try await M3UClient(address: address(), http: http).checkNewSource(now: Sunday.at(17))
        #expect(saved.guide?.absoluteString == Self.guideURL)
        #expect(await http.requests.map(\.absoluteString) == [Self.playlistURL, "http://gone.example.com/guide.xml", Self.guideURL])
    }

    @Test("A new source with no guide to be found is saved without one")
    func newSourceWithoutGuide() async throws {
        let http = try RoutedHTTP([Self.playlistURL: (Fixture.data("m3u/channels-dvr.m3u"), 200)])
        let saved = try await M3UClient(address: address(), http: http).checkNewSource()
        #expect(saved.guide == nil)
    }
}
