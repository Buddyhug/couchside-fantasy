import Foundation
import Testing
@testable import CouchsideKit

@Suite("Saved sources")
struct SourceConfigTests {
    @Test("Sources saved before M3U existed still read, with no M3U address")
    func before() throws {
        let saved = """
        [{"id":"6F9619FF-8B86-D011-B42D-00C04FC964FF","kind":"xtream","label":"Home IPTV","maxStreams":2,"priority":0,
          "xtream":{"server":"http://iptv.example.com:8080","username":"alice","password":"not-a-real-password"}}]
        """
        let sources = try JSONDecoder().decode([SourceConfig].self, from: Data(saved.utf8))
        #expect(sources.count == 1)
        #expect(sources[0].kind == .xtream)
        #expect(sources[0].xtream?.username == "alice")
        #expect(sources[0].m3u == nil)
    }

    @Test("An M3U source saves and reads back")
    func m3u() throws {
        let address = try M3UAddress(playlist: "dvr.example.com:8089/devices/ANY/channels.m3u", guide: "dvr.example.com:8089/devices/ANY/guide/xmltv")
        let source = SourceConfig(kind: .m3u, label: "Channels DVR", maxStreams: 4, m3u: address)
        let decoded = try JSONDecoder().decode(SourceConfig.self, from: JSONEncoder().encode(source))
        #expect(decoded == source)
        #expect(decoded.m3u?.guide?.absoluteString == "http://dvr.example.com:8089/devices/ANY/guide/xmltv")
    }
}
