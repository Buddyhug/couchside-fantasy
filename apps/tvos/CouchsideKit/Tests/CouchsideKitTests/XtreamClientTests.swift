import Foundation
import Testing
@testable import CouchsideKit

@Suite("Xtream client")
struct XtreamClientTests {
    let login: XtreamCredentials

    init() throws {
        login = try XtreamCredentials(server: "iptv.example.com:8080", username: "alice", password: "s3cret")
    }

    @Test("account() checks the login against player_api.php")
    func account() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/account-active.json"))
        let account = try await XtreamClient(credentials: login, http: http).account()
        #expect(account.maxConnections == 2)
        let requests = await http.requests
        #expect(requests.map(\.absoluteString)
            == ["http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret"])
    }

    @Test("A turned-down login throws loginRejected")
    func rejected() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/account-rejected.json"))
        await #expect(throws: XtreamError.loginRejected) {
            try await XtreamClient(credentials: login, http: http).account()
        }
    }

    @Test("An expired account throws accountNotActive")
    func expired() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/account-expired.json"))
        await #expect(throws: XtreamError.accountNotActive(status: "Expired")) {
            try await XtreamClient(credentials: login, http: http).account()
        }
    }

    @Test("HTTP 401 and 403 mean the login was turned down", arguments: [401, 403])
    func unauthorizedStatus(_ status: Int) async {
        let http = FakeHTTP(body: Data(), status: status)
        await #expect(throws: XtreamError.loginRejected) {
            try await XtreamClient(credentials: login, http: http).account()
        }
    }

    @Test("Other HTTP errors are reported with their status")
    func serverError() async {
        let http = FakeHTTP(body: Data("Bad gateway".utf8), status: 502)
        await #expect(throws: XtreamError.httpStatus(502)) {
            try await XtreamClient(credentials: login, http: http).liveCategories()
        }
    }

    @Test("A web page instead of JSON is an unexpected response")
    func htmlPage() async {
        let http = FakeHTTP(body: Data("<html><body>Welcome</body></html>".utf8))
        await #expect(throws: XtreamError.unexpectedResponse) {
            try await XtreamClient(credentials: login, http: http).account()
        }
        await #expect(throws: XtreamError.unexpectedResponse) {
            try await XtreamClient(credentials: login, http: http).liveStreams()
        }
    }

    @Test("liveCategories() decodes the category list")
    func categories() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/live-categories.json"))
        let categories = try await XtreamClient(credentials: login, http: http).liveCategories()
        #expect(categories.map(\.name) == ["Sports", "News"])
        let requests = await http.requests
        #expect(requests.map(\.absoluteString)
            == ["http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_live_categories"])
    }

    @Test("liveStreams(categoryID:) asks for that category only")
    func streamsInCategory() async throws {
        let http = try FakeHTTP(body: Fixture.data("xtream/live-streams.json"))
        let streams = try await XtreamClient(credentials: login, http: http).liveStreams(categoryID: "1")
        #expect(streams.count == 3)
        let requests = await http.requests
        #expect(requests.map(\.absoluteString)
            == ["http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_live_streams&category_id=1"])
    }

    @Test("Error messages never include the login")
    func messagesAreSafe() {
        let errors: [XtreamError] = [
            .invalidServer, .missingLogin, .loginRejected,
            .accountNotActive(status: "Expired"), .httpStatus(500), .unexpectedResponse,
        ]
        for error in errors {
            let message = error.errorDescription ?? ""
            #expect(!message.isEmpty)
            #expect(!message.contains("alice"))
            #expect(!message.contains("s3cret"))
        }
    }
}
