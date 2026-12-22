import AppIntents
import XCTest
import shared
@testable import VLR

@MainActor
final class SiriActionsTests: XCTestCase {
    func testFreshUpcomingMatchIncludesTeamsEventAndLocalStartTime() {
        let timestamp: Int64 = 1_900_000_000_000
        let response = summary(match(timestamp: timestamp))
        XCTAssertTrue(response.contains("Fnatic versus Sentinels in Champions starts"))
        let formatter = DateFormatter()
        formatter.dateStyle = .full
        formatter.timeStyle = .short
        XCTAssertTrue(response.contains(formatter.string(from: Date(timeIntervalSince1970: Double(timestamp) / 1_000))))
        XCTAssertFalse(response.contains("saved"))
    }

    func testLiveMatchNeverSpeaksScores() {
        let response = summary(match(status: "LIVE"))
        XCTAssertEqual(response, "Fnatic versus Sentinels in Champions is live.")
    }

    func testStaleMatchDisclosesSavedSchedule() {
        let response = summary(match(), refreshed: false)
        XCTAssertTrue(response.hasPrefix("From saved matches:"))
        XCTAssertTrue(response.hasSuffix("The schedule may have changed."))
    }

    func testMissingStartTimeIsExplicit() {
        XCTAssertEqual(summary(match()), "Fnatic versus Sentinels in Champions is upcoming. The start time has not been announced.")
    }

    func testNoFavoritesExplainsHowToStart() {
        let result = SiriMatchResult(match: nil, hasFavorites: false, refreshed: true)
        XCTAssertEqual(SiriMatchResponse.summary(result), "Add favorite teams, players, matches, or events in Val Esports first.")
    }

    func testSuccessfulEmptyScheduleSaysNoMatches() {
        XCTAssertEqual(summary(nil), "There are no live or upcoming matches from your favorites right now.")
    }

    func testFailedRefreshWithoutCachedMatchDoesNotClaimNoMatches() {
        XCTAssertEqual(summary(nil, refreshed: false), SiriMatchResponse.unavailable)
    }

    func testNextMatchIntentRunsAgainstAppServices() async throws {
        let result = try await NextFavoriteMatchIntent().perform()
        XCTAssertFalse(try XCTUnwrap(result.value).isEmpty)
    }

    func testOpenNextMatchIntentRunsExistingDeepLinkHandoff() async throws {
        let result = try await OpenNextFavoriteMatchIntent().perform()
        let url = try XCTUnwrap(result.value)
        XCTAssertEqual(url.scheme, "https")
        XCTAssertEqual(url.host, "valesports.app")
        XCTAssertTrue(url.path == "/" || url.path.hasPrefix("/match/"))
    }

