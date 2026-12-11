import Foundation
import Testing
@testable import CouchsideKit

@Suite("Guide: now and next")
struct GuideTests {
    /// Out of order on purpose.
    let programs = [Sunday.game, Sunday.highlights, Sunday.pregame]

    @Test("Now is the program on at the moment; next is the one after it")
    func duringAProgram() {
        let nowNext = NowNext(programs: programs, at: Sunday.at(17, 30))
        #expect(nowNext.now == Sunday.pregame)
        #expect(nowNext.next == Sunday.game)
    }

    @Test("A program that starts at the moment is now, not next")
    func startingNow() {
        let nowNext = NowNext(programs: programs, at: Sunday.at(18))
        #expect(nowNext.now == Sunday.game)
        #expect(nowNext.next == Sunday.highlights)
    }

    @Test("Before the guide starts there's only next; in its last program, only now; after it, nothing")
    func edgesOfTheGuide() {
        let before = NowNext(programs: programs, at: Sunday.at(16))
        #expect(before.now == nil)
        #expect(before.next == Sunday.pregame)

        let last = NowNext(programs: programs, at: Sunday.at(21, 30))
        #expect(last.now == Sunday.highlights)
        #expect(last.next == nil)

        #expect(NowNext(programs: programs, at: Sunday.at(22)).isEmpty)
        #expect(NowNext(programs: [], at: Sunday.at(17)).isEmpty)
    }

    @Test("In a gap between programs nothing is on, and next is the one coming up")
    func gap() {
        let nowNext = NowNext(programs: [Sunday.pregame, Sunday.highlights], at: Sunday.at(19))
        #expect(nowNext.now == nil)
        #expect(nowNext.next == Sunday.highlights)
    }

    @Test("Progress runs from 0 at the start to 1 at the end, and stays in between")
    func progress() {
        let show = Sunday.pregame
        #expect(show.progress(at: Sunday.at(17)) == 0)
        #expect(show.progress(at: Sunday.at(17, 15)) == 0.25)
        #expect(show.progress(at: Sunday.at(18)) == 1)
        #expect(show.progress(at: Sunday.at(16)) == 0)
        #expect(show.progress(at: Sunday.at(19)) == 1)
    }

    @Test("A guide is due again after 30 minutes, when its last program starts, or 5 minutes at the soonest")
    func refreshDate() {
        func refreshAt(_ programs: [GuideProgram], fetchedAt: Date) -> Date {
            ChannelGuide(programs: programs, fetchedAt: fetchedAt, minAge: 5 * 60, maxAge: 30 * 60).refreshAt
        }
        // Hours of guide left: 30 minutes.
        #expect(refreshAt(programs, fetchedAt: Sunday.at(17, 30)) == Sunday.at(18))
        // The last program starts in 15 minutes: then, to learn what follows it.
        #expect(refreshAt(programs, fetchedAt: Sunday.at(21)) == Sunday.at(21, 15))
        // The last program has already started: 5 minutes.
        #expect(refreshAt(programs, fetchedAt: Sunday.at(21, 20)) == Sunday.at(21, 25))
        // No guide at all: 30 minutes.
        #expect(refreshAt([], fetchedAt: Sunday.at(17)) == Sunday.at(17, 30))
    }
}
