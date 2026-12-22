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

public data class WidgetRefreshResult(val json: String, val retry: Boolean)

/** Called by a native background worker after initializing the application's dependency graph. */
public suspend fun refreshFavoriteWidgetSnapshot(
  snapshotJson: String,
  hasMatchWidget: Boolean,
  hasUpcomingWidget: Boolean,
): WidgetRefreshResult {
  val koin = KoinPlatform.getKoin()
  val widgetJson = koin.get<Json>(WidgetJson)
  val previous = widgetJson.decodeFromString<UpcomingMatchesSnapshot>(snapshotJson)
  val favorites = koin.get<FavoritesRepository>().observeDirectFavorites().first()
  val ids = favorites.widgetFavorites()
  val feed = if (hasMatchWidget && favorites.hasAny) koin.get<FavoriteWidgetRemote>().matchFeed(ids) else null
  val feeds = previous.widgetFeeds(ids, feed, hasUpcomingWidget) {
    koin.get<FavoriteMatchesRepository>()
      .fetchForWidget(favorites.hasAny, includeResults = hasMatchWidget && feed?.complete != true)
      .map(MatchPreview::toWidgetMatch)
  }
  val (schedule, candidates, scheduleTime) = feeds
  val hidden = koin.get<SpoilerPreferencesRepository>().enabled.value
  val now = Clock.System.now().toEpochMilliseconds()
  val snapshot = previous.copy(
    savedAtEpochMillis = now,
    scheduleRefreshedAtEpochMillis = scheduleTime,
    schedulePatchedAtEpochMillis = feeds.patchedAt,
    hasFavorites = favorites.hasAny,
    matches = favoriteWidgetMatches(schedule, now, hidden),
    matchCandidates = candidates?.let { favoriteWidgetMatches(it, now, hidden) },
    matchRefreshedAtEpochMillis = if (hasMatchWidget) now else null,
    partialMatchFeed = feeds.partial,
    carriedLiveSince = feeds.carriedLiveSince,
    completedMatchIds = (candidates ?: schedule).filter { it.status == "COMPLETED" }.mapTo(mutableSetOf()) { it.id },
    results = favoriteWidgetResults(candidates ?: schedule, hidden),
    favorites = ids,
    spoilersHidden = hidden,
  )
  if (!hasMatchWidget) return WidgetRefreshResult(widgetJson.encodeToString(snapshot), false)
  val logos = koin.get<FavoriteMatchLogos>()
  logos.remember(previous.matches + previous.results + previous.matchCandidates.orEmpty())
  if (candidates != null) logos.remember(candidates)
  val refreshed = logos.fill(snapshot, now, allowNetwork = candidates == null)
  return WidgetRefreshResult(widgetJson.encodeToString(refreshed.withMatchFeed(now)), feeds.retry)
}

internal fun UpcomingMatchesSnapshot.withMatchFeed(now: Long): UpcomingMatchesSnapshot = copy(
  matchCandidates = matchCandidates ?: matches,
  matchRefreshedAtEpochMillis = now,
)

internal suspend fun FavoriteMatchesRepository.fetchForWidget(hasFavorites: Boolean, includeResults: Boolean): List<MatchPreview> =
  if (hasFavorites) fetch(includeResults = includeResults).getOrThrow() else emptyList()

internal data class WidgetFeeds(
  val schedule: List<UpcomingWidgetMatch>,
  val candidates: List<UpcomingWidgetMatch>?,
  val scheduleRefreshedAtEpochMillis: Long?,
  val patchedAt: Long? = null,
  val partial: Boolean = false,
  val carriedLiveSince: Map<String, Long> = emptyMap(),
  val scheduleFailed: Boolean = false,
) {
  val retry: Boolean get() = partial || scheduleFailed
}

internal suspend fun UpcomingMatchesSnapshot.widgetFeeds(
  ids: WidgetFavorites,
  feed: EntityMatchFeed?,
  hasUpcomingWidget: Boolean,
  now: Long = Clock.System.now().toEpochMilliseconds(),
  fetch: suspend () -> List<UpcomingWidgetMatch>,
): WidgetFeeds {
  val previous = if (favorites == ids) (matchCandidates ?: matches) + results else emptyList()
  val byId = (if (favorites == ids) matches else emptyList()).plus(previous).associateBy { it.id }
  val enriched = feed?.matches?.map { row ->
    val cached = byId[row.id]
    if (cached != null && cached.status == row.status) row.mergeWith(cached, now) else row
  }
  val candidates = enriched?.takeIf { feed.complete }
  if (candidates != null && !hasUpcomingWidget) return WidgetFeeds(candidates, candidates, null)
  return try {
    val rows = fetch()
    val fetchedAt = Clock.System.now().toEpochMilliseconds()
    WidgetFeeds(rows.resolveMatchRows(fetchedAt), candidates, fetchedAt)
  } catch (error: Exception) {
    currentCoroutineContext().ensureActive()
    val usable = enriched ?: throw error
    if (!feed.complete) {
      val partial = copy(
        carriedLiveSince = emptyMap(),
        matchRefreshedAtEpochMillis = now,
        hasFavorites = true,
        matchCandidates = favoriteWidgetMatches(usable, now, spoilersHidden),
        results = favoriteWidgetResults(usable, spoilersHidden),
      )
      if (favoriteMatchState(partial, now) == FavoriteMatchState.NoMatches) throw error
    }
    val fresh = usable.associateBy { it.id }
    val omitted = if (feed.complete) emptyList() else previous.filterNot { it.id in fresh }
    val carried = omitted.filter { it.status == "LIVE" }.associate { row ->
      row.id to (carriedLiveSince[row.id] ?: matchRefreshedAtEpochMillis ?: savedAtEpochMillis.takeIf { it > 0 } ?: now)
    }.filterValues { now - it in 0L until CarriedLiveWindowMillis }
    val combined = usable + omitted.filter { it.status != "LIVE" || it.id in carried }
    if (!hasUpcomingWidget || favorites != ids) {
      return WidgetFeeds(
        combined, combined, null, partial = !feed.complete,
        carriedLiveSince = carried, scheduleFailed = hasUpcomingWidget,
      )
    }
    val schedule = matches.map { cached -> fresh[cached.id]?.mergeWith(cached, now) ?: cached }
    val patchTime = if (schedule != matches) Clock.System.now().toEpochMilliseconds() else schedulePatchedAtEpochMillis
    WidgetFeeds(
      schedule, combined, scheduleRefreshedAtEpochMillis, patchTime, !feed.complete, carried, scheduleFailed = true,
    )
  }
}

private fun UpcomingWidgetMatch.mergeWith(cached: UpcomingWidgetMatch, now: Long): UpcomingWidgetMatch {
  if (cached.status == "LIVE" && status == "UPCOMING" && (startTimeEpochMillis ?: Long.MAX_VALUE) <= now) return cached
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
    startTimeEpochMillis = startTimeEpochMillis ?: cached.startTimeEpochMillis?.takeIf {
      status != "UPCOMING" || it > now
    },
    score1 = if (completeScore) score1 else cached.score1,
    score2 = if (completeScore) score2 else cached.score2,
    format = format.ifBlank { cached.format },
    stage = stage.ifBlank { cached.stage },
  )
}
