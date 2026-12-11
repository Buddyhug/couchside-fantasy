import Foundation
import Testing
@testable import CouchsideKit

@Suite("Xtream responses")
struct XtreamDecodingTests {
    @Test("An active account, with its numbers sent as strings")
    func activeAccount() throws {
        let account = try JSONDecoder().decode(XtreamAccount.self, from: Fixture.data("xtream/account-active.json"))
        #expect(account.isAuthorized)
        #expect(account.status == "Active")
        #expect(account.maxConnections == 2)
        #expect(account.activeConnections == 0)
        #expect(account.isTrial == false)
        #expect(account.expiresAt == Date(timeIntervalSince1970: 1_798_761_600))
        #expect(account.allowedOutputFormats == ["m3u8", "ts"])
        #expect(account.supportsHLS)
        #expect(account.serverTimeZone == "America/New_York")
    }

    @Test("A turned-down login decodes as not authorized, with nothing else")
    func rejectedAccount() throws {
        let account = try JSONDecoder().decode(XtreamAccount.self, from: Fixture.data("xtream/account-rejected.json"))
        #expect(account.isAuthorized == false)
        #expect(account.status == nil)
        #expect(account.maxConnections == nil)
        #expect(account.expiresAt == nil)
        #expect(account.supportsHLS)
    }

    @Test("A server that only offers MPEG-TS doesn't support HLS")
    func tsOnly() throws {
        let json = Data(#"{"user_info": {"auth": "1", "status": "Active", "allowed_output_formats": ["ts"]}}"#.utf8)
        let account = try JSONDecoder().decode(XtreamAccount.self, from: json)
        #expect(account.isAuthorized)
        #expect(account.supportsHLS == false)
    }

    @Test("Category ids come as text or numbers; one without an id is skipped")
    func categories() throws {
        let categories = try JSONDecoder()
            .decode([Lossy<XtreamCategory>].self, from: Fixture.data("xtream/live-categories.json"))
            .compactMap(\.value)
        #expect(categories == [XtreamCategory(id: "1", name: "Sports"), XtreamCategory(id: "2", name: "News")])
    }

    @Test("Live streams with mixed types; an entry without a stream_id is skipped")
    func liveStreams() throws {
        let streams = try JSONDecoder()
            .decode([Lossy<XtreamLiveStream>].self, from: Fixture.data("xtream/live-streams.json"))
            .compactMap(\.value)
        try #require(streams.count == 3)
        #expect(streams.map(\.id) == [101, 102, 201])

        let first = streams[0]
        #expect(first.name == "Example Sports 1")
        #expect(first.number == 1)
        #expect(first.iconURL?.absoluteString == "http://iptv.example.com/logos/sports1.png")
        #expect(first.epgChannelID == "sports1.example")
        #expect(first.categoryID == "1")

        let second = streams[1]
        #expect(second.name == "Example Sports 2")
        #expect(second.number == 2)
        #expect(second.iconURL == nil)
        #expect(second.epgChannelID == nil)
        #expect(second.categoryID == "1")

        let third = streams[2]
        #expect(third.name == "Example News")
        #expect(third.number == nil)
        #expect(third.iconURL == nil)
        #expect(third.categoryID == "2")
    }
}
