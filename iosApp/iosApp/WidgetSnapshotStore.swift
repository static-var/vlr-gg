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
                        clearRefreshCaches(for: snapshotURL)
                    }
                    reloadHomeWidgets()
                    continuation.resume()
                } catch {
                    continuation.resume(throwing: error)
                }
            }
        }
    }

    private static func write(_ data: Data, to source: URL, configuration: UpcomingMatchesSnapshot) throws {
        var failure: NSError?
        var result: Result<Void, Error>?
        NSFileCoordinator().coordinate(writingItemAt: source, options: .forReplacing, error: &failure) { url in
            result = Result {
                let previous = configuration.spoilersHidden ? (try? Data(contentsOf: url)) : nil
                try data.write(to: url, options: .atomic)
                if configuration.spoilersHidden {
                    let old = previous.flatMap { try? JSONDecoder().decode(UpcomingMatchesSnapshot.self, from: $0) }
                    clearRefreshCaches(for: url, previous: old, hidden: configuration)
                }
            }
        }
        if let failure { throw failure }
        try result?.get()
    }

    private static func clearRefreshCaches(
        for source: URL, previous: UpcomingMatchesSnapshot? = nil, hidden: UpcomingMatchesSnapshot? = nil
    ) {
        for name in [VLRWidgetContract.refreshedSnapshotFilename, VLRWidgetContract.lockScreenRefreshFilename] {
            let url = source.deletingLastPathComponent().appendingPathComponent(name)
            if let previous, let hidden, previous.clientId == hidden.clientId,
               previous.favorites == hidden.favorites, hidden.hasFavorites,
               let data = try? Data(contentsOf: url),
               let cache = try? JSONDecoder().decode(RefreshedSnapshotEnvelope.self, from: data),
               cache.sourceSignature == previous.sourceSignature || cache.sourceSignature == hidden.sourceSignature,
               cache.snapshot.savedAtEpochMillis >= hidden.savedAtEpochMillis {
                let redacted = RefreshedSnapshotEnvelope(
                    completedIDs: cache.completedIDs,
                    partial: cache.partial?.usingConfiguration(from: hidden),
                    sourceSignature: hidden.sourceSignature,
                    snapshot: cache.snapshot.usingConfiguration(from: hidden)
                )
                do {
                    try JSONEncoder().encode(redacted).write(to: url, options: .atomic)
                    continue
                } catch {
                    logger.error("Could not redact widget cache. Removing it.")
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
