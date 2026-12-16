/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.domain.model

/** An entity with a display name. Only resolved references have a navigation target. */
data class AskRef(val id: String?, val name: String, val img: String? = null, val tag: String? = null)

data class AskMapScore(val name: String, val left: Int?, val right: Int?)

data class AskStandingRow(
  val team: AskRef,
  val rank: Int? = null,
  val wins: Int? = null,
  val losses: Int? = null,
  val points: Double? = null,
  val rating: Double? = null,
  val mapDiff: Int? = null,
)

data class AskStatLine(
  val player: AskRef? = null,
  val agent: String? = null,
  val map: String? = null,
  val kills: Int? = null,
  val deaths: Int? = null,
  val assists: Int? = null,
  val acs: Double? = null,
  val adr: Double? = null,
  val kast: Double? = null,
  val rating: Double? = null,
  val firstKills: Int? = null,
)

data class AskMetricGroup(val name: String, val metrics: List<AskMetric>)

data class AskMetric(val key: String, val left: Double, val right: Double)

sealed interface AskCard {
  val spoiler: Boolean

  data class Match(
    val preview: MatchPreview,
    val date: String? = null,
    val maps: List<AskMapScore> = emptyList(),
    override val spoiler: Boolean = preview.status != MatchStatus.UPCOMING,
  ) : AskCard

  data class Team(
    val team: AskRef,
    val region: String? = null,
    val worldRank: Int? = null,
    val regionRank: Int? = null,
    val wins: Int? = null,
    val losses: Int? = null,
    override val spoiler: Boolean = worldRank != null || regionRank != null || wins != null || losses != null,
  ) : AskCard

  data class Player(
    val player: AskRef,
    val country: String? = null,
    val team: AskRef? = null,
    override val spoiler: Boolean = false,
  ) : AskCard

  data class Event(
    val event: AskRef,
    val subtitle: String? = null,
    val dates: String? = null,
    val location: String? = null,
    val prize: String? = null,
    val status: String? = null,
    override val spoiler: Boolean = false,
  ) : AskCard

  data class Roster(
    val team: AskRef,
    val players: List<AskRef>,
    val matchId: String? = null,
    override val spoiler: Boolean = false,
  ) : AskCard

  data class Rankings(val scope: String, val rows: List<AskStandingRow>, override val spoiler: Boolean = true) : AskCard

  data class Standings(
    val scope: String,
    val rows: List<AskStandingRow>,
    val event: AskRef? = null,
    override val spoiler: Boolean = true,
  ) : AskCard

  data class HeadToHead(
    val left: AskRef,
    val right: AskRef,
    val scope: String,
    val played: Int,
    val won: Int,
    val lost: Int,
    val unscored: Int,
    val matches: List<Match> = emptyList(),
    val probability: Double? = null,
    override val spoiler: Boolean = true,
  ) : AskCard

  data class PlayerStats(
    val scope: String,
    val rows: List<AskStatLine>,
    val matchId: String? = null,
    val player: AskRef? = null,
    val team: AskRef? = null,
    override val spoiler: Boolean = true,
  ) : AskCard

  data class Comparison(
    val subject: String,
    val left: AskRef,
    val right: AskRef,
    val scope: String,
    val groups: List<AskMetricGroup>,
    val leftTeam: AskRef? = null,
    val rightTeam: AskRef? = null,
    val matchId: String? = null,
    override val spoiler: Boolean = true,
  ) : AskCard
}
