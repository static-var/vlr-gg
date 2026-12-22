import XCTest
import SwiftUI
import WidgetKit

final class EventWidgetTests: XCTestCase {
    let now = widgetInstant("2026-10-20T12:00:00Z")!
    let zone = TimeZone(secondsFromGMT: 0)!
    let locale = Locale(identifier: "en_US")

    func fixtureBytes(_ name: String) throws -> Data {
        let bundle = Bundle(for: Self.self)
        let url = bundle.url(forResource: name, withExtension: "json", subdirectory: "EventWidget")
            ?? bundle.url(forResource: name, withExtension: "json")
        return try Data(contentsOf: XCTUnwrap(url))
    }

    func data(_ id: String, edit: ((inout [String: Any]) -> Void)? = nil) throws -> EventWidgetData {
        var json = try XCTUnwrap(JSONSerialization.jsonObject(with: fixtureBytes("event-" + id)) as? [String: Any])
        edit?(&json)
        let response = try JSONDecoder().decode(EventResponse.self, from: JSONSerialization.data(withJSONObject: json))
        return try response.data(for: id, favorites: [], at: now, timeZone: zone)
    }

    func source(_ id: String, hidden: Bool = false, teams: [String] = []) -> UpcomingMatchesSnapshot {
        .init(savedAtEpochMillis: 0, clientId: "client", hasFavorites: true,
              favorites: .init(matchIds: [], teamIds: teams, eventIds: [id], playerIds: []),
              spoilersHidden: hidden, matches: [], theme: .preview, favoriteEvents: [.init(id: id, name: "Event")])
    }

    func plan(_ data: EventWidgetData, at date: Date? = nil, hidden: Bool = false, teams: [String] = [], fetchedAt: Date? = nil) -> EventWidgetPlan {
        let date = date ?? now
        return EventWidgetEngine.plan(.init(key: .init(entityID: data.event.id, clientID: "client"),
            fetchedAt: fetchedAt ?? date, value: data, origin: .fresh),
            selectedEventID: data.event.id, source: source(data.event.id, hidden: hidden, teams: teams), at: date, timeZone: zone)
    }

    func content(_ plan: EventWidgetPlan) throws -> EventWidgetContent {
        guard case .content(let value) = plan.entries[0].content else { throw WidgetRefreshError.invalidResponse }
        return value
    }

    func testRealFixturesNormalizeAndFinishedChampionUsesMatchingFinal() throws {
        let champions = try data("2766")
        XCTAssertEqual(champions.matches.count, 34)
        XCTAssertEqual(champions.groups.count, 0)
        XCTAssertEqual(champions.prizes.count, 8)
        guard case .visible(.finished(.champion(let team, let final), .prizes(let prizes))) = try content(plan(champions)).body else { return XCTFail() }
        XCTAssertEqual(team.name, "LOUD")
        XCTAssertEqual(final?.matchID, "754737")
        XCTAssertEqual(final?.loser.name, "Team Vitality")
        XCTAssertEqual(final?.score.text, "3–1")
        XCTAssertEqual(prizes.map(\.team.name), ["Team Vitality", "100 Thieves", "G2 Esports", "NRG"])
        let noFirst = EventWidgetData(event: champions.event, matches: champions.matches, groups: [], prizes: [], detail: nil)
        guard case .visible(.finished(.champion(let fallback, _), _)) = try content(plan(noFirst)).body else { return XCTFail() }
        XCTAssertEqual(fallback.name, "LOUD")
        let mismatched = EventWidgetData(event: champions.event, matches: champions.matches, groups: [],
            prizes: [.init(position: "1st", amount: "", team: .init(id: "other", name: "Other"))], detail: nil)
        guard case .visible(.finished(.champion(_, let result), _)) = try content(plan(mismatched)).body else { return XCTFail() }
        XCTAssertNil(result)
        let unknownTime = try data("2766") { json in
            var matches = json["recent"] as! [[String: Any]]
            let index = matches.firstIndex { $0["vlr_match_id"] as? String == "753455" }!
            matches[index]["start_time"] = nil
            json["recent"] = matches
        }
        XCTAssertEqual(unknownTime.matches.sorted(by: EventWidgetEngine.chronological).prefix(3).map(\.fixture.id),
                       ["753454", "753455", "753460"])
        let noPrizes = EventWidgetData(event: unknownTime.event, matches: unknownTime.matches, groups: [], prizes: [], detail: nil)
        guard case .visible(.finished(.champion(let latestWinner, let latestFinal), _)) = try content(plan(noPrizes)).body else {
            return XCTFail()
        }
        XCTAssertEqual(latestWinner.name, "LOUD")
        XCTAssertEqual(latestFinal?.matchID, "754737")
        let americas = try data("2977")
        XCTAssertEqual(americas.groups.map(\.standings.count), [6, 6])
        guard case .visible(.finished(_, .prizes)) = try content(plan(americas)).body else { return XCTFail() }
    }

    func testFinishedEventSkipsOnlyUndatedIncompleteResults() throws {
        let event = try data("2766")
        func finished(day: WidgetDay? = nil, score: WidgetScore? = nil, placements: Bool = false) throws -> EventWidgetBody {
            let fixture = EventWidgetFixture(id: "999999", participants: .init(left: .team(.init(id: "1", name: "A")),
                right: .team(.init(id: "2", name: "B"))), start: nil, day: day, round: "", stage: "", format: nil)
            let matches = event.matches + [EventWidgetMatch(fixture: fixture, phase: .completed(score))]
            let value = EventWidgetData(event: event.event, matches: matches, groups: [],
                                        prizes: placements ? event.prizes : [], detail: nil)
            return try content(plan(value)).body
        }
        for placements in [true, false] {
            guard case .visible(.finished(.champion(let team, let final), let list)) = try finished(placements: placements)
            else { return XCTFail("Expected the known final") }
            XCTAssertEqual(team.name, "LOUD")
            XCTAssertEqual(final?.matchID, "754737")
            if case .matches(let rows) = list { XCTAssertEqual(rows.rows.first?.fixture.id, "999999") }
        }
        guard case .visible(.finished(.unconfirmed, _)) = try finished(day: WidgetDay("2026-10-19"))
        else { return XCTFail("A later dated result blocks an inferred champion") }
        guard case .visible(.finished(.champion(let winner, _), _)) = try finished(score: .init(team: 2, opponent: 0))
        else { return XCTFail("Expected an undated victory to count") }
        XCTAssertEqual(winner.name, "A")
    }