    func testSpoilerCycleRestoresWidgetScoresWithoutChangingScheduleFreshness() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let url = folder.appendingPathComponent(VLRWidgetContract.snapshotFilename)
        let caches = [VLRWidgetContract.refreshedSnapshotFilename, VLRWidgetContract.lockScreenRefreshFilename]
            .map { folder.appendingPathComponent($0) }
        let data = Data("""
        {"savedAtEpochMillis":123,"hasFavorites":true,"spoilersHidden":false,
         "favorites":{"matchIds":["42"],"teamIds":[],"eventIds":[],"playerIds":[]},
         "matches":[{"id":"42","event":"Final","team1":"Alpha","team2":"Bravo",
         "startTimeEpochMillis":null,"status":"LIVE","score1":13,"score2":7,"format":"BO3","stage":""}],
         "results":[{"id":"41","event":"Final","team1":"Alpha","team2":"Bravo",
         "status":"COMPLETED","score1":2,"score2":1,"format":"BO3","stage":""}],
         "theme":{"background":0,"surface":0,"accent":0,"content":0,"secondary":0,"border":0,"monospace":false}}
        """.utf8)
        let source = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from: data)
        let matchesJSON = String(decoding: try JSONEncoder().encode(source.matches), as: UTF8.self)
        try data.write(to: url)
        try data.write(to: caches[0])
        var refreshed = source
        refreshed.savedAtEpochMillis = 456
        refreshed.results = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from:
            Data(String(decoding: data, as: UTF8.self).replacingOccurrences(of: "41", with: "99").utf8)
        ).results
        let envelope = RefreshedSnapshotEnvelope(completedIDs: ["99"], partial: refreshed, sourceSignature: source.sourceSignature, snapshot: refreshed)
        try JSONEncoder().encode(envelope).write(to: caches[1])
        try await WidgetSnapshotStore.setSpoilersHidden(true, matchesJSON: matchesJSON, snapshotURL: url)
        let hidden = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from: Data(contentsOf: url))
        XCTAssertTrue(hidden.spoilersHidden)
        XCTAssertFalse(FileManager.default.fileExists(atPath: caches[0].path))
        let cache = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(cache.sourceSignature, hidden.sourceSignature)
        XCTAssertEqual(cache.snapshot.results.first?.id, "99")
        XCTAssertEqual(cache.snapshot.savedAtEpochMillis, 456)
        XCTAssertEqual(cache.partial?.results.first?.id, "99")
        XCTAssertNil(cache.partial?.results.first?.score1)
        XCTAssertNil(cache.partial?.matches.first?.score2)
        XCTAssertNil(cache.snapshot.results.first?.score1)
        XCTAssertNil(cache.snapshot.matches.first?.score2)
        XCTAssertNil(hidden.matches.first?.score1)
        XCTAssertNil(hidden.matches.first?.score2)
        XCTAssertEqual(hidden.results.first?.id, "41")
        XCTAssertNil(hidden.results.first?.score1)
        XCTAssertNil(hidden.results.first?.score2)
        XCTAssertEqual(hidden.savedAtEpochMillis, 123)
        XCTAssertEqual(hidden.favorites.matchIds, ["42"])
        try await WidgetSnapshotStore.setSpoilersHidden(false, matchesJSON: matchesJSON, snapshotURL: url)
        let visible = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from: Data(contentsOf: url))
        XCTAssertFalse(visible.spoilersHidden)
        XCTAssertEqual(visible.matches.first?.id, "42")
        XCTAssertEqual(visible.matches.first?.score1, 13)
        XCTAssertEqual(visible.matches.first?.score2, 7)
        XCTAssertEqual(visible.savedAtEpochMillis, 123)
        let restored = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(restored.sourceSignature, visible.sourceSignature)
        XCTAssertEqual(restored.completedIDs, ["99", "41"])
        XCTAssertEqual(restored.needsRefresh, true)
        XCTAssertEqual(restored.snapshot.matches.first?.score1, 13)
        XCTAssertEqual(restored.partial?.matches.first?.score2, 7)
        XCTAssertEqual(restored.partial?.results.first?.id, "99")
        XCTAssertNil(restored.partial?.results.first?.score1)
        try await WidgetSnapshotStore.setSpoilersHidden(true, matchesJSON: matchesJSON, snapshotURL: url)
        let again = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(again.snapshot.results.first?.id, "99")
        XCTAssertNil(again.snapshot.results.first?.score1)

        try data.write(to: url)
        var full = envelope
        full.partial = nil
        try JSONEncoder().encode(full).write(to: caches[1])
        var newer = hidden
        newer.savedAtEpochMillis = 789
        newer.matches = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from:
            Data(String(decoding: data, as: UTF8.self).replacingOccurrences(of: "42", with: "99").utf8)
        ).matches.map { $0.withoutScores() }
        try WidgetSnapshotStore.write(JSONEncoder().encode(newer), to: url, configuration: newer)
        let fallback = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(fallback.needsRefresh, true)
        XCTAssertNil(fallback.partial)
        XCTAssertTrue(fallback.snapshot.matches.isEmpty)
        let final = try XCTUnwrap(fallback.snapshot.results.first { $0.id == "99" })
        XCTAssertNil(final.score1)
        XCTAssertNil(final.score2)

        try data.write(to: url)
        try JSONEncoder().encode(envelope).write(to: caches[1])
        var stale = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from:
            Data(String(decoding: data, as: UTF8.self).replacingOccurrences(of: "13,", with: "11,").utf8)
        )
        for timestamp: Int64 in [789, 790] {
            stale.savedAtEpochMillis = timestamp
            try WidgetSnapshotStore.write(JSONEncoder().encode(stale), to: url, configuration: stale)
        }
        let retained = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(stale.matches.first?.score1, 11)
        XCTAssertEqual(retained.partial?.matches.first?.score1, 13)

        stale.savedAtEpochMillis += 1
        stale.matches = []
        stale.results = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from:
            Data(String(decoding: data, as: UTF8.self).replacingOccurrences(of: "41", with: "42").utf8)
        ).results
        try WidgetSnapshotStore.write(JSONEncoder().encode(stale), to: url, configuration: stale)
        let finished = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(finished.partial?.matches, [])
        XCTAssertTrue(finished.partial?.results.contains { $0.id == "42" } == true)
        XCTAssertEqual(finished.needsRefresh, true)

        func upcoming(_ id: String, _ kickoff: Int64) -> VLR.UpcomingMatch {
            VLR.UpcomingMatch(
                id: id, event: "Cup", team1: "Alpha", team2: "Bravo", startTimeEpochMillis: kickoff,
                status: .upcoming, score1: nil, score2: nil, format: "BO3", stage: ""
            )
        }
        try data.write(to: url)
        var partial = source
        partial.results = []
        partial.matches.append(upcoming("44", 18000))
        let liveCache = RefreshedSnapshotEnvelope(
            completedIDs: [], partial: partial, sourceSignature: source.sourceSignature, snapshot: partial
        )
        try JSONEncoder().encode(liveCache).write(to: caches[1])
        var schedule = source
        schedule.savedAtEpochMillis = 800
        schedule.results = []
        schedule.matches = [upcoming("42", 16000), upcoming("43", 17000)]
        try WidgetSnapshotStore.write(JSONEncoder().encode(schedule), to: url, configuration: schedule)
        let merged = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(merged.partial?.matches.map(\.id), ["42", "43", "44"])
        XCTAssertEqual(merged.partial?.matches.first?.status, .live)
        XCTAssertEqual(merged.partial?.matches.first?.score1, 13)

        stale.savedAtEpochMillis = 850
        try WidgetSnapshotStore.write(JSONEncoder().encode(stale), to: url, configuration: stale)
        schedule.savedAtEpochMillis = 900
        schedule.matches = source.matches
        try WidgetSnapshotStore.write(JSONEncoder().encode(schedule), to: url, configuration: schedule)
        let replay = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertTrue(replay.completedIDs?.contains("42") == true)
        XCTAssertFalse(try XCTUnwrap(replay.partial).matches.contains { $0.id == "42" })

        var crowded = partial
        crowded.savedAtEpochMillis = 1200
        crowded.results = try (1...5).map { index in
            let json = String(decoding: data, as: UTF8.self)
                .replacingOccurrences(of: "41", with: "9\(index)")
            var result = try XCTUnwrap(JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from: Data(json.utf8)).results.first)
            result.startTimeEpochMillis = 100
            return result
        }
        try data.write(to: url)
        let newerCache = RefreshedSnapshotEnvelope(
            completedIDs: Set(crowded.results.map(\.id)), partial: partial,
            sourceSignature: source.sourceSignature, snapshot: crowded
        )
        try JSONEncoder().encode(newerCache).write(to: caches[1])
        try WidgetSnapshotStore.write(JSONEncoder().encode(stale), to: url, configuration: stale)
        let capped = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(capped.snapshot.results.count, 5)
        XCTAssertFalse(capped.snapshot.results.contains { $0.id == "42" })
        XCTAssertTrue(capped.completedIDs?.contains("42") == true)
        XCTAssertFalse(try XCTUnwrap(capped.partial).matches.contains { $0.id == "42" })

        var upcomingOnly = partial
        upcomingOnly.matches = [upcoming("44", 18000)]
        let separate = RefreshedSnapshotEnvelope(
            completedIDs: ["99"], partial: upcomingOnly, sourceSignature: source.sourceSignature, snapshot: refreshed
        )
        try data.write(to: url)
        try JSONEncoder().encode(separate).write(to: caches[1])
        try await WidgetSnapshotStore.setSpoilersHidden(true, matchesJSON: matchesJSON, snapshotURL: url)
        let isolated = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(isolated.partial?.results, [])
        XCTAssertEqual(isolated.snapshot.matches.first?.status, .live)
        XCTAssertTrue(isolated.snapshot.results.contains { $0.id == "99" })

        var sparse = liveCache
        sparse.partial?.matches = source.matches.map { $0.withoutScores() }
        try data.write(to: url)
        try JSONEncoder().encode(sparse).write(to: caches[1])
        var scored = source
        scored.savedAtEpochMillis = 801
        try WidgetSnapshotStore.write(JSONEncoder().encode(scored), to: url, configuration: scored)
        let filled = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
        XCTAssertEqual(filled.partial?.matches.first?.score1, 13)

        for publishFirst in [true, false] {
            try data.write(to: url)
            try JSONEncoder().encode(envelope).write(to: caches[1])
            var published = hidden
            published.savedAtEpochMillis = 789
            let bytes = try JSONEncoder().encode(published)
            if publishFirst { try WidgetSnapshotStore.write(bytes, to: url, configuration: published) }
            try await WidgetSnapshotStore.setSpoilersHidden(true, matchesJSON: matchesJSON, snapshotURL: url)
            if !publishFirst { try WidgetSnapshotStore.write(bytes, to: url, configuration: published) }
            try await WidgetSnapshotStore.setSpoilersHidden(false, matchesJSON: matchesJSON, snapshotURL: url)
            let current = try JSONDecoder().decode(VLR.UpcomingMatchesSnapshot.self, from: Data(contentsOf: url))
            let saved = try JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: Data(contentsOf: caches[1]))
            XCTAssertEqual(saved.sourceSignature, current.sourceSignature)
            XCTAssertEqual(saved.completedIDs, ["99", "41"])
            XCTAssertEqual(saved.snapshot.savedAtEpochMillis, 789)
            XCTAssertNil(saved.partial?.results.first?.score1)
        }
    }

    private func summary(_ match: UpcomingWidgetMatch?, refreshed: Bool = true) -> String {
        SiriMatchResponse.summary(SiriMatchResult(match: match, hasFavorites: true, refreshed: refreshed))
    }

    private func match(status: String = "UPCOMING", timestamp: Int64? = nil) -> UpcomingWidgetMatch {
        UpcomingWidgetMatch(
            id: "test-match",
            event: "Champions",
            team1: "Fnatic",
            team2: "Sentinels",
            startTimeEpochMillis: timestamp.map { KotlinLong(value: $0) },
            status: status,
            score1: KotlinInt(value: 13),
            score2: KotlinInt(value: 7),
            format: "BO3",
            stage: "Final",
            team1Id: nil,
            team2Id: nil,
            team1Logo: nil,
            team2Logo: nil
        )
    }
}
