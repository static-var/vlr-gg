/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

internal enum class WidgetSide { Left, Right }

internal data class WidgetSeriesEnrichment(val format: WidgetSeriesFormat?, val maps: List<WidgetMap>)

internal fun TeamWidgetRules.choose(teamId: String, previews: List<MatchPreview>): MatchPreview? = previews
  .filter {
    (it.left.id == teamId || it.right.id == teamId) &&
      it.phase in listOf(RemoteMatchPhase.Live, RemoteMatchPhase.Upcoming)
  }
  .sortedWith(
    compareBy<MatchPreview> { it.phase != RemoteMatchPhase.Live }
      .thenComparator { left, right ->
        when {
          left.start == null && right.start == null -> 0
          left.start == null -> 1
          right.start == null -> -1
          else -> left.start.compareTo(right.start)
        }
      },
  )
  .firstOrNull()

internal fun TeamWidgetRules.content(profile: TeamProfile, preview: MatchPreview?, details: MatchDetails?): TeamContent {
  val recent = profile.recent.take(5)
  val history = recent.map { row ->
    TeamResult(
      id = row.id,
      day = row.day?.date,
      opponent = row.opponent.widgetTeam(),
      result = if (row.won) ResultKind.Win else ResultKind.Loss,
      score = score(row.teamScore, row.opponentScore),
    )
  }
  val form = List(5 - recent.size) { FormMark.Empty } +
    recent.asReversed().map { if (it.won) FormMark.Win else FormMark.Loss }
  val header = TeamHeader(profile.team.widgetTeam(), profile.rank, profile.region, profile.regionRank)
  if (preview == null) return TeamContent(header, form, history, TeamState.Idle(history.firstOrNull()))
  val ownFirst = preview.left.id == profile.team.id
  val own = if (ownFirst) preview.left else preview.right
  val opponent = if (ownFirst) preview.right else preview.left
  val opponentDetails = details?.teams?.firstOrNull { it.id == opponent.id }
  val opponentTeam = if (!opponent.id.isNullOrEmpty() && !opponent.name.trim().equals("TBD", ignoreCase = true)) {
    opponent.widgetTeam().copy(
      tag = opponentDetails?.tag ?: opponent.tag,
      logo =
      opponentDetails?.logo ?: opponent.logo,
    )
  } else {
    null
  }
  val previewIsFormat = preview.series.replace(" ", "").lowercase() in listOf("bo1", "bo3", "bo5")
  val fixture = TeamFixture(
    id = preview.id,
    opponent = opponentTeam,
    start = preview.start,
    event = preview.event,
    stage = details?.eventStage?.takeIf {
      it.isNotEmpty()
    } ?: preview.series.takeUnless { previewIsFormat }.orEmpty(),
    format = WidgetSeriesRules.format(details, preview.series),
  )
  val state = if (preview.phase == RemoteMatchPhase.Live) {
    val seriesOpponent = opponent.widgetTeam()
    val pair = if (ownFirst) {
      WidgetMatchPair(WidgetParticipant.Team(header.team), WidgetParticipant.Team(seriesOpponent))
    } else {
      WidgetMatchPair(WidgetParticipant.Team(seriesOpponent), WidgetParticipant.Team(header.team))
    }
    TeamState.Live(
      fixture = fixture,
      score = score(own.score, opponent.score),
      maps = WidgetSeriesRules.make(
        details,
        pair,
        if (ownFirst) WidgetSide.Left else WidgetSide.Right,
        preview.currentMap,
        preview.series,
        listOfNotNull(own.id, own.name, own.tag),
      ).maps,
    )
  } else {
    TeamState.Upcoming(fixture)
  }
  return TeamContent(header, if (state is TeamState.Live) form + FormMark.Live else form, history, state)
}

private fun RemoteTeam.widgetTeam(): WidgetTeam = WidgetTeam(id, name, tag, logo)

private fun score(team: Int?, opponent: Int?): WidgetScore? =
  if (team != null && opponent != null) WidgetScore(team, opponent) else null
