import Foundation
import Testing
@testable import CouchsideKit

@Suite("M3U playlists")
struct M3UPlaylistTests {
    let base = URL(string: "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=hls")!

    func playlist(_ text: String) throws -> M3UPlaylist {
        try M3UPlaylist(data: Data(text.utf8), baseURL: base)
    }

    @Test("Reads a Channels DVR playlist: names, streams, guide ids, logos, groups and numbers")
    func channelsDVR() throws {
        let playlist = try M3UPlaylist(data: Fixture.data("m3u/channels-dvr.m3u"), baseURL: base)
        #expect(playlist.channels.map(\.name) == ["WAAA Hometown 2", "KBBB Sports 4", "Big Game Network HD", "Weather Now"])
        #expect(playlist.channels.map(\.id) == [0, 1, 2, 3])
        #expect(playlist.guideURL == URL(string: "http://dvr.example.com:8089/devices/ANY/guide/xmltv"))

        let waaa = playlist.channels[0]
        #expect(waaa.url == URL(string: "http://dvr.example.com:8089/devices/ANY/channels/2.1/hls/master.m3u8"))
        #expect(waaa.guideID == "2.1")
        #expect(waaa.guideName == "WAAA")
        #expect(waaa.logoURL == URL(string: "http://dvr.example.com:8089/tmc/Images/waaa.png"))
        #expect(waaa.group == "Local")
        #expect(waaa.number == "2.1")

        #expect(playlist.channels[2].group == "TV Everywhere, Sports")
        #expect(playlist.channels[2].guideName == nil)
    }

    @Test("Resolves relative streams and logos against the playlist's address")
    func relativeAddresses() throws {
        let weather = try M3UPlaylist(data: Fixture.data("m3u/channels-dvr.m3u"), baseURL: base).channels[3]
        #expect(weather.url == URL(string: "http://dvr.example.com:8089/devices/ANY/channels/9.1/hls/master.m3u8"))
        #expect(weather.logoURL == URL(string: "http://dvr.example.com:8089/tmc/Images/weather.png"))
        #expect(weather.guideID == nil)
        #expect(weather.group == nil)
        #expect(weather.number == "9.1")
    }

    @Test("Leaves out streams Apple's player can't play, and counts them")
    func skipsOtherSchemes() throws {
        let playlist = try M3UPlaylist(data: Fixture.data("m3u/channels-dvr.m3u"), baseURL: base)
        #expect(!playlist.channels.contains { $0.name == "Old Radio Feed" })
        #expect(playlist.skipped == 1)
    }

    @Test("Groups channels in the order groups first appear, with the ungrouped last")
    func groups() throws {
        let groups = try M3UPlaylist(data: Fixture.data("m3u/channels-dvr.m3u"), baseURL: base).groups
        #expect(groups.map(\.name) == ["Local", "TV Everywhere, Sports", "Other channels"])
        #expect(groups.map(\.id) == ["Local", "TV Everywhere, Sports", ""])
        #expect(groups[0].channels.map(\.name) == ["WAAA Hometown 2", "KBBB Sports 4"])
        #expect(groups[2].channels.map(\.name) == ["Weather Now"])
    }

    @Test("A playlist with no groups has one: All channels")
    func allChannels() throws {
        let groups = try playlist("#EXTM3U\n#EXTINF:-1,One\nhttp://a.example.com/1.m3u8\n#EXTINF:-1,Two\nhttp://a.example.com/2.m3u8\n").groups
        #expect(groups.map(\.name) == ["All channels"])
        #expect(groups[0].channels.count == 2)
    }

    @Test("Reads quoted values with commas, single quotes, bare values, and names with commas")
    func attributes() throws {
        let channel = try playlist("""
        #EXTM3U
        #EXTINF:-1 tvg-id=abc.example tvg-name='Name, With Comma' group-title="News, Local" TVG-LOGO="http://a.example.com/logo.png",Hawks, Owls & More
        http://a.example.com/1.m3u8
        """).channels[0]
        #expect(channel.name == "Hawks, Owls & More")
        #expect(channel.guideID == "abc.example")
        #expect(channel.guideName == "Name, With Comma")
        #expect(channel.group == "News, Local")
        #expect(channel.logoURL == URL(string: "http://a.example.com/logo.png"))
    }

