import Foundation
import os

enum WidgetRefreshError: Error, Equatable {
    case invalidResponse
    case httpStatus(Int)
}

struct WidgetAPIClient: Sendable {
    typealias Loader = @Sendable (URLRequest) async throws -> (Data, HTTPURLResponse)

    private let baseURL: URL
    private let loader: Loader
    private let authorization: String?

    init(baseURL: URL, authorization: String?, loader: @escaping Loader) {
        self.baseURL = baseURL
        self.authorization = authorization?.trimmingCharacters(in: .whitespacesAndNewlines)
        self.loader = loader
    }

    static func live(authorization: String?) -> WidgetAPIClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 8
        configuration.timeoutIntervalForResource = 12
        configuration.waitsForConnectivity = false
        let session = URLSession(configuration: configuration)
        return WidgetAPIClient(
            baseURL: URL(string: "https://val-esports-backend.akhilnarang.dev")!,
            authorization: authorization
        ) { request in
            let (data, response) = try await session.data(for: request)
            guard let response = response as? HTTPURLResponse else {
                throw WidgetRefreshError.invalidResponse
            }
            return (data, response)
        }
    }

    func get<Value: Decodable>(_ path: String, as type: Value.Type = Value.self) async throws -> Value {
        guard let url = URL(string: path, relativeTo: baseURL) else {
            throw WidgetRefreshError.invalidResponse
        }
        var request = URLRequest(url: url)
        request.timeoutInterval = 8
        request.setValue("dev.staticvar.vlr", forHTTPHeaderField: "app-name")
        let preferredLanguages = Locale.preferredLanguages
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        if !preferredLanguages.isEmpty {
            request.setValue(preferredLanguages.joined(separator: ","), forHTTPHeaderField: "Accept-Language")
        }
        if let authorization, !authorization.isEmpty {
            request.setValue(authorization, forHTTPHeaderField: "Authorization")
        }

        let (data, response) = try await loader(request)
        guard (200..<300).contains(response.statusCode) else {
            throw WidgetRefreshError.httpStatus(response.statusCode)
        }
        return try JSONDecoder().decode(Value.self, from: data)
    }
}

struct WidgetSnapshotRepository {
    private static let logger = Logger(subsystem: "dev.staticvar.vlr.ios.widget", category: "Snapshot")

    let sourceURL: URL?
    let refreshedURL: URL?

    init(
        sourceURL: URL? = VLRWidgetContract.snapshotURL,
        refreshedURL: URL? = VLRWidgetContract.refreshedSnapshotURL
    ) {
        self.sourceURL = sourceURL
        self.refreshedURL = refreshedURL
    }

    func loadSource() -> UpcomingMatchesSnapshot? {
        decode(UpcomingMatchesSnapshot.self, from: sourceURL)
    }

    func loadBestSnapshot() -> UpcomingMatchesSnapshot? {
        guard let source = loadSource() else { return nil }
        return loadRefreshedSnapshot(for: source) ?? source
    }

    func loadRefreshedSnapshot(for source: UpcomingMatchesSnapshot) -> UpcomingMatchesSnapshot? {
        loadEnvelope(for: source)?.snapshot.usingConfiguration(from: source)
    }

    func loadEnvelope(for source: UpcomingMatchesSnapshot) -> RefreshedSnapshotEnvelope? {
        guard
            let envelope = decode(RefreshedSnapshotEnvelope.self, from: refreshedURL),
            envelope.sourceSignature == source.sourceSignature,
            envelope.snapshot.savedAtEpochMillis >= source.savedAtEpochMillis
        else {
            return nil
        }
        return envelope
    }

