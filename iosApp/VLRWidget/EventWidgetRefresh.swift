import Foundation

private struct EventResponse: Decodable {
    let event_id, name, status: String
    let logo, location, prize_pool, start_time, end_time, stage: String?
    let live, upcoming, recent: [WidgetAPIMatch]?
    let groups: [Group]?
    let placements: [Placement]?

    struct Group: Decodable {
        let name: String
        let rows: [Row]
        struct Row: Decodable {
            let team: WidgetAPITeam
            let rank, wins, losses, map_difference: Int
            let ties: Int?
        }
    }

    struct Placement: Decodable {
        let place, place_to: Int
        let team: WidgetAPITeam
        let prize: String?

        var position: String {
            func ordinal(_ n: Int) -> String {
                let suffix = (11...13).contains(n % 100) ? "th" : [1: "st", 2: "nd", 3: "rd"][n % 10] ?? "th"
                return "\(n)\(suffix)"
            }
            return place == place_to ? ordinal(place) : ordinal(place) + "–" + ordinal(place_to)
        }
    }

    func data(for eventID: String, favorites: Set<String>, at date: Date, timeZone: TimeZone) throws -> EventWidgetData {
        guard event_id == eventID, let name = widgetField(name) else {
            throw WidgetRefreshError.invalidResponse
        }
        let bounds = EventDateBounds(start: start_time.flatMap { WidgetDay(String($0.prefix(10))) },
                                     endInclusive: end_time.flatMap { WidgetDay(String($0.prefix(10))) })
        let event = EventWidgetMetadata(id: eventID, title: name, logo: logo, location: location ?? "",
            prizePool: prize_pool, dates: bounds, reportedStatus: EventReportedStatus(rawValue: status) ?? .unknown)
        let all = (live ?? []) + (upcoming ?? []) + (recent ?? [])
        var seen = Set<String>()
        let matches = all.enumerated().compactMap { index, match -> EventWidgetMatch? in
            let id = match.fixtureID(at: index)
            guard match.teams.count == 2, seen.insert(id).inserted else { return nil }
            let phase: EventMatchPhase
            switch match.status {
            case "completed": phase = .completed(match.score(from: 0))
            case "live", "ongoing": phase = .live(match.score(from: 0))
            case "upcoming", "tbd": phase = .upcoming
            default: phase = .unknown
            }
            let pair = WidgetMatchPair(left: match.teams[0].team.map(WidgetParticipant.team) ?? .undecided,
                                       right: match.teams[1].team.map(WidgetParticipant.team) ?? .undecided)
            let fixture = EventWidgetFixture(id: id, participants: pair, start: widgetInstant(match.start_time),
                day: match.date, round: match.label ?? "", stage: match.stage ?? stage ?? "", format: match.format)
            return .init(fixture: fixture, phase: phase)
        }
        let tables = (groups ?? []).compactMap { group -> EventWidgetGroup? in
            let rows = group.rows.sorted { $0.rank < $1.rank }.compactMap { row -> EventWidgetStanding? in
                guard let team = row.team.team else { return nil }
                return .init(team: team, wins: row.wins, losses: row.losses, ties: row.ties ?? 0, mapDifference: row.map_difference)
            }
            return rows.isEmpty ? nil : .init(name: group.name, standings: rows)
        }
        let prizes = (placements ?? []).sorted { $0.place < $1.place }.compactMap { placement -> EventWidgetPrize? in
            guard let team = placement.team.team else { return nil }
            return .init(position: placement.position, amount: placement.prize ?? "", team: team)
        }
        let data = EventWidgetData(event: event, matches: matches, groups: tables, prizes: prizes, detail: nil)
        let phase = EventWidgetEngine.phase(in: data, fetchedAt: date, at: date, timeZone: timeZone)
        let selected = EventWidgetEngine.selection(in: data, fetchedAt: date, favoriteTeamIDs: favorites,
            phase: phase, at: date, timeZone: timeZone)
        guard let id = selected.detailMatchID,
              let index = all.indices.first(where: { all[$0].fixtureID(at: $0) == id && all[$0].teams.count == 2 }),
              let fixture = matches.first(where: { $0.fixture.id == id })?.fixture else { return data }
        let maps = all[index].mappedMaps(from: 0)
        guard !maps.isEmpty else { return data }
        return data.adding(.init(matchID: id, maps: maps), participants: fixture.participants, format: fixture.format)
    }
}

struct EventWidgetRefreshService {
    private let api: WidgetAPIClient
    private let store: FavoriteWidgetStore<EventWidgetData>

    init(api: WidgetAPIClient = .live(authorization: GeneratedBuildConfig.authToken),
         store: FavoriteWidgetStore<EventWidgetData> = FavoriteWidgetStores.events) {
        self.api = api
        self.store = store
    }

    func refresh(eventID: String, source: UpcomingMatchesSnapshot, at date: Date, timeZone: TimeZone) async -> FavoriteWidgetRecord<EventWidgetData>? {
        guard validWidgetID(eventID), source.favoriteEvents.contains(where: { $0.id == eventID }),
              !source.clientId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        let key = FavoriteWidgetKey(entityID: eventID, clientID: source.clientId)
        let favorites = Set(source.favorites.teamIds.filter(validWidgetID))
        let query = favorites.sorted().prefix(200).map { "favorite_teams=\($0)" }.joined(separator: "&")
        let path = "/api/v1/widgets/events/\(eventID)" + (query.isEmpty ? "" : "?" + query)
        let api = api
        return await store.refresh(for: key) {
            let response: EventResponse = try await api.get(path)
            return try response.data(for: eventID, favorites: favorites, at: date, timeZone: timeZone)
        }
    }
}
