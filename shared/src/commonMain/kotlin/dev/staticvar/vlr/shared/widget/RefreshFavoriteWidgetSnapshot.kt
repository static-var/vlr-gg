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
  val candidates = if (hasMatchWidget && favorites.hasAny) koin.get<FavoriteWidgetRemote>().matchFeed(ids) else null
  val schedule = if (candidates == null || hasUpcomingWidget) {
    koin.get<FavoriteMatchesRepository>().fetchForWidget(favorites.hasAny).map(MatchPreview::toWidgetMatch)
  } else {
    candidates
  }
  val hidden = koin.get<SpoilerPreferencesRepository>().enabled.value
  val now = Clock.System.now().toEpochMilliseconds()
  val logos = koin.get<FavoriteMatchLogos>()
  logos.remember(previous.matches + previous.results)
  val snapshot = previous.copy(
    savedAtEpochMillis = now,
    hasFavorites = favorites.hasAny,
    matches = favoriteWidgetMatches(schedule, now, hidden),
    matchCandidates = candidates?.takeIf { hasUpcomingWidget }?.let { favoriteWidgetMatches(it, now, hidden) },
    results = favoriteWidgetResults(candidates ?: schedule, hidden),
    favorites = ids,
    spoilersHidden = hidden,
  )
  if (candidates != null) logos.remember(candidates)
  return widgetJson.encodeToString(if (candidates == null) logos.fill(snapshot, now) else snapshot)
}

internal suspend fun FavoriteMatchesRepository.fetchForWidget(hasFavorites: Boolean): List<MatchPreview> =
  if (hasFavorites) fetch(includeResults = true).getOrThrow() else emptyList()