    @discardableResult
    func store(
        _ refreshed: UpcomingMatchesSnapshot, for source: UpcomingMatchesSnapshot,
        completedIDs: Set<String>? = nil, partial: UpcomingMatchesSnapshot? = nil
    ) -> Bool {
        guard let sourceURL, let refreshedURL else { return false }
        var failure: NSError?
        var stored = false
        NSFileCoordinator().coordinate(readingItemAt: sourceURL, options: [], error: &failure) { url in
            guard decode(UpcomingMatchesSnapshot.self, from: url)?.sourceSignature == source.sourceSignature else { return }
            stored = write(refreshed, for: source, to: refreshedURL, completedIDs: completedIDs, partial: partial)
        }
        return stored
    }

    private func write(_ refreshed: UpcomingMatchesSnapshot, for source: UpcomingMatchesSnapshot, to refreshedURL: URL, completedIDs: Set<String>?, partial: UpcomingMatchesSnapshot?) -> Bool {
        do {
            let envelope = RefreshedSnapshotEnvelope(
                completedIDs: completedIDs, partial: partial?.usingConfiguration(from: source),
                sourceSignature: source.sourceSignature,
                snapshot: refreshed.usingConfiguration(from: source)
            )
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.sortedKeys]
            try encoder.encode(envelope).write(to: refreshedURL, options: .atomic)
            return true
        } catch {
            Self.logger.error("Unable to store refreshed widget data: \(error.localizedDescription, privacy: .public)")
            return false
        }
    }

    private func decode<Value: Decodable>(_ type: Value.Type, from url: URL?) -> Value? {
        guard let url, let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(Value.self, from: data)
    }
}

enum WidgetRefreshOutcome: Equatable {
    case available(snapshot: UpcomingMatchesSnapshot, refreshAfter: Date)
    case retry(snapshot: UpcomingMatchesSnapshot?, refreshAfter: Date, fallback: UpcomingMatchesSnapshot? = nil)

    var snapshot: UpcomingMatchesSnapshot? {
        switch self {
        case .available(let snapshot, _): snapshot
        case .retry(let snapshot, _, _): snapshot
        }
    }

    var refreshDate: Date {
        switch self {
        case .available(_, let refreshAfter), .retry(_, let refreshAfter, _): refreshAfter
        }
    }
}

private struct PartialRefresh: Error {
    let completedIDs: Set<String>
    let snapshot: UpcomingMatchesSnapshot
}

