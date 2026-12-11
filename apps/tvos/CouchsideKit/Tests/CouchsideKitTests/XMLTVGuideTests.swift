import Foundation
import Testing
@testable import CouchsideKit

@Suite("XMLTV guides")
struct XMLTVGuideTests {
    func fixture() throws -> Data {
        try Fixture.data("xmltv/channels-dvr.xml")
    }

    func playlist() throws -> M3UPlaylist {
        try M3UPlaylist(
            data: Fixture.data("m3u/channels-dvr.m3u"),
            baseURL: URL(string: "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=hls")
        )
    }

    @Test("Reads the channels: ids, display names and icons")
    func channels() throws {
        let guide = try XMLTVGuide(data: fixture())
        #expect(guide.channels.map(\.id) == ["2.1", "4.1", "biggame.example", "weather.example", "movies.example"])
        #expect(guide.channels[0].names == ["2.1 WAAA", "WAAA"])
        #expect(guide.channels[0].iconURL == URL(string: "http://dvr.example.com:8089/tmc/Images/waaa.png"))
        // A relative icon has nothing to resolve against.
        #expect(guide.channels[3].iconURL == nil)
    }

    @Test("Reads a channel's programs in start order")
    func programs() throws {
        let guide = try XMLTVGuide(data: fixture())
        #expect(guide.programs(forChannelID: "4.1") == [
            Sunday.pregame,
            Sunday.game,
            Sunday.highlights,
            GuideProgram(title: "Local News", start: Sunday.at(22), end: Sunday.at(22, 30)),
        ])
    }

    @Test("Reads time zones, entities, CDATA, the first title, and a missing stop time")
    func details() throws {
        let guide = try XMLTVGuide(data: fixture())
        #expect(guide.programs(forChannelID: "2.1") == [
            GuideProgram(
                title: "Hometown News & Weather",
                summary: "The morning's stories, and the week ahead.",
                start: Sunday.at(17),
                end: Sunday.at(18)
            ),
            // No stop time: it ends when the next program starts.
            GuideProgram(title: "Cooking at Home", start: Sunday.at(18), end: Sunday.at(19)),
            GuideProgram(title: "Afternoon Movie", summary: "A film for a <quiet> Sunday.", start: Sunday.at(19), end: Sunday.at(20)),
        ])
        // No zone means UTC.
        #expect(guide.programs(forChannelID: "weather.example") == [
            GuideProgram(title: "Weather All Day", start: Sunday.at(0), end: Sunday.at(24)),
        ])
    }

    @Test("Keeps only the programs that overlap the window")
    func window() throws {
        let guide = try XMLTVGuide(data: fixture(), window: DateInterval(start: Sunday.at(18), end: Sunday.at(21)))
        #expect(guide.programs(forChannelID: "4.1") == [Sunday.game])
        #expect(guide.programs(forChannelID: "2.1").map(\.title) == ["Cooking at Home", "Afternoon Movie"])
        #expect(guide.programs(forChannelID: "biggame.example").map(\.title) == ["Sunday Football All Day"])
    }

    @Test("Matches playlist channels by tvg-id, by tvg-id in another case, and by name")
    func matching() throws {
        let guide = try XMLTVGuide(data: fixture())
        let channels = try playlist().channels
        #expect(channels.map { guide.channelID(for: $0) } == ["2.1", "4.1", "biggame.example", "weather.example"])
        #expect(guide.programs(for: channels[1]).first == Sunday.pregame)
    }

    @Test("Matches names regardless of case, spaces, punctuation and a trailing HD")
    func nameMatching() throws {
        let guide = try XMLTVGuide(data: fixture())
        let url = URL(string: "http://a.example.com/1.m3u8")!
        func id(_ name: String, guideName: String? = nil) -> String? {
            guide.channelID(for: M3UChannel(id: 0, name: name, url: url, guideName: guideName))
        }
        #expect(id("Movie Vault HD") == "movies.example")
        #expect(id("movie-vault") == "movies.example")
        #expect(id("Something Else", guideName: "WAAA") == "2.1")
        #expect(id("Movie") == nil)
    }

    @Test("Matches a tvg-id that only programs use, with no channel element")
    func idFromProgramsOnly() throws {
        let guide = try XMLTVGuide(data: fixture())
        let channel = M3UChannel(id: 0, name: "Elsewhere", url: URL(string: "http://a.example.com/1.m3u8")!, guideID: "nowhere.example")
        #expect(guide.programs(for: channel).map(\.title) == ["A Channel Without a Channel Element"])
    }

    @Test("A name whose last word only looks like HD keeps it: WSD isn't W")
    func matchKeys() {
        #expect(MatchKey.keys("ESPN HD") == ["espnhd", "espn"])
        #expect(MatchKey.keys("Fox Sports 1 (4K)") == ["foxsports14k", "foxsports1"])
        #expect(MatchKey.keys("WSD") == ["wsd"])
        #expect(MatchKey.keys(" -- ") == [])
    }

    @Test("A guide cut off partway keeps what came before the break")
    func truncated() throws {
        let data = try fixture()
        let cut = try #require(data.range(of: Data("Late High".utf8)))
        let guide = try XMLTVGuide(data: data.prefix(upTo: cut.lowerBound))
        #expect(guide.programs(forChannelID: "4.1") == [Sunday.pregame, Sunday.game])
        #expect(guide.channels.count == 5)
    }

    @Test("A web page, JSON or nothing isn't a guide", arguments: [
        "<html><body>Sign in</body></html>",
        "{\"error\":\"not found\"}",
        "",
    ])
    func notAGuide(_ text: String) {
        #expect(throws: M3UError.notAGuide) {
            try XMLTVGuide(data: Data(text.utf8))
        }
    }

    @Test("A gzip-compressed guide is reported as such")
    func compressed() {
        #expect(throws: M3UError.compressedGuide) {
            try XMLTVGuide(data: Data([0x1F, 0x8B, 0x08, 0x00, 0x00]))
        }
    }

    @Test("Keeps a big guide down to the window: 200 channels of a whole day, 6 hours kept")
    func bigGuide() throws {
        var xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n"
        for channel in 0..<200 {
            xml += "<channel id=\"c\(channel)\"><display-name>Channel \(channel)</display-name></channel>\n"
        }
        // 72 programs of 20 minutes each, from midnight to midnight.
        for channel in 0..<200 {
            for slot in 0..<72 {
                let start = Sunday.at(0, slot * 20)
                let end = Sunday.at(0, slot * 20 + 20)
                xml += "<programme start=\"\(stamp(start))\" stop=\"\(stamp(end))\" channel=\"c\(channel)\">"
                xml += "<title>Show \(slot)</title></programme>\n"
            }
        }
        xml += "</tv>\n"
        let guide = try XMLTVGuide(data: Data(xml.utf8), window: DateInterval(start: Sunday.at(12), end: Sunday.at(18)))
        #expect(guide.channels.count == 200)
        for channel in [0, 99, 199] {
            let programs = guide.programs(forChannelID: "c\(channel)")
            #expect(programs.count == 18)
            #expect(programs.first?.start == Sunday.at(12))
            #expect(programs.last?.end == Sunday.at(18))
        }
    }

    /// `20261213180000 +0000` for a date.
    func stamp(_ date: Date) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let c = calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        func two(_ n: Int?) -> String {
            let n = n ?? 0
            return n < 10 ? "0\(n)" : "\(n)"
        }
        return "\(c.year ?? 0)\(two(c.month))\(two(c.day))\(two(c.hour))\(two(c.minute))\(two(c.second)) +0000"
    }
}