internal fun WidgetSeriesRules.format(details: MatchDetails?, preview: String?): WidgetSeriesFormat? {
  val count = details?.totalMaps ?: details?.mapCount
  WidgetSeriesFormat.entries.firstOrNull { it.mapCount == count }?.let { return it }
  val text = preview.orEmpty().replace(" ", "").lowercase()
  if (!text.startsWith("bo")) return null
  val previewCount = text.drop(2).toIntOrNull() ?: return null
  return WidgetSeriesFormat.entries.firstOrNull { it.mapCount == previewCount }
}

internal fun WidgetSeriesRules.make(
  details: MatchDetails?,
  participants: WidgetMatchPair,
  perspective: WidgetSide,
  previewCurrent: CurrentMap? = null,
  previewFormat: String? = null,
  ownAliases: List<String> = emptyList(),
): WidgetSeriesEnrichment = WidgetSeriesEnrichment(
  format = format(details, previewFormat),
  maps = maps(details, participants, perspective, previewCurrent, ownAliases),
)

internal fun WidgetSeriesRules.maps(
  details: MatchDetails?,
  participants: WidgetMatchPair,
  perspective: WidgetSide,
  previewCurrent: CurrentMap? = null,
  ownAliases: List<String> = emptyList(),
): List<WidgetMap> {
  if (details == null) return emptyList()
  val ownFirst = perspective == WidgetSide.Left
  val team = (if (ownFirst) participants.left else participants.right).team ?: WidgetTeam(null, "TBD")
  val opponent = (if (ownFirst) participants.right else participants.left).team
  val veto = details.veto.filter { it.action.lowercase() in listOf("pick", "remains") }
  val names = mutableListOf<String>()
  for (name in details.maps.map { it.name } + veto.map { it.map }) {
    if (nameKey(name).isEmpty() || nameKey(name) == "all" || names.any { nameKey(it) == nameKey(name) }) continue
    names += name.trim()
  }
  val current = details.currentMap ?: previewCurrent
  val previewIndex = if (ownFirst) 0 else 1
  val currentTeamIndex = if (details.currentMap == null) previewIndex else index(details.teams, team, previewIndex)
  if (current != null && nameKey(current.name).isNotEmpty() && names.none { nameKey(it) == nameKey(current.name) }) {
    names += current.name.trim()
  }
  return names.map { name ->
    val map = details.maps.firstOrNull { nameKey(it.name) == nameKey(name) }
    val pick = veto.firstOrNull { nameKey(it.map) == nameKey(name) }
    val choice = if (pick != null && pick.action.lowercase() == "pick" && pick.team != null) {
      val ownNames = listOfNotNull(team.id, team.name, team.tag) + ownAliases
      if (ownNames.any { it.isNotEmpty() && it.equals(pick.team, ignoreCase = true) }) {
        WidgetMapPick.Team(team.tag ?: team.name)
      } else {
        WidgetMapPick.Opponent(opponent?.tag ?: pick.team)
      }
    } else {
      WidgetMapPick.Decider
    }
    val orderedTeams = map?.teams.orEmpty()
    val ownIndex = index(orderedTeams, team, previewIndex)
    val otherIndex = if (ownIndex == 0) 1 else 0
    var scores = score(orderedTeams.getOrNull(ownIndex)?.score, orderedTeams.getOrNull(otherIndex)?.score)
    val isCurrent = current != null && nameKey(current.name) == nameKey(name)
    val live = map?.live == true || (isCurrent && map?.live != false)
    if (live && isCurrent && current.scores.size == 2 && currentTeamIndex in 0..1) {
      val currentScore = score(current.scores[currentTeamIndex], current.scores[1 - currentTeamIndex])
      if (currentScore != null) scores = currentScore
    }
    val status = when {
      live -> WidgetMapStatus.Live

      scores != null && scores.team != scores.opponent && maxOf(scores.team, scores.opponent) >= 13 ->
        if (scores.team > scores.opponent) WidgetMapStatus.Won else WidgetMapStatus.Lost

      else -> WidgetMapStatus.Next
    }
    WidgetMap(name, choice, status, scores.takeUnless { status == WidgetMapStatus.Next })
  }
}

private fun index(values: List<RemoteTeam>, team: WidgetTeam, fallback: Int): Int {
  if (!team.id.isNullOrEmpty()) {
    val identity = values.indexOfFirst { it.id == team.id }
    if (identity >= 0) return identity
  }
  return values.indexOfFirst { nameKey(it.name) == nameKey(team.name) }.takeIf { it >= 0 } ?: fallback
}
