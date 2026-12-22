import Foundation
import WidgetKit
import os

enum WidgetSnapshotStore {
    private static let writeQueue = DispatchQueue(label: "dev.staticvar.vlr.widget-snapshot")
    private static let logger = Logger(subsystem: "dev.staticvar.vlr.ios", category: "WidgetSnapshot")

    static func setSpoilersHidden(_ enabled: Bool, matchesJSON: String, snapshotURL: URL? = VLRWidgetContract.snapshotURL) async throws {
        let matches = try JSONDecoder().decode([UpcomingMatch].self, from: Data(matchesJSON.utf8))
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            writeQueue.async {
                do {
                    if let url = snapshotURL,
                       FileManager.default.fileExists(atPath: url.path) {
                        let data = try Data(contentsOf: url)
                        let snapshot = try JSONDecoder().decode(UpcomingMatchesSnapshot.self, from: data)
                        var updated = snapshot
                        updated.spoilersHidden = enabled
                        updated.matches = enabled ? matches.map { $0.withoutScores() } : matches
                        if enabled { updated.results = snapshot.results.map { $0.withoutScores() } }
                        try write(JSONEncoder().encode(updated), to: url, configuration: updated)
                    } else if enabled, let snapshotURL {
                        updateRefreshCaches(for: snapshotURL)
                    }
                    reloadHomeWidgets()
                    continuation.resume()
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    static func write(_ data: Data, to source: URL, configuration: UpcomingMatchesSnapshot) throws {
        var failure: NSError?
        var result: Result<Void, Error>?
        NSFileCoordinator().coordinate(writingItemAt: source, options: .forReplacing, error: &failure) { url in
            result = Result {
                let previous = try? Data(contentsOf: url)
                try data.write(to: url, options: .atomic)
                let old = previous.flatMap { try? JSONDecoder().decode(UpcomingMatchesSnapshot.self, from: $0) }
                updateRefreshCaches(for: url, previous: old, configuration: configuration)
            }
        }
        if let failure { throw failure }
        try result?.get()
    }

    private static func updateRefreshCaches(
        for source: URL, previous: UpcomingMatchesSnapshot? = nil, configuration: UpcomingMatchesSnapshot? = nil
    ) {
        for name in [VLRWidgetContract.refreshedSnapshotFilename, VLRWidgetContract.lockScreenRefreshFilename] {
            let url = source.deletingLastPathComponent().appendingPathComponent(name)
            if let previous, let configuration, previous.clientId == configuration.clientId,
               previous.favorites == configuration.favorites, configuration.hasFavorites,
               let data = try? Data(contentsOf: url),
               let cache = try? JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: data),
               cache.sourceSignature == previous.sourceSignature || cache.sourceSignature == configuration.sourceSignature,
               cache.snapshot.savedAtEpochMillis >= configuration.savedAtEpochMillis ||
                (name == VLRWidgetContract.lockScreenRefreshFilename &&
                    (cache.partial != nil || cache.completedIDs?.isEmpty == false)) {
                var fallback = cache.snapshot.usingConfiguration(from: configuration)
                let replaced = fallback.savedAtEpochMillis < configuration.savedAtEpochMillis
                let finals = (cache.completedIDs ?? []).union(configuration.results.map(\.id))
                if replaced { fallback = configuration }
                if name == VLRWidgetContract.lockScreenRefreshFilename {
                    fallback.retainFinals(from: replaced ? cache.snapshot : configuration, ids: finals)
                }
                let restore = !configuration.spoilersHidden && (replaced || previous.spoilersHidden || cache.needsRefresh == true)
                var partial = cache.partial?.usingConfiguration(from: configuration)
                if let rows = partial?.matches {
                    let affected = finals.intersection(rows.map(\.id))
                    partial?.retainFinals(from: fallback, ids: affected)
                }
                if replaced, var retained = partial {
                    for row in fallback.matches {
                        if let index = retained.matches.firstIndex(where: { $0.id == row.id }) {
                            if retained.matches[index].status != .live {
                                retained.matches[index] = row
                            }
                        } else {
                            retained.matches.append(row)
                        }
                    }
                    retained.matches.sort { left, right in
                        if left.status != right.status { return left.status == .live }
                        if left.startTime != right.startTime {
                            return (left.startTime ?? .distantFuture) < (right.startTime ?? .distantFuture)
                        }
                        return left.id < right.id
                    }
                    partial = retained
                }
                if restore {
                    func visible(_ row: UpcomingMatch) -> UpcomingMatch {
                        guard row.score1 == nil || row.score2 == nil else { return row }
                        guard let scored = configuration.matches.first(where: {
                            $0.id == row.id && $0.status == row.status && $0.team1 == row.team1 && $0.team2 == row.team2 &&
                                $0.score1 != nil && $0.score2 != nil
                        }) else { return row }
                        return row.withScores(from: scored)
                    }
                    fallback.matches = fallback.matches.map(visible)
                    if let matches = partial?.matches { partial?.matches = matches.map(visible) }
                }
                let updated = RefreshedSnapshotEnvelope(
                    needsRefresh: replaced || restore || cache.needsRefresh == true,
                    completedIDs: name == VLRWidgetContract.lockScreenRefreshFilename ? finals : cache.completedIDs,
                    partial: partial,
                    sourceSignature: configuration.sourceSignature,
                    snapshot: fallback
                )
                do {
                    try JSONEncoder().encode(updated).write(to: url, options: .atomic)
                    continue
                } catch {
                    logger.error("Could not update widget cache. Removing it.")
                }
            }
            do {
                try FileManager.default.removeItem(at: url)
            } catch CocoaError.fileNoSuchFile {
                continue
            } catch {
                logger.error("Unable to clear widget refresh cache: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    private static func reloadHomeWidgets() {
        for kind in VLRWidgetContract.homeWidgetKinds + VLRWidgetContract.lockScreenWidgetKinds {
            WidgetCenter.shared.reloadTimelines(ofKind: kind)
        }
    }

    static func publish(_ snapshotJSON: String) {
        guard let data = snapshotJSON.data(using: .utf8) else { return }

        writeQueue.async {
            guard let snapshotURL = VLRWidgetContract.snapshotURL else { return }

            if (try? Data(contentsOf: snapshotURL)) == data {
                return
            }

            do {
                let snapshot = try JSONDecoder().decode(UpcomingMatchesSnapshot.self, from: data)
                try write(data, to: snapshotURL, configuration: snapshot)
                reloadHomeWidgets()
            } catch {
                logger.error("Unable to publish widget snapshot: \(error.localizedDescription, privacy: .public)")
            }
        }
    }
}