    func testUpcomingIgnoresReportedStatusAndFavoritesChooseTheGroup() throws {
        let event = try data("3122")
        XCTAssertEqual(event.matches.filter { if case .completed = $0.phase { return true }; return false }.count, 63)
        XCTAssertEqual(event.matches.filter { $0.phase == .upcoming }.count, 15)
        XCTAssertEqual(event.groups.map(\.standings.count), [4, 4])
        for (favorites, expectedID, groupName) in [([], "777919", "Group A"), (["4915"], "777925", "Group B")] {
            guard case .visible(.scheduled(.next(let fixture), .group(let group))) = try content(plan(event, teams: favorites)).body else { return XCTFail() }
            XCTAssertEqual(fixture.id, expectedID)
            XCTAssertEqual(group.name, groupName)
            let hidden = try content(plan(event, hidden: true, teams: favorites))
            guard case .hidden(.scheduled(let hiddenHero, let neutral)) = hidden.body else { return XCTFail() }
            XCTAssertEqual(hiddenHero.fixture.id, expectedID)
            XCTAssertEqual(neutral.heading, .upNext)
            XCTAssertEqual(neutral.rows.count, 3)
            XCTAssertTrue(neutral.rows.allSatisfy { $0.phase == .upcoming && $0.fixture.id != expectedID })

        }
        let betweenHidden = try content(plan(event, at: widgetInstant("2026-10-04T15:00:00Z")!, hidden: true))
        guard case .stage(let stage, _) = betweenHidden.header.subtitle else { return XCTFail() }
        XCTAssertEqual(stage, "Phase 2")
        let before = widgetInstant("2026-10-01T12:00:00Z")!
        let clean = EventWidgetData(event: event.event, matches: event.matches.map { .init(fixture: $0.fixture, phase: .upcoming) }, groups: event.groups, prizes: [], detail: nil)
        guard case .scheduled(.next(let selected)) = EventWidgetEngine.selection(in: clean, fetchedAt: before, favoriteTeamIDs: ["4915"], phase: .inProgress, at: before, timeZone: zone) else { return XCTFail() }
        XCTAssertEqual(selected.id, "777925")
    }

    func testLiveAlwaysWinsAndFavoriteLiveKeepsOriginalScoreOrder() throws {
        let event = try data("3122")
        let selected = event.matches.filter { ["777919", "777925"].contains($0.fixture.id) }
        let live = EventWidgetData(event: event.event, matches: selected.map { .init(fixture: $0.fixture, phase: .live(.init(team: 0, opponent: 1))) }, groups: event.groups, prizes: [], detail: nil)
        guard case .visible(.live(let hero, _)) = try content(plan(live, teams: ["4915"])).body else { return XCTFail() }
        XCTAssertEqual(hero.fixture.id, "777925")
        XCTAssertEqual(hero.score?.text, "0–1")
        XCTAssertEqual(hero.otherLiveCount, 1)
        let oneLive = EventWidgetData(event: event.event, matches: event.matches.map { .init(fixture: $0.fixture, phase: $0.fixture.id == "777919" ? .live(nil) : $0.phase) }, groups: [], prizes: [], detail: nil)
        guard case .visible(.live(let nonfavorite, _)) = try content(plan(oneLive, teams: ["4915"])).body else { return XCTFail() }
        XCTAssertEqual(nonfavorite.fixture.id, "777919")
    }

    func testDateBoundsStrictDaysUTCStartsAndFloatingLabels() throws {
        let event = try data("2766")
        XCTAssertEqual(event.event.dates, EventDateBounds(start: WidgetDay("2026-09-24"), endInclusive: WidgetDay("2026-10-18")))
        let final = try XCTUnwrap(event.matches.first { $0.fixture.id == "754737" })
        XCTAssertEqual(final.fixture.start, widgetInstant("2026-10-18T06:00:00Z"))
        XCTAssertNil(WidgetDay("2026-02-30"))
        XCTAssertNil(WidgetDay("26-10-18"))
        for name in ["America/Los_Angeles", "Asia/Kolkata"] {
            XCTAssertEqual(widgetDate(WidgetDay("2026-10-18"), locale: locale, timeZone: TimeZone(identifier: name)!), "Oct 18")
        }
    }

    func testNoMatchesAndProgressUseInclusiveLocalDaysAcrossDST() throws {
        let event = try data("3161")
        let initial = try content(plan(event))
        guard case .visible(.gap(.notListed(let start), let list)) = initial.body else { return XCTFail() }
        XCTAssertEqual(start, WidgetDay("2027-02-20"))
        XCTAssertEqual(initial.header.progress, .empty)
        XCTAssertTrue(list.rows.isEmpty)
        XCTAssertEqual(plan(event).refreshAfter, now.addingTimeInterval(21_600))
        let eventStart = widgetInstant("2027-02-20T00:00:00Z")!
        let startEntry = try XCTUnwrap(plan(event).entries.first { $0.date == eventStart })
        guard case .content(let started) = startEntry.content, case .visible(.gap(.nextUnlisted, _)) = started.body else {
            return XCTFail()
        }

        let during = widgetInstant("2027-02-21T12:00:00Z")!
        guard case .visible(.gap(.nextUnlisted, _)) = try content(plan(event, at: during)).body else { return XCTFail() }
        XCTAssertEqual(plan(event, at: during).refreshAfter, during.addingTimeInterval(7_200))
        let bounds = EventDateBounds(start: WidgetDay("2026-11-01"), endInclusive: WidgetDay("2026-11-01"))
        let la = TimeZone(identifier: "America/Los_Angeles")!
        XCTAssertEqual(EventWidgetDates.progress(bounds, phase: .inProgress, at: widgetInstant("2026-11-01T19:30:00Z")!, timeZone: la), .fraction(0.5))
        XCTAssertEqual(EventWidgetDates.progress(bounds, phase: .finished, at: now, timeZone: la), .complete)
        XCTAssertEqual(EventWidgetDates.progress(bounds, phase: .notStarted, at: during, timeZone: zone), .empty)
    }

    func testOpenSlotsAndDayFallbackKeepPartialEventFixtures() throws {
        let json = """
        {"event_id":"1","name":"Masters","status":"upcoming","upcoming":[
          {"status":"tbd","teams":[],"day":"","start_time":"2026-10-22T10:00:00Z"},
          {"status":"upcoming","teams":[{"name":"A"}],"day":"2026-10-21","start_time":"2026-10-22T01:00:00Z"},
          {"status":"upcoming","teams":[{},{},{}]}]}
        """
        let response = try JSONDecoder().decode(EventResponse.self, from: Data(json.utf8))
        let event = try response.data(for: "1", favorites: [], at: now, timeZone: zone)
        XCTAssertEqual(event.matches.map(\.fixture.day), [WidgetDay("2026-10-22"), WidgetDay("2026-10-21")])
        XCTAssertEqual(event.matches.first?.fixture.participants, .init(left: .undecided, right: .undecided))
        XCTAssertEqual(event.matches.last?.fixture.participants, .init(left: .team(.init(id: nil, name: "A")), right: .undecided))
    }