@Suite("XMLTV times")
struct XMLTVTimeTests {
    @Test("Reads the zone as an offset, with or without a colon, and no zone as UTC", arguments: [
        "20261213180000 +0000",
        "20261213180000",
        "202612131800",
        "20261213180000+0000",
        "20261213130000 -0500",
        "20261213190000 +01:00",
        "20261213190000 +01",
        "20261213180000 Z",
        "20261213180000 UTC",
        "20261213180000 GMT",
    ])
    func readsTimes(_ text: String) {
        #expect(XMLTVTime.date(text) == Sunday.at(18))
    }

    @Test("Turns down malformed times", arguments: [
        "2026-12-13 18:00",
        "20261313180000 +0000",
        "20261213250000 +0000",
        "20261213180000 +5",
        "20261213180000 +1:00",
        "2026121318",
        "",
    ])
    func malformed(_ text: String) {
        #expect(XMLTVTime.date(text) == nil)
    }

    @Test("Counts days from 1970 the way the calendar does")
    func days() {
        #expect(XMLTVTime.daysFromCivil(year: 1970, month: 1, day: 1) == 0)
        #expect(XMLTVTime.daysFromCivil(year: 1969, month: 12, day: 31) == -1)
        #expect(XMLTVTime.daysFromCivil(year: 2000, month: 3, day: 1) == 11_017)
        #expect(XMLTVTime.daysFromCivil(year: 2026, month: 12, day: 13) == 20_800)
    }
}
