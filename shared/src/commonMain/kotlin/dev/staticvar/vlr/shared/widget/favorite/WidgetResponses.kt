/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
internal data class WidgetSideResponse(
  @SerialName("vlr_team_id") val id: String? = null,
  val name: String? = null,
  val code: String? = null,
  val img: String? = null,
  val score: Int? = null,
  val winner: Boolean? = null,
) {
  fun team(): WidgetTeam? = meaningfulText(name)?.let { WidgetTeam(meaningfulText(id), it, meaningfulText(code), meaningfulText(img)) }

  fun participant(): WidgetParticipant = team()?.let { WidgetParticipant.Team(it) } ?: WidgetParticipant.Undecided
}

@Serializable
internal data class WidgetMapResponse(
  val number: Int,
  val name: String,
  val status: String,
  val scores: List<Int?> = emptyList(),
  val winner: Int? = null,
  @SerialName("picked_by") val pickedBy: Int? = null,
  val decider: Boolean = false,
)

private fun score(own: Int?, other: Int?): WidgetScore? =
  if (own != null && other != null && own >= 0 && other >= 0) WidgetScore(own, other) else null

@Serializable
internal data class WidgetMatchResponse(
  val id: String? = null,
  @SerialName("vlr_match_id") val vlrMatchId: String? = null,
  @SerialName("start_time") val startTime: String? = null,
  val day: String? = null,
  val status: String,
  @SerialName("best_of") val bestOf: Int? = null,
  val tournament: String? = null,
  val stage: String? = null,
  val label: String? = null,
  val teams: List<WidgetSideResponse>,
  val maps: List<WidgetMapResponse> = emptyList(),
  val side: Int? = null,
  val won: Boolean? = null,
) {
  fun fixtureId(index: Int): String = vlrMatchId?.takeIf(widgetId::matches)
    ?: meaningfulText(id)?.let { "bracket:$it" }
    ?: "slot:$index"

  val start get() = startTime?.let { WidgetTemporalRules.parseInstant(it) }
  val date get() = day?.let { WidgetDay.parse(it) } ?: startTime?.let { WidgetDay.parse(it.take(10)) }
  val format get() = WidgetSeriesFormat.entries.firstOrNull { it.mapCount == bestOf }
  fun scoreFor(index: Int) = score(teams[index].score, teams[1 - index].score)

  fun mapsFor(index: Int): List<WidgetMap> = maps.sortedBy { it.number }.mapNotNull { map ->
    val rounds = score(map.scores.getOrNull(index), map.scores.getOrNull(1 - index))
    val state = when (map.status) {
      "live" -> WidgetMapStatus.Live
      "upcoming" -> WidgetMapStatus.Next
      "completed" -> when (map.winner) {
        index -> WidgetMapStatus.Won
        1 - index -> WidgetMapStatus.Lost
        else -> when {
          rounds == null || rounds.team == rounds.opponent -> return@mapNotNull null
          rounds.team > rounds.opponent -> WidgetMapStatus.Won
          else -> WidgetMapStatus.Lost
        }
      }
      else -> return@mapNotNull null
    }
    val picker = map.pickedBy?.let { teams.getOrNull(it)?.team() }
    val pick = when {
      map.decider -> WidgetMapPick.Decider
      picker == null -> WidgetMapPick.Unknown
      map.pickedBy == index -> WidgetMapPick.Team(picker.tag ?: picker.name)
      else -> WidgetMapPick.Opponent(picker.tag ?: picker.name)
    }
    WidgetMap(map.name, pick, state, rounds.takeUnless { state == WidgetMapStatus.Next })
  }
}

@Serializable
internal data class TeamWidgetResponse(
  @SerialName("team_id") val teamId: String,
  val name: String,
  val code: String? = null,
  val logo: String? = null,
  val rank: Int? = null,
  val region: String? = null,
  @SerialName("region_rank") val regionRank: Int? = null,
  val live: WidgetMatchResponse? = null,
  val next: WidgetMatchResponse? = null,
  val recent: List<WidgetMatchResponse> = emptyList(),
) {
  fun content(expected: String): TeamContent {
    require(teamId == expected)
    val team = WidgetTeam(teamId, requireNotNull(meaningfulText(name)), meaningfulText(code), meaningfulText(logo))
    val header = TeamHeader(team, rank, region, regionRank)
    val history = recent.mapIndexedNotNull { position, match ->
      val index = match.validSide() ?: return@mapIndexedNotNull null
      val won = match.won ?: match.teams[index].winner ?: return@mapIndexedNotNull null
      TeamResult(
        match.fixtureId(position),
        match.date?.date,
        match.teams[1 - index].team() ?: return@mapIndexedNotNull null,
        if (won) ResultKind.Win else ResultKind.Loss,
        match.scoreFor(index),
      )
    }.take(5)
    val state = live?.state() ?: next?.state() ?: TeamState.Idle(history.firstOrNull())
    val form = List(5 - history.size) { FormMark.Empty } +
      history.asReversed().map { if (it.result == ResultKind.Win) FormMark.Win else FormMark.Loss }
    return TeamContent(header, if (state is TeamState.Live) form + FormMark.Live else form, history, state)
  }

  private fun WidgetMatchResponse.validSide(): Int? = side?.takeIf {
    teams.size == 2 && it in 0..1 && (teams[it].id == null || teams[it].id == teamId)
  }

  private fun WidgetMatchResponse.state(): TeamState? {
    val index = validSide() ?: return null
    val fixture = TeamFixture(
      fixtureId(recent.size),
      teams[1 - index].team(),
      start,
      tournament.orEmpty(),
      meaningfulText(stage) ?: label.orEmpty(),
      format,
    )
    return when (status) {
      "live", "ongoing" -> TeamState.Live(fixture, scoreFor(index), mapsFor(index))
      "upcoming", "tbd" -> TeamState.Upcoming(fixture)
      else -> null
    }
  }
}

