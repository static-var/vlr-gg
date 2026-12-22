/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget

import dev.staticvar.vlr.shared.widget.favorite.FavoriteWidgetRemote
import dev.staticvar.vlr.shared.widget.favorite.WidgetMatchResponse
import dev.staticvar.vlr.shared.widget.favorite.meaningfulText
import dev.staticvar.vlr.shared.widget.favorite.widgetId
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock

internal data class EntityMatchFeed(val matches: List<UpcomingWidgetMatch>, val complete: Boolean)

// Bound requests per refresh. The combined feed also supports player and individual match favorites.
private const val MaxWidgetRequests = 4

internal suspend fun FavoriteWidgetRemote.matchFeed(favorites: WidgetFavorites): EntityMatchFeed? {
  if (favorites.playerIds.isNotEmpty() || favorites.matchIds.isNotEmpty()) return null
  val teams = favorites.teamIds.distinct()
  val events = favorites.eventIds.distinct()
  if (teams.size + events.size !in 1..MaxWidgetRequests || !(teams + events).all(widgetId::matches)) return null
  return supervisorScope {
    val teamRequests = teams.sorted().map { id ->
      async {
        val team = teamResponse(id)
        with(team) {
          (listOfNotNull(live, next) + recent).map { match -> match.takeIf { it.validSide() != null } }
        }
      }
    }
    val eventRequests = events.sorted().map { id ->
      async {
        val event = eventResponse(id)
        (event.live + event.upcoming + event.recent).map {
          it.copy(tournament = meaningfulText(it.tournament) ?: event.name)
        }
      }
    }
    var complete = true
    val matches = (eventRequests + teamRequests).flatMap { request ->
      val rows = try {
        request.await()
      } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        complete = false
        return@flatMap emptyList()
      }
      val valid = rows.mapNotNull { it?.toFavoriteMatch() }
      if (rows.isNotEmpty() && valid.isEmpty()) complete = false
      valid
    }.resolveMatchRows(Clock.System.now().toEpochMilliseconds())
    if (!complete && matches.isEmpty()) null else EntityMatchFeed(matches, complete)
  }
}

private val feedPriority = compareBy<UpcomingWidgetMatch> { it.status == "COMPLETED" }
  .thenBy { it.status == "LIVE" }
  .thenBy { listOf(it.team1, it.team2).count { name -> name != "TBD" } }
  .thenBy { it.score1 != null && it.score2 != null }
  .thenBy { it.startTimeEpochMillis != null }

internal fun List<UpcomingWidgetMatch>.resolveMatchRows(now: Long): List<UpcomingWidgetMatch> =
  groupBy { it.id }.values.mapNotNull { rows ->
    val pastKickoff = rows.mapNotNull { it.startTimeEpochMillis }.filter { it <= now }.maxOrNull()
    val eligible = rows.filter {
      when (it.status) {
        "COMPLETED" -> it.startTimeEpochMillis == null || it.startTimeEpochMillis <= now
        "LIVE" -> true
        "UPCOMING" -> it.startTimeEpochMillis == null || it.startTimeEpochMillis > now
        else -> false
      }
    }
    val ranked = if (pastKickoff == null && eligible.any { it.status != "COMPLETED" }) {
      eligible.filterNot { it.status == "COMPLETED" }
    } else {
      eligible
    }
    val best = ranked.maxWithOrNull(feedPriority) ?: return@mapNotNull null
    if (best.status == "UPCOMING" && best.startTimeEpochMillis == null) {
      val kickoff = rows
        .filter { it.status == "UPCOMING" }
        .mapNotNull { it.startTimeEpochMillis }
        .filter { it > now }
        .minOrNull()
      if (kickoff == null && rows.any { it.status == "UPCOMING" && it.startTimeEpochMillis != null }) {
        return@mapNotNull null
      }
      best.copy(startTimeEpochMillis = kickoff)
    } else if (best.status == "COMPLETED" && best.startTimeEpochMillis == null) {
      best.copy(startTimeEpochMillis = pastKickoff)
    } else {
      best
    }
  }

private fun WidgetMatchResponse.toFavoriteMatch(): UpcomingWidgetMatch? {
  val matchId = vlrMatchId?.takeIf(widgetId::matches) ?: return null
  if (teams.size > 2) return null
  val left = teams.getOrNull(0)
  val right = teams.getOrNull(1)
  val state = when (status) {
    "live", "ongoing" -> "LIVE"
    "completed" -> "COMPLETED"
    "upcoming", "tbd" -> "UPCOMING"
    else -> return null
  }
  return UpcomingWidgetMatch(
    id = matchId,
    event = meaningfulText(tournament).orEmpty(),
    team1 = meaningfulText(left?.name) ?: "TBD",
    team2 = meaningfulText(right?.name) ?: "TBD",
    startTimeEpochMillis = start?.toEpochMilliseconds(),
    status = state,
    score1 = left?.score?.takeIf { it >= 0 },
    score2 = right?.score?.takeIf { it >= 0 },
    format = format?.let { "BO${it.mapCount}" }.orEmpty(),
    stage = meaningfulText(stage) ?: meaningfulText(label).orEmpty(),
    team1Id = left?.id,
    team2Id = right?.id,
    team1Logo = meaningfulText(left?.img),
    team2Logo = meaningfulText(right?.img),
  )
}
