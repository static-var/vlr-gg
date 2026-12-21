/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class WidgetTeam(val id: String?, val name: String, val tag: String? = null, val logo: String? = null)

@Serializable
internal sealed interface WidgetParticipant {
  @Serializable
  @SerialName("team")
  data class Team(val value: WidgetTeam) : WidgetParticipant

  @Serializable
  @SerialName("undecided")
  data object Undecided : WidgetParticipant

  val team: WidgetTeam?
    get() = (this as? Team)?.value
}

@Serializable
internal data class WidgetMatchPair(val left: WidgetParticipant, val right: WidgetParticipant) {
  val teams: List<WidgetTeam>
    get() = listOfNotNull(left.team, right.team)
}

@Serializable
internal data class WidgetScore(val team: Int, val opponent: Int) {
  val text: String
    get() = "$team–$opponent"
}

@Serializable
internal enum class WidgetMapStatus {
  @SerialName("Won")
  Won,

  @SerialName("Lost")
  Lost,

  @SerialName("Live")
  Live,

  @SerialName("Next")
  Next,
}

@Serializable
internal sealed interface WidgetMapPick {
  @Serializable
  @SerialName("team")
  data class Team(val tag: String) : WidgetMapPick

  @Serializable
  @SerialName("opponent")
  data class Opponent(val tag: String) : WidgetMapPick

  @Serializable
  @SerialName("decider")
  data object Decider : WidgetMapPick

  @Serializable
  @SerialName("unknown")
  data object Unknown : WidgetMapPick
}

@Serializable
internal data class WidgetMap(
  val name: String,
  val pick: WidgetMapPick,
  val status: WidgetMapStatus,
  val score: WidgetScore?,
)

@Serializable
internal enum class WidgetSeriesFormat(val mapCount: Int) {
  @SerialName("Bo1")
  Bo1(1),

  @SerialName("Bo3")
  Bo3(3),

  @SerialName("Bo5")
  Bo5(5),
  ;

  val label: String
    get() = "Bo$mapCount"
}

internal data class WidgetMapPill(val text: String, val status: WidgetMapStatus)

internal object WidgetSeriesRules {
  fun visibleMaps(maps: List<WidgetMap>): List<WidgetMap> {
    val firstNext = maps.indexOfFirst { it.status == WidgetMapStatus.Next }
    return maps.filterIndexed { index, map -> map.status != WidgetMapStatus.Next || index == firstNext }
  }

  fun pillText(map: WidgetMap, compact: Boolean, locale: WidgetLocale): String = when {
    map.status == WidgetMapStatus.Next -> locale.text(WidgetTextKey.MapNext, map.name)
    compact && map.status != WidgetMapStatus.Live -> map.score?.text ?: "–"
    else -> map.name + " " + (map.score?.text ?: "–")
  }

  fun pills(maps: List<WidgetMap>, locale: WidgetLocale): List<WidgetMapPill> {
    val visible = visibleMaps(maps)
    return visible.map { WidgetMapPill(pillText(it, compact = visible.size >= 4, locale = locale), it.status) }
  }

  fun mapSubtitle(map: WidgetMap, locale: WidgetLocale): String {
    val pick = when (val choice = map.pick) {
      is WidgetMapPick.Team -> locale.text(WidgetTextKey.MapPick, choice.tag)
      is WidgetMapPick.Opponent -> locale.text(WidgetTextKey.MapPick, choice.tag)
      WidgetMapPick.Decider -> locale.text(WidgetTextKey.Decider)
      WidgetMapPick.Unknown -> null
    }
    val status = when (map.status) {
      WidgetMapStatus.Won -> WidgetTextKey.Won
      WidgetMapStatus.Lost -> WidgetTextKey.Lost
      WidgetMapStatus.Live -> WidgetTextKey.PlayingNow
      WidgetMapStatus.Next -> WidgetTextKey.Next
    }
    return listOfNotNull(pick, locale.text(status)).joinToString(" · ")
  }

  fun mapScoreText(map: WidgetMap, locale: WidgetLocale): String =
    if (map.status == WidgetMapStatus.Next) locale.text(WidgetTextKey.Next) else map.score?.text ?: "–"
}