/// Shares an in-flight refresh across widget families without reusing another configuration's result.
actor WidgetRefreshCoordinator {
    static let shared = WidgetRefreshCoordinator()
    private static let retryInterval: TimeInterval = 5 * 60

    private var pending: [String: Task<WidgetRefreshOutcome, Never>] = [:]
    private struct Retry {
        let deadline: Date
        let partial: UpcomingMatchesSnapshot?
        let fallback: UpcomingMatchesSnapshot
        let persisted: Bool
        let completedIDs: Set<String>
    }

    private var retries: [String: Retry] = [:]

    func refresh(repository: WidgetSnapshotRepository, service: WidgetRefreshService, now: Date) async -> WidgetRefreshOutcome {
        guard let source = repository.loadSource() else {
            return .retry(snapshot: nil, refreshAfter: now.addingTimeInterval(Self.retryInterval))
        }
        guard source.hasFavorites else {
            return .available(
                snapshot: source,
                refreshAfter: max(source.refreshDate, now.addingTimeInterval(Self.retryInterval))
            )
        }
        let envelope = repository.loadEnvelope(for: source)
        let refreshed = envelope?.snapshot.usingConfiguration(from: source)
        return await refresh(repository: repository, service: service, source: source, cached: refreshed ?? source, envelope: envelope, now: now)
    }

    private func retryOutcome(_ retry: Retry, now: Date) -> WidgetRefreshOutcome {
        let fallback = retry.fallback
        guard let partial = retry.partial, LockScreenMatchState.make(snapshot: partial, now: now) != .noMatches else {
            return .retry(snapshot: fallback, refreshAfter: retry.deadline)
        }
        return .retry(snapshot: partial, refreshAfter: retry.deadline, fallback: fallback)
    }

    private func refresh(repository: WidgetSnapshotRepository, service: WidgetRefreshService, source: UpcomingMatchesSnapshot, cached disk: UpcomingMatchesSnapshot, envelope: RefreshedSnapshotEnvelope?, now: Date) async -> WidgetRefreshOutcome {
        let family = service.lockScreen ? "lock" : "home"
        let scope = [family, repository.sourceURL?.absoluteString ?? "", repository.refreshedURL?.absoluteString ?? ""]
            .joined(separator: "|") + "|"
        let key = scope + source.sourceSignature
        if let task = pending[key] { return await task.value }
        let previous = retries[key]
        let memory = previous.flatMap { !$0.persisted || envelope == nil ? $0 : nil }
        var cached = memory?.fallback ?? disk
        var priorPartial = memory == nil ? envelope?.partial?.usingConfiguration(from: source) : memory?.partial
        let knownFinals = service.lockScreen
            ? (envelope?.completedIDs ?? []).union(previous?.completedIDs ?? []).union(cached.results.map(\.id))
            : []
        cached.matches.removeAll { knownFinals.contains($0.id) }
        priorPartial?.matches.removeAll { knownFinals.contains($0.id) }
        if service.lockScreen, memory == nil, let previous {
            cached.retainFinals(from: previous.fallback, ids: knownFinals)
            if let retained = previous.partial {
                if priorPartial == nil {
                    cached.retainFinals(from: retained, ids: knownFinals)
                } else {
                    priorPartial?.retainFinals(from: retained, ids: knownFinals)
                }
            }
        }
        retries = retries.filter { !$0.key.hasPrefix(scope) }
        if let previous {
            let accepted = Retry(
                deadline: previous.deadline, partial: priorPartial, fallback: cached,
                persisted: previous.persisted, completedIDs: knownFinals
            )
            retries[key] = accepted
            if accepted.deadline > now { return retryOutcome(accepted, now: now) }
        }
        if previous == nil, let envelope, priorPartial == nil, envelope.needsRefresh != true, cached.refreshDate > now {
            return .available(snapshot: cached, refreshAfter: cached.refreshDate)
        }
        retries[key] = nil
        let task = Task<WidgetRefreshOutcome, Never> { [cached, priorPartial] in
            do {
                var refreshed = try await service.refresh(source: cached, now: now)
                let confirmed = knownFinals.union(refreshed.results.map(\.id))
                refreshed.results = Array(refreshed.results.prefix(UpcomingMatchesSnapshot.resultLimit))
                let conflicts = knownFinals.intersection(refreshed.matches.map(\.id))
                if !conflicts.isEmpty {
                    if let priorPartial { refreshed.retainFinals(from: priorPartial, ids: conflicts) }
                    refreshed.retainFinals(from: cached, ids: conflicts)
                }
                if repository.store(refreshed, for: source, completedIDs: confirmed.isEmpty ? nil : confirmed) {
                    let snapshot = repository.loadBestSnapshot() ?? refreshed
                    return .available(snapshot: snapshot, refreshAfter: snapshot.refreshDate)
                }
                if repository.loadSource()?.sourceSignature == source.sourceSignature {
                    if service.lockScreen {
                        self.retries[key] = Retry(
                            deadline: now, partial: nil, fallback: refreshed, persisted: false, completedIDs: confirmed
                        )
                    }
                    return .available(snapshot: refreshed, refreshAfter: refreshed.refreshDate)
                }
                let retryAfter = now.addingTimeInterval(Self.retryInterval)
                return .retry(snapshot: repository.loadBestSnapshot(), refreshAfter: retryAfter)
            } catch {
                let retryAfter = now.addingTimeInterval(Self.retryInterval)
                guard repository.loadSource()?.sourceSignature == source.sourceSignature else {
                    return .retry(snapshot: repository.loadBestSnapshot(), refreshAfter: retryAfter)
                }
                let update = error as? PartialRefresh
                var partial = update?.snapshot
                let finals = knownFinals.union(update?.completedIDs ?? [])
                partial?.matches.removeAll { finals.contains($0.id) }
                let updated = Set(partial?.matches.map(\.id) ?? []).union(update?.completedIDs ?? [])
                if var retained = priorPartial {
                    retained.matches.removeAll { updated.contains($0.id) }
                    retained.results.removeAll { updated.contains($0.id) }
                    if var fresh = partial {
                        fresh.matches += retained.matches
                        fresh.matches.sort { ($0.startTime ?? .distantFuture) < ($1.startTime ?? .distantFuture) }
                        fresh.results = Array((fresh.results + retained.results)
                            .sorted { ($0.startTime ?? .distantPast) > ($1.startTime ?? .distantPast) }
                            .prefix(UpcomingMatchesSnapshot.resultLimit))
                        partial = fresh
                    } else {
                        partial = retained
                    }
                }
                var filtered = cached
                filtered.matches.removeAll { updated.contains($0.id) }
                filtered.results.removeAll { updated.contains($0.id) }
                let persisted = update == nil
                    ? previous?.persisted ?? true
                    : repository.store(filtered, for: source, completedIDs: finals, partial: partial)
                let retry = Retry(
                    deadline: retryAfter, partial: partial, fallback: filtered,
                    persisted: persisted, completedIDs: finals
                )
                self.retries[key] = retry
                return self.retryOutcome(retry, now: now)
            }
        }
        pending[key] = task
        let result = await task.value
        pending[key] = nil
        return result
    }
}