    func testRosterSourcesUnknownSlotsAndMalformedOptionalFacts() throws {
        let event = try data("2977")
        let sentinels = event.groups.flatMap(\.standings).first { $0.team.name == "Sentinels" }?.team
        XCTAssertNil(sentinels?.id)
        XCTAssertNotNil(sentinels?.logo)
        XCTAssertEqual(event.matches.flatMap { $0.fixture.participants.teams }.first { $0.name == "LOUD" }?.id, "6961")
        let json = """
        {"event_id":"1","name":"Title","status":"ongoing","stage":"Groups","live":[
            {"vlr_match_id":"22","status":"live","stage":"TBD","teams":[{"name":"A","score":-1},{"vlr_team_id":"3","name":"B","score":2}]},
            {"vlr_match_id":"22","status":"live","teams":[{},{}]}],
         "upcoming":[{"status":"tbd","teams":[{"name":""},{"name":"Stranger","img":"-","code":"TBD"}]},
                     {"status":"tbd","teams":[{},{},{}]}]}
        """
        let response = try JSONDecoder().decode(EventResponse.self, from: Data(json.utf8))
        let normalized = try response.data(for: "1", favorites: [], at: now, timeZone: zone)
        XCTAssertEqual(normalized.matches.first?.fixture.stage, "Groups")
        XCTAssertEqual(normalized.matches.count, 2)
        XCTAssertNil(normalized.matches[0].fixture.participants.left.team?.id)
        XCTAssertEqual(normalized.matches[0].fixture.participants.right.team?.id, "3")
        XCTAssertEqual(normalized.matches[0].phase, .live(nil))
        XCTAssertEqual(normalized.matches[1].fixture.participants.left, .undecided)
        XCTAssertEqual(normalized.matches[1].fixture.participants.right, .team(.init(id: nil, name: "Stranger")))
        XCTAssertThrowsError(try response.data(for: "wrong", favorites: [], at: now, timeZone: zone))
        let empty = try JSONDecoder().decode(EventResponse.self, from: Data(#"{"event_id":"1","name":"Title","status":"unknown"}"#.utf8))
        let minimal = try empty.data(for: "1", favorites: [], at: now, timeZone: zone)
        XCTAssertEqual(minimal.matches, [])
        XCTAssertNil(minimal.event.prizePool)
    }

    func testGroupFallbackPreservesRankAndDoesNotUsePlayoffPairs() throws {
        let base = try data("2977")
        let group = try XCTUnwrap(base.groups.first { $0.name == "Group Omega" })
        let pair = WidgetMatchPair(left: .team(group.standings[0].team), right: .team(group.standings[1].team))
        func event(_ round: String, _ stage: String) -> EventWidgetData {
            let fixture = EventWidgetFixture(id: "next", participants: pair, start: now.addingTimeInterval(3_600), day: WidgetDay("2026-10-20"), round: round, stage: stage, format: nil)
            let meta = EventWidgetMetadata(id: "2977", title: "Event", logo: nil, location: "", prizePool: nil, dates: base.event.dates, reportedStatus: .ongoing)
            return .init(event: meta, matches: [.init(fixture: fixture, phase: .upcoming)], groups: base.groups, prizes: [], detail: nil)
        }
        guard case .visible(.scheduled(_, .group(let table))) = try content(plan(event("Week 3", "Group Stage"))).body else { return XCTFail() }
        XCTAssertEqual(table.rows.map(\.standing.team.name), Array(group.standings.prefix(5).map(\.team.name)))
        XCTAssertEqual(table.rows.map(\.rank), [1, 2, 3, 4, 5])
        guard case .visible(.scheduled(_, .matches)) = try content(plan(event("Grand Final", "Playoffs"))).body else { return XCTFail() }
        let exact = event("gRoUp OmEgA", "Group Stage")
        guard case .visible(.scheduled(_, .group)) = try content(plan(exact)).body else { return XCTFail() }
    }

    func testPartialResultDoesNotHideTheLatestVictoryBetweenMatches() throws {
        let json = """
        {"event_id":"1","name":"Masters","status":"ongoing","recent":[
          {"vlr_match_id":"1","status":"completed","start_time":"2026-10-20T10:00:00Z",
           "teams":[{"name":"A","score":2},{"name":"B","score":1}]},
          {"vlr_match_id":"2","status":"completed","teams":[{"name":"C"}]}],
         "upcoming":[{"vlr_match_id":"3","status":"upcoming","start_time":"2026-10-21T10:00:00Z","teams":[]}]}
        """
        let response = try JSONDecoder().decode(EventResponse.self, from: Data(json.utf8))
        let event = try response.data(for: "1", favorites: [], at: now, timeZone: zone)
        guard case .visible(.between(let hero, _)) = try content(plan(event)).body else { return XCTFail() }
        XCTAssertEqual(hero.last.matchID, "1")
        XCTAssertEqual(hero.next.id, "3")
        let past = EventWidgetData(event: event.event, matches: event.matches.filter { $0.phase != .upcoming },
                                   groups: [], prizes: [], detail: nil)
        guard case .visible(.gap(_, let list)) = try content(plan(past)).body else { return XCTFail() }
        XCTAssertEqual(list.rows.map(\.fixture.id), ["2", "1"])
    }

    func testExpiryAndResultCutoffReprojectAtExactBoundary() throws {
        let event = try data("3122")
        let fixture = event.matches.first { $0.fixture.id == "777919" }!.fixture
        let start = try XCTUnwrap(fixture.start)
        let upcoming = EventWidgetData(event: event.event, matches: [.init(fixture: fixture, phase: .upcoming)], groups: [], prizes: [], detail: nil)
        guard case .visible(.scheduled) = try content(plan(upcoming, at: start.addingTimeInterval(21_600))).body else { return XCTFail() }
        guard case .visible(.gap) = try content(plan(upcoming, at: start.addingTimeInterval(21_601))).body else { return XCTFail() }
        XCTAssertEqual(plan(upcoming, at: start.addingTimeInterval(21_601)).refreshAfter, start.addingTimeInterval(28_801))
        let scheduledPlan = plan(event, at: widgetInstant("2026-10-21T15:55:00Z")!)
        let expired = try XCTUnwrap(scheduledPlan.entries.first { $0.date == widgetInstant("2026-10-21T22:00:01Z") })
        guard case .content(let expiredContent) = expired.content, case .visible(.scheduled(let afterExpiry, _)) = expiredContent.body else {
            return XCTFail()
        }
        XCTAssertEqual(afterExpiry.fixture.id, "777925")
        let laterExpiry = try XCTUnwrap(scheduledPlan.entries.first { $0.date == widgetInstant("2026-10-22T00:30:01Z") })
        guard case .content(let laterContent) = laterExpiry.content,
              case .visible(.scheduled(let laterHero, _)) = laterContent.body else { return XCTFail() }
        XCTAssertNotEqual(laterHero.fixture.id, "777925")
        XCTAssertEqual(Set(scheduledPlan.entries.map(\.date)).count, scheduledPlan.entries.count)
        XCTAssertTrue(scheduledPlan.entries.allSatisfy { $0.date <= widgetInstant("2026-10-22T15:55:00Z")! })
        let live = EventWidgetData(event: event.event, matches: [.init(fixture: fixture, phase: .live(nil))], groups: [], prizes: [], detail: nil)
        let livePlan = plan(live, at: now, fetchedAt: now)
        XCTAssertTrue(livePlan.entries.contains { $0.date == now.addingTimeInterval(10_801) })
        guard case .visible(.live) = try content(plan(live, at: now.addingTimeInterval(10_800), fetchedAt: now)).body else { return XCTFail() }
        guard case .visible(.gap) = try content(plan(live, at: now.addingTimeInterval(10_801), fetchedAt: now)).body else { return XCTFail() }
        let lastFixture = EventWidgetFixture(id: "last", participants: fixture.participants, start: now.addingTimeInterval(-43_199), day: WidgetDay("2026-10-20"), round: "Final", stage: "Playoffs", format: nil)
        let result = EventWidgetData(event: event.event, matches: [.init(fixture: lastFixture, phase: .completed(.init(team: 1, opponent: 2))), .init(fixture: fixture, phase: .upcoming)], groups: [], prizes: [], detail: nil)
        let resultPlan = plan(result)
        guard case .visible(.between(let hero, _)) = try content(resultPlan).body else { return XCTFail() }
        XCTAssertEqual(hero.last.score.text, "2–1")
        XCTAssertEqual(resultPlan.refreshAfter, now.addingTimeInterval(1))
        let cutoff = try XCTUnwrap(resultPlan.entries.first { $0.date == now.addingTimeInterval(1) })
        guard case .content(let after) = cutoff.content, case .visible(.scheduled) = after.body else { return XCTFail() }
        guard case .hidden(.scheduled) = try content(plan(result, hidden: true)).body else { return XCTFail() }
    }

    func testHiddenFinishedListsAreNeutralAndCurrentConfigurationWins() throws {
        let event = try data("2766")
        let hidden = try content(plan(event, hidden: true))
        guard case .hidden(.finished(let ended, let list)) = hidden.body else { return XCTFail() }
        XCTAssertEqual(ended.prizePool, "$2,250,000")
        XCTAssertEqual(list.rows.count, 3)
        XCTAssertTrue(list.rows.allSatisfy { $0.phase == .ended })
        let midnight = widgetInstant("2026-10-19T00:00:00Z")!
        let overnight = plan(event, at: widgetInstant("2026-10-18T23:55:00Z")!, hidden: true)
        let boundary = try XCTUnwrap(overnight.entries.first { $0.date == midnight })
        guard case .content(let boundaryContent) = boundary.content,
              case .hidden(.finished(_, let midnightList)) = boundaryContent.body else { return XCTFail() }
        let row = EventWidgetText.row(try XCTUnwrap(midnightList.rows.first), heading: midnightList.heading,
                                     now: midnight, locale: locale, timeZone: zone)
        XCTAssertEqual(row.day, "Yesterday")

        let mediumLogos = hidden.logoSources(large: false)
        XCTAssertEqual(mediumLogos, [event.event.logo!])
        let record = FavoriteWidgetRecord(key: .init(entityID: "2766", clientID: "old"), fetchedAt: now, value: event, origin: .fresh)
        let wrongClient = EventWidgetEngine.plan(record, selectedEventID: "2766", source: source("2766"), at: now, timeZone: zone)
        XCTAssertEqual(wrongClient.entries[0].content, .placeholder(eventID: "2766"))
        let removed = EventWidgetEngine.plan(record, selectedEventID: "2766", source: source("3122"), at: now, timeZone: zone)
        XCTAssertEqual(removed.entries[0].content, .setup(.chooseEvent))
        XCTAssertNil(removed.refreshAfter)
        XCTAssertEqual(EventWidgetEngine.plan(nil, selectedEventID: nil, source: nil, at: now, timeZone: zone).entries[0].content, .setup(.noFavorites))
    }

    func testScheduleBoundariesAndRefreshCapsUseEveryEligibleStart() throws {
        let event = try data("3122")
        let start = widgetInstant("2026-10-21T12:00:00Z")!
        let first = EventWidgetFixture(id: "a", participants: .init(left: .team(.init(id: "a", name: "Alpha")), right: .undecided),
            start: start, day: WidgetDay("2026-10-21"), round: "Round", stage: "Group Stage", format: nil)
        let later = EventWidgetFixture(id: "b", participants: .init(left: .team(.init(id: "b", name: "Beta")), right: .undecided),
            start: start.addingTimeInterval(7_200), day: first.day, round: "Round", stage: "Group Stage", format: nil)
        let scheduled = EventWidgetData(event: event.event, matches: [.init(fixture: first, phase: .upcoming), .init(fixture: later, phase: .upcoming)], groups: [], prizes: [], detail: nil)
        let before = start.addingTimeInterval(-1)
        let result = plan(scheduled, at: before, teams: ["b"])
        XCTAssertEqual(result.refreshAfter, start)
        guard case .content(let kickoff) = result.entries.first(where: { $0.date == start.addingTimeInterval(7_200) })?.content,
              case .visible(.scheduled(let hero, _)) = kickoff.body else { return XCTFail() }
        XCTAssertEqual(hero.fixture.id, "b")
        let regular = plan(scheduled, at: before)
        guard case .content(let due) = regular.entries.first(where: { $0.date == start })?.content,
              case .visible(.scheduled(let next, _)) = due.body else { return XCTFail() }
        XCTAssertEqual(WidgetKickoff.make(start: next.fixture.start, now: start, locale: locale, timeZone: zone), .delayed("12:00\u{202F}PM"))
        XCTAssertEqual(plan(scheduled, at: start).refreshAfter, start.addingTimeInterval(900))
        XCTAssertEqual(plan(scheduled, at: start.addingTimeInterval(-86_400)).refreshAfter, start.addingTimeInterval(-84_600))
        XCTAssertEqual(plan(scheduled, at: start.addingTimeInterval(-86_401)).refreshAfter, start.addingTimeInterval(-79_201))
        let early = plan(scheduled, at: start.addingTimeInterval(-172_800))
        for boundary in ["2026-10-20T00:00:00Z", "2026-10-21T00:00:00Z", "2026-10-21T12:00:00Z"] {
            XCTAssertTrue(early.entries.contains { $0.date == widgetInstant(boundary) }, boundary)
        }
        let overdue = widgetInstant("2026-10-21T16:01:00Z")!
        XCTAssertEqual(plan(event, at: overdue, teams: ["4915"]).refreshAfter, widgetInstant("2026-10-21T16:16:00Z"))
        let staleDate = widgetInstant("2026-10-21T22:00:01Z")!
        let stale = EventWidgetData(event: event.event, matches: event.matches.filter {
            $0.phase != .upcoming || $0.fixture.id == "777919" || ($0.fixture.start ?? .distantFuture) > staleDate
        }, groups: event.groups, prizes: [], detail: nil)
        XCTAssertEqual(plan(stale, at: staleDate).refreshAfter, widgetInstant("2026-10-21T22:30:01Z"))
        let hidden = try content(plan(scheduled, at: before, hidden: true, teams: ["b"]))
        guard case .hidden(.scheduled(_, let rows)) = hidden.body else { return XCTFail() }
        XCTAssertEqual(rows.rows, [])
    }

    func testGroupWindowIncludesSixthFavoriteAndAmbiguousFallbackHasNoTable() throws {
        let base = try data("2977")
        var groups = base.groups
        let first = groups[0]
        let rows = first.standings.enumerated().map { index, row in
            EventWidgetStanding(team: .init(id: "row-\(index)", name: row.team.name, logo: row.team.logo),
                wins: row.wins, losses: row.losses, ties: row.ties, mapDifference: row.mapDifference)
        }
        groups[0] = .init(name: first.name, standings: rows)
        let fixture = EventWidgetFixture(id: "next", participants: .init(left: .team(rows[0].team), right: .team(rows[1].team)),
            start: now.addingTimeInterval(3_600), day: nil, round: first.name, stage: "Group Stage", format: nil)
        let event = EventWidgetMetadata(id: "2977", title: "Event", logo: nil, location: "", prizePool: nil, dates: base.event.dates, reportedStatus: .ongoing)
        let facts = EventWidgetData(event: event, matches: [.init(fixture: fixture, phase: .upcoming)], groups: groups, prizes: [], detail: nil)
        guard case .visible(.scheduled(_, .group(let table))) = try content(plan(facts, teams: ["row-5"])).body else { return XCTFail() }
        XCTAssertEqual(table.rows.map(\.rank), [2, 3, 4, 5, 6])
        XCTAssertEqual(table.rows.last?.isFavorite, true)
        let otherRound = EventWidgetFixture(id: fixture.id, participants: fixture.participants, start: fixture.start, day: nil, round: "Week 3", stage: "Group Stage", format: nil)
        let ambiguous = EventWidgetData(event: event, matches: [.init(fixture: otherRound, phase: .upcoming)],
            groups: [groups[0], .init(name: "Other", standings: rows)], prizes: [], detail: nil)
        guard case .visible(.scheduled(_, .matches)) = try content(plan(ambiguous)).body else { return XCTFail() }
    }

    func testLiveEventKeepsMapOrderAndLeftSideScores() throws {
        let json = """
        {"event_id":"1","name":"Masters","status":"ongoing","live":[
          {"vlr_match_id":"754737","status":"live","best_of":5,"teams":[{"name":"LOUD"},{"name":"Team Vitality"}],
           "maps":[{"number":2,"name":"Bind","scores":[8,13],"status":"completed","winner":1},
                   {"number":1,"name":"Ascent","scores":[13,11],"status":"completed","winner":0},
                   {"number":3,"name":"Split","scores":[7,5],"status":"live"}]}]}
        """
        let response = try JSONDecoder().decode(EventResponse.self, from: Data(json.utf8))
        let event = try response.data(for: "1", favorites: [], at: now, timeZone: zone)
        XCTAssertEqual(event.matches.first?.fixture.format, .bo5)
        XCTAssertEqual(event.detail?.maps.map(\.score?.text), ["13–11", "8–13", "7–5"])
        XCTAssertEqual(event.detail?.maps.map(\.status), [.won, .lost, .live])
    }

    func testRefreshKeepsFavoritesLocalAndUsesInlineMaps() async throws {
        let bytes = Data("""
        {"event_id":"3122","name":"Masters","status":"ongoing","live":[
            {"id":"bracket","vlr_match_id":"777919","status":"live","best_of":3,
             "teams":[{"name":"A","vlr_team_id":"1","score":1},{"name":"B","score":0}],
             "maps":[{"number":1,"name":"Bind","status":"completed","scores":[13,9],"winner":0}]}],
         "upcoming":[{"id":"123","vlr_match_id":"bad","status":"upcoming","teams":[{},{}]},
                     {"status":"tbd","teams":[{},{}]},{"status":"tbd","teams":[{},{}]}],
         "groups":[{"name":"A","rows":[{"rank":1,"team":{"name":"A"},"wins":2,"losses":1,"map_difference":1}]}],
         "placements":[{"place":1,"place_to":1,"team":{"name":"A"}}]}
        """.utf8)
        let recorder = EventRequestRecorder(bytes: bytes)
        let api = WidgetAPIClient(baseURL: URL(string: "https://fixture.invalid")!, authorization: "fixture-token") { request in
            await recorder.load(request)
        }
        let store = FavoriteWidgetStore<EventWidgetData>(namespace: .event, directory: nil, now: { self.now })
        let service = EventWidgetRefreshService(api: api, store: store)
        let fetched = await service.refresh(eventID: "3122", source: source("3122", teams: ["2", "1", "1", "invalid"]), at: now, timeZone: zone)
        let matches = try XCTUnwrap(fetched?.value.matches)
        XCTAssertEqual(Set(matches.map(\.fixture.id)).count, 4)
        let eventURL = VLRWidgetContract.detailsURL(kind: "event", id: "3122")
        for match in matches.dropFirst() {
            XCTAssertEqual(favoriteMatchURL(match.fixture.id, fallback: eventURL), eventURL)
        }
        XCTAssertEqual(fetched?.value.detail?.matchID, "777919")
        XCTAssertEqual(fetched?.value.detail?.maps.first?.status, .won)
        XCTAssertEqual(fetched?.value.groups.first?.standings.first?.wins, 2)
        XCTAssertEqual(fetched?.value.prizes.first?.position, "1st")
        let paths = await recorder.paths
        XCTAssertEqual(paths, ["/api/v1/widgets/events/3122"])
        let headers = await recorder.headers
        XCTAssertEqual(headers, ["fixture-token|dev.staticvar.vlr|true"])
        let invalid = await service.refresh(eventID: "removed", source: source("3122"), at: now, timeZone: zone)
        XCTAssertNil(invalid)
    }
}

private actor EventRequestRecorder {
    let bytes: Data
    var paths: [String] = []
    var headers: [String] = []
    init(bytes: Data) { self.bytes = bytes }
    func load(_ request: URLRequest) -> (Data, HTTPURLResponse) {
        let url = request.url!
        paths.append(url.path + (url.query.map { "?" + $0 } ?? ""))
        headers.append((request.value(forHTTPHeaderField: "Authorization") ?? "") + "|" + (request.value(forHTTPHeaderField: "app-name") ?? "") + "|" + String(request.value(forHTTPHeaderField: "Accept-Language") != nil))
        return (bytes, HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!)
    }
}

@available(iOS 17.0, *)
extension EventWidgetTests {
    struct RenderCase {
        let name: String
        let content: EventWidgetEntryContent
        let value: String?
        var lead: String? = nil
        var day: String? = nil
        var context: String? = nil
    }

    func renderCases() throws -> [RenderCase] {
        let champions = try data("2766")
        let final = try XCTUnwrap(champions.matches.last)
        let pair = final.fixture.participants
        func fixture(_ id: String, _ offset: TimeInterval?, round: String = "Grand Final", pair: WidgetMatchPair? = nil, format: WidgetSeriesFormat? = .bo5) -> EventWidgetFixture {
            .init(id: id, participants: pair ?? final.fixture.participants, start: offset.map { now.addingTimeInterval($0) },
                  day: WidgetDay("2026-10-20"), round: round, stage: "Playoffs", format: format)
        }
        let next = fixture("2", 21_600, round: "Lower Final")
        let later = [fixture("row-1", 32_400, round: "Lower Round 3"), fixture("row-2", 86_400, round: "Lower Final", pair: .init(left: .undecided, right: pair.right)),
                     fixture("row-3", 172_800, pair: .init(left: .undecided, right: .undecided))]
        let upcoming = EventMatchList(heading: .upNext, rows: later.map { .init(fixture: $0, phase: .upcoming) })
        let today = EventMatchList(heading: .today, rows: [
            .init(fixture: fixture("earlier-1", -14_400, round: "Lower Round 2"), phase: .completed(.init(team: 2, opponent: 1))),
            .init(fixture: fixture("earlier-2", -3_600, round: "Lower Round 2"), phase: .completed(.init(team: 1, opponent: 2))),
            .init(fixture: later[0], phase: .upcoming),
        ])
        let earlier = EventMatchList(heading: .earlier, rows: Array(champions.matches.dropLast().suffix(3).reversed()))
        let neutralToday = EventNeutralList(heading: .today, rows: today.rows.enumerated().map { .init(fixture: $0.element.fixture, phase: $0.offset < 2 ? .ended : .upcoming) })
        let neutralEarlier = EventNeutralList(heading: .earlier, rows: earlier.rows.map { .init(fixture: $0.fixture, phase: .ended) })
        let header = EventWidgetHeader(eventID: "2766", title: "Champions 2026", logo: champions.event.logo,
            subtitle: .stage("Playoffs", location: "Shanghai"), progress: .fraction(0.82), hasLiveMatch: false)
        func visible(_ name: String, _ state: EventVisibleState, _ value: String?, lead: String? = nil, day: String? = nil, context: String? = nil,
                     live: Bool = false, subtitle: EventWidgetSubtitle? = nil, progress: EventWidgetProgress? = nil) -> RenderCase {
            let header = EventWidgetHeader(eventID: header.eventID, title: header.title, logo: header.logo, subtitle: subtitle ?? header.subtitle,
                                           progress: progress ?? header.progress, hasLiveMatch: live)
            return .init(name: name, content: .content(.init(header: header, body: .visible(state))), value: value, lead: lead, day: day, context: context)
        }
        func hidden(_ name: String, _ state: EventHiddenState, _ value: String, live: Bool = false, finished: Bool = false) -> RenderCase {
            let header = EventWidgetHeader(eventID: header.eventID, title: header.title, logo: header.logo,
                subtitle: finished ? .ended(champions.event.dates.endInclusive, location: "Shanghai") : header.subtitle,
                progress: finished ? .complete : header.progress, hasLiveMatch: live)
            return .init(name: name, content: .content(.init(header: header, body: .hidden(state))), value: value)
        }
        func maps(_ index: Int?, between: Bool = false, long: Bool = false) -> [WidgetMap] {
            let names = ["Ascent", "Sunset", "Haven", "Lotus", long ? "Extraordinarily Long Map Name" : "Split"]
            return names.enumerated().map { offset, name in
                let live = !between && offset == index
                let completed = offset < (index ?? 0)
                let won = offset % 2 == 0
                return .init(name: name, pick: .decider, status: live ? .live : completed ? (won ? .won : .lost) : .next,
                    score: live ? .init(team: 6, opponent: 4) : completed ? .init(team: won ? 13 : 9, opponent: won ? 9 : 13) : nil)
            }
        }
        let grand = fixture("3", -3_600)
        let live = EventLiveHero(fixture: grand, score: .init(team: 2, opponent: 1), maps: Array(maps(2).prefix(3)), otherLiveCount: 0)
        let lastFixture = fixture("4", -3_600, round: "Lower Round 3")
        let victory = try XCTUnwrap(EventWidgetVictory(match: .init(fixture: lastFixture, phase: .completed(.init(team: 1, opponent: 2)))))
        let between = EventBetweenHero(last: victory, next: fixture("tomorrow", 86_400))
        let finished = try content(plan(champions))
        let unconfirmed = EventFinishedHero.unconfirmed(.init(end: champions.event.dates.endInclusive, prizePool: champions.event.prizePool))
        let empty = EventMatchList(heading: .upNext, rows: [])
        var cases: [RenderCase] = [
            RenderCase(name: "gallery-sample", content: .content(EventWidgetEngine.sample(at: now)), value: "2:14\u{202F}PM",
                lead: "First match", day: "Today"),
            visible("01-first-match", .scheduled(.first(fixture("1", 172_800, round: "Upper Round 1")), .matches(upcoming)), "12:00\u{202F}PM",
                lead: "First match", day: "Thu, Oct 22", context: "LOUD vs Team Vitality · Upper Round 1",
                subtitle: .starts(WidgetDay("2026-10-22"), location: "São Paulo"), progress: .empty),
            visible("01-first-unknown-time", .scheduled(.first(fixture("first-unknown", nil, round: "Upper Round 1")), .matches(upcoming)), "TBD",
                lead: "First match", context: "LOUD vs Team Vitality · Upper Round 1"),
            visible("02-up-next", .scheduled(.next(next), .matches(upcoming)), "6:00\u{202F}PM",
                lead: "LOUD vs Team Vitality", day: "Today"),
            visible("03-undecided", .scheduled(.next(fixture("tbd", 21_600, pair: .init(left: pair.left, right: .undecided))), .matches(upcoming)), "6:00\u{202F}PM"),
            visible("04-live-today", .live(live, today), "2–1", lead: "LOUD vs Team Vitality", context: "Grand Final · Bo5", live: true),
            visible("05-two-live", .live(.init(fixture: grand, score: .init(team: 1, opponent: 0), maps: Array(maps(1).prefix(3)), otherLiveCount: 1), today), "1–0", live: true),
            visible("06-result-right-winner", .between(between, upcoming), "2–1", lead: "Team Vitality beat LOUD",
                context: "Lower Round 3 · Next: Tomorrow, 12\u{202F}PM"),
            RenderCase(name: "07-final-standings", content: .content(finished), value: "LOUD"),
            visible("07-winner-fallback", .finished(.champion(victory.winner, final: victory), .matches(earlier)), victory.winner.name),
            visible("07-winner-unavailable", .finished(unconfirmed, .matches(earlier)), "Oct 18", lead: "Event ended",
                context: "Winner not listed · $2,250,000 prize pool"),
            visible("08-not-listed", .gap(.notListed(start: WidgetDay("2027-02-20")), empty), "Feb 20", subtitle: .dates(.init(start: WidgetDay("2027-02-20"), endInclusive: WidgetDay("2027-03-03")), location: "Seoul"), progress: .empty),
            visible("08-active-gap", .gap(.nextUnlisted, earlier), "TBD"),
            visible("09-delayed", .scheduled(.next(fixture("late", -1, round: "Lower Final")), .matches(upcoming)), "Any minute",
                lead: "LOUD vs Team Vitality", context: "Was due 11:59\u{202F}AM · Lower Final"),
            hidden("10-live-hidden-today", .live(.init(fixture: grand), neutralToday), "Live now", live: true),
            hidden("11-finished-hidden-earlier", .finished(.init(end: champions.event.dates.endInclusive, prizePool: champions.event.prizePool), neutralEarlier), "Oct 18", finished: true),
            RenderCase(name: "12-choose-event", content: .setup(.chooseEvent), value: nil),
            RenderCase(name: "12-no-favorites", content: .setup(.noFavorites), value: nil),
            RenderCase(name: "12-placeholder", content: .placeholder(eventID: "2766"), value: nil),
            visible("bo5-map2", .live(.init(fixture: grand, score: .init(team: 1, opponent: 0), maps: maps(1), otherLiveCount: 0), earlier), "1–0", live: true),
            visible("bo5-map4", .live(.init(fixture: grand, score: .init(team: 2, opponent: 1), maps: maps(3), otherLiveCount: 0), earlier), "2–1", live: true),
            visible("bo5-map5-decider", .live(.init(fixture: grand, score: .init(team: 2, opponent: 2), maps: maps(4), otherLiveCount: 0), earlier), "2–2", live: true),
            visible("bo5-between-maps", .live(.init(fixture: grand, score: .init(team: 2, opponent: 1), maps: maps(3, between: true), otherLiveCount: 0), earlier), "2–1", live: true),
            visible("live-missing-score-details", .live(.init(fixture: grand, score: nil, maps: [], otherLiveCount: 0), today), "–", live: true),
            visible("tbd-pair", .scheduled(.next(fixture("unknown", nil, pair: .init(left: .undecided, right: .undecided))), .matches(upcoming)), "TBD"),
            visible("long-map-name", .live(.init(fixture: grand, score: .init(team: 2, opponent: 2), maps: maps(4, long: true), otherLiveCount: 0), earlier), "2–2", live: true),
            hidden("hidden-up-next", .scheduled(.next(next), .init(heading: .upNext, rows: later.map { .init(fixture: $0, phase: .upcoming) })), "6:00\u{202F}PM"),
            hidden("hidden-active-gap", .gap(.nextUnlisted, neutralEarlier), "TBD"),
        ]
        let grouped = try content(plan(data("3122"), teams: ["4915"]))
        cases.append(.init(name: "group-table", content: .content(grouped), value: "6:30\u{202F}PM"))
        let activeEvent = EventWidgetMetadata(id: champions.event.id, title: champions.event.title, logo: champions.event.logo,
            location: champions.event.location, prizePool: champions.event.prizePool, dates: champions.event.dates, reportedStatus: .ongoing)
        let stale = EventWidgetData(event: activeEvent, matches: [.init(fixture: grand, phase: .live(nil))], groups: [], prizes: [], detail: nil)
        cases.append(.init(name: "expired-hero", content: .content(try content(plan(stale, fetchedAt: now.addingTimeInterval(-10_801)))), value: "TBD"))
        let longPair = WidgetMatchPair(left: .team(.init(id: nil, name: "Extraordinarily Long Championship Team Name")), right: .team(.init(id: nil, name: "Another Very Long Esports Team Name")))
        cases.append(visible("long-names", .scheduled(.next(fixture("long", 3_600, round: "Extraordinarily Long Lower Bracket Final Round", pair: longPair)), .matches(upcoming)), "1:00\u{202F}PM"))
        return cases
    }

    func testHeroTextAndNeutralRowsHaveLiteralExpectedValues() throws {
        let cases = try renderCases()
        for scenario in cases {
            guard case .content(let content) = scenario.content else { continue }
            let text: EventWidgetHeroText
            switch content.body {
            case .visible(let state): text = .make(state, now: now, locale: locale, timeZone: zone)
            case .hidden(let state): text = .make(state, now: now, locale: locale, timeZone: zone)
            }
            XCTAssertEqual(text.value, scenario.value, scenario.name)
            let expectedURL = scenario.name == "gallery-sample" ? VLRWidgetContract.appURL
                : VLRWidgetContract.detailsURL(kind: "event", id: content.header.eventID)
            XCTAssertEqual(scenario.content.widgetURL, expectedURL, scenario.name)
            if let lead = scenario.lead {
                XCTAssertEqual(text.lead, lead, scenario.name)
                XCTAssertEqual(text.day, scenario.day, scenario.name)
            }
            if let context = scenario.context {
                XCTAssertEqual(text.beside.map { EventWidgetText.join([$0.round, $0.format]) } ?? text.context, context, scenario.name)
            }
            if scenario.name == "gallery-sample" {
                guard case .visible(.scheduled(_, .matches(let list))) = content.body else { return XCTFail() }
                XCTAssertEqual(content.header.subtitle, .stage("Playoffs", location: ""))
                XCTAssertEqual(list.heading, .upNext)
                XCTAssertEqual(list.rows.map(\.fixture.id), ["sample-1", "sample-2", "sample-3"])
                XCTAssertEqual(content.logoSources(large: true), [])
            }
            if scenario.name == "bo5-map5-decider" {
                XCTAssertEqual(WidgetMapPills.visible(text.maps).count, 5)
                XCTAssertEqual(WidgetMapPills.visible(text.maps).map { WidgetMapPills.text($0, compact: true, locale: locale) }, ["13–9", "9–13", "13–9", "9–13", "Split 6–4"])
            }
            if case .hidden(.live(_, let list)) = content.body {
                XCTAssertEqual(text.lead, "LOUD vs Team Vitality")
                XCTAssertEqual(text.context, "Scores hidden · Grand Final")
                XCTAssertEqual(text.maps, [])
                let row = EventWidgetText.row(list.rows[0], heading: list.heading, now: now, locale: locale, timeZone: zone)
                XCTAssertEqual(row.day, "Ended")
                XCTAssertNil(row.leftScore)
                XCTAssertNil(row.rightScore)
                XCTAssertNil(row.loser)
            }
        }
        XCTAssertEqual(EventWidgetText.integer(-3, locale: locale, signed: true), "−3")
        XCTAssertEqual(EventWidgetEntryContent.placeholder(eventID: "2766").widgetURL, VLRWidgetContract.detailsURL(kind: "event", id: "2766"))
        XCTAssertEqual(EventWidgetEntryContent.setup(.chooseEvent).widgetURL, VLRWidgetContract.appURL)
        XCTAssertEqual(EventWidgetEntryContent.placeholder(eventID: nil).widgetURL, VLRWidgetContract.appURL)
    }

    func testHeroTapTargetsAcrossVisibleAndHiddenStates() throws {
        let cases = try renderCases()
        let sample = EventWidgetEngine.sample(at: now)
        XCTAssertEqual(sample.heroURL, sample.widgetURL)
        let targets = [
            "01-first-match": "https://valesports.app/match/1",
            "02-up-next": "https://valesports.app/match/2",
            "04-live-today": "https://valesports.app/match/3",
            "06-result-right-winner": "https://valesports.app/match/4",
        ]
        for (name, target) in targets {
            let scenario = try XCTUnwrap(cases.first { $0.name == name })
            guard case .content(let content) = scenario.content else { return XCTFail(name) }
            XCTAssertEqual(content.heroURL.absoluteString, target, name)
        }
        let champion = try content(plan(data("2766")))
        XCTAssertEqual(champion.heroURL, VLRWidgetContract.detailsURL(kind: "team", id: "6961"))
        for scenario in cases {
            guard case .content(let content) = scenario.content else { continue }
            switch content.body {
            case .hidden(.scheduled(let hero, _)):
                XCTAssertEqual(content.heroURL, validWidgetID(hero.fixture.id) ? VLRWidgetContract.matchURL(id: hero.fixture.id) : content.widgetURL, scenario.name)
            case .hidden(.live(let hero, _)):
                XCTAssertEqual(content.heroURL, validWidgetID(hero.fixture.id) ? VLRWidgetContract.matchURL(id: hero.fixture.id) : content.widgetURL, scenario.name)
            case .visible(.gap), .hidden(.gap), .hidden(.finished), .visible(.finished(.unconfirmed, _)):
                XCTAssertEqual(content.heroURL, content.widgetURL, scenario.name)
            default: break
            }
        }
    }

    @MainActor
    func testEventWidgetRendersEveryStateInLightDarkAndTint() throws {
        let directory = ProcessInfo.processInfo.environment["VLR_RENDER_DIR"].map { URL(fileURLWithPath: $0).appendingPathComponent("event") }
        if let directory { try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true) }
        for scenario in try renderCases() {
            for (familyName, family, height) in [("medium", WidgetFamily.systemMedium, CGFloat(158)), ("large", .systemLarge, 354)] {
                for mode in ["light", "dark", "tint"] {
                    let view = EventWidgetView(entry: .init(date: now, content: scenario.content), familyOverride: family, tintedOverride: mode == "tint")
                        .frame(width: 338, height: height)
                        .background(mode == "tint" ? Color(red: 0.20, green: 0.30, blue: 0.50) : PrismWidgetPalette.background(for: mode == "dark" ? .dark : .light))
                        .environment(\.colorScheme, mode == "dark" ? .dark : .light).environment(\.locale, locale).environment(\.timeZone, zone)
                    let renderer = ImageRenderer(content: view)
                    renderer.scale = 3
                    let image = try XCTUnwrap(renderer.uiImage)
                    XCTAssertEqual(image.size, CGSize(width: 338, height: height))
                    let filename = "\(familyName)-\(scenario.name)-\(mode).png"
                    if let directory { try XCTUnwrap(image.pngData()).write(to: directory.appendingPathComponent(filename)) }
                    let attachment = XCTAttachment(image: image)
                    attachment.name = filename
                    attachment.lifetime = .keepAlways
                    add(attachment)
                }
            }
        }
    }

    @MainActor
    func testEventWidgetRendersEveryLocaleWithLongNames() throws {
        let scenario = try XCTUnwrap(renderCases().first { $0.name == "long-names" })
        let directory = ProcessInfo.processInfo.environment["VLR_RENDER_DIR"].map { URL(fileURLWithPath: $0).appendingPathComponent("event") }
        if let directory { try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true) }
        for identifier in ["en_US", "de_DE", "es_ES", "fr_FR", "hi_IN", "ko_KR", "pt_BR", "ru_RU", "tr_TR"] {
            for (familyName, family, height) in [("medium", WidgetFamily.systemMedium, CGFloat(158)), ("large", .systemLarge, 354)] {
                let view = EventWidgetView(entry: .init(date: now, content: scenario.content), familyOverride: family)
                    .frame(width: 338, height: height).background(Color.white)
                    .environment(\.colorScheme, .light).environment(\.locale, Locale(identifier: identifier)).environment(\.timeZone, TimeZone(identifier: "Asia/Kolkata")!)
                let renderer = ImageRenderer(content: view)
                renderer.scale = 3
                let image = try XCTUnwrap(renderer.uiImage)
                let filename = "\(familyName)-locale-\(identifier).png"
                if let directory { try XCTUnwrap(image.pngData()).write(to: directory.appendingPathComponent(filename)) }
            }
        }
    }
}

