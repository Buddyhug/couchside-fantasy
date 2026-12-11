import Foundation
import Testing
@testable import CouchsideKit

@Suite("Channel edits")
struct ChannelEditsTests {
    /// Three folders and six channels, one of them in a folder the source
    /// doesn't list.
    let list = ChannelList(
        folders: [
            SourceFolder(id: "sports", name: "Sports"),
            SourceFolder(id: "news", name: "News"),
            SourceFolder(id: "movies", name: "Movies"),
        ],
        channels: [
            SourceChannel(id: "s1", name: "Sports One", number: "10", folderID: "sports"),
            SourceChannel(id: "s2", name: "Sports Two", number: "11", folderID: "sports"),
            SourceChannel(id: "s3", name: "Sports Three", number: "12", folderID: "sports"),
            SourceChannel(id: "n1", name: "News One", number: "20", folderID: "news"),
            SourceChannel(id: "n2", name: "News Two", folderID: "news"),
            SourceChannel(id: "lost", name: "Lost Channel", folderID: "unlisted"),
        ]
    )

    func applied(_ edits: ChannelEdits) -> EditedChannelList {
        EditedChannelList(list, edits: edits)
    }

    func channel(_ id: String, _ edits: ChannelEdits = ChannelEdits()) throws -> EditedChannel {
        try #require(applied(edits).channel(id))
    }

    func folder(_ id: String, _ edits: ChannelEdits = ChannelEdits()) throws -> EditedFolder {
        try #require(applied(edits).folder(id))
    }

    @Test("With no edits, folders and channels come as the source gives them")
    func unedited() throws {
        let edited = applied(ChannelEdits())
        #expect(edited.folders.map(\.id) == ["sports", "news", "movies"])
        #expect(edited.folders.map(\.name) == ["Sports", "News", "Movies"])
        #expect(edited.channels(in: "sports").map(\.id) == ["s1", "s2", "s3"])
        #expect(edited.channels(in: "movies").isEmpty)
        #expect(edited.channels(in: "unlisted").isEmpty)
        #expect(edited.favorites.isEmpty)

        let s1 = try channel("s1")
        #expect(s1.name == "Sports One")
        #expect(s1.number == "10")
        #expect(s1.folderID == "sports")
        #expect(s1.isEdited == false)
        #expect(ChannelEdits().isEmpty)
    }

    @Test("Hidden folders and channels are left out of what's shown, and kept for the editor")
    func hiding() {
        var edits = ChannelEdits()
        edits.setFolder("news", hidden: true)
        edits.setChannel("s2", hidden: true)
        let edited = applied(edits)
        #expect(edited.shownFolders.map(\.id) == ["sports", "movies"])
        #expect(edited.folders.map(\.isHidden) == [false, true, false])
        #expect(edited.shownChannels(in: "sports").map(\.id) == ["s1", "s3"])
        #expect(edited.channels(in: "sports").map(\.id) == ["s1", "s2", "s3"])
        #expect(edited.channel("s2")?.isEdited == true)

        edits.setFolder("news", hidden: false)
        edits.setChannel("s2", hidden: false)
        #expect(edits.isEmpty)
    }

    @Test("Hiding every folder, then showing them all again")
    func hidingEverything() {
        var edits = ChannelEdits()
        edits.hideFolders(list.folders.map(\.id))
        #expect(applied(edits).shownFolders.isEmpty)
        edits.hideChannels(["s1", "s2"])
        #expect(applied(edits).shownChannels(in: "sports").map(\.id) == ["s3"])

        edits.showChannels(["s1", "s2"])
        edits.showAllFolders()
        #expect(edits.isEmpty)
    }

    @Test("A new name shows in place of the source's, and an empty one or the source's own undoes it")
    func renaming() throws {
        var edits = ChannelEdits()
        let sports = try folder("sports")
        let s1 = try channel("s1")
        edits.rename(sports, to: "  Game Day ")
        edits.rename(s1, to: "Sports 1 HD")
        let edited = applied(edits)
        #expect(edited.folder("sports")?.name == "Game Day")
        #expect(edited.folder("sports")?.sourceName == "Sports")
        #expect(edited.folder("sports")?.isEdited == true)
        #expect(edited.channel("s1")?.name == "Sports 1 HD")
        #expect(edited.channel("s1")?.sourceName == "Sports One")

        edits.rename(sports, to: " ")
        edits.rename(s1, to: "Sports One")
        #expect(edits.isEmpty)
    }

