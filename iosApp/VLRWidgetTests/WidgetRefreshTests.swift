import XCTest
import SwiftUI
import WidgetKit
import CoreText

final class WidgetRefreshTests: XCTestCase {
    func testFavoriteTeamsSurviveRefreshAndConfigurationAndAffectCacheSignature() throws {
        let favorite = WidgetFavoriteTeam(id: "2", name: "Sentinels")
        let source = UpcomingMatchesSnapshot(savedAtEpochMillis: 0, clientId: "client", hasFavorites: true,
            favorites: .empty, spoilersHidden: false, matches: [], theme: .preview, favoriteTeams: [favorite])
        let refreshed = source.withRefreshedMatches([], at: Date(timeIntervalSince1970: 1_792_152_000))
        XCTAssertEqual(refreshed.favoriteTeams, [favorite])
        XCTAssertEqual(refreshed.usingConfiguration(from: source).favoriteTeams, [favorite])
        let data = try JSONEncoder().encode(source)
        var json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        json.removeValue(forKey: "favoriteTeams")
        let legacy = try JSONDecoder().decode(UpcomingMatchesSnapshot.self, from: JSONSerialization.data(withJSONObject: json))
        XCTAssertEqual(legacy.favoriteTeams, [])
        XCTAssertNotEqual(legacy.sourceSignature, source.sourceSignature)
    }

    func testFavoriteEventsSurviveCopiesAndInvalidateSignature() throws {
        var source = UpcomingMatchesSnapshot(savedAtEpochMillis: 0, clientId: "client", hasFavorites: true,
            favorites: .empty, spoilersHidden: false, matches: [], theme: .preview,
            favoriteEvents: [.init(id: "2766", name: "Champions")])
        let refreshed = source.withRefreshedMatches([], at: Date(timeIntervalSince1970: 100))
        XCTAssertEqual(refreshed.favoriteEvents, [.init(id: "2766", name: "Champions")])
        XCTAssertEqual(refreshed.usingConfiguration(from: source).favoriteEvents, source.favoriteEvents)
        var json = try XCTUnwrap(JSONSerialization.jsonObject(with: JSONEncoder().encode(source)) as? [String: Any])
        json.removeValue(forKey: "favoriteEvents")
        let decoded = try JSONDecoder().decode(UpcomingMatchesSnapshot.self, from: JSONSerialization.data(withJSONObject: json))
        XCTAssertEqual(decoded.favoriteEvents, [])
        XCTAssertNotEqual(decoded.sourceSignature, source.sourceSignature)
        source.favoriteEvents[0] = .init(id: "2766", name: "New title")
        XCTAssertNotEqual(refreshed.sourceSignature, source.sourceSignature)
        XCTAssertEqual(VLRWidgetContract.homeWidgetKinds, ["dev.staticvar.vlr.upcoming-matches", "dev.staticvar.vlr.team", "dev.staticvar.vlr.event"])
    }