@available(iOS 17.0, *)
final class EventWidgetIntentTests: XCTestCase {
    func testPickerDecodesOptionalLogosAndKeepsRowsWithoutImages() async throws {
        let values = try JSONDecoder().decode([WidgetFavoriteEvent].self, from: Data("""
        [{"id":"2","name":"Masters","logo":"https://invalid.test/logo"},
         {"id":"1","name":"Champions","logo":null}, {"id":"3","name":"Legacy"}]
        """.utf8))
        XCTAssertEqual(values[0].logo, "https://invalid.test/logo")
        XCTAssertNil(values[1].logo)
        XCTAssertNil(values[2].logo)
        let entities = try await FavoriteEventQuery(loadEvents: { values }).suggestedEntities()
        XCTAssertEqual(entities.map(\.name), ["Champions", "Legacy", "Masters"])
        XCTAssertTrue(entities.allSatisfy { $0.displayRepresentation.image == nil })
    }

    func testPickerResolvesCurrentDirectFavoritesOnly() async throws {
        let query = FavoriteEventQuery(loadEvents: { [.init(id: "2", name: "Masters"), .init(id: "1", name: "Champions")] })
        let suggested = try await query.suggestedEntities()
        XCTAssertEqual(suggested.map(\.name), ["Champions", "Masters"])
        let resolved = try await query.entities(for: ["gone", "2"])
        XCTAssertEqual(resolved.map(\.id), ["2"])
        let removed = FavoriteEventQuery(loadEvents: { [] })
        let none = try await removed.entities(for: ["2"])
        XCTAssertEqual(none.map(\.id), [])
    }
}