    @Test("A long name is cut to the longest kept")
    func longNames() throws {
        var edits = ChannelEdits()
        edits.rename(try channel("s1"), to: String(repeating: "A", count: 200))
        #expect(applied(edits).channel("s1")?.name.count == ChannelEdits.maxNameLength)
    }

    @Test("A number is up to nine digits with one dot at most, and an empty one or the source's own undoes it")
    func numbers() throws {
        var edits = ChannelEdits()
        let s1 = try channel("s1")
        let n2 = try channel("n2")
        try edits.renumber(s1, to: "2.1")
        try edits.renumber(n2, to: " 7 ")
        #expect(applied(edits).channel("s1")?.number == "2.1")
        #expect(applied(edits).channel("n2")?.number == "7")

        let s2 = try channel("s2")
        for bad in ["4a", "1.2.3", ".5", "5.", "-1", "1 2", "1234567890"] {
            #expect(throws: ChannelEditError.invalidNumber) {
                var copy = edits
                try copy.renumber(s2, to: bad)
            }
        }

        try edits.renumber(s1, to: "")
        try edits.renumber(n2, to: "")
        #expect(edits.isEmpty)
        try edits.renumber(s1, to: "10")
        #expect(edits.isEmpty)
    }

    @Test("Numbering channels in order from a start, which can't go negative or past nine digits")
    func numberingFrom() throws {
        var edits = ChannelEdits()
        let sports = applied(edits).channels(in: "sports")
        try edits.renumber(Array(sports.reversed()), from: 100)
        let edited = applied(edits)
        #expect(["s3", "s2", "s1"].map { edited.channel($0)?.number } == ["100", "101", "102"])

        #expect(throws: ChannelEditError.invalidNumber) {
            var copy = edits
            try copy.renumber(sports, from: -1)
        }
        #expect(throws: ChannelEditError.invalidNumber) {
            var copy = edits
            try copy.renumber(sports, from: 999_999_998)
        }

        // Numbers that match the source's aren't kept as edits.
        var matching = ChannelEdits()
        try matching.renumber(sports, from: 10)
        #expect(matching.isEmpty)
    }

    @Test("Folders and channels go in the order given, and ones it leaves out follow in the source's order")
    func ordering() {
        var edits = ChannelEdits()
        edits.orderFolders(["movies", "sports", "movies"])
        edits.orderChannels(["s3", "s1"], in: "sports")
        let edited = applied(edits)
        #expect(edited.folders.map(\.id) == ["movies", "sports", "news"])
        #expect(edited.channels(in: "sports").map(\.id) == ["s3", "s1", "s2"])
        #expect(edits.folderOrder == ["movies", "sports"])

        edits.orderChannels([], in: "sports")
        edits.orderFolders([])
        #expect(edits.isEmpty)
    }

    @Test("Moving one place at a time stops at either end")
    func movingByOne() {
        let ids = ["a", "b", "c"]
        #expect(ids.moving("a", by: 1) == ["b", "a", "c"])
        #expect(ids.moving("a", by: -1) == ["a", "b", "c"])
        #expect(ids.moving("b", by: 1) == ["a", "c", "b"])
        #expect(ids.moving("c", by: 5) == ["a", "b", "c"])
        #expect(ids.moving("c", by: -2) == ["c", "a", "b"])
        #expect(ids.moving("z", by: 1) == ids)
    }

    @Test("In move mode, the picked-up item takes the place of the row focus lands on")
    func moveMode() {
        var mode = MoveMode(picking: "b", from: ["a", "b", "c", "d"])
        #expect(mode.hasMoved == false)
        #expect(mode.move(toPlaceOf: "c") == true)
        #expect(mode.order == ["a", "c", "b", "d"])
        #expect(mode.move(toPlaceOf: "d") == true)
        #expect(mode.order == ["a", "c", "d", "b"])
        #expect(mode.move(toPlaceOf: "a") == true)
        #expect(mode.order == ["b", "a", "c", "d"])
        #expect(mode.move(toPlaceOf: "b") == false)
        #expect(mode.move(toPlaceOf: "missing") == false)
        #expect(mode.hasMoved)
        #expect(mode.original == ["a", "b", "c", "d"])

        struct Row: Identifiable {
            let id: String
        }
        let rows = ["a", "b", "c", "d", "new"].map { Row(id: $0) }
        #expect(mode.arranged(rows).map(\.id) == ["b", "a", "c", "d", "new"])

        #expect(mode.move(toPlaceOf: "c") == true)
        #expect(mode.order == ["a", "c", "b", "d"])
        #expect(mode.move(toPlaceOf: "a") == true)
        #expect(mode.move(toPlaceOf: "b") == false)
        #expect(mode.order == ["b", "a", "c", "d"])
    }

    @Test("A channel moved to another folder shows there, after that folder's own, and no longer where it was")
    func movingBetweenFolders() throws {
        var edits = ChannelEdits()
        edits.move(try channel("s1"), to: "news")
        var edited = applied(edits)
        #expect(edited.channels(in: "sports").map(\.id) == ["s2", "s3"])
        #expect(edited.channels(in: "news").map(\.id) == ["n1", "n2", "s1"])
        #expect(edited.channel("s1")?.folderID == "news")
        #expect(edited.channel("s1")?.sourceFolderID == "sports")
        #expect(edited.channel("s1")?.isEdited == true)

        edits.orderChannels(["s1", "n1"], in: "news")
        edited = applied(edits)
        #expect(edited.channels(in: "news").map(\.id) == ["s1", "n1", "n2"])

        // Moving it back to its own folder undoes the move.
        let moved = try #require(edited.channel("s1"))
        edits.move(moved, to: "sports")
        #expect(edits.channelFolders.isEmpty)
        #expect(applied(edits).channels(in: "sports").map(\.id) == ["s1", "s2", "s3"])
        #expect(applied(edits).channels(in: "news").map(\.id) == ["n1", "n2"])
    }

    @Test("A channel moved to a folder the source stops listing goes back to its own, and one in no folder shows where it's moved")
    func foldersThatGoAway() throws {
        var edits = ChannelEdits()
        edits.move(try channel("s1"), to: "movies")
        edits.move(try channel("lost"), to: "news")
        #expect(applied(edits).channels(in: "movies").map(\.id) == ["s1"])
        #expect(applied(edits).channels(in: "news").map(\.id) == ["n1", "n2", "lost"])

        let withoutMovies = ChannelList(folders: Array(list.folders.prefix(2)), channels: list.channels)
        let edited = EditedChannelList(withoutMovies, edits: edits)
        #expect(edited.channels(in: "sports").map(\.id) == ["s1", "s2", "s3"])
        #expect(edited.channel("s1")?.folderID == "sports")
        // The move is kept, in case the folder comes back.
        #expect(edits.channelFolders["s1"] == "movies")
    }

    @Test("Favorites keep their order, show from hidden folders, and skip channels the source has dropped")
    func favorites() {
        var edits = ChannelEdits()
        edits.setFavorite("n1", true)
        edits.setFavorite("dropped", true)
        edits.setFavorite("s2", true)
        edits.setFavorite("n1", true)
        edits.setFolder("news", hidden: true)
        var edited = applied(edits)
        #expect(edited.favorites.map(\.id) == ["n1", "s2"])
        #expect(edited.shownFavorites.map(\.id) == ["n1", "s2"])
        #expect(edited.channel("n1")?.isFavorite == true)
        #expect(edited.channel("n1")?.isEdited == false)

        edits.orderFavorites(["s2", "n1", "s3"])
        #expect(edits.favorites == ["s2", "n1", "dropped"])

        edits.setChannel("s2", hidden: true)
        edited = applied(edits)
        #expect(edited.favorites.map(\.id) == ["s2", "n1"])
        #expect(edited.shownFavorites.map(\.id) == ["n1"])

        edits.setFavorite("n1", false)
        #expect(edits.favorites == ["s2", "dropped"])
    }

    @Test("A guide picked by hand is kept, and clearing it goes back to the source's")
    func guides() {
        var edits = ChannelEdits()
        edits.setGuide(.guideChannel(id: "biggame.example"), for: "s1")
        edits.setGuide(.noGuide, for: "s2")
        edits.setGuide(.channel(id: "n1"), for: "n2")
        let edited = applied(edits)
        #expect(edited.channel("s1")?.guide == .guideChannel(id: "biggame.example"))
        #expect(edited.channel("s2")?.guide == .noGuide)
        #expect(edited.channel("n2")?.isEdited == true)
        #expect(edited.channel("s3")?.guide == nil)

        for id in ["s1", "s2", "n2"] {
            edits.setGuide(nil, for: id)
        }
        #expect(edits.isEmpty)
    }

    @Test("Undoing a channel's changes keeps it a favorite, and undoing a folder's keeps its channels' own")
    func undoing() throws {
        var edits = ChannelEdits()
        let s1 = try channel("s1")
        edits.rename(s1, to: "Renamed")
        try edits.renumber(s1, to: "99")
        edits.move(s1, to: "news")
        edits.setChannel("s1", hidden: true)
        edits.setGuide(.noGuide, for: "s1")
        edits.setFavorite("s1", true)
        let sports = try folder("sports")
        edits.rename(sports, to: "Game Day")
        edits.setFolder("sports", hidden: true)
        edits.orderChannels(["s3", "s2"], in: "sports")
        edits.setChannel("s3", hidden: true)

        edits.reset(try channel("s1", edits))
        let undone = try channel("s1", edits)
        #expect(undone.isEdited == false)
        #expect(undone.isFavorite)
        #expect(edits.favorites == ["s1"])

        edits.reset(try folder("sports", edits))
        #expect(try folder("sports", edits).isEdited == false)
        #expect(applied(edits).channels(in: "sports").map(\.id) == ["s1", "s2", "s3"])
        #expect(edits.hiddenChannels == ["s3"])
    }

    @Test("Edits are kept as JSON that leaves out what's unchanged, and read back the same")
    func storage() throws {
        #expect(try ChannelEdits().storageData() == Data("{}".utf8))

        var edits = ChannelEdits()
        let s1 = try channel("s1")
        edits.setFolder("news", hidden: true)
        edits.hideChannels(["s3", "s2"])
        edits.rename(s1, to: "Sports 1 HD")
        try edits.renumber(s1, to: "2.1")
        edits.orderFolders(["movies"])
        edits.orderChannels(["s3"], in: "sports")
        edits.move(try channel("n1"), to: "sports")
        edits.setFavorite("n1", true)
        edits.setGuide(.guideChannel(id: "news.example"), for: "n2")
        edits.setGuide(.noGuide, for: "s2")

        let data = try edits.storageData()
        #expect(try ChannelEdits(storageData: data) == edits)
        let json = try #require(String(data: data, encoding: .utf8))
        #expect(json.contains(#""hiddenChannels":["s2","s3"]"#))
        #expect(json.contains(#""s2":{"noGuide":{}}"#))
        #expect(json.contains(#""n2":{"guideChannel":{"id":"news.example"}}"#))
        #expect(!json.contains("folderNames"))
    }

    @Test("Edits saved with fewer fields, as an older version would, still read")
    func olderEdits() throws {
        let saved = #"{"favorites":["s1"],"guides":{"s2":{"noGuide":{}}},"hiddenFolders":["news"]}"#
        let edits = try ChannelEdits(storageData: Data(saved.utf8))
        #expect(edits.hiddenFolders == ["news"])
        #expect(edits.favorites == ["s1"])
        #expect(edits.guides["s2"] == .noGuide)
        #expect(edits.channelNames.isEmpty)
    }

    @Test("Edits too big for the Apple TV's settings aren't kept")
    func tooLarge() {
        var edits = ChannelEdits()
        edits.hideChannels((0..<30_000).map { "channel-\($0)" })
        #expect(throws: ChannelEditError.tooLarge) {
            try edits.storageData()
        }
    }
}
