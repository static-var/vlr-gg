import XCTest
import SwiftUI
import WidgetKit

@available(iOS 17.0, *)
final class TeamWidgetTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_792_152_000)
    private let locale = Locale(identifier: "en_US")
    private let zone = TimeZone(secondsFromGMT: 0)!

    func testKickoffShowsStartTimeWithRelativeDay() {
        let cases: [(TimeInterval?, WidgetKickoff)] = [
            (8_040, .scheduled(day: "Today", time: "2:14\u{202F}PM")),
            (1, .scheduled(day: "Today", time: "12:00\u{202F}PM")),
            (86_400, .scheduled(day: "Tomorrow", time: "12:00\u{202F}PM")),
            (0, .delayed("12:00\u{202F}PM")),
            (nil, .unknown),
        ]
        for (offset, expected) in cases {
            XCTAssertEqual(WidgetKickoff.make(start: offset.map { now.addingTimeInterval($0) }, now: now, locale: locale, timeZone: zone), expected)
        }
        let start = widgetInstant("2026-10-22T20:00:00Z")!
        XCTAssertEqual(WidgetKickoff.make(start: start, now: now, locale: locale, timeZone: zone), .scheduled(day: "Thu, Oct 22", time: "8:00\u{202F}PM"))
        XCTAssertEqual(WidgetKickoff.make(start: start, now: now, locale: Locale(identifier: "de_DE"), timeZone: zone), .scheduled(day: "Do. 22. Okt.", time: "20:00"))
        XCTAssertEqual(WidgetKickoff.make(start: now.addingTimeInterval(86_400), now: now, locale: Locale(identifier: "de_DE"), timeZone: zone),
            .scheduled(day: "Morgen", time: "12:00"))
    }

    func testRefreshPolicyForEveryWidgetState() throws {
        let live = try content(live: true)
        let idle = try content()
        func upcoming(_ offset: TimeInterval?) -> TeamWidgetEntryContent {
            var value = idle
            value.state = .upcoming(.init(id: "100", opponent: nil, start: offset.map { now.addingTimeInterval($0) }, event: "", stage: "", format: ""))
            return .content(value)
        }
        let cases: [(TeamWidgetEntryContent, TimeInterval?)] = [
            (.needsTeam(.chooseTeam), nil), (.needsTeam(.noFavorites), nil), (.placeholder(teamID: "2"), 900), (.content(live), 900), (.content(live.redacted()), 900),
            (upcoming(-1), 300), (upcoming(0), 300), (upcoming(60), 60), (upcoming(86_400), 1_800),
            (upcoming(86_401), 7_200), (upcoming(nil), 7_200), (.content(idle), 7_200), (.content(idle.redacted()), 7_200),
        ]
        for (entry, interval) in cases {
            XCTAssertEqual(TeamWidgetRefreshPolicy.date(for: entry, now: now), interval.map { now.addingTimeInterval($0) })
        }
    }

    func testHeroUsesEachRequestedLocaleIncludingRegionalIdentifiers() {
        let translations = ["en_US": "Any minute", "de_DE": "Jeden Moment", "es_ES": "En cualquier momento",
            "fr_FR": "D’un instant à l’autre", "hi_IN": "किसी भी पल", "ko_KR": "곧 시작", "pt_BR": "A qualquer momento",
            "pt_PT": "A qualquer momento", "ru_RU": "С минуты на минуту", "tr_TR": "Her an"]
        for (identifier, expected) in translations {
            let locale = Locale(identifier: identifier)
            XCTAssertEqual(WidgetKickoff.delayed("").hero(locale: locale), expected, identifier)
        }
    }

    func testTimelineAddsEntriesOnlyWhenTheDayLabelOrStateChanges() {
        func dates(_ start: Date?) -> [Date] { WidgetKickoff.timelineDates(start: start, now: now, timeZone: zone) }
        let midnight = Date(timeIntervalSince1970: 1_792_195_200)
        let today = now.addingTimeInterval(3_600)
        XCTAssertEqual(dates(today), [now, today])
        let tomorrow = now.addingTimeInterval(86_400)
        XCTAssertEqual(dates(tomorrow), [now, midnight, tomorrow])
        let later = now.addingTimeInterval(3 * 86_400)
        XCTAssertEqual(dates(later), [now, midnight.addingTimeInterval(86_400), midnight.addingTimeInterval(2 * 86_400), later])
        XCTAssertEqual(dates(midnight), [now, midnight])
        XCTAssertEqual(dates(nil), [now])
        XCTAssertEqual(dates(now), [now])
    }

    func testMatchTimesParseInstantsWithAndWithoutFractionalSeconds() throws {
        let whole = try XCTUnwrap(widgetInstant("2026-10-22T20:00:00Z"))
        let fractional = try XCTUnwrap(widgetInstant("2026-10-22T20:00:00.125Z"))
        XCTAssertEqual(fractional.timeIntervalSince(whole), 0.125, accuracy: 0.001)
        XCTAssertNil(widgetInstant("2026-10-15"))
    }

    func testResultDayKeepsItsCalendarDateInEveryTimeZone() throws {
        XCTAssertEqual(WidgetDay("2026-1-5"), WidgetDay("2026-01-05"))
        let day = try XCTUnwrap(WidgetDay("2026-10-15"))
        for identifier in ["America/Los_Angeles", "Asia/Tokyo"] {
            XCTAssertEqual(widgetDate(day, locale: locale, timeZone: try XCTUnwrap(TimeZone(identifier: identifier))), "Oct 15")
        }
    }

    func testLogoPrefetchUsesOnlyVisibleTeamsAndCancelsAtDeadline() async throws {
        var value = TeamWidgetContent.sample(at: now)
        let own = WidgetTeam(id: "2", name: "Sentinels", logo: "own")
        value = TeamWidgetContent(header: .init(team: own, rank: nil, region: nil, regionRank: nil), form: [],
            history: value.history.enumerated().map { index, row in
                .init(id: row.id, date: row.date, opponent: .init(id: row.opponent.id, name: row.opponent.name, logo: "history-\(index)"), result: row.result)
            }, state: .upcoming(.init(id: "100", opponent: .init(id: "1", name: "FNATIC", logo: "opponent"), start: nil, event: "", stage: "", format: "")))
        XCTAssertEqual(value.logoSources(large: false), ["own", "opponent"])
        XCTAssertEqual(value.logoSources(large: true), ["own", "opponent", "history-0", "history-1", "history-2", "history-3"])
        await WidgetLogoPrefetch.run(["own"], timeout: .milliseconds(10)) { sources in
            XCTAssertEqual(sources, ["own"])
            do {
                try await Task.sleep(for: .seconds(10))
                XCTFail("Prefetch must be cancelled")
            } catch { XCTAssertTrue(Task.isCancelled) }
        }
    }

    func testMappingKeepsTeamPerspectiveMapPicksAndOldestToNewestForm() throws {
        let content = try content(live: true, ownSecond: true)
        XCTAssertEqual(content.form, [.win, .win, .loss, .win, .win, .live])
        guard case .live(let series) = content.state else { return XCTFail("Expected live series") }
        XCTAssertEqual(series.score?.text, "1–1")
        XCTAssertEqual(series.fixture.opponent?.name, "FNATIC")
        XCTAssertEqual(series.maps.map(\.status), [.won, .lost, .live, .next])
        XCTAssertEqual(series.maps.map(\.score?.text), ["13–8", "9–13", "7–5", nil])
        XCTAssertEqual(series.maps.map(\.pick), [.team("SEN"), .opponent("FNC"), .decider, .decider])
        XCTAssertEqual(content.history.map(\.id), ["1", "2", "3", "4", "5"])
        XCTAssertEqual(content.header.rank, 4)
        let leftSide = try self.content(live: true)
        guard case .live(let reversed) = leftSide.state else { return XCTFail("Expected live series") }
        XCTAssertEqual(reversed.maps.map(\.score?.text), ["13–8", "9–13", "7–5", nil])
        let missingTeamTag = try self.content(live: true, ownTag: nil)
        guard case .live(let withoutTag) = missingTeamTag.state else { return XCTFail("Expected live series") }
        XCTAssertEqual(withoutTag.maps.first?.pick, .team("Sentinels"))
    }

    func testRedactionRemovesResultsSeriesScoresAndAllMapProgress() throws {
        let hidden = try content(live: true).redacted()
        XCTAssertEqual(hidden.form, Array(repeating: .neutral, count: 5) + [.live])
        XCTAssertEqual(hidden.historyRows.map(\.id), ["1", "2", "3", "4"])
        XCTAssertEqual(hidden.historyRows.map(\.result), Array(repeating: .hidden, count: 4))
        XCTAssertEqual(hidden.history.map(\.result), Array(repeating: .hidden, count: 5))
        guard case .liveHidden(let fixture) = hidden.state else { return XCTFail("Expected hidden live fixture") }
        XCTAssertEqual(fixture.opponent?.name, "FNATIC")
        let hero = TeamWidgetHero.make(hidden, now: now, locale: locale, timeZone: zone)
        XCTAssertEqual(hero.value, "Live now")
        XCTAssertEqual(hero.context, "Scores hidden · Bo3")
        XCTAssertEqual(hero.maps, [])
        XCTAssertFalse(hero.liveLabel)
        XCTAssertTrue(hero.liveContext)
        let idle = try content().redacted()
        XCTAssertEqual(TeamWidgetHero.make(idle, now: now, locale: locale, timeZone: zone).lead, "Last played Paper Rex")
        XCTAssertEqual(TeamWidgetHero.make(idle, now: now, locale: locale, timeZone: zone).value, "Oct 15")
    }

    func testMediumMapsKeepFinishedAndLiveMapsWithOnlyFirstNext() {
        let maps: [WidgetMap] = [
            .init(name: "Ascent", pick: .team("SEN"), status: .won, score: .init(team: 13, opponent: 10)),
            .init(name: "Haven", pick: .opponent("FNC"), status: .next, score: nil),
            .init(name: "Lotus", pick: .decider, status: .next, score: nil),
        ]
        XCTAssertEqual(WidgetMapPills.visible(maps).map(\.name), ["Ascent", "Haven"])
        XCTAssertEqual(WidgetMapPills.text(maps[1], compact: false, locale: locale), "Haven next")
        XCTAssertEqual(WidgetMapPills.text(maps[0], compact: true, locale: locale), "13–10")
        let bo5 = [
            maps[0],
            WidgetMap(name: "Icebox", pick: .opponent("FNC"), status: .lost, score: .init(team: 8, opponent: 13)),
            WidgetMap(name: "Split", pick: .team("SEN"), status: .live, score: .init(team: 7, opponent: 5)),
            maps[1], maps[2],
        ]
        XCTAssertEqual(WidgetMapPills.visible(bo5).map(\.name), ["Ascent", "Icebox", "Split", "Haven"])
    }

    func testUpcomingDelayedTBDAndEmptySeasonHeroCopy() throws {
        let base = try content()
        let fixture = TeamWidgetFixture(id: "100", opponent: nil, start: now.addingTimeInterval(19_800), event: "Masters London", stage: "Upper final", format: "Bo3")
        var value = base
        value.state = .upcoming(fixture)
        let hero = TeamWidgetHero.make(value, now: now, locale: locale, timeZone: zone)
        XCTAssertEqual(hero.lead, "Plays TBD · Today")
        XCTAssertEqual(hero.value, "5:30\u{202F}PM")
        XCTAssertEqual(hero.context, "Masters London · Upper final · Bo3")
        let delayed = TeamWidgetHero.make(value, now: now.addingTimeInterval(20_000), locale: locale, timeZone: zone)
        XCTAssertEqual(delayed.lead, "Plays TBD")
        XCTAssertEqual(delayed.value, "Any minute")
        XCTAssertEqual(delayed.context, "Was due 5:30\u{202F}PM · Masters London")
        value.state = .idle(nil)
        XCTAssertEqual(TeamWidgetHero.make(value, now: now, locale: locale, timeZone: zone).value, "No matches")
    }

    func testGallerySampleMatchesTheUpcomingDesign() {
        let sample = TeamWidgetContent.sample(at: now)
        let hero = TeamWidgetHero.make(sample, now: now, locale: locale, timeZone: zone)
        XCTAssertEqual(sample.header, TeamWidgetHeader(team: .init(id: "2", name: "Sentinels", tag: "SEN"),
            rank: 4, region: "Americas", regionRank: 1))
        XCTAssertEqual(sample.form, [.win, .win, .loss, .win, .win])
        XCTAssertEqual(hero.lead, "Plays FNATIC · Today")
        XCTAssertEqual(hero.value, "2:14\u{202F}PM")
        XCTAssertEqual(hero.context, "Masters London · Upper final · Bo3")
        XCTAssertEqual(sample.history.map(\.opponent.name), ["Paper Rex", "DRX", "G2 Esports", "FNATIC", "LOUD"])
        XCTAssertEqual(sample.history.map(\.result.score), ["2–1", "2–0", "1–2", "2–1", "2–0"])
    }

    func testTapTargetsStayOnTeamOrMatchWhenScoresAreHidden() throws {
        var upcoming = TeamWidgetContent.sample(at: now)
        let teamURL = VLRWidgetContract.detailsURL(kind: "team", id: "2")
        XCTAssertEqual(upcoming.widgetURL, teamURL)
        XCTAssertEqual(upcoming.heroURL, VLRWidgetContract.matchURL(id: "100"))
        let live = try content(live: true)
        XCTAssertEqual(live.heroURL, VLRWidgetContract.matchURL(id: "100"))
        XCTAssertEqual(live.redacted().heroURL, live.heroURL)
        let idle = try content()
        XCTAssertEqual(idle.widgetURL, teamURL)
        XCTAssertEqual(idle.heroURL, VLRWidgetContract.matchURL(id: "1"))
        XCTAssertEqual(idle.redacted().heroURL, idle.heroURL)
        upcoming.state = .idle(nil)
        XCTAssertEqual(upcoming.heroURL, teamURL)
        XCTAssertEqual(TeamWidgetEntryContent.placeholder(teamID: "2").widgetURL, teamURL)
        XCTAssertEqual(TeamWidgetEntryContent.placeholder(teamID: nil).widgetURL, VLRWidgetContract.appURL)
    }

    @MainActor
    func testPlaceholderRendersRedactedSampleInBothFamilies() throws {
        let directory = try renderDirectory()
        for (name, family, height) in [("medium", WidgetFamily.systemMedium, CGFloat(158)), ("large", .systemLarge, 354)] {
            let view = TeamWidgetView(entry: .init(date: now, content: .placeholder(teamID: nil)), familyOverride: family)
                .frame(width: 338, height: height)
                .background(PrismWidgetPalette.background(for: .light))
                .environment(\.colorScheme, .light).environment(\.locale, locale).environment(\.timeZone, zone)
            let renderer = ImageRenderer(content: view)
            renderer.scale = 3
            let image = try XCTUnwrap(renderer.uiImage)
            XCTAssertEqual(image.size, CGSize(width: 338, height: height))
            if let directory {
                try XCTUnwrap(image.pngData()).write(to: directory.appendingPathComponent("\(name)-placeholder-light.png"))
            }
        }
    }

    func testMatchSelectionPrefersLiveThenNextAndIgnoresUnrelatedOrCompleted() throws {
        for (team, status, expected) in [("2", "live", "1"), ("9", "live", "2"), ("2", "completed", "2")] {
            let json = """
            {"team_id":"2","name":"Sentinels","live":{"vlr_match_id":"1","status":"\(status)","side":0,
             "teams":[{"vlr_team_id":"\(team)"},{"name":"Other"}]},
             "next":{"vlr_match_id":"2","status":"upcoming","side":0,"teams":[{"vlr_team_id":"2"},{}]}}
            """
            let response = try JSONDecoder().decode(TeamResponse.self, from: Data(json.utf8))
            XCTAssertEqual(try response.content(for: "2").fixture?.id, expected)
        }
    }

    func testFixturesWithoutVLRLinksRemainVisible() async throws {
        let client = WidgetAPIClient(baseURL: URL(string: "https://example.test")!, authorization: nil) { request in
            let json = """
            {"team_id":"2","name":"Sentinels","next":{"id":"123","status":"upcoming","side":0,
             "teams":[{"name":"Sentinels"},{"name":"A"}]},
             "recent":[{"status":"completed","side":0,"won":true,"teams":[{"name":"Sentinels"},{"name":"B"}]}]}
            """
            return (Data(json.utf8), HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!)
        }
        let source = UpcomingMatchesSnapshot(savedAtEpochMillis: 0, clientId: "client", hasFavorites: true,
            favorites: .empty, spoilersHidden: false, matches: [], theme: .preview,
            favoriteTeams: [.init(id: "2", name: "Sentinels")])
        let content = try await TeamWidgetRefreshService(api: client).refresh(teamID: "2", source: source)
        XCTAssertEqual(content.fixture?.opponent?.name, "A")
        XCTAssertEqual(content.history.first?.opponent.name, "B")
        XCTAssertEqual(content.heroURL, content.widgetURL)
    }

    func testRefreshUsesOneAuthenticatedTeamRequestAndReordersScores() async throws {
        let recorder = TeamWidgetRequestRecorder()
        let client = WidgetAPIClient(baseURL: URL(string: "https://example.test")!, authorization: "test-token") { request in
            await recorder.load(request)
        }
        let source = UpcomingMatchesSnapshot(savedAtEpochMillis: 0, clientId: "saved-client", hasFavorites: true,
            favorites: .empty, spoilersHidden: false, matches: [], theme: .preview,
            favoriteTeams: [.init(id: "2", name: "Sentinels")])
        let service = TeamWidgetRefreshService(api: client)
        let upcoming = try await service.refresh(teamID: "2", source: source)
        guard case .upcoming(let fixture) = upcoming.state else { return XCTFail("Expected upcoming fixture") }
        XCTAssertEqual(upcoming.heroURL, VLRWidgetContract.matchURL(id: "555"))
        XCTAssertEqual(fixture, TeamWidgetFixture(id: "555",
            opponent: .init(id: "1", name: "FNATIC", tag: "FNC", logo: "https://example.test/fnatic.png"),
            start: nil, event: "Masters", stage: "Upper final", format: "Bo3"))
        let initialPaths = await recorder.paths
        XCTAssertEqual(initialPaths, ["/api/v1/widgets/teams/2"])
        XCTAssertEqual(upcoming.history.first?.id, "99")
        XCTAssertEqual(upcoming.history.first?.result, .win(.init(team: 2, opponent: 1)))
        await recorder.setLive()
        let live = try await service.refresh(teamID: "2", source: source)
        guard case .live(let series) = live.state else { return XCTFail("Expected live series") }
        XCTAssertEqual(series.score?.text, "1–0")
        XCTAssertEqual(series.maps.map(\.status), [.live])
        XCTAssertEqual(series.maps.first?.score?.text, "7–5")
        let paths = await recorder.paths
        XCTAssertEqual(paths, Array(repeating: "/api/v1/widgets/teams/2", count: 2))
        let headers = await recorder.headers
        XCTAssertEqual(Set(headers), ["test-token|dev.staticvar.vlr"])
        await recorder.failRequest()
        do {
            _ = try await service.refresh(teamID: "2", source: source)
            XCTFail("Expected a refresh failure so the store can keep the previous snapshot")
        } catch WidgetRefreshError.httpStatus(503) {}
    }

    func testMissingMapScoresDoNotUseSeriesScoresOrChangeMapStatus() throws {
        let json = """
        {"team_id":"2","name":"Sentinels","live":{"status":"live","side":0,
         "teams":[{"name":"Sentinels","score":1},{"name":"Other","score":0}],
         "maps":[{"number":1,"name":"Bind","status":"completed","winner":0},
                 {"number":2,"name":"Lotus","status":"live"},
                 {"number":3,"name":"Haven","status":"upcoming"}]},
         "recent":[{"day":"2026-02-30","start_time":"2026-02-28T23:59:00Z","status":"completed","side":0,
                    "won":true,"teams":[{"name":"Sentinels"},{"name":"Other"}]}]}
        """
        let response = try JSONDecoder().decode(TeamResponse.self, from: Data(json.utf8))
        let value = try response.content(for: "2")
        guard case .live(let series) = value.state else { return XCTFail("Expected live match") }
        XCTAssertEqual(series.score?.text, "1–0")
        XCTAssertEqual(series.maps.map(\.status), [.won, .live, .next])
        XCTAssertEqual(series.maps.map { $0.scoreLabel(locale: locale) }, ["–", "–", "Next"])
        XCTAssertEqual(value.history.first?.date, WidgetDay("2026-02-28"))
    }

    func testTeamDefaultsAndIdentityValidation() throws {
        let response = try JSONDecoder().decode(TeamResponse.self, from: Data(#"{"team_id":"2","name":"Sentinels","logo":"-","code":"TBD"}"#.utf8))
        let value = try response.content(for: "2")
        XCTAssertNil(value.header.team.logo)
        XCTAssertNil(value.header.team.tag)
        XCTAssertEqual(value.state, .idle(nil))
        XCTAssertThrowsError(try response.content(for: "3"))
    }

    func testUpcomingBestOfAndStageFallback() throws {
        for (count, expected) in [(1, "Bo1"), (3, "Bo3"), (5, "Bo5"), (2, "")] {
            let json = """
            {"team_id":"2","name":"Sentinels","next":{"vlr_match_id":"100","status":"upcoming","side":0,
             "tournament":"Masters","stage":"TBD","label":"Upper final","best_of":\(count),
             "teams":[{"vlr_team_id":"2"},{"vlr_team_id":"1","name":"FNATIC","code":"FNC"}]}}
            """
            let response = try JSONDecoder().decode(TeamResponse.self, from: Data(json.utf8))
            XCTAssertEqual(try response.content(for: "2").fixture, TeamWidgetFixture(id: "100",
                opponent: .init(id: "1", name: "FNATIC", tag: "FNC"),
                start: nil, event: "Masters", stage: "Upper final", format: expected))
        }
    }

    func testEntrySetupUsesCurrentFavoriteTeamsAndClient() {
        let empty = UpcomingMatchesSnapshot(savedAtEpochMillis: 0, clientId: "client", hasFavorites: false,
            favorites: .empty, spoilersHidden: false, matches: [], theme: .preview, favoriteTeams: [])
        let favorites = UpcomingMatchesSnapshot(savedAtEpochMillis: 0, clientId: "client", hasFavorites: true,
            favorites: .empty, spoilersHidden: false, matches: [], theme: .preview,
            favoriteTeams: [.init(id: "2", name: "Sentinels")])
        let cases: [(UpcomingMatchesSnapshot?, String?, String, TeamWidgetSetup)] = [
            (nil, "2", "client", .noFavorites),
            (empty, "2", "client", .noFavorites),
            (favorites, nil, "client", .chooseTeam),
            (favorites, "1", "client", .chooseTeam),
            (favorites, "2", "other-client", .chooseTeam),
        ]
        for (source, teamID, clientID, expected) in cases {
            XCTAssertEqual(TeamWidgetEntryContent.make(nil, teamID: teamID, clientID: clientID, source: source), .needsTeam(expected))
        }
    }

    func testCachedContentExpiresLiveAndOverdueUpcomingMatches() {
        let fetchedAt = Date(timeIntervalSince1970: 1_792_152_000)
        let fixture = TeamWidgetFixture(id: "100", opponent: nil, start: fetchedAt, event: "Masters", stage: "Final", format: "Bo3")
        let last = TeamWidgetRecentResult(id: "99", date: WidgetDay("2026-10-15"),
            opponent: .init(id: "1", name: "FNATIC"), result: .win(.init(team: 2, opponent: 1)))
        let live = TeamWidgetContent(header: .init(team: .init(id: "2", name: "Sentinels"), rank: nil, region: nil, regionRank: nil),
            form: [.win, .live], history: [last], state: .live(.init(fixture: fixture, score: .init(team: 1, opponent: 0), maps: [])))
        var idle = live
        idle.state = .idle(last)
        idle.form = [.win]
        XCTAssertEqual(live.expired(fetchedAt: fetchedAt, now: fetchedAt.addingTimeInterval(10_800)), live)
        XCTAssertEqual(live.expired(fetchedAt: fetchedAt, now: fetchedAt.addingTimeInterval(10_801)), idle)
        var upcoming = live
        upcoming.state = .upcoming(fixture)
        upcoming.form = [.win]
        XCTAssertEqual(upcoming.expired(fetchedAt: fetchedAt, now: fetchedAt.addingTimeInterval(21_600)), upcoming)
        XCTAssertEqual(upcoming.expired(fetchedAt: fetchedAt, now: fetchedAt.addingTimeInterval(21_601)), idle)
        let fresh = FavoriteWidgetRecord(key: .init(entityID: "2", clientID: "client"), fetchedAt: fetchedAt, value: upcoming, origin: .fresh)
        guard case .upcoming(let overdue) = fresh.teamContent(at: fetchedAt.addingTimeInterval(21_601)).state else {
            return XCTFail("Fresh upcoming match must remain upcoming")
        }
        XCTAssertEqual(overdue.id, "100")
    }

    @MainActor
    func testTeamWidgetRendersRequiredLayoutsInLightDarkAndTint() throws {
        let directory = try renderDirectory()
        let upcoming = TeamWidgetContent.sample(at: now)
        var live = try content(live: true)
        if case .live(let series) = live.state {
            live.state = .live(.init(fixture: series.fixture, score: series.score, maps: Array(series.maps.prefix(3))))
        }
        var betweenMaps = live
        if case .live(let series) = live.state {
            betweenMaps.state = .live(.init(fixture: series.fixture, score: .init(team: 1, opponent: 0), maps: [
                .init(name: "Ascent", pick: .team("SEN"), status: .won, score: .init(team: 13, opponent: 10)),
                .init(name: "Haven", pick: .opponent("FNC"), status: .next, score: nil),
                .init(name: "Lotus", pick: .decider, status: .next, score: nil),
            ]))
        }
        let scenarios: [(String, TeamWidgetEntryContent, WidgetFamily, CGFloat, String?)] = [
            ("medium-upcoming", .content(upcoming), .systemMedium, 158, "2:14\u{202F}PM"),
            ("large-upcoming", .content(upcoming), .systemLarge, 354, "2:14\u{202F}PM"),
            ("medium-upcoming-monogram", .content(upcoming), .systemMedium, 158, "2:14\u{202F}PM"),
            ("medium-live", .content(live), .systemMedium, 158, "1–1"),
            ("medium-live-bo3-after-map1", .content(betweenMaps), .systemMedium, 158, "1–0"),
            ("medium-needs-team", .needsTeam(.chooseTeam), .systemMedium, 158, nil),
            ("large-choose-team", .needsTeam(.chooseTeam), .systemLarge, 354, nil),
            ("medium-no-favorites", .needsTeam(.noFavorites), .systemMedium, 158, nil),
            ("large-no-favorites", .needsTeam(.noFavorites), .systemLarge, 354, nil),
            ("large-live", .content(live), .systemLarge, 354, "1–1"),
            ("large-live-hidden", .content(live.redacted()), .systemLarge, 354, "Live now"),
            ("large-idle", .content(try content()), .systemLarge, 354, "2–1"),
        ]
        for (name, content, family, height, expected) in scenarios {
            if case .content(let model) = content {
                XCTAssertEqual(TeamWidgetHero.make(model, now: now, locale: locale, timeZone: zone).value, expected, name)
            }
            for mode in ["light", "dark", "tint"] {
                let view = TeamWidgetView(entry: .init(date: now, content: content), familyOverride: family, tintedOverride: mode == "tint")
                    .frame(width: 338, height: height)
                    .background(mode == "tint" ? Color(red: 0.20, green: 0.30, blue: 0.50) : PrismWidgetPalette.background(for: mode == "dark" ? .dark : .light))
                    .environment(\.colorScheme, mode == "dark" ? .dark : .light)
                    .environment(\.locale, locale).environment(\.timeZone, zone)
                let renderer = ImageRenderer(content: view)
                renderer.scale = 3
                let image = try XCTUnwrap(renderer.uiImage)
                XCTAssertEqual(image.size, CGSize(width: 338, height: height))
                let filename = "\(name)-\(mode).png"
                if let directory {
                    try XCTUnwrap(image.pngData()).write(to: directory.appendingPathComponent(filename))
                }
                let attachment = XCTAttachment(image: image)
                attachment.name = filename
                attachment.lifetime = .keepAlways
                add(attachment)
            }
        }
    }

    private func renderDirectory() throws -> URL? {
        guard let path = ProcessInfo.processInfo.environment["VLR_RENDER_DIR"], !path.isEmpty else { return nil }
        let directory = URL(fileURLWithPath: path, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return directory
    }

    private func content(live: Bool = false, ownSecond: Bool = false, ownTag: String? = "SEN") throws -> TeamWidgetContent {
        let history = try TeamWidgetContent.sampleProfile.recent.map { row -> [String: Any] in
            let day = try XCTUnwrap(row.date)
            return ["vlr_match_id": row.match_id, "status": "completed", "day": String(format: "%04d-%02d-%02d", day.year, day.month, day.day), "side": 0, "won": row.won,
             "teams": [["name": "Sentinels", "score": try XCTUnwrap(row.team_score)],
                       ["name": row.opponent.name, "score": try XCTUnwrap(row.opponent_score), "code": try XCTUnwrap(row.opponent.tag)]]]
        }
        var payload: [String: Any] = ["team_id": "2", "name": "Sentinels", "code": "SEN", "rank": 4,
                                      "region": "Americas", "region_rank": 1, "recent": history]
        if live {
            let own: [String: Any] = ["vlr_team_id": "2", "name": "Sentinels", "code": ownTag ?? "", "score": 1]
            let opponent: [String: Any] = ["vlr_team_id": "1", "name": "FNATIC", "code": "FNC", "score": 1]
            let maps: [[String: Any]] = [
                ["number": 1, "name": "Haven", "status": "completed", "scores": ownSecond ? [8, 13] : [13, 8], "picked_by": ownSecond ? 1 : 0],
                ["number": 2, "name": "Lotus", "status": "completed", "scores": ownSecond ? [13, 9] : [9, 13], "picked_by": ownSecond ? 0 : 1],
                ["number": 3, "name": "Ascent", "status": "live", "scores": ownSecond ? [5, 7] : [7, 5], "decider": true],
                ["number": 4, "name": "Split", "status": "upcoming", "scores": [], "decider": true],
            ]
            payload["live"] = ["vlr_match_id": "100", "status": "live", "side": ownSecond ? 1 : 0,
                               "teams": ownSecond ? [opponent, own] : [own, opponent], "maps": maps,
                               "tournament": "Masters London", "stage": "Upper final", "best_of": 3] as [String: Any]
        }
        let response = try JSONDecoder().decode(TeamResponse.self, from: JSONSerialization.data(withJSONObject: payload))
        return try response.content(for: "2")
    }
}

private actor TeamWidgetRequestRecorder {
    var paths: [String] = []
    var headers: [String] = []
    private var live = false
    private var failed = false

    func setLive() { live = true }
    func failRequest() { live = false; failed = true }

    func load(_ request: URLRequest) -> (Data, HTTPURLResponse) {
        let url = request.url!
        paths.append(url.path + (url.query.map { "?" + $0 } ?? ""))
        headers.append((request.value(forHTTPHeaderField: "Authorization") ?? "") + "|" + (request.value(forHTTPHeaderField: "app-name") ?? ""))
        let json = """
        {"team_id":"2","name":"Sentinels","code":"SEN","rank":4,"region":"Americas","region_rank":1,
         "recent":[{"vlr_match_id":"99","status":"completed","side":1,"won":true,
                    "teams":[{"name":"FNATIC","score":1},{"name":"Sentinels","score":2}]}],
         "\(live ? "live" : "next")":{"id":"100","vlr_match_id":"555","tournament":"Masters","stage":"Upper final",
            "best_of":3,"status":"\(live ? "live" : "upcoming")","side":1,
            "teams":[{"vlr_team_id":"1","name":"FNATIC","code":"FNC","img":"https://example.test/fnatic.png","score":0},
                     {"vlr_team_id":"2","name":"Sentinels","score":1}],
            "maps":[{"number":1,"name":"Ascent","status":"live","scores":[5,7],"picked_by":1}]}}
        """
        return (Data(json.utf8), HTTPURLResponse(url: url, statusCode: failed ? 503 : 200, httpVersion: nil, headerFields: nil)!)
    }
}

@available(iOS 17.0, *)
final class TeamWidgetIntentTests: XCTestCase {
    func testPickerDecodesOptionalLogoAndTagAndOmitsDuplicateSubtitles() async throws {
        let decoder = JSONDecoder()
        let values = try decoder.decode([WidgetFavoriteTeam].self, from: Data("""
        [{"id":"2","name":"Sentinels","tag":"SEN","logo":"https://invalid.test/logo"},
         {"id":"1","name":"FNATIC","tag":"FNATIC","logo":null},
         {"id":"3","name":"Legacy"}]
        """.utf8))
        XCTAssertEqual(values[0].logo, "https://invalid.test/logo")
        XCTAssertNil(values[2].tag)
        XCTAssertNil(values[2].logo)
        let query = FavoriteTeamQuery(loadTeams: { values })
        let entities = try await query.entities(for: ["2", "1", "3"])
        XCTAssertNotNil(entities[0].displayRepresentation.subtitle)
        XCTAssertNil(entities[1].displayRepresentation.subtitle)
        XCTAssertNil(entities[2].displayRepresentation.subtitle)
        XCTAssertTrue(entities.allSatisfy { $0.displayRepresentation.image == nil })
        XCTAssertNil(FavoriteTeamEntity(id: "4", name: "Team", tag: "  ").displayRepresentation.subtitle)
    }

    func testPickerListsAndResolvesOnlyCurrentFavoriteTeams() async throws {
        let query = FavoriteTeamQuery(loadTeams: { [.init(id: "2", name: "Sentinels"), .init(id: "1", name: "FNATIC")] })
        let suggested = try await query.suggestedEntities()
        XCTAssertEqual(suggested.map(\.name), ["FNATIC", "Sentinels"])
        let resolved = try await query.entities(for: ["624", "2"])
        XCTAssertEqual(resolved.map(\.id), ["2"])
        let removed = FavoriteTeamQuery(loadTeams: { [.init(id: "1", name: "FNATIC")] })
        let unresolved = try await removed.entities(for: ["2"])
        XCTAssertEqual(unresolved.map(\.id), [])
    }
}

final class FavoriteWidgetStoreTests: XCTestCase {
    func testSharedRefreshRoundTripFallbackAndLatestValue() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let now = Date(timeIntervalSince1970: 1_792_152_000)
        let store = FavoriteWidgetStore<TeamWidgetContent>(namespace: .team, directory: directory, now: { now })
        let key = FavoriteWidgetKey(entityID: "2", clientID: "client")
        let counter = FetchCounter()
        let initial = TeamWidgetContent.sample(at: now)
        let fetch: @Sendable () async throws -> TeamWidgetContent = {
            await counter.increment()
            try await Task.sleep(for: .milliseconds(20))
            return initial
        }
        async let first = store.refresh(for: key, fetch: fetch)
        async let second = store.refresh(for: key, fetch: fetch)
        let values = await (first, second)
        XCTAssertEqual(values.0, values.1)
        XCTAssertEqual(values.0?.origin, .fresh)
        let count = await counter.count
        XCTAssertEqual(count, 1)
        let loaded = await store.load(for: key)
        XCTAssertEqual(loaded?.value, initial)
        XCTAssertEqual(loaded?.fetchedAt, now)
        XCTAssertEqual(loaded?.origin, .cachedFallback)
        var next = initial
        next.state = .idle(nil)
        let latest = next
        _ = await store.refresh(for: key) { latest }
        let fallback = await store.refresh(for: key) { throw WidgetRefreshError.httpStatus(503) }
        XCTAssertEqual(fallback?.value, latest)
        XCTAssertEqual(fallback?.origin, .cachedFallback)
        let reopened = FavoriteWidgetStore<TeamWidgetContent>(namespace: .team, directory: directory)
        let disk = await reopened.load(for: key)
        XCTAssertEqual(disk?.value, latest)
        let otherClient = await store.load(for: .init(entityID: "2", clientID: "other"))
        XCTAssertNil(otherClient)
    }

    func testNamespacesStructuredKeysAndBadRecordsStaySeparate() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let team = FavoriteWidgetStore<String>(namespace: .team, directory: directory)
        let event = FavoriteWidgetStore<String>(namespace: .event, directory: directory)
        let keys = [FavoriteWidgetKey(entityID: "a:b/c", clientID: "d"), .init(entityID: "a/b:c", clientID: "d")]
        _ = await team.refresh(for: keys[0]) { "team" }
        _ = await event.refresh(for: keys[0]) { "event" }
        _ = await event.refresh(for: keys[1]) { "other" }
        let teamValue = await team.load(for: keys[0])
        let eventValue = await event.load(for: keys[0])
        let otherValue = await event.load(for: keys[1])
        XCTAssertEqual(teamValue?.value, "team")
        XCTAssertEqual(eventValue?.value, "event")
        XCTAssertEqual(otherValue?.value, "other")
        let files = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
        XCTAssertEqual(files.count, 3)
        for file in files {
            var json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])
            XCTAssertEqual(Set(json.keys), ["version", "key", "fetchedAt", "value"])
            json["version"] = 99
            try JSONSerialization.data(withJSONObject: json).write(to: file)
        }
        let invalid = await team.load(for: keys[0])
        XCTAssertNil(invalid)
        for file in files { try Data("bad".utf8).write(to: file) }
        let corrupt = await event.load(for: keys[1])
        XCTAssertNil(corrupt)
        let unavailable = FavoriteWidgetStore<String>(namespace: .event, directory: directory.appendingPathComponent("absent"))
        let fresh = await unavailable.refresh(for: keys[0]) { "fresh" }
        XCTAssertEqual(fresh?.value, "fresh")
    }
}

private actor FetchCounter {
    var count = 0
    func increment() { count += 1 }
}