struct WidgetRefreshService {
    private let api: WidgetAPIClient
    fileprivate let lockScreen: Bool

    init(api: WidgetAPIClient = .live(authorization: GeneratedBuildConfig.authToken), lockScreen: Bool = false) {
        self.api = api
        self.lockScreen = lockScreen
    }

    private func entityMatches(_ favorites: WidgetFavoriteIDs) async throws -> (matches: [UpcomingMatch], needsFallback: Bool)? {
        let teams = Set(favorites.teamIds)
        let events = Set(favorites.eventIds)
        guard favorites.matchIds.isEmpty, favorites.playerIds.isEmpty,
              (1...4).contains(teams.count + events.count),
              teams.allSatisfy(validWidgetID), events.allSatisfy(validWidgetID) else { return nil }

        return try await withThrowingTaskGroup(of: (String, [UpcomingMatch?]).self) { group in
            for id in teams {
                group.addTask {
                    let response: TeamResponse = try await api.get("/api/v1/widgets/teams/\(id)")
                    guard response.team_id == id, widgetField(response.name) != nil else {
                        throw WidgetRefreshError.invalidResponse
                    }
                    let matches = [response.live, response.next].compactMap { $0 } + (response.recent ?? [])
                    return ("team/\(id)", matches.map { match in
                        guard match.teams.count == 2, let side = match.side, match.teams.indices.contains(side),
                              match.teams[side].vlr_team_id ?? id == id else { return nil }
                        return match.lockScreenMatch(event: "")
                    })
                }
            }
            for id in events {
                group.addTask {
                    let response: EventResponse = try await api.get("/api/v1/widgets/events/\(id)")
                    guard response.event_id == id, let name = widgetField(response.name) else {
                        throw WidgetRefreshError.invalidResponse
                    }
                    let matches = (response.live ?? []) + (response.upcoming ?? []) + (response.recent ?? [])
                    return ("event/\(id)", matches.map { $0.lockScreenMatch(event: name) })
                }
            }
            var batches: [(String, [UpcomingMatch?])] = []
            var needsFallback = false
            while let result = await group.nextResult() {
                try Task.checkCancellation()
                switch result {
                case .success(let batch):
                    batches.append(batch)
                    if !batch.1.isEmpty && batch.1.allSatisfy({ $0 == nil }) { needsFallback = true }
                case .failure:
                    needsFallback = true
                }
            }
            return (batches.sorted { $0.0 < $1.0 }.flatMap(\.1).compactMap { $0 }, needsFallback)
        }
    }

