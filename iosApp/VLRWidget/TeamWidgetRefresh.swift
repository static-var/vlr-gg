import Foundation

func validWidgetID(_ value: String) -> Bool {
    (1...10).contains(value.utf8.count) && value.first != "0" && value.utf8.allSatisfy { (48...57).contains($0) }
}

func widgetField(_ raw: String?) -> String? {
    guard let value = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
          !value.isEmpty, value != "-", value.uppercased() != "TBD" else { return nil }
    return value
}

struct WidgetAPITeam: Decodable {
    let name, code, img, vlr_team_id: String?
    let score: Int?
    let winner: Bool?

    var team: WidgetTeam? {
        guard let name = widgetField(name) else { return nil }
        return .init(id: widgetField(vlr_team_id), name: name, tag: widgetField(code), logo: widgetField(img))
    }
}

struct WidgetAPIMatch: Decodable {
    let id, vlr_match_id, start_time, day, tournament, stage, label: String?
    let status: String
    let teams: [WidgetAPITeam]
    let best_of, side: Int?
    let won: Bool?
    let maps: [Map]?

    struct Map: Decodable {
        let number: Int
        let name, status: String
        let scores: [Int?]?
        let winner, picked_by: Int?
        let decider: Bool?
    }

    func fixtureID(at index: Int) -> String {
        if let vlr_match_id, validWidgetID(vlr_match_id) { return vlr_match_id }
        if let id = widgetField(id) { return "bracket:\(id)" }
        return "slot:\(index)"
    }
    var date: WidgetDay? {
        day.flatMap(WidgetDay.init) ?? start_time.flatMap { WidgetDay(String($0.prefix(10))) }
    }
    var format: WidgetSeriesFormat? { best_of.flatMap(WidgetSeriesFormat.init(rawValue:)) }

    func score(from index: Int, values: [Int?]? = nil) -> WidgetScore? {
        let scores = values ?? teams.map(\.score)
        guard scores.count == 2, let own = scores[index], let other = scores[1 - index],
              own >= 0, other >= 0 else { return nil }
        return .init(team: own, opponent: other)
    }

    func mappedMaps(from index: Int) -> [WidgetMap] {
        (maps ?? []).sorted { $0.number < $1.number }.compactMap { map in
            let pick: WidgetMapPick
            if map.decider != true, let picker = map.picked_by, teams.indices.contains(picker),
               let team = teams[picker].team {
                let tag = team.tag ?? team.name
                pick = picker == index ? .team(tag) : .opponent(tag)
            } else { pick = map.decider == true ? .decider : .unknown }
            let score = map.scores.flatMap { score(from: index, values: $0) }
            let status: WidgetMapStatus
            switch map.status {
            case "completed":
                if let winner = map.winner, (0...1).contains(winner) {
                    status = winner == index ? .won : .lost
                } else if let score, score.team != score.opponent {
                    status = score.team > score.opponent ? .won : .lost
                } else { return nil }
            case "live": status = .live
            case "upcoming": status = .next
            default: return nil
            }
            return .init(name: map.name, pick: pick, status: status, score: status == .next ? nil : score)
        }
    }
}

struct TeamResponse: Decodable {
    let team_id, name: String
    let code, logo, region: String?
    let rank, region_rank: Int?
    let live, next: WidgetAPIMatch?
    let recent: [WidgetAPIMatch]?

    func content(for teamID: String) throws -> TeamWidgetContent {
        guard team_id == teamID, let name = widgetField(name) else {
            throw WidgetRefreshError.invalidResponse
        }
        func side(of match: WidgetAPIMatch) -> Int? {
            guard match.teams.count == 2, let side = match.side, match.teams.indices.contains(side),
                  match.teams[side].vlr_team_id ?? teamID == teamID else { return nil }
            return side
        }
        let results = (recent ?? []).enumerated().compactMap { index, match -> TeamWidgetRankingResponse.Result? in
            guard let side = side(of: match),
                  let opponent = match.teams[1 - side].team, let won = match.won ?? match.teams[side].winner else { return nil }
            let score = match.score(from: side)
            return .init(match_id: match.fixtureID(at: index), date: match.date,
                         opponent: opponent, team_score: score?.team, opponent_score: score?.opponent, won: won)
        }
        let profile = TeamWidgetRankingResponse(team: .init(id: teamID, name: name, tag: widgetField(code), logo: widgetField(logo)),
            rank: rank, region: widgetField(region), region_rank: region_rank, recent: results)
        var content = TeamWidgetMapper.content(profile: profile)
        for (index, match) in [live, next].enumerated() {
            guard let match, let side = side(of: match) else { continue }
            let fixture = TeamWidgetFixture(id: match.fixtureID(at: index), opponent: match.teams[1 - side].team,
                start: widgetInstant(match.start_time), event: match.tournament ?? "",
                stage: widgetField(match.stage) ?? widgetField(match.label) ?? "", format: match.format?.label ?? "")
            if match.status == "live" || match.status == "ongoing" {
                content.form.append(.live)
                content.state = .live(.init(fixture: fixture, score: match.score(from: side), maps: match.mappedMaps(from: side)))
            } else if match.status == "upcoming" || match.status == "tbd" {
                content.state = .upcoming(fixture)
            } else { continue }
            break
        }
        return content
    }
}

struct TeamWidgetRefreshService {
    let api: WidgetAPIClient

    init(api: WidgetAPIClient = .live(authorization: GeneratedBuildConfig.authToken)) {
        self.api = api
    }

    func refresh(teamID: String, source: UpcomingMatchesSnapshot) async throws -> TeamWidgetContent {
        guard validWidgetID(teamID), !source.clientId.isEmpty, source.favoriteTeams.contains(where: { $0.id == teamID }) else {
            throw WidgetRefreshError.invalidResponse
        }
        let response: TeamResponse = try await api.get("/api/v1/widgets/teams/\(teamID)")
        return try response.content(for: teamID)
    }
}