    @Test("The first of a repeated attribute wins")
    func repeatedAttribute() throws {
        let channel = try playlist("#EXTM3U\n#EXTINF:-1 tvg-id=\"first\" tvg-id=\"second\",A\nhttp://a.example.com/1.m3u8").channels[0]
        #expect(channel.guideID == "first")
    }

    @Test("Takes the group from #EXTGRP when there's no group-title, for that channel only")
    func extGroup() throws {
        let channels = try playlist("""
        #EXTM3U
        #EXTINF:-1,Movie One
        #EXTGRP:Movies
        #EXTVLCOPT:http-user-agent=Couchside
        http://a.example.com/1.m3u8
        #EXTINF:-1,Plain
        http://a.example.com/2.m3u8
        """).channels
        #expect(channels.map(\.group) == ["Movies", nil])
    }

    @Test("Names a channel by tvg-name, then by its place, when the entry has no name")
    func fallbackNames() throws {
        let channels = try playlist("""
        #EXTM3U
        #EXTINF:-1 tvg-name="From Tvg-Name",
        http://a.example.com/1.m3u8
        http://a.example.com/2.m3u8
        """).channels
        #expect(channels.map(\.name) == ["From Tvg-Name", "Channel 2"])
    }

    @Test("Takes the first http guide address when the header lists several")
    func severalGuides() throws {
        let playlist = try playlist("#EXTM3U x-tvg-url=\"ftp://old.example.com/a.xml,https://epg.example.com/b.xml\"\n#EXTINF:-1,A\nhttp://a.example.com/1.m3u8")
        #expect(playlist.guideURL == URL(string: "https://epg.example.com/b.xml"))
    }

    @Test("Reads Windows line endings and a byte-order mark")
    func crlfAndBOM() throws {
        let text = "\u{FEFF}#EXTM3U\r\n#EXTINF:-1 group-title=\"Local\",One\r\nhttp://a.example.com/1.m3u8\r\n"
        let channels = try playlist(text).channels
        #expect(channels.map(\.name) == ["One"])
        #expect(channels[0].url == URL(string: "http://a.example.com/1.m3u8"))
        #expect(channels[0].group == "Local")
    }

    @Test("Reads a playlist without the #EXTM3U header when it has entries")
    func noHeader() throws {
        let channels = try playlist("#EXTINF:-1,One\nhttp://a.example.com/1.m3u8\n").channels
        #expect(channels.map(\.name) == ["One"])
    }

    @Test("Reads Latin-1 text, as old playlists use")
    func latin1() throws {
        // Every character here is below 256, so each becomes its Latin-1 byte.
        // é is 0xE9, which isn't valid UTF-8 on its own.
        let text = "#EXTM3U\n#EXTINF:-1,Télé\nhttp://a.example.com/1.m3u8\n"
        let data = Data(text.unicodeScalars.map { UInt8($0.value) })
        let channels = try M3UPlaylist(data: data, baseURL: base).channels
        #expect(channels.map(\.name) == ["Télé"])
    }

    @Test("A header with no entries is a playlist with no channels")
    func empty() throws {
        let playlist = try playlist("#EXTM3U\n")
        #expect(playlist.channels.isEmpty)
        #expect(playlist.groups.isEmpty)
    }

    @Test("A web page, JSON or nothing at all isn't a playlist", arguments: [
        "<html><body>Sign in</body></html>",
        "{\"user_info\":{\"auth\":0}}",
        "",
    ])
    func notAPlaylist(_ text: String) {
        #expect(throws: M3UError.notAPlaylist) {
            try playlist(text)
        }
    }

    @Test("A channel's stream address never shows up in its description or dump")
    func redacted() throws {
        let channel = M3UChannel(id: 0, name: "Hidden", url: URL(string: "http://iptv.example.com/live/alice/not-a-real-password/1.m3u8")!)
        var dumped = ""
        dump(channel, to: &dumped)
        for text in [String(describing: channel), String(reflecting: channel), "\(channel)", dumped] {
            #expect(!text.contains("alice"))
            #expect(!text.contains("not-a-real-password"))
        }
    }
}