    func refresh(source: UpcomingMatchesSnapshot, now: Date = .now) async throws -> UpcomingMatchesSnapshot {
        guard source.hasFavorites else {
            return source.withRefreshedMatches([], at: now)
        }
        guard !source.clientId.isEmpty else {
            throw WidgetRefreshError.invalidResponse
        }

        let entities = lockScreen ? try await entityMatches(source.favorites) : nil
        var aggregateFailure: Error?
        let candidates: [UpcomingMatch]
        if let entities, !entities.needsFallback {
            candidates = entities.matches
        } else {
            try Task.checkCancellation()
            do {
                let remote: [RemoteMatchPreview] = try await api.get(
                    "/api/v1/favorites/\(source.clientId)/matches?include_results=\(lockScreen)"
                )
                candidates = remote.compactMap { $0.widgetMatch(lockScreen: lockScreen) }
            } catch {
                try Task.checkCancellation()
                guard let entities, !entities.matches.isEmpty else { throw error }
                aggregateFailure = error
                candidates = entities.matches
            }
        }
        let matches: [UpcomingMatch]
        if lockScreen {
            let groups = Dictionary(grouping: candidates.filter { validWidgetID($0.id) }, by: \.id)
            matches = groups.values.compactMap { rows -> UpcomingMatch? in
                let eligible = rows.filter { row in
                    guard let start = row.startTime else { return true }
                    switch row.status {
                    case .upcoming: return start > now
                    case .completed: return start <= now
                    case .live: return true
                    }
                }
                let pastKickoff = rows.compactMap { row -> Int64? in
                    guard let start = row.startTime, start <= now else { return nil }
                    return row.startTimeEpochMillis
                }.max()
                let ranked = pastKickoff == nil ? eligible.filter { $0.status != .completed } : eligible
                guard var best = ranked.max(by: { $0.feedPriority < $1.feedPriority }) else { return nil }
                if best.status == .upcoming, best.startTime == nil {
                    best.startTimeEpochMillis = eligible.compactMap(\.startTimeEpochMillis).min()
                    if best.startTime == nil && rows.contains(where: { $0.status == .upcoming && $0.startTime != nil }) {
                        return nil
                    }
                }
                if best.status == .completed, best.startTime == nil {
                    best.startTimeEpochMillis = pastKickoff
                }
                return best
            }.sorted { left, right in
                if left.status != right.status {
                    return left.status == .live || right.status == .upcoming
                }
                if left.startTime != right.startTime {
                    return (left.startTime ?? .distantFuture) < (right.startTime ?? .distantFuture)
                }
                return left.id < right.id
            }
        } else {
            var seen = Set<String>()
            matches = candidates.filter { seen.insert($0.id).inserted }
        }
        let results = matches
            .filter { $0.status == .completed }
            .sorted { ($0.startTime ?? .distantPast) > ($1.startTime ?? .distantPast) }
        let updated = source.withRefreshedMatches(
            matches.filter { $0.status != .completed },
            results: results,
            at: now
        )
        if aggregateFailure != nil {
            var partial = updated
            partial.savedAtEpochMillis = source.savedAtEpochMillis
            let finals = Set(results.map(\.id))
            partial.results = Array(updated.results.prefix(UpcomingMatchesSnapshot.resultLimit))
            throw PartialRefresh(completedIDs: finals, snapshot: partial)
        }
        return updated
    }
}

enum RemoteMatchStatus {
    case upcoming
    case live
    case completed
    case unknown

    init(_ value: String?) {
        switch value?.lowercased() {
        case "upcoming": self = .upcoming
        case "live", "ongoing": self = .live
        case "completed", "final": self = .completed
        default: self = .unknown
        }
    }

