import Foundation
import Testing
@testable import CouchsideKit

@Suite("Xtream guide")
struct XtreamGuideTests {
    let login: XtreamCredentials

    init() throws {
        login = try XtreamCredentials(server: "iptv.example.com:8080", username: "alice", password: "s3cret")
    }

    @Test("shortEPG(streamID:) asks get_short_epg for that channel")
    func request() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/short-epg.json"))
        _ = try await XtreamClient(credentials: login, http: http).shortEPG(streamID: 101)
        let requests = await http.requests
        #expect(requests.map(\.absoluteString)
            == ["http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_short_epg&stream_id=101&limit=4"])
    }

    @Test("Base64 titles and descriptions are decoded, and programs come in start order")
    func base64Guide() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/short-epg.json"))
        let programs = try await XtreamClient(credentials: login, http: http).shortEPG(streamID: 101)
        // Listings with no times, times that run backward, or no title are dropped.
        #expect(programs.map(\.title) == ["Pregame Show", "Football: Hawks at Owls", "Late Highlights"])
        try #require(programs.count == 3)

        #expect(programs[0].summary == "Previews, café chat and the afternoon's games.")
        #expect(programs[0].start == Sunday.at(17))
        #expect(programs[0].end == Sunday.at(18))
        #expect(programs[1].summary == nil)
        #expect(programs[1].start == Sunday.at(18))
        #expect(programs[1].end == Sunday.at(21, 15))
    }

    @Test("Without stop_timestamp, the end is the start plus the gap between the start and end texts")
    func endFromTexts() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/short-epg.json"))
        let programs = try await XtreamClient(credentials: login, http: http).shortEPG(streamID: 101)
        let highlights = try #require(programs.last)
        #expect(highlights.title == "Late Highlights")
        #expect(highlights.start == Sunday.at(21, 15))
        #expect(highlights.end == Sunday.at(22))
    }

    @Test("A plain-text guide is left alone, even a title that happens to be valid base64")
    func plainGuide() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/short-epg-plain.json"))
        let programs = try await XtreamClient(credentials: login, http: http).shortEPG(streamID: 101)
        #expect(programs.map(\.title) == ["Kids", "Late Highlights"])
        #expect(programs.first?.summary == "Cartoons")
        #expect(programs.first?.start == Sunday.at(20))
        #expect(programs.first?.end == Sunday.at(20, 30))
    }

    @Test("A channel without a guide gives an empty list", arguments: [
        #"{"epg_listings": []}"#,
        #"{"epg_listings": null}"#,
        #"{"epg_listings": false}"#,
        #"{}"#,
        #"[]"#,
    ])
    func noGuide(_ body: String) async throws {
        let http = FakeHTTP(body: Data(body.utf8))
        let programs = try await XtreamClient(credentials: login, http: http).shortEPG(streamID: 101)
        #expect(programs.isEmpty)
    }

    @Test("A web page instead of a guide is an unexpected response")
    func htmlPage() async {
        let http = FakeHTTP(body: Data("<html><body>Not found</body></html>".utf8))
        await #expect(throws: XtreamError.unexpectedResponse) {
            try await XtreamClient(credentials: login, http: http).shortEPG(streamID: 101)
        }
    }

    @Test("Text is read as base64 only when it decodes to readable UTF-8")
    func base64Text() {
        #expect(GuideText.base64Decoded("UHJlZ2FtZSBTaG93") == "Pregame Show")
        #expect(GuideText.base64Decoded("Q2Fmw6k=") == "Café")
        // A space, a length that isn't a multiple of 4, too much padding, nothing.
        #expect(GuideText.base64Decoded("Late Highlights") == nil)
        #expect(GuideText.base64Decoded("abc") == nil)
        #expect(GuideText.base64Decoded("QUJD====") == nil)
        #expect(GuideText.base64Decoded("") == nil)
        // Plain words that are valid base64 but decode to bytes that aren't
        // UTF-8 ("News") or to a control character ("Show").
        #expect(GuideText.base64Decoded("News") == nil)
        #expect(GuideText.base64Decoded("Show") == nil)
        // "Kids" gets through, which is why a whole answer is judged at once.
        #expect(GuideText.base64Decoded("Kids") == "*'l")
        #expect(GuideText.isBase64(["S2lkcw==", "UHJlZ2FtZSBTaG93"]))
        #expect(GuideText.isBase64(["Kids", "Late Highlights"]) == false)
        #expect(GuideText.isBase64([]) == false)
    }
}
