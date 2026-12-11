import Foundation
import Testing
@testable import CouchsideKit

@Suite("Channel lists and their keys")
struct ChannelListTests {
    func channel(_ index: Int, _ address: String) throws -> M3UChannel {
        M3UChannel(id: index, name: "Channel \(index)", url: try #require(URL(string: address)))
    }

    @Test("An Xtream source's list: its categories as folders, and its streams keyed by stream id")
    func xtream() throws {
        let categories = try JSONDecoder()
            .decode([Lossy<XtreamCategory>].self, from: Fixture.data("xtream/live-categories.json"))
            .compactMap(\.value)
        let streams = try JSONDecoder()
            .decode([Lossy<XtreamLiveStream>].self, from: Fixture.data("xtream/live-streams.json"))
            .compactMap(\.value)
        let list = ChannelList(categories: categories, streams: streams)
        #expect(list.folders.map(\.id) == ["1", "2"])
        #expect(list.folders.map(\.name) == ["Sports", "News"])
        #expect(list.channels.map(\.id) == ["101", "102", "201"])
        #expect(list.channels.map(\.folderID) == ["1", "1", "2"])
        #expect(list.channels.map(\.number) == ["1", "2", nil])
        #expect(list.channels.map(\.name) == ["Example Sports 1", "Example Sports 2", "Example News"])
        #expect(EditedChannelList(list, edits: ChannelEdits()).channels(in: "1").map(\.id) == ["101", "102"])
    }

    @Test("A Channels DVR playlist's list: its groups as folders, and its channels keyed by stream")
    func m3u() throws {
        let base = try #require(URL(string: "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=hls"))
        let playlist = try M3UPlaylist(data: Fixture.data("m3u/channels-dvr.m3u"), baseURL: base)
        let list = ChannelList(playlist: playlist)
        #expect(list.folders == [
            SourceFolder(id: "Local", name: "Local"),
            SourceFolder(id: "TV Everywhere, Sports", name: "TV Everywhere, Sports"),
            SourceFolder(id: "", name: "Other channels"),
        ])
        // Pinned, because edits saved by these keys have to keep matching.
        #expect(list.channels.map(\.id) == ["u7f256846f281fd41", "u13dde892bba5e49b", "ua81c484e56abc61f", "uca54597e8a58a5e8"])
        #expect(list.channels.map(\.folderID) == ["Local", "Local", "TV Everywhere, Sports", ""])
        #expect(list.channels.map(\.number) == ["2.1", "4.1", "6070", "9.1"])
        #expect(list.channel("ua81c484e56abc61f")?.name == "Big Game Network HD")
    }

    @Test("Keys hash with 64-bit FNV-1a, which gives its published values")
    func hash() {
        #expect(ChannelKey.hex(ChannelKey.fnv1a("")) == "cbf29ce484222325")
        #expect(ChannelKey.hex(ChannelKey.fnv1a("a")) == "af63dc4c8601ec8c")
        #expect(ChannelKey.hex(ChannelKey.fnv1a("foobar")) == "85944171f73967e8")
    }

    @Test("A playlist channel's key stays put when channels are added before it, and when the server's address changes")
    func stableKeys() throws {
        let before = ChannelKey.m3u([
            try channel(0, "http://dvr.example.com:8089/devices/ANY/channels/2.1/stream.mpg"),
            try channel(1, "http://dvr.example.com:8089/devices/ANY/channels/4.1/stream.mpg"),
        ])
        let after = ChannelKey.m3u([
            try channel(0, "http://tv.example.com:9000/devices/ANY/channels/9.1/stream.mpg"),
            try channel(1, "http://tv.example.com:9000/devices/ANY/channels/2.1/stream.mpg"),
            try channel(2, "http://tv.example.com:9000/devices/ANY/channels/4.1/stream.mpg"),
        ])
        #expect(Array(after.dropFirst()) == before)
        #expect(Set(after).count == 3)
    }

    @Test("A key doesn't hold the stream's address, which can carry a login")
    func noLogin() throws {
        let keys = ChannelKey.m3u([try channel(0, "http://iptv.example.com/live/alice/not-a-real-password/101.ts")])
        let key = try #require(keys.first)
        #expect(key.count == 17)
        #expect(key.hasPrefix("u"))
        #expect(!key.contains("alice"))
        #expect(!key.contains("not-a-real-password"))
    }

    @Test("Channels on the same path are told apart by their query, then by their order")
    func sharedPaths() throws {
        let keys = ChannelKey.m3u([
            try channel(0, "http://iptv.example.com/play?stream=1"),
            try channel(1, "http://iptv.example.com/play?stream=2"),
            try channel(2, "http://iptv.example.com/same.ts"),
            try channel(3, "http://iptv.example.com/same.ts"),
        ])
        #expect(Set(keys).count == 4)
        #expect(keys[3] == keys[2] + "#2")
        #expect(!keys[2].contains("#"))
    }

    @Test("A token in the query that changes from load to load doesn't change a key")
    func rotatingTokens() throws {
        let monday = ChannelKey.m3u([try channel(0, "http://iptv.example.com/live/101.m3u8?token=abc")])
        let tuesday = ChannelKey.m3u([try channel(0, "http://iptv.example.com/live/101.m3u8?token=xyz")])
        #expect(monday == tuesday)
    }

    @Test("Where an id repeats, the first with it is kept")
    func repeatedIDs() {
        let list = ChannelList(
            folders: [SourceFolder(id: "a", name: "A"), SourceFolder(id: "a", name: "Again")],
            channels: [
                SourceChannel(id: "x", name: "First", folderID: "a"),
                SourceChannel(id: "x", name: "Second", folderID: "a"),
            ]
        )
        #expect(list.folders.map(\.name) == ["A"])
        #expect(list.channels.map(\.name) == ["First"])
        #expect(EditedChannelList(list, edits: ChannelEdits()).channels(in: "a").count == 1)
    }
}
