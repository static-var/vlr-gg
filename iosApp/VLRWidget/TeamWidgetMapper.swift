import Foundation

struct TeamWidgetRankingResponse: Codable {
    let team: WidgetTeam
    let rank: Int?
    let region: String?
    let region_rank: Int?
    let recent: [Result]

    struct Result: Codable {
        let match_id: String
        let played_on: String
        let opponent: WidgetTeam
        let team_score: Int?
        let opponent_score: Int?
        let won: Bool
    }
}

enum TeamWidgetMapper {
    static func content(profile: TeamWidgetRankingResponse) -> TeamWidgetContent {
        let history = profile.recent.prefix(5).map { row in
            let score = row.team_score.flatMap { first in row.opponent_score.map { WidgetScore(team: first, opponent: $0) } }
            return TeamWidgetRecentResult(id: row.match_id, date: WidgetDay(row.played_on), opponent: row.opponent,
                result: row.won ? .win(score) : .loss(score))
        }
        let results = Array(profile.recent.prefix(5).reversed()).map { $0.won ? TeamWidgetFormSlot.win : .loss }
        let form = Array(repeating: TeamWidgetFormSlot.empty, count: max(0, 5 - results.count)) + results
        return TeamWidgetContent(header: .init(team: profile.team, rank: profile.rank, region: profile.region, regionRank: profile.region_rank),
            form: form, history: history, state: .idle(history.first))
    }
}
