/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.remotesource.ask

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class AskRefDto(
  val id: JsonElement? = null,
  val name: String,
  val img: JsonElement? = null,
  val tag: String? = null,
  val score: Int? = null,
)

@Serializable
data class AskMapScoreDto(val name: String, val left: Int? = null, val right: Int? = null)

@Serializable
data class AskStandingRowDto(
  val team: AskRefDto,
  val rank: Int? = null,
  val wins: Int? = null,
  val losses: Int? = null,
  val points: Double? = null,
  val rating: Double? = null,
  @SerialName("map_diff") val mapDiff: Int? = null,
)

@Serializable
data class AskStatLineDto(
  val player: AskRefDto? = null,
  val agent: String? = null,
  val map: String? = null,
  val kills: Int? = null,
  val deaths: Int? = null,
  val assists: Int? = null,
  val acs: Double? = null,
  val adr: Double? = null,
  val kast: Double? = null,
  val rating: Double? = null,
  @SerialName("first_kills") val firstKills: Int? = null,
)

@Serializable
data class AskMetricGroupDto(val name: String, val metrics: List<JsonElement>)

@Serializable
data class AskMetricDto(val key: String, val left: Double, val right: Double)

// Decode nested lists one record at a time so a bad row cannot invalidate its siblings.
@Serializable
sealed interface AskCardDto {
  @Serializable
  @SerialName("match")
  data class Match(
    val id: String,
    val event: AskRefDto,
    val series: String? = null,
    val status: String,
    val time: String? = null,
    val date: String? = null,
    val team1: AskRefDto,
    val team2: AskRefDto,
    @SerialName("current_map") val currentMap: JsonElement? = null,
    val maps: List<JsonElement> = emptyList(),
    val spoiler: Boolean = false,
  ) : AskCardDto

  @Serializable
  @SerialName("team")
  data class Team(
    val team: AskRefDto,
    val region: String? = null,
    @SerialName("world_rank") val worldRank: Int? = null,
    @SerialName("region_rank") val regionRank: Int? = null,
    val wins: Int? = null,
    val losses: Int? = null,
    val spoiler: Boolean = false,
  ) : AskCardDto

  @Serializable
  @SerialName("player")
  data class Player(
    val player: AskRefDto,
    val country: String? = null,
    val team: JsonElement? = null,
    val spoiler: Boolean = false,
  ) : AskCardDto

  @Serializable
  @SerialName("event")
  data class Event(
    val event: AskRefDto,
    val subtitle: String? = null,
    val dates: String? = null,
    val location: String? = null,
    val prize: String? = null,
    val status: String? = null,
    val spoiler: Boolean = false,
  ) : AskCardDto

  @Serializable
  @SerialName("roster")
  data class Roster(
    val team: AskRefDto,
    val players: List<JsonElement>,
    @SerialName("match_id") val matchId: JsonElement? = null,
    val spoiler: Boolean = false,
  ) : AskCardDto

  @Serializable
  @SerialName("rankings")
  data class Rankings(val scope: String, val rows: List<JsonElement>) : AskCardDto

  @Serializable
  @SerialName("standings")
  data class Standings(
    val scope: String,
    val rows: List<JsonElement>,
    val event: JsonElement? = null,
  ) : AskCardDto

  @Serializable
  @SerialName("head_to_head")
  data class HeadToHead(
    val left: AskRefDto,
    val right: AskRefDto,
    val scope: String,
    val played: Int,
    val won: Int,
    val lost: Int,
    val unscored: Int,
    val matches: List<JsonElement> = emptyList(),
    val probability: Double? = null,
  ) : AskCardDto

  @Serializable
  @SerialName("player_stats")
  data class PlayerStats(
    val scope: String,
    val rows: List<JsonElement>,
    @SerialName("match_id") val matchId: JsonElement? = null,
    val player: AskRefDto? = null,
    val team: JsonElement? = null,
  ) : AskCardDto

  @Serializable
  @SerialName("comparison")
  data class Comparison(
    val subject: String,
    val left: AskRefDto,
    val right: AskRefDto,
    val scope: String,
    val groups: List<JsonElement>,
    @SerialName("left_team") val leftTeam: JsonElement? = null,
    @SerialName("right_team") val rightTeam: JsonElement? = null,
    @SerialName("match_id") val matchId: JsonElement? = null,
  ) : AskCardDto
}