@Serializable
internal data class WidgetGroupResponse(val name: String, val rows: List<WidgetStandingResponse>)

@Serializable
internal data class WidgetStandingResponse(
  val rank: Int,
  val team: WidgetSideResponse,
  val wins: Int,
  val losses: Int,
  val ties: Int = 0,
  @SerialName("map_difference") val maps: Int,
)

@Serializable
internal data class WidgetPlacementResponse(
  val place: Int,
  @SerialName("place_to") val placeTo: Int,
  val team: WidgetSideResponse,
  val prize: String? = null,
) {
  fun position(): String = if (place == placeTo) ordinal(place) else ordinal(place) + "–" + ordinal(placeTo)

  private fun ordinal(value: Int): String = value.toString() + when {
    value % 100 in 11..13 -> "th"
    value % 10 == 1 -> "st"
    value % 10 == 2 -> "nd"
    value % 10 == 3 -> "rd"
    else -> "th"
  }
}

@Serializable
internal data class EventWidgetResponse(
  @SerialName("event_id") val eventId: String,
  val name: String,
  val logo: String? = null,
  val status: String,
  val stage: String? = null,
  @SerialName("start_time") val startTime: String? = null,
  @SerialName("end_time") val endTime: String? = null,
  val location: String? = null,
  @SerialName("prize_pool") val prize: String? = null,
  val live: List<WidgetMatchResponse> = emptyList(),
  val upcoming: List<WidgetMatchResponse> = emptyList(),
  val recent: List<WidgetMatchResponse> = emptyList(),
  val groups: List<WidgetGroupResponse> = emptyList(),
  val placements: List<WidgetPlacementResponse> = emptyList(),
) {
  fun content(expected: String, favorites: Set<String>, now: Instant, zone: TimeZone): EventData {
    require(eventId == expected)
    val metadata = EventMetadata(
      eventId,
      requireNotNull(meaningfulText(name)),
      meaningfulText(logo),
      location.orEmpty(),
      meaningfulText(prize),
      EventDates(startTime?.let { WidgetDay.parse(it.take(10)) }, endTime?.let { WidgetDay.parse(it.take(10)) }),
      when (status) {
        "completed" -> ReportedEventStatus.Completed
        "ongoing" -> ReportedEventStatus.Ongoing
        "upcoming" -> ReportedEventStatus.Upcoming
        "paused" -> ReportedEventStatus.Paused
        else -> ReportedEventStatus.Unknown
      },
    )
    val series = linkedMapOf<String, WidgetMatchResponse>()
    (live + upcoming + recent).forEachIndexed { index, match ->
      if (match.teams.size > 2) return@forEachIndexed
      series.getOrPut(match.fixtureId(index)) {
        if (match.teams.size == 2) match else match.copy(teams = List(2) { match.teams.getOrNull(it) ?: WidgetSideResponse() })
      }
    }
    val data = EventData(
      metadata,
      series.map { (id, match) -> match.eventMatch(id) },
      groups.mapNotNull { group ->
        val rows = group.rows.sortedBy { it.rank }.mapNotNull { row ->
          row.team.team()?.let { EventStanding(it, row.wins, row.losses, row.ties, row.maps) }
        }
        if (rows.isEmpty()) null else EventGroup(group.name, rows)
      },
      placements.sortedBy { it.place }.mapNotNull { row ->
        row.team.team()?.let { EventPrize(row.position(), row.prize.orEmpty(), it) }
      },
      null,
    )
    val selected = EventWidgetRules.detailMatchId(data, favorites, now, zone) ?: return data
    val maps = series.getValue(selected).mapsFor(0)
    return if (maps.isEmpty()) data else data.copy(detail = EventDetail(selected, maps))
  }

  private fun WidgetMatchResponse.eventMatch(fixtureId: String): EventMatch {
    val fixture = EventFixture(
      fixtureId,
      WidgetMatchPair(teams[0].participant(), teams[1].participant()),
      start,
      date?.date,
      label.orEmpty(),
      meaningfulText(this.stage) ?: this@EventWidgetResponse.stage.orEmpty(),
      format,
    )
    val phase = when (this.status) {
      "upcoming", "tbd" -> EventMatchPhase.Upcoming
      "ongoing", "live" -> EventMatchPhase.Live(scoreFor(0))
      "completed" -> EventMatchPhase.Completed(scoreFor(0))
      else -> EventMatchPhase.Unknown
    }
    return EventMatch(fixture, phase)
  }
}