    @MainActor
    func testWidgetLayoutsAttachSmallMediumAndLargeRenders() throws {
        let fontURL = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "chakra_petch_regular", withExtension: "ttf"))
        CTFontManagerRegisterFontsForURL(fontURL as CFURL, .process, nil)
        XCTAssertNotNil(UIFont(name: "ChakraPetch-Regular", size: 16))
        let date = Date(timeIntervalSince1970: 1_789_652_400)
        let live = UpcomingMatch(
            id: "748633", event: "VCT Pacific", team1: "Team Liquid", team2: "Paper Rex",
            startTimeEpochMillis: Int64(date.timeIntervalSince1970 * 1_000), status: .live,
            score1: 1, score2: 2, format: "BO3", stage: "Playoffs"
        )
        let upcoming = UpcomingMatch(
            id: "748634", event: "Champions", team1: "Fnatic", team2: "Sentinels",
            startTimeEpochMillis: Int64(date.addingTimeInterval(86_400).timeIntervalSince1970 * 1_000), status: .upcoming,
            score1: nil, score2: nil, format: "BO3", stage: "Group stage"
        )
        let longNames = UpcomingMatch(
            id: "748635", event: "Game Changers North America", team1: "Shopify Rebellion Gold", team2: "Twisted Minds Esports",
            startTimeEpochMillis: nil, status: .live, score1: 1, score2: 2, format: "BO5", stage: "Grand Final"
        )
        let scenarios: [(String, [UpcomingMatch], Bool)] = [
            ("live", [live, upcoming], false),
            ("hidden", [live, upcoming], true),
            ("upcoming", [upcoming], false),
            ("single", [live], false),
            ("long-names", [longNames, upcoming], true),
            ("empty", [], false),
        ]
        let layouts: [(String, WidgetFamily, CGSize)] = [
            ("small", .systemSmall, CGSize(width: 158, height: 158)),
            ("medium", .systemMedium, CGSize(width: 338, height: 158)),
            ("large", .systemLarge, CGSize(width: 338, height: 354)),
        ]
        let hostPadding: CGFloat
        if #available(iOS 17.0, *) { hostPadding = 16 } else { hostPadding = 0 }
        for (scenario, matches, hidden) in scenarios {
            let entry = UpcomingMatchesEntry(date: date, snapshot: snapshot(
                savedAtEpochMillis: Int64(date.timeIntervalSince1970 * 1_000),
                favorites: WidgetFavoriteIDs(matchIds: ["748633"], teamIds: [], eventIds: [], playerIds: []),
                spoilersHidden: hidden, matches: matches
            ))
            for colorScheme in [ColorScheme.light, .dark] {
                for (name, family, size) in layouts {
                    let content = UpcomingMatchesWidgetView(entry: entry, familyOverride: family)
                        .padding(hostPadding)
                        .frame(width: size.width, height: size.height)
                        .background(PrismWidgetPalette.background(for: colorScheme))
                        .clipShape(RoundedRectangle(cornerRadius: 24))
                        .environment(\.colorScheme, colorScheme)
                        .environment(\.locale, Locale(identifier: "en_US"))
                        .environment(\.timeZone, TimeZone(secondsFromGMT: 0)!)
                    let renderer = ImageRenderer(content: content)
                    renderer.scale = 2
                    let image = try XCTUnwrap(renderer.uiImage)
                    XCTAssertEqual(image.size, size)
                    let attachment = XCTAttachment(image: image)
                    attachment.name = "prism-\(scenario)-\(colorScheme)-\(name)"
                    attachment.lifetime = .keepAlways
                    add(attachment)
                }
            }
        }
    }

    func testAggregateRefreshRequestsResultsAndKeepsTBDOnlyOnLockScreen() async throws {
        let recorder = RequestRecorder(responses: [
            favoriteMatchesPath: .ok("""
                [
                  {"id":"100","event":"Masters","series":"Bo3","status":"live","team1":{"id":"88","name":"Alpha","score":1},"team2":{"id":"2","name":"Beta","score":0},"time":"2026-09-12T18:00:00Z","event_id":"5"},
                  {"id":"200","event":"Champions","series":"Bo5","status":"upcoming","team1":{"id":"7","name":"Delta"},"team2":{"id":"8","name":"Epsilon"},"time":"2026-09-13T18:00:00Z","event_id":"6"},
                  {"id":"250","event":"Future","series":"Bo3","status":"tbd","team1":{"name":"Alpha","score":-1},"team2":{"name":"Beta"}},
                  {"id":"300","event":"Champions","series":"Bo3","status":"completed","team1":{"id":"7","name":"Delta"},"team2":{"id":"8","name":"Epsilon"},"time":"2026-09-11T18:00:00Z","event_id":"6"}
                ]
                """),
        ])
        let source = snapshot(
            favorites: WidgetFavoriteIDs(matchIds: ["100"], teamIds: [], eventIds: [], playerIds: [])
        )
        let refreshed = try await WidgetRefreshService(api: recorder.client(authorization: "Bearer key")).refresh(source: source)
        XCTAssertEqual(refreshed.matches.map(\.id), ["100", "200"])
        XCTAssertTrue(refreshed.results.isEmpty)
        let lock = try await WidgetRefreshService(api: recorder.client(authorization: "Bearer key"), lockScreen: true)
            .refresh(source: source, now: Date(timeIntervalSince1970: 1_789_200_000))
        XCTAssertEqual(lock.matches.map(\.id), ["100", "200", "250"])
        XCTAssertEqual(lock.matches.last?.status, .upcoming)
        XCTAssertNil(lock.matches.last?.score1)
        XCTAssertEqual(lock.results.map(\.id), ["300"])
        XCTAssertEqual(recorder.requestPaths, [favoriteMatchesPath, favoriteMatchesPath])
        XCTAssertEqual(recorder.requestQueries, ["include_results=false", "include_results=true"])
        XCTAssertEqual(recorder.authorizationValues, ["Bearer key"])
        XCTAssertEqual(recorder.appNameValues, ["dev.staticvar.vlr"])
    }

    func testServerEmptyListClearsStaleWidgetMatches() async throws {
        let recorder = RequestRecorder(responses: [favoriteMatchesPath: .ok("[]")])
        let source = snapshot(
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: []),
            matches: [liveMatch(score1: 1, score2: 1)]
        )
        let refreshed = try await WidgetRefreshService(api: recorder.client()).refresh(source: source)
        XCTAssertTrue(refreshed.matches.isEmpty)
    }

    func testFreshVerifiedSnapshotAvoidsAllNetworkRequests() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let now = Date.now
        let source = snapshot(
            savedAtEpochMillis: Int64(now.timeIntervalSince1970 * 1000),
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: []),
            matches: [liveMatch(score1: 1, score2: 1)]
        )
        let sourceURL = directory.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: sourceURL)
        let repository = WidgetSnapshotRepository(sourceURL: sourceURL, refreshedURL: directory.appendingPathComponent("refresh.json"))
        XCTAssertTrue(repository.store(source, for: source))
        let recorder = RequestRecorder(responses: [:])
        let result = await WidgetRefreshCoordinator().refresh(
            repository: repository,
            service: WidgetRefreshService(api: recorder.client()), now: now.addingTimeInterval(60)
        )
        XCTAssertEqual(result.snapshot, source)
        XCTAssertEqual(result.refreshDate, source.refreshDate)
        XCTAssertTrue(recorder.requestPaths.isEmpty)
        XCTAssertEqual(source.refreshDate.timeIntervalSince(source.savedAt), 900)
    }

    func testOverlappingTimelinesShareOneRefreshAndPersistIt() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let source = snapshot(
            favorites: WidgetFavoriteIDs(matchIds: [], teamIds: ["88"], eventIds: [], playerIds: [])
        )
        let sourceURL = directory.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: sourceURL)
        let repository = WidgetSnapshotRepository(sourceURL: sourceURL, refreshedURL: directory.appendingPathComponent("refresh.json"))
        let recorder = RequestRecorder(responses: [favoriteMatchesPath: .ok("[]")], delayNanoseconds: 50_000_000)
        let coordinator = WidgetRefreshCoordinator()
        let service = WidgetRefreshService(api: recorder.client())
        let now = Date.now
        async let first = coordinator.refresh(repository: repository, service: service, now: now)
        async let second = coordinator.refresh(repository: repository, service: service, now: now)
        let results = await (first, second)
        XCTAssertEqual(results.0, results.1)
        let cached = await coordinator.refresh(repository: repository, service: service, now: now.addingTimeInterval(60))
        XCTAssertEqual(cached, results.0)
        XCTAssertEqual(recorder.requestPaths.count, 1)
    }

    func testRecentlySerializedAppSnapshotStillFetchesAndFailuresAreThrottled() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let now = Date.now
        let source = snapshot(
            savedAtEpochMillis: Int64(now.timeIntervalSince1970 * 1000),
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: []),
            matches: [liveMatch(score1: 1, score2: 1)]
        )
        let sourceURL = directory.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: sourceURL)
        let repository = WidgetSnapshotRepository(sourceURL: sourceURL, refreshedURL: directory.appendingPathComponent("refresh.json"))
        let recorder = RequestRecorder(responses: [favoriteMatchesPath: Response(statusCode: 503, body: Data())])
        let service = WidgetRefreshService(api: recorder.client())
        let coordinator = WidgetRefreshCoordinator()
        let retryAfter = now.addingTimeInterval(5 * 60)
        let first = await coordinator.refresh(repository: repository, service: service, now: now)
        XCTAssertEqual(first.snapshot, source)
        XCTAssertEqual(first.refreshDate, retryAfter)
        assertTimeline(first, at: now)
        XCTAssertEqual(recorder.requestPaths.count, 1)
        let second = await coordinator.refresh(repository: repository, service: service, now: now.addingTimeInterval(60))
        XCTAssertEqual(second.snapshot, source)
        XCTAssertEqual(second.refreshDate, retryAfter)
        XCTAssertEqual(recorder.requestPaths.count, 1)
        _ = await coordinator.refresh(repository: repository, service: service, now: now.addingTimeInterval(301))
        XCTAssertEqual(recorder.requestPaths.count, 2)
    }

    func testSuccessfulRefreshUsesFetchedDataAndSoonMatchDeadlineWhenCacheWriteFails() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let matchStart = now.addingTimeInterval(2 * 60)
        let source = snapshot(
            savedAtEpochMillis: Int64(now.addingTimeInterval(-31 * 60).timeIntervalSince1970 * 1_000),
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: [])
        )
        let sourceURL = directory.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: sourceURL)
        let refreshedURL = directory.appendingPathComponent("refresh.json", isDirectory: true)
        try FileManager.default.createDirectory(at: refreshedURL, withIntermediateDirectories: true)
        let repository = WidgetSnapshotRepository(sourceURL: sourceURL, refreshedURL: refreshedURL)
        let start = ISO8601DateFormatter().string(from: matchStart)
        let recorder = RequestRecorder(responses: [
            favoriteMatchesPath: .ok("""
                [{"id":"42","event":"Champions","series":"Bo3","status":"upcoming","team1":{"name":"Alpha"},"team2":{"name":"Beta"},"time":"\(start)","event_id":"5"}]
                """),
        ])

        let result = await WidgetRefreshCoordinator().refresh(
            repository: repository,
            service: WidgetRefreshService(api: recorder.client()),
            now: now
        )

        XCTAssertEqual(result.snapshot?.matches.first?.startTime, matchStart)
        XCTAssertEqual(result.refreshDate, matchStart)
        assertTimeline(result, at: now)
        XCTAssertEqual(recorder.requestPaths, [favoriteMatchesPath])
    }

    func testSpoilerWriteExcludesAnOverlappingRefreshCommit() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent("source.json")
        let cache = directory.appendingPathComponent("refresh.json")
        let repository = WidgetSnapshotRepository(sourceURL: url, refreshedURL: cache)
        let source = snapshot(favorites: .init(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: []))
        try JSONEncoder().encode(source).write(to: url)
        var hidden = source
        hidden.spoilersHidden = true
        let redacted = try JSONEncoder().encode(hidden)
        let started = DispatchSemaphore(value: 0)
        let done = DispatchSemaphore(value: 0)
        var failure: NSError?
        NSFileCoordinator().coordinate(writingItemAt: url, options: .forReplacing, error: &failure) { target in
            DispatchQueue.global().async {
                started.signal()
                XCTAssertFalse(repository.store(source, for: source))
                done.signal()
            }
            XCTAssertEqual(started.wait(timeout: .now() + 2), .success)
            XCTAssertEqual(done.wait(timeout: .now() + 0.1), .timedOut)
            do { try redacted.write(to: target, options: .atomic) } catch { XCTFail(String(describing: error)) }
        }
        XCTAssertNil(failure)
        XCTAssertEqual(done.wait(timeout: .now() + 2), .success)
        XCTAssertFalse(FileManager.default.fileExists(atPath: cache.path))
    }

    func testSourceChangeDuringRefreshRejectsOldConfigurationResult() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let source = snapshot(
            savedAtEpochMillis: Int64(now.addingTimeInterval(-31 * 60).timeIntervalSince1970 * 1_000),
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: [])
        )
        let replacement = snapshot(
            savedAtEpochMillis: Int64(now.timeIntervalSince1970 * 1_000),
            favorites: WidgetFavoriteIDs(matchIds: ["99"], teamIds: [], eventIds: [], playerIds: [])
        )
        let sourceURL = directory.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: sourceURL)
        let repository = WidgetSnapshotRepository(
            sourceURL: sourceURL,
            refreshedURL: directory.appendingPathComponent("refresh.json")
        )
        let responseBody = Data("""
            [{"id":"42","event":"Champions","series":"Bo3","status":"live","team1":{"name":"Alpha"},"team2":{"name":"Beta"},"time":null,"event_id":"5"}]
            """.utf8)
        let client = WidgetAPIClient(
            baseURL: URL(string: "https://fixture.invalid")!,
            authorization: nil
        ) { request in
            try JSONEncoder().encode(replacement).write(to: sourceURL, options: .atomic)
            return (
                responseBody,
                HTTPURLResponse(
                    url: try XCTUnwrap(request.url),
                    statusCode: 200,
                    httpVersion: nil,
                    headerFields: nil
                )!
            )
        }

        let result = await WidgetRefreshCoordinator().refresh(
            repository: repository,
            service: WidgetRefreshService(api: client),
            now: now
        )

        XCTAssertEqual(
            result,
            .retry(snapshot: replacement, refreshAfter: now.addingTimeInterval(5 * 60))
        )
        assertTimeline(result, at: now)
    }

    func testUpcomingStartExpiresCacheBeforeNormalInterval() {
        let now = Date.now
        let match = UpcomingMatch(
            id: "42", event: "Champions", team1: "Alpha", team2: "Beta",
            startTimeEpochMillis: Int64(now.addingTimeInterval(120).timeIntervalSince1970 * 1000),
            status: .upcoming, score1: nil, score2: nil, format: "BO3", stage: "Final"
        )
        let source = snapshot(
            savedAtEpochMillis: Int64(now.timeIntervalSince1970 * 1000),
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: []),
            matches: [match]
        )
        XCTAssertEqual(source.refreshDate, match.startTime)
    }

    func testUnregisteredAndUnavailableResponsesKeepRefreshRetryable() async {
        for status in [404, 503] {
            let recorder = RequestRecorder(responses: [
                favoriteMatchesPath: Response(statusCode: status, body: Data()),
            ])
            let service = WidgetRefreshService(api: recorder.client())

            do {
                _ = try await service.refresh(
                    source: snapshot(
                        favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: [])
                    )
                )
                XCTFail("Expected the refresh to fail")
            } catch {
                XCTAssertEqual(error as? WidgetRefreshError, .httpStatus(status))
            }
        }
    }

    func testCacheRejectsOlderResultAndConfigurationRollback() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }

        let sourceURL = directory.appendingPathComponent("source.json")
        let refreshedURL = directory.appendingPathComponent("refreshed.json")
        let source = snapshot(
            savedAtEpochMillis: 200,
            favorites: WidgetFavoriteIDs(matchIds: ["42"], teamIds: [], eventIds: [], playerIds: []),
            spoilersHidden: true
        )
        try JSONEncoder().encode(source).write(to: sourceURL)
        let older = snapshot(
            savedAtEpochMillis: 100,
            favorites: source.favorites,
            spoilersHidden: false,
            matches: [liveMatch(score1: 2, score2: 1)]
        )
        try JSONEncoder().encode(
            RefreshedSnapshotEnvelope(sourceSignature: source.sourceSignature, snapshot: older)
        ).write(to: refreshedURL)
        let repository = WidgetSnapshotRepository(sourceURL: sourceURL, refreshedURL: refreshedURL)

        XCTAssertEqual(repository.loadBestSnapshot(), source)

        let newer = snapshot(
            savedAtEpochMillis: 300,
            favorites: source.favorites,
            spoilersHidden: false,
            matches: [liveMatch(score1: 2, score2: 1)]
        )
        XCTAssertTrue(repository.store(newer, for: source))
        let loaded = try XCTUnwrap(repository.loadBestSnapshot())
        XCTAssertTrue(loaded.spoilersHidden)
        XCTAssertEqual(loaded.theme, source.theme)
        XCTAssertNil(loaded.matches[0].score1)
        XCTAssertNil(loaded.matches[0].score2)
    }

    func testLockScreenCombinesWidgetFeedsAndKeepsScoresPrivate() async throws {
        let teams = #"[{"name":"Alpha","vlr_team_id":"88","score":1},{"name":"Beta","score":0}]"#
        let live = #"{"vlr_match_id":"42","side":0,"status":"live","teams":\#(teams),"best_of":3}"#
        let next = #"{"vlr_match_id":"43","status":"tbd","teams":[],"start_time":"2027-01-15T16:00:00Z"}"#
        let result = #"{"vlr_match_id":"44","status":"completed","teams":\#(teams),"start_time":"2027-01-14T16:00:00Z"}"#
        let recorder = RequestRecorder(responses: [
            "/api/v1/widgets/teams/88": .ok(#"{"team_id":"88","name":"Alpha","live":\#(live)}"#),
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","live":[\#(live)],"upcoming":[\#(next)],"recent":[\#(result)]}"#)
        ])
        let source = snapshot(
            favorites: .init(matchIds: [], teamIds: ["88", "88"], eventIds: ["77"], playerIds: []),
            spoilersHidden: true
        )
        let refreshed = try await WidgetRefreshService(api: recorder.client(authorization: "Bearer key"), lockScreen: true)
            .refresh(source: source, now: XCTUnwrap(ISO8601DateFormatter().date(from: "2027-01-15T12:00:00Z")))
        XCTAssertEqual(refreshed.matches.last?.team2, "TBD")
        XCTAssertEqual(recorder.requestPaths.sorted(), ["/api/v1/widgets/events/77", "/api/v1/widgets/teams/88"])
        XCTAssertTrue(recorder.requestQueries.allSatisfy { $0 == nil })
        XCTAssertEqual(recorder.authorizationValues, ["Bearer key"])
        XCTAssertEqual(refreshed.matches.map(\.id), ["42", "43"])
        XCTAssertEqual(refreshed.results.map(\.id), ["44"])
        XCTAssertNil(refreshed.matches.first?.score1)
        XCTAssertNil(refreshed.results.first?.score1)
    }

    func testLockScreenFallsBackToAggregateForUnsupportedFavoritesOrWrongEntity() async throws {
        for ids in [
            WidgetFavoriteIDs(matchIds: [], teamIds: ["88"], eventIds: [], playerIds: []),
            WidgetFavoriteIDs(matchIds: [], teamIds: ["88"], eventIds: [], playerIds: ["9"]),
            WidgetFavoriteIDs(matchIds: [], teamIds: ["1","2","3","4","5"], eventIds: [], playerIds: [])
        ] {
            let recorder = RequestRecorder(responses: [
                "/api/v1/widgets/teams/88": .ok(#"{"team_id":"89","name":"Other"}"#),
                favoriteMatchesPath: .ok("[]")
            ])
            _ = try await WidgetRefreshService(api: recorder.client(), lockScreen: true).refresh(source: snapshot(favorites: ids))
            XCTAssertEqual(recorder.requestPaths, ids.playerIds.isEmpty && ids.teamIds.count == 1
                ? ["/api/v1/widgets/teams/88", favoriteMatchesPath] : [favoriteMatchesPath])
        }
    }

    func testLockScreenUsesFinalOverLiveAndMostCompleteDuplicateBeforeSorting() async throws {
        let recorder = RequestRecorder(responses: [
            "/api/v1/widgets/events/77": .ok("""
                {"event_id":"77","name":"Cup","status":"ongoing","live":[
                    {"vlr_match_id":"42","status":"live","start_time":"2027-01-15T15:00:00Z","teams":[]},
                    {"vlr_match_id":"43","status":"live","teams":[{"name":"Alpha","score":0},{"score":0}]},
                    {"vlr_match_id":"43","status":"live","teams":[{"name":"Alpha"},{"name":"Beta"}]},
                    {"vlr_match_id":"43","status":"live","teams":[{"name":"Alpha","score":1},{"name":"Beta","score":0}]},
                    {"vlr_match_id":"43","status":"live","start_time":"2027-01-15T16:00:00Z","teams":[{"name":"Alpha","score":1},{"name":"Beta","score":0}]}
                ],"upcoming":[
                    {"vlr_match_id":"46","status":"upcoming","teams":[]},
                    {"vlr_match_id":"46","status":"upcoming","teams":[],"start_time":"2027-01-15T16:00:00Z"},
                    {"vlr_match_id":"45","status":"upcoming","start_time":"2027-01-15T14:00:00Z","teams":[]},
                    {"vlr_match_id":"44","status":"upcoming","teams":[{"name":"Alpha"},{"name":"Beta"}]},
                    {"vlr_match_id":"44","status":"upcoming","start_time":"2027-01-15T15:00:00Z","teams":[]},
                    {"vlr_match_id":"44","status":"upcoming","start_time":"2027-01-15T17:00:00Z","teams":[]}
                ],"recent":[{"vlr_match_id":"43","status":"completed","start_time":"2027-01-15T17:00:00Z","teams":[]},{"vlr_match_id":"45","status":"completed","teams":[]},{"vlr_match_id":"42","status":"completed","teams":[{"name":"Alpha","score":-1},{"name":"Beta","score":2}]}]}
                """)
        ])
        let source = snapshot(favorites: .init(matchIds: [], teamIds: [], eventIds: ["77"], playerIds: []))
        let now = try XCTUnwrap(ISO8601DateFormatter().date(from: "2027-01-15T16:00:00Z"))
        let refreshed = try await WidgetRefreshService(api: recorder.client(), lockScreen: true).refresh(source: source, now: now)
        XCTAssertEqual(refreshed.results.first?.startTime, now.addingTimeInterval(-3600))
        XCTAssertEqual(refreshed.matches.last?.startTime, now.addingTimeInterval(3600))
        XCTAssertEqual(refreshed.matches.last?.team2, "Beta")
        XCTAssertEqual(refreshed.results.map(\.id), ["42", "45"])
        XCTAssertEqual(refreshed.results.last?.startTime, now.addingTimeInterval(-7200))
        XCTAssertNil(refreshed.results.first?.score1)
        XCTAssertEqual(refreshed.results.first?.score2, 2)
        XCTAssertEqual(refreshed.matches.map(\.id), ["43", "44"])
        XCTAssertEqual(refreshed.matches.first?.team2, "Beta")
        XCTAssertEqual(refreshed.matches.first?.score1, 1)
        XCTAssertNotNil(refreshed.matches.first?.startTime)
    }

    func testOnlyUnusableWidgetRowsTriggerAggregateFallback() async throws {
        let path = "/api/v1/widgets/teams/88"
        let source = snapshot(favorites: .init(matchIds: [], teamIds: ["88"], eventIds: ["77"], playerIds: []))
        let event = "/api/v1/widgets/events/77"
        for rows in ["[]", #"[{"status":"completed","side":0,"teams":[{},{}]}]"#,
                     #"[{"status":"completed","vlr_match_id":"42","side":2,"teams":[{},{}]}]"#] {
            let recorder = RequestRecorder(responses: [
                event: .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","live":[{"vlr_match_id":"43","status":"live","teams":[]}]}"#),
                path: .ok(#"{"team_id":"88","name":"Alpha","recent":\#(rows)}"#), favoriteMatchesPath: .ok("[]")
            ])
            _ = try await WidgetRefreshService(api: recorder.client(), lockScreen: true).refresh(source: source)
            XCTAssertEqual(recorder.requestPaths.sorted(), (rows == "[]" ? [event, path] : [event, path, favoriteMatchesPath]).sorted())
        }
    }

    func testUndatedFinalDoesNotHideLiveMatchWithoutKickoff() async throws {
        let source = snapshot(favorites: .init(matchIds: [], teamIds: [], eventIds: ["77"], playerIds: []))
        let recorder = RequestRecorder(responses: [
            "/api/v1/widgets/events/77": .ok("""
                {"event_id":"77","name":"Cup","status":"ongoing",
                 "live":[{"vlr_match_id":"43","status":"live","teams":[]}],
                 "recent":[{"vlr_match_id":"43","status":"completed","teams":[]}]}
                """)
        ])
        let updated = try await WidgetRefreshService(api: recorder.client(), lockScreen: true).refresh(source: source)
        guard case .live(let match) = LockScreenMatchState.make(snapshot: updated, now: .now) else {
            return XCTFail("Expected live match")
        }
        XCTAssertEqual(match.id, "43")
    }

    func testFailedAggregateWithOnlyExpiredRowsDoesNotReplaceCache() async throws {
        let source = snapshot(favorites: .init(matchIds: [], teamIds: ["88"], eventIds: ["77"], playerIds: []))
        let recorder = RequestRecorder(responses: [
            "/api/v1/widgets/events/77": .ok("""
                {"event_id":"77","name":"Cup","status":"ongoing","upcoming":[
                    {"vlr_match_id":"43","status":"upcoming","teams":[],"start_time":"2020-01-01T00:00:00Z"}]}
                """)
        ])
        do {
            _ = try await WidgetRefreshService(api: recorder.client(), lockScreen: true).refresh(source: source)
            XCTFail("Expected the failed refresh to keep the cache")
        } catch {
            XCTAssertEqual(recorder.requestPaths.last, favoriteMatchesPath)
        }
    }

    func testFailedRetryRetainsRecentFinalAndExcludesOlderFinalBeyondDisplayLimit() async throws {
        let source = snapshot(favorites: .init(matchIds: [], teamIds: ["88"], eventIds: ["77"], playerIds: []))
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let url = folder.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: url)
        let repository = WidgetSnapshotRepository(sourceURL: url, refreshedURL: folder.appendingPathComponent("cache.json"))
        let now = try XCTUnwrap(ISO8601DateFormatter().date(from: "2027-01-15T16:00:00Z"))
        let cached = source.withRefreshedMatches([liveMatch(score1: 1, score2: 0)], at: now.addingTimeInterval(-900))
        XCTAssertTrue(repository.store(cached, for: source))
        let rows = (0...5).map { index in
            #"{"vlr_match_id":"\#(42 + index)","status":"completed","teams":[{"name":"Alpha","score":2},{"name":"Beta","score":1}],"start_time":"2027-01-15T15:0\#(index):00Z"}"#
        }.joined(separator: ",")
        let recorder = RequestRecorder(responses: [
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","recent":[\#(rows)]}"#)
        ])
        let coordinator = WidgetRefreshCoordinator()
        let service = WidgetRefreshService(api: recorder.client(), lockScreen: true)
        let first = await coordinator.refresh(repository: repository, service: service, now: now)
        guard case .retry(let partial, let deadline, let fallback) = first else { return XCTFail("Expected retry") }
        XCTAssertEqual(partial?.results.map(\.id), ["47", "46", "45", "44", "43"])
        XCTAssertEqual(fallback?.matches, [])
        XCTAssertEqual(deadline, now.addingTimeInterval(300))
        XCTAssertGreaterThan(try XCTUnwrap(fallback).refreshDate, deadline)
        XCTAssertTrue(repository.store(cached, for: source, partial: cached))
        let home = RequestRecorder(responses: [:])
        _ = await coordinator.refresh(
            repository: repository, service: WidgetRefreshService(api: home.client()), now: now.addingTimeInterval(1)
        )
        XCTAssertEqual(home.requestPaths.count, 1)
        let replacement = await coordinator.refresh(repository: repository, service: service, now: now.addingTimeInterval(1))
        XCTAssertEqual(replacement.snapshot?.matches, [])
        XCTAssertEqual(replacement.snapshot?.results, partial?.results)
        guard case .completed(let final, _) = LockScreenMatchState.make(snapshot: replacement.snapshot, now: now)
        else { return XCTFail("Expected a retained final") }
        XCTAssertEqual(final.id, "47")
        XCTAssertTrue(repository.store(cached, for: source))
        let waiting = await coordinator.refresh(repository: repository, service: service, now: deadline.addingTimeInterval(-1))
        XCTAssertEqual(waiting.snapshot?.results, partial?.results)
        XCTAssertGreaterThan(try XCTUnwrap(waiting.snapshot).refreshDate, deadline)
        let failedRequests = RequestRecorder(responses: [:])
        let offline = WidgetRefreshService(api: failedRequests.client(), lockScreen: true)
        let retry = await coordinator.refresh(repository: repository, service: offline, now: deadline)
        XCTAssertEqual(failedRequests.requestPaths.last, favoriteMatchesPath)
        XCTAssertEqual(retry.snapshot, waiting.snapshot)
        XCTAssertTrue(repository.store(try XCTUnwrap(fallback), for: source, completedIDs: ["42"], partial: partial))
        XCTAssertEqual(repository.loadBestSnapshot()?.matches, [])
        let stale = RequestRecorder(responses: [
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","live":[{"vlr_match_id":"42","status":"live","teams":[]} ]}"#)
        ])
        let conflict = await coordinator.refresh(
            repository: repository, service: WidgetRefreshService(api: stale.client(), lockScreen: true),
            now: deadline.addingTimeInterval(300)
        )
        XCTAssertEqual(conflict.snapshot?.matches, [])
        XCTAssertEqual(conflict.snapshot?.results, partial?.results)
        let offlineRestart = await WidgetRefreshCoordinator().refresh(repository: repository, service: offline, now: deadline)
        XCTAssertEqual(offlineRestart.snapshot, partial)
        let successful = RequestRecorder(responses: [
            "/api/v1/widgets/teams/88": .ok(#"{"team_id":"88","name":"Alpha","recent":[]}"#),
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","live":[{"vlr_match_id":"42","status":"live","teams":[]}]}"#)
        ])
        let full = await WidgetRefreshCoordinator().refresh(
            repository: repository, service: WidgetRefreshService(api: successful.client(), lockScreen: true), now: deadline
        )
        guard case .available = full else { return XCTFail("Expected full refresh") }
        XCTAssertEqual(full.snapshot?.matches, [])
        XCTAssertNil(repository.loadEnvelope(for: source)?.partial)

        let complete = RequestRecorder(responses: [
            "/api/v1/widgets/teams/88": .ok(#"{"team_id":"88","name":"Alpha","recent":[]}"#),
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","recent":[\#(rows)]}"#)
        ])
        let clean = WidgetSnapshotRepository(sourceURL: url, refreshedURL: folder.appendingPathComponent("full.json"))
        let result = await WidgetRefreshCoordinator().refresh(
            repository: clean, service: WidgetRefreshService(api: complete.client(), lockScreen: true), now: now
        )
        XCTAssertEqual(result.snapshot?.results.count, 5)
        XCTAssertTrue(clean.loadEnvelope(for: source)?.completedIDs?.contains("42") == true)

        let unwritable = WidgetSnapshotRepository(sourceURL: url, refreshedURL: nil)
        let memory = WidgetRefreshCoordinator()
        _ = await memory.refresh(repository: unwritable, service: service, now: now)
        let retried = await memory.refresh(
            repository: unwritable, service: WidgetRefreshService(api: successful.client(), lockScreen: true), now: deadline
        )
        XCTAssertEqual(retried.snapshot?.matches, [])
        let repeated = await memory.refresh(
            repository: unwritable, service: WidgetRefreshService(api: successful.client(), lockScreen: true),
            now: deadline.addingTimeInterval(1800)
        )
        XCTAssertEqual(repeated.snapshot?.matches, [])
        XCTAssertEqual(partial?.results.first?.score1, 2)
        var hidden = source
        hidden.spoilersHidden = true
        try JSONEncoder().encode(hidden).write(to: url)
        let redacted = await memory.refresh(repository: unwritable, service: service, now: now)
        XCTAssertEqual(redacted.snapshot?.results.count, 5)
        XCTAssertTrue(redacted.snapshot?.results.allSatisfy { $0.score1 == nil && $0.score2 == nil } == true)
    }

    func testPartialRefreshFallsBackToCacheAtKickoffBeforeRetry() async throws {
        let source = snapshot(favorites: .init(matchIds: [], teamIds: ["88"], eventIds: ["77"], playerIds: []))
        let responses: [String: Response] = [
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","upcoming":[{"vlr_match_id":"43","status":"upcoming","start_time":"2027-01-15T16:02:00Z","teams":[]}]}"#),
            "/api/v1/widgets/teams/88": .ok(#"{"team_id":"88","name":"Alpha","recent":[{"status":"completed","side":2,"teams":[{},{}]}]}"#)
        ]
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let url = folder.appendingPathComponent("source.json")
        try JSONEncoder().encode(source).write(to: url)
        let repository = WidgetSnapshotRepository(sourceURL: url, refreshedURL: folder.appendingPathComponent("cache.json"))
        let now = try XCTUnwrap(ISO8601DateFormatter().date(from: "2027-01-15T16:00:00Z"))
        let cached = source.withRefreshedMatches([liveMatch(score1: 1, score2: 0)], at: now.addingTimeInterval(-3600))
        let memory = WidgetRefreshCoordinator()
        let unwritable = WidgetSnapshotRepository(sourceURL: url, refreshedURL: nil)
        let full = RequestRecorder(responses: [
            "/api/v1/widgets/teams/88": .ok(#"{"team_id":"88","name":"Alpha","recent":[]}"#),
            "/api/v1/widgets/events/77": .ok(#"{"event_id":"77","name":"Cup","status":"ongoing","live":[{"vlr_match_id":"42","status":"live","teams":[]}]}"#)
        ])
        _ = await memory.refresh(
            repository: unwritable, service: WidgetRefreshService(api: full.client(), lockScreen: true),
            now: now.addingTimeInterval(-3600)
        )
        let outcome = await memory.refresh(
            repository: unwritable, service: WidgetRefreshService(api: RequestRecorder(responses: responses).client(), lockScreen: true), now: now
        )
        guard case .retry(let fresh, _, let backup) = outcome else { return XCTFail("Expected partial refresh") }
        XCTAssertEqual(fresh?.matches.map(\.id), ["43"])
        XCTAssertEqual(backup?.matches.map(\.id), ["42"])
        let recorder = RequestRecorder(responses: responses)
        var original = cached
        original.matches.insert(liveMatch(score1: 2, score2: 1, id: "43"), at: 0)
        XCTAssertTrue(repository.store(original, for: source))
        let coordinator = WidgetRefreshCoordinator()
        let service = WidgetRefreshService(api: recorder.client(), lockScreen: true)
        let first = await coordinator.refresh(repository: repository, service: service, now: now)
        guard case .retry(let partial, let deadline, let fallback) = first else { return XCTFail("Expected retry") }
        XCTAssertEqual(fallback, cached)
        XCTAssertEqual(deadline, now.addingTimeInterval(300))
        XCTAssertEqual(partial?.matches.map(\.id), ["43"])
        XCTAssertEqual(partial?.savedAtEpochMillis, cached.savedAtEpochMillis)
        XCTAssertEqual(repository.loadBestSnapshot(), cached)
        XCTAssertEqual(recorder.requestPaths.last, favoriteMatchesPath)
        try FileManager.default.removeItem(at: folder.appendingPathComponent("cache.json"))
        let second = await coordinator.refresh(repository: repository, service: service, now: now.addingTimeInterval(60))
        XCTAssertEqual(second, first)
        let kickoff = now.addingTimeInterval(120)
        let timeline = LockScreenMatchProvider.timeline(snapshot: partial, now: now, refreshDate: deadline, fallback: fallback)
        let next = try XCTUnwrap(timeline.entries.dropFirst().first)
        XCTAssertEqual(next.date, kickoff)
        XCTAssertEqual(next.snapshot?.matches.first?.id, "42")
        XCTAssertNil(next.snapshot?.matches.first?.score1)
        let delayed = LockScreenMatchProvider.timeline(
            snapshot: partial, now: kickoff, refreshDate: deadline, fallback: fallback
        )
        XCTAssertEqual(delayed.entries.first?.snapshot, cached)
        var newer = cached
        newer.matches = [liveMatch(score1: 1, score2: 0, id: "43")]
        XCTAssertTrue(repository.store(newer, for: source, partial: partial))
        let promoted = await coordinator.refresh(repository: repository, service: service, now: kickoff)
        XCTAssertEqual(promoted.snapshot, newer)
        try FileManager.default.removeItem(at: folder.appendingPathComponent("cache.json"))
        let missing = await coordinator.refresh(repository: repository, service: service, now: kickoff)
        XCTAssertEqual(missing, promoted)
        var restored = cached
        restored.matches = [liveMatch(score1: 3, score2: 1)]
        XCTAssertTrue(repository.store(restored, for: source, partial: partial))
        let expired = await coordinator.refresh(repository: repository, service: service, now: kickoff)
        XCTAssertEqual(expired, .retry(snapshot: restored, refreshAfter: deadline))
        XCTAssertEqual(recorder.requestPaths.count, 3)
        let failed = await coordinator.refresh(repository: repository, service: service, now: deadline)
        XCTAssertEqual(failed, .retry(snapshot: restored, refreshAfter: deadline.addingTimeInterval(300)))
        let throttled = await coordinator.refresh(repository: repository, service: service, now: deadline.addingTimeInterval(1))
        XCTAssertEqual(throttled, failed)
        XCTAssertEqual(recorder.requestPaths.count, 6)
        let restarted = await WidgetRefreshCoordinator().refresh(repository: repository, service: service, now: deadline)
        XCTAssertEqual(restarted.snapshot, restored)
        XCTAssertEqual(repository.loadBestSnapshot(), restored)
    }

    private func snapshot(
        savedAtEpochMillis: Int64 = 1,
        favorites: WidgetFavoriteIDs,
        spoilersHidden: Bool = false,
        matches: [UpcomingMatch] = []
    ) -> UpcomingMatchesSnapshot {
        UpcomingMatchesSnapshot(
            savedAtEpochMillis: savedAtEpochMillis,
            clientId: testClientId,
            hasFavorites: true,
            favorites: favorites,
            spoilersHidden: spoilersHidden,
            matches: matches,
            theme: .preview
        )
    }

    private func liveMatch(score1: Int?, score2: Int?, id: String = "42") -> UpcomingMatch {
        UpcomingMatch(
            id: id,
            event: "Champions",
            team1: "Alpha",
            team2: "Beta",
            startTimeEpochMillis: nil,
            status: .live,
            score1: score1,
            score2: score2,
            format: "BO3",
            stage: "Final"
        )
    }

    private func assertTimeline(
        _ outcome: WidgetRefreshOutcome,
        at date: Date,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        let plan = UpcomingMatchesProvider.timelinePlan(for: outcome, at: date)
        XCTAssertEqual(plan.entry.date, date, file: file, line: line)
        XCTAssertEqual(plan.entry.snapshot, outcome.snapshot, file: file, line: line)
        XCTAssertEqual(plan.refreshDate, outcome.refreshDate, file: file, line: line)
    }
}

private struct Response {
    let statusCode: Int
    let body: Data

    static func ok(_ body: String) -> Response {
        Response(statusCode: 200, body: Data(body.utf8))
    }
}

private final class RequestRecorder {
    private let lock = NSLock()
    private let responses: [String: Response]
    private let delayNanoseconds: UInt64
    private(set) var authorizationValues = Set<String>()
    private(set) var appNameValues = Set<String>()
    private(set) var requestPaths: [String] = []
    private(set) var requestQueries: [String?] = []

    init(responses: [String: Response], delayNanoseconds: UInt64 = 0) {
        self.responses = responses
        self.delayNanoseconds = delayNanoseconds
    }

    func client(authorization: String? = nil) -> WidgetAPIClient {
        WidgetAPIClient(
            baseURL: URL(string: "https://fixture.invalid")!,
            authorization: authorization
        ) { [self] request in
            if delayNanoseconds > 0 { try await Task.sleep(nanoseconds: delayNanoseconds) }
            let response = response(for: request)
            guard let response, let url = request.url else {
                throw WidgetRefreshError.invalidResponse
            }
            return (
                response.body,
                HTTPURLResponse(
                    url: url,
                    statusCode: response.statusCode,
                    httpVersion: nil,
                    headerFields: nil
                )!
            )
        }
    }

    private func response(for request: URLRequest) -> Response? {
        lock.lock()
        defer { lock.unlock() }
        if let value = request.value(forHTTPHeaderField: "Authorization") {
            authorizationValues.insert(value)
        }
        if let value = request.value(forHTTPHeaderField: "app-name") {
            appNameValues.insert(value)
        }
        let path = request.url?.path ?? ""
        requestPaths.append(path)
        requestQueries.append(request.url?.query)
        if let response = responses[path] {
            return response
        }
        return responses[path.hasSuffix("/") ? String(path.dropLast()) : path + "/"]
    }
}

private let testClientId = "01996ff9-3000-7000-8000-000000000001"
private let favoriteMatchesPath = "/api/v1/favorites/\(testClientId)/matches"
