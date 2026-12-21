import Foundation

func favoriteMatchURL(_ fixtureID: String, fallback: URL) -> URL {
    validWidgetID(fixtureID) ? VLRWidgetContract.matchURL(id: fixtureID) : fallback
}

struct WidgetTeam: Codable, Equatable, Sendable {
    let id: String?
    let name: String
    var tag: String? = nil
    var logo: String? = nil
}

struct WidgetScore: Codable, Equatable, Sendable {
    let team: Int
    let opponent: Int
    var text: String { "\(team)–\(opponent)" }
}

enum WidgetMapStatus: String, Codable, Sendable {
    case won, lost, live, next
}

enum WidgetMapPick: Codable, Equatable, Sendable {
    case team(String)
    case opponent(String)
    case decider
    case unknown
}

struct WidgetMap: Codable, Equatable, Sendable {
    let name: String
    let pick: WidgetMapPick
    let status: WidgetMapStatus
    let score: WidgetScore?

    func scoreLabel(locale: Locale) -> String {
        status == .next ? widgetString("Next", locale: locale) : score?.text ?? "–"
    }
}

enum WidgetParticipant: Codable, Equatable, Sendable {
    case team(WidgetTeam)
    case undecided
    var team: WidgetTeam? { if case .team(let team) = self { return team }; return nil }
}

struct WidgetMatchPair: Codable, Equatable, Sendable {
    let left: WidgetParticipant
    let right: WidgetParticipant
    var teams: [WidgetTeam] { [left.team, right.team].compactMap { $0 } }
}

enum WidgetSide: String, Codable, Sendable { case left, right }

enum WidgetSeriesFormat: Int, Codable, Sendable {
    case bo1 = 1, bo3 = 3, bo5 = 5
    var label: String { "Bo\(rawValue)" }
}
