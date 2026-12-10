import Foundation
import Testing
@testable import CouchsideKit

@Suite("Xtream logins")
struct XtreamCredentialsTests {
    @Test("A bare host and port becomes an http address")
    func bareHost() throws {
        let login = try XtreamCredentials(server: " iptv.example.com:8080/ ", username: "alice", password: "s3cret")
        #expect(login.server.absoluteString == "http://iptv.example.com:8080")
        #expect(login.host == "iptv.example.com")
    }

    @Test("https and a path prefix are kept; trailing slashes are dropped")
    func httpsWithPath() throws {
        let login = try XtreamCredentials(server: "https://iptv.example.com/xc/", username: "alice", password: "s3cret")
        #expect(login.server.absoluteString == "https://iptv.example.com/xc")
    }

    @Test("Spaces around the username and password are trimmed")
    func trimsLogin() throws {
        let login = try XtreamCredentials(server: "iptv.example.com", username: " alice ", password: "s3cret\n")
        #expect(login.username == "alice")
        #expect(login.password == "s3cret")
    }

    @Test("Addresses that aren't http(s) are refused", arguments: ["", "   ", "http://", "ftp://iptv.example.com"])
    func invalidServer(_ server: String) {
        #expect(throws: XtreamError.invalidServer) {
            try XtreamCredentials(server: server, username: "alice", password: "s3cret")
        }
    }

    @Test("Both the username and the password are needed")
    func missingLogin() {
        #expect(throws: XtreamError.missingLogin) {
            try XtreamCredentials(server: "iptv.example.com", username: " ", password: "s3cret")
        }
        #expect(throws: XtreamError.missingLogin) {
            try XtreamCredentials(server: "iptv.example.com", username: "alice", password: "")
        }
    }

    @Test("A provider's M3U link gives the server and the login")
    func m3uLink() throws {
        let login = try #require(XtreamCredentials.fromLink(
            "http://iptv.example.com:8080/get.php?username=alice&password=s3cret&type=m3u_plus&output=ts"
        ))
        #expect(login.server.absoluteString == "http://iptv.example.com:8080")
        #expect(login.username == "alice")
        #expect(login.password == "s3cret")
    }

    @Test("A player_api link works too, and percent-encoding is undone")
    func playerAPILink() throws {
        let login = try #require(XtreamCredentials.fromLink(
            "https://iptv.example.com/player_api.php?username=alice&password=p%26ss"
        ))
        #expect(login.server.absoluteString == "https://iptv.example.com")
        #expect(login.password == "p&ss")
    }

    @Test("A link without both a username and a password isn't a login", arguments: [
        "http://iptv.example.com:8080/get.php?username=alice",
        "http://iptv.example.com:8080/get.php?username=alice&password=",
        "http://iptv.example.com:8080/",
        "",
    ])
    func linkWithoutLogin(_ link: String) {
        #expect(XtreamCredentials.fromLink(link) == nil)
    }

    @Test("The login never shows up in descriptions or dumps")
    func redacted() throws {
        let login = try XtreamCredentials(server: "iptv.example.com", username: "alice", password: "s3cret")
        var dumped = ""
        dump(login, to: &dumped)
        for text in [String(describing: login), String(reflecting: login), "\(login)", dumped] {
            #expect(!text.contains("alice"))
            #expect(!text.contains("s3cret"))
            #expect(text.contains("iptv.example.com"))
        }
    }

    @Test("API addresses carry the login, percent-encoded")
    func apiURL() throws {
        let login = try XtreamCredentials(server: "iptv.example.com:8080", username: "al ice", password: "p&ss+w/rd=")
        let url = try #require(login.apiURL([("action", "get_live_streams"), ("category_id", "12")]))
        #expect(url.absoluteString
            == "http://iptv.example.com:8080/player_api.php?username=al%20ice&password=p%26ss%2Bw%2Frd%3D&action=get_live_streams&category_id=12")
    }

    @Test("Live stream addresses use HLS unless asked otherwise")
    func streamURL() throws {
        let login = try XtreamCredentials(server: "iptv.example.com:8080", username: "alice", password: "p/ss")
        #expect(login.liveStreamURL(streamID: 101)?.absoluteString
            == "http://iptv.example.com:8080/live/alice/p%2Fss/101.m3u8")
        #expect(login.liveStreamURL(streamID: 101, format: .mpegTS)?.absoluteString
            == "http://iptv.example.com:8080/live/alice/p%2Fss/101.ts")
    }

    @Test("Percent-encoding leaves only unreserved characters as they are")
    func percentEncoding() {
        #expect(PercentEncoding.encode("Az09-._~") == "Az09-._~")
        #expect(PercentEncoding.encode("a b&c/é") == "a%20b%26c%2F%C3%A9")
    }

    @Test("A saved source round-trips through JSON, login included")
    func sourceRoundTrip() throws {
        let login = try XtreamCredentials(server: "iptv.example.com:8080", username: "alice", password: "s3cret")
        let source = SourceConfig(kind: .xtream, label: login.host, maxStreams: 2, xtream: login)
        let decoded = try JSONDecoder().decode(SourceConfig.self, from: JSONEncoder().encode(source))
        #expect(decoded == source)
    }
}