    var widgetStatus: WidgetMatchStatus? {
        switch self {
        case .upcoming: return .upcoming
        case .live: return .live
        case .completed: return .completed
        case .unknown: return nil
        }
    }
}

struct RemoteMatchPreview: Codable {
    let id: String
    let event: String
    let series: String
    let status: String?
    let time: String?
    let team1: Team
    let team2: Team
    var current_map: CurrentMap? = nil

    struct Team: Codable {
        let id: String?
        let name: String
        let img: String?
        let score: Int?
        let tag: String?
    }

    struct CurrentMap: Codable {
        let name: String
        let number: Int?
        let scores: [Int?]?
    }

    var teamIDs: [String] { [team1.id, team2.id].compactMap { $0 } }
    var remoteStatus: RemoteMatchStatus { RemoteMatchStatus(status) }

    func widgetMatch(lockScreen: Bool) -> UpcomingMatch? {
        let mapped = lockScreen && status?.lowercased() == "tbd" ? WidgetMatchStatus.upcoming : remoteStatus.widgetStatus
        guard let status = mapped, lockScreen || status != .completed else { return nil }
        return UpcomingMatch(
            id: id,
            event: event,
            team1: team1.name,
            team2: team2.name,
            startTimeEpochMillis: epochMillis(time),
            status: status,
            score1: lockScreen ? validMatchScore(team1.score) : team1.score,
            score2: lockScreen ? validMatchScore(team2.score) : team2.score,
            format: normalizedMatchFormat(series),
            stage: "",
            team1Id: team1.id,
            team2Id: team2.id,
            team1Tag: team1.tag,
            team2Tag: team2.tag
        )
    }
}

private func epochMillis(_ value: String?) -> Int64? {
    widgetInstant(value).map { Int64($0.timeIntervalSince1970 * 1_000) }
}

func widgetInstant(_ value: String?) -> Date? {
    guard let value, !value.isEmpty else { return nil }
    let formatter = ISO8601DateFormatter()
    formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    return formatter.date(from: value) ?? ISO8601DateFormatter().date(from: value)
}

private func normalizedMatchFormat(_ value: String) -> String {
    let compact = value.replacingOccurrences(of: " ", with: "").uppercased()
    guard compact.hasPrefix("BO"), Int(compact.dropFirst(2)) != nil else { return "" }
    return compact
}

private func validMatchScore(_ score: Int?) -> Int? {
    score.flatMap { $0 >= 0 ? $0 : nil }
}

private extension UpcomingMatch {
    var feedPriority: (Int, Int, Int, Int) {
        let phase = status == .completed ? 2 : status == .live ? 1 : 0
        let knownTeams = [team1, team2].filter { widgetField($0) != nil }.count
        return (phase, knownTeams, score1 != nil && score2 != nil ? 1 : 0, startTimeEpochMillis != nil ? 1 : 0)
    }
}

private extension WidgetAPIMatch {
    func lockScreenMatch(event: String) -> UpcomingMatch? {
        guard let id = vlr_match_id, validWidgetID(id), teams.count <= 2,
              let status = RemoteMatchStatus(status == "tbd" ? "upcoming" : status).widgetStatus else { return nil }
        let left = teams.first, right = teams.dropFirst().first
        return UpcomingMatch(
            id: id, event: widgetField(tournament) ?? event,
            team1: widgetField(left?.name) ?? "TBD", team2: widgetField(right?.name) ?? "TBD",
            startTimeEpochMillis: epochMillis(start_time), status: status,
            score1: validMatchScore(left?.score), score2: validMatchScore(right?.score),
            format: best_of.map { "BO\($0)" } ?? "",
            stage: widgetField(stage) ?? widgetField(label) ?? "",
            team1Id: left?.vlr_team_id, team2Id: right?.vlr_team_id,
            team1Tag: widgetField(left?.code), team2Tag: widgetField(right?.code)
        )
    }
}
