/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget

import dev.staticvar.vlr.core.settings.SpoilerPreferencesRepository
import dev.staticvar.vlr.domain.model.MatchPreview
import dev.staticvar.vlr.domain.repository.FavoriteMatchesRepository
import dev.staticvar.vlr.domain.repository.FavoritesRepository
import dev.staticvar.vlr.shared.widget.favorite.FavoriteWidgetRemote
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import org.koin.mp.KoinPlatform
import kotlin.time.Clock

/** Called by a native background worker after initializing the application's dependency graph. */
public suspend fun refreshFavoriteWidgetSnapshot(
  snapshotJson: String,
  hasMatchWidget: Boolean,
  hasUpcomingWidget: Boolean,
): String {
  val koin = KoinPlatform.getKoin()
  val widgetJson = koin.get<Json>(WidgetJson)
  val previous = widgetJson.decodeFromString<UpcomingMatchesSnapshot>(snapshotJson)
  val favorites = koin.get<FavoritesRepository>().observeDirectFavorites().first()
  val ids = favorites.widgetFavorites()
  val feed = if (hasMatchWidget && favorites.hasAny) koin.get<FavoriteWidgetRemote>().matchFeed(ids) else null
  val candidates = feed?.takeIf { it.complete }?.matches
  val schedule = previous.upcomingSchedule(ids, candidates, hasUpcomingWidget, feed?.matches.orEmpty()) {
    koin.get<FavoriteMatchesRepository>().fetchForWidget(favorites.hasAny, includeResults = hasMatchWidget && candidates == null).map(MatchPreview::toWidgetMatch)
  }
  val hidden = koin.get<SpoilerPreferencesRepository>().enabled.value
  val now = Clock.System.now().toEpochMilliseconds()
  val snapshot = previous.copy(
    savedAtEpochMillis = now,
    hasFavorites = favorites.hasAny,
    matches = favoriteWidgetMatches(schedule, now, hidden),
    matchCandidates = candidates?.let { favoriteWidgetMatches(it, now, hidden) },
    matchRefreshedAtEpochMillis = null,
    results = favoriteWidgetResults(candidates ?: schedule, hidden),
    favorites = ids,
    spoilersHidden = hidden,
  )
  if (!hasMatchWidget) return widgetJson.encodeToString(snapshot)
  val logos = koin.get<FavoriteMatchLogos>()
  logos.remember(previous.matches + previous.results + previous.matchCandidates.orEmpty())
  if (candidates != null) logos.remember(candidates)
  val refreshed = if (candidates == null) logos.fill(snapshot, now) else snapshot
  return widgetJson.encodeToString(refreshed.withMatchFeed(now))
}

internal fun UpcomingMatchesSnapshot.withMatchFeed(now: Long): UpcomingMatchesSnapshot = copy(
  matchCandidates = matchCandidates ?: matches,
  matchRefreshedAtEpochMillis = now,
)

internal suspend fun FavoriteMatchesRepository.fetchForWidget(hasFavorites: Boolean, includeResults: Boolean): List<MatchPreview> =
  if (hasFavorites) fetch(includeResults = includeResults).getOrThrow() else emptyList()

internal suspend fun UpcomingMatchesSnapshot.upcomingSchedule(
  ids: WidgetFavorites,
  candidates: List<UpcomingWidgetMatch>?,
  hasUpcomingWidget: Boolean,
  partial: List<UpcomingWidgetMatch> = emptyList(),
  fetch: suspend () -> List<UpcomingWidgetMatch>,
): List<UpcomingWidgetMatch> {
  suspend fun aggregate() = fetch().resolveMatchRows(Clock.System.now().toEpochMilliseconds())
  if (candidates != null && !hasUpcomingWidget) return candidates
  return try {
    aggregate()
  } catch (error: Exception) {
    currentCoroutineContext().ensureActive()
    if (candidates == null) return partial.ifEmpty { throw error }
    if (favorites != ids) return candidates
    val fresh = candidates.associateBy { it.id }
    matches.map { cached ->
      fresh[cached.id]?.mergeWith(cached) ?: cached
    }
  }
}

private fun UpcomingWidgetMatch.mergeWith(cached: UpcomingWidgetMatch): UpcomingWidgetMatch {
  if (cached.status == "LIVE" && status == "UPCOMING") return cached
  if (status != cached.status) return this
  fun compatible(id: String?, oldId: String?, name: String, oldName: String): Boolean =
    if (id != null && oldId != null) id == oldId else name == "TBD" || oldName == "TBD" || name == oldName
  if (!compatible(team1Id, cached.team1Id, team1, cached.team1) ||
    !compatible(team2Id, cached.team2Id, team2, cached.team2)
  ) return this
  val completeScore = score1 != null && score2 != null
  return copy(
    event = event.ifBlank { cached.event },
    team1 = team1.takeUnless { it == "TBD" } ?: cached.team1,
    team2 = team2.takeUnless { it == "TBD" } ?: cached.team2,
    team1Id = team1Id ?: cached.team1Id,
    team2Id = team2Id ?: cached.team2Id,
    team1Logo = team1Logo ?: cached.team1Logo,
    team2Logo = team2Logo ?: cached.team2Logo,
    startTimeEpochMillis = startTimeEpochMillis ?: cached.startTimeEpochMillis,
    score1 = if (completeScore) score1 else cached.score1,
    score2 = if (completeScore) score2 else cached.score2,
    format = format.ifBlank { cached.format },
    stage = stage.ifBlank { cached.stage },
  )
}
