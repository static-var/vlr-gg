/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget

import dev.staticvar.vlr.domain.model.FavoriteScheduledMatch
import dev.staticvar.vlr.domain.model.MatchStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class FavoriteMatchStateTest {
  private val now = Instant.parse("2026-10-25T12:00:00Z").toEpochMilliseconds()
  private val hour = 60 * 60 * 1000L

  @Test
  fun aggregateFallbackIsPreservedAsAFreshMatchFeed() {
    val schedule = listOf(upcoming("match", now + hour))
    val refreshed = snapshot(schedule).withMatchFeed(now)
    assertEquals(schedule, refreshed.matchCandidates)
    assertEquals(now, refreshed.matchRefreshedAtEpochMillis)
  }

  @Test
  fun aggregateFallbackResolvesDuplicatesBeforeSplittingResultsFromSchedule() = runTest {
    val old = upcoming("1", 10)
    val later = upcoming("1", Long.MAX_VALUE)
    val finished = result("2", 20)
    val source = snapshot(emptyList())
    val rows = source.widgetFeeds(source.favorites, null, true) {
      listOf(
        old.copy(status = "UNKNOWN"), old, later,
        upcoming("2", 20), upcoming("2", Long.MAX_VALUE), finished.copy(startTimeEpochMillis = null),
      )
    }.schedule
    assertEquals(listOf(later), favoriteWidgetMatches(rows, now, false))
    assertEquals(listOf(finished), favoriteWidgetResults(rows, false))
  }

  @Test
  fun failedAggregateCannotReplaceCacheWithUndisplayablePartialResults() = runTest {
    val cached = snapshot(listOf(upcoming("next", Long.MAX_VALUE)))
    for (start in listOf(null, 10L)) {
      val feed = EntityMatchFeed(listOf(result("old", start)), false)
      val failure = assertFailsWith<IllegalStateException> {
        cached.widgetFeeds(cached.favorites, feed, true) { error("offline") }
      }
      assertEquals("offline", failure.message)
    }
  }

  @Test
  fun partialRetriesDoNotRenewOmittedLiveMatchesAndFutureKickoffsReplaceThem() = runTest {
    val live = upcoming("live", now - hour).copy(status = "LIVE", score1 = 1, score2 = 0)
    val next = upcoming("next", now + hour)
    val old = snapshot(listOf(live)).copy(matchRefreshedAtEpochMillis = now)
    val partial = EntityMatchFeed(listOf(next), false)
    val first = old.widgetFeeds(old.favorites, partial, true, now + 1000) { error("offline") }
    val stored = old.copy(
      matchCandidates = first.candidates,
      matchRefreshedAtEpochMillis = now + 1000,
      carriedLiveSince = first.carriedLiveSince,
    )
    assertEquals(FavoriteMatchState.Live(live), favoriteMatchState(stored, now + 1000))
    val expiry = now + CarriedLiveWindowMillis
    assertEquals(FavoriteMatchState.Upcoming(next), favoriteMatchState(stored, expiry))
    val unavailable = EntityMatchFeed(listOf(result("old", 10)), false)
    assertFailsWith<IllegalStateException> {
      old.widgetFeeds(old.favorites, unavailable, true, expiry) { error("offline") }
    }
    assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(old, expiry))
    val tbd = EntityMatchFeed(listOf(upcoming("live", null)), false)
    val undated = stored.widgetFeeds(old.favorites, tbd, true, expiry) { error("offline") }
    assertEquals("UPCOMING", undated.candidates?.first()?.status)
    assertEquals("UPCOMING", undated.schedule.first().status)
    val retry = stored.widgetFeeds(old.favorites, partial, true, expiry) { error("offline") }
    assertEquals(listOf(next), retry.candidates)
    val moved = listOf(upcoming("live", now + hour))
    val complete = EntityMatchFeed(moved, true)
    val updated = old.widgetFeeds(old.favorites, complete, true, now) { error("offline") }
    assertEquals(moved, updated.candidates)
    assertEquals(moved, updated.schedule)
  }

  @Test
  fun partialMatchFeedKeepsMissingFavoritesAndEnrichesSparseRows() = runTest {
    val live = upcoming("live", now).copy(status = "LIVE", score1 = 1, score2 = 0)
    val final = result("final", now - hour)
    val old = snapshot(emptyList(), listOf(final)).copy(matchCandidates = listOf(live))
    val next = upcoming("next", Long.MAX_VALUE)
    val partial = old.widgetFeeds(old.favorites, EntityMatchFeed(listOf(next), false), true, now) { error("offline") }
    assertEquals(listOf(next, live, final), partial.candidates)
    assertEquals(true, partial.partial)
    val sparse = UpcomingWidgetMatch("live", "", "TBD", "TBD", status = "LIVE")
    for (complete in listOf(true, false)) {
      val feed = EntityMatchFeed(listOf(sparse), complete)
      val updated = old.widgetFeeds(old.favorites, feed, false, now) { error("offline") }
      assertEquals(live, updated.candidates?.first())
    }
  }

  @Test
  fun undatedUpcomingOnlyBorrowsFutureKickoffs() = runTest {
    val tbd = upcoming("1", null)
    val feed = EntityMatchFeed(listOf(tbd), true)
    for (time in listOf(now - 1, now, now + hour)) {
      val old = snapshot(listOf(upcoming("1", time)))
      val feeds = old.widgetFeeds(old.favorites, feed, true, now) { error("offline") }
      val expected = listOf(upcoming("1", time.takeIf { it > now }))
      assertEquals(expected, favoriteWidgetMatches(feeds.schedule, now, false))
      assertEquals(expected, feeds.candidates)
    }
  }

  @Test
  fun liveExpiryFollowsTheSelectedMatchConfirmation() {
    val first = upcoming("1", now).copy(status = "LIVE")
    val second = first.copy(id = "2")
    val saved = snapshot(listOf(first, second)).copy(carriedLiveSince = mapOf("1" to now - 1000))
    val expiry = now + CarriedLiveWindowMillis
    assertEquals(expiry - 1000, saved.liveExpiryEpochMillis("1"))
    assertEquals(FavoriteMatchState.Live(second), favoriteMatchState(saved, expiry - 1000))
    assertEquals(expiry, saved.liveExpiryEpochMillis("2"))
    assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(saved, expiry))
    val refreshed = saved.copy(matchRefreshedAtEpochMillis = now + 1000, carriedLiveSince = emptyMap())
    assertEquals(FavoriteMatchState.Live(first), favoriteMatchState(refreshed, expiry))
  }

  @Test
  fun failedScheduleRefreshKeepsOnlyMatchingFavorites() = runTest {
    val schedule = listOf(upcoming("schedule", Long.MAX_VALUE))
    val candidates = listOf(upcoming("next", now + 2 * hour))
    val complete = EntityMatchFeed(candidates, true)
    val old = snapshot(schedule).copy(scheduleRefreshedAtEpochMillis = 123L)
    val failed = old.widgetFeeds(old.favorites, complete, true) { error("offline") }
    assertEquals(schedule, failed.schedule)
    assertEquals(false, failed.partial)
    assertEquals(true, failed.retry)
    val live = upcoming("live", now - hour).copy(status = "LIVE", score1 = 1, score2 = 0, team1Id = "2")
    val partial = EntityMatchFeed(listOf(live), false)
    val both = old.widgetFeeds(old.favorites, partial, true) { error("offline") }
    assertEquals(123L, both.scheduleRefreshedAtEpochMillis)
    assertEquals(schedule, both.schedule)
    assertEquals(listOf(live) + schedule, both.candidates)
    val matchOnly = old.widgetFeeds(old.favorites, partial, false) { error("offline") }
    assertEquals(listOf(live) + schedule, matchOnly.schedule)
    assertNull(matchOnly.scheduleRefreshedAtEpochMillis)
    val fetched = old.widgetFeeds(old.favorites, partial, false) { schedule }
    assertEquals(schedule, fetched.schedule)
    assertNull(fetched.candidates)
    assertNotNull(fetched.scheduleRefreshedAtEpochMillis)
    val cached = snapshot(schedule + live)
    suspend fun fallback(row: UpcomingWidgetMatch) =
      cached.widgetFeeds(old.favorites, EntityMatchFeed(listOf(row), true), true) { error("offline") }.schedule
    val sparse = UpcomingWidgetMatch("live", "", "TBD", "TBD", status = "LIVE")
    assertEquals(schedule + live, fallback(sparse))
    assertEquals(live.copy(score1 = 2, score2 = 1), fallback(sparse.copy(score1 = 2, score2 = 1)).last())
    assertEquals(schedule + live, fallback(upcoming("live", now - hour)))
    assertEquals(schedule, favoriteWidgetMatches(fallback(result("live", now - hour)), now, false))
    val changed = WidgetFavorites(teamIds = listOf("9"))
    val reset = WidgetFeeds(candidates, candidates, null)
    assertEquals(reset.copy(scheduleFailed = true), old.widgetFeeds(changed, complete, true) { error("offline") })
    assertEquals(reset, old.widgetFeeds(old.favorites, complete, false) { error("unexpected") })
  }

  @Test
  fun `missing snapshot asks for the app`() {
    assertEquals(FavoriteMatchState.NeedsApp, favoriteMatchState(null, now))
  }

  @Test
  fun `snapshot without favorites asks for favorites`() {
    val snapshot = snapshot(matches = listOf(upcoming("next", now + hour))).copy(hasFavorites = false)
    assertEquals(FavoriteMatchState.NoFavorites, favoriteMatchState(snapshot, now))
  }

  @Test
  fun `live match wins over a recent result and an upcoming match`() {
    val live = upcoming("live", now - hour).copy(status = "LIVE", score1 = 1, score2 = 0)
    val snapshot = snapshot(
      matches = listOf(upcoming("next", now + hour), live),
      results = listOf(result("final", now - hour)),
    )
    assertEquals(FavoriteMatchState.Live(live), favoriteMatchState(snapshot, now))
  }

  @Test
  fun `match widget uses its own candidates when the full schedule is also installed`() {
    val schedule = listOf(upcoming("schedule", Long.MAX_VALUE))
    val live = upcoming("entity", now - hour).copy(status = "LIVE")
    val both = snapshot(matches = schedule).copy(matchCandidates = listOf(live))
    assertEquals(FavoriteMatchState.Live(live), favoriteMatchState(both, now))
    assertEquals(schedule, both.matches)
    assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(both.copy(matchCandidates = emptyList()), now))
  }

  @Test
  fun `recent result shows with the next upcoming match`() {
    val next = upcoming("next", now + hour)
    val newest = result("newest", now - 2 * hour)
    val snapshot = snapshot(
      matches = listOf(upcoming("stale", now - hour), next),
      results = listOf(result("older", now - 5 * hour), newest),
    )
    assertEquals(FavoriteMatchState.Completed(newest, next), favoriteMatchState(snapshot, now))
  }

  @Test
  fun `recent result without an upcoming match has no next row`() {
    val final = result("final", now - hour)
    assertEquals(FavoriteMatchState.Completed(final, null), favoriteMatchState(snapshot(results = listOf(final)), now))
  }

  @Test
  fun `results expire after twenty four hours`() {
    val day = 24 * hour
    val boundary = result("boundary", now - day)
    val inside = result("inside", now - day + 1)
    assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(snapshot(results = listOf(boundary)), now))
    assertEquals(FavoriteMatchState.Completed(inside, null), favoriteMatchState(snapshot(results = listOf(inside)), now))
  }

  @Test
  fun `future dated or undated results are ignored`() {
    val next = upcoming("next", now + 3 * hour)
    val snapshot = snapshot(
      matches = listOf(next),
      results = listOf(result("future", now + hour), result("undated", null)),
    )
    assertEquals(FavoriteMatchState.Upcoming(next), favoriteMatchState(snapshot, now))
  }

  @Test
  fun `upcoming match shows when nothing is live or recent`() {
    val tbd = upcoming("tbd", null)
    assertEquals(
      FavoriteMatchState.Upcoming(tbd),
      favoriteMatchState(snapshot(matches = listOf(upcoming("started", now), tbd)), now),
    )
  }

  @Test
  fun `no matches when every row is past`() {
    val snapshot = snapshot(matches = listOf(upcoming("started", now - hour)), results = listOf(result("old", now - 30 * hour)))
    assertEquals(FavoriteMatchState.NoMatches, favoriteMatchState(snapshot, now))
  }

  @Test
  fun `spoiler stripped results still show without a winner`() {
    val schedule = FavoriteScheduledMatch(
      id = "final",
      event = "Champions",
      team1 = "Sentinels",
      team2 = "Paper Rex",
      time = "2026-10-25T10:00:00Z",
      status = MatchStatus.COMPLETED,
      score1 = 2,
      score2 = 1,
      format = "BO3",
    )
    val results = favoriteWidgetResults(listOf(schedule.toWidgetMatch()), spoilersHidden = true)
    val state = favoriteMatchState(snapshot(results = results).copy(spoilersHidden = true), now)
    val match = (state as FavoriteMatchState.Completed).match
    assertEquals("final", match.id)
    assertEquals(null, match.winner)
  }

  @Test
  fun `winner is the side with the higher score`() {
    assertEquals(MatchSide.Team1, result("a", now).copy(score1 = 2, score2 = 1).winner)
    assertEquals(MatchSide.Team2, result("b", now).copy(score1 = 0, score2 = 2).winner)
    assertEquals(null, result("c", now).copy(score1 = 1, score2 = 1).winner)
    assertEquals(null, result("d", now).copy(score1 = 2, score2 = null).winner)
  }

  private fun snapshot(matches: List<UpcomingWidgetMatch> = emptyList(), results: List<UpcomingWidgetMatch> = emptyList()) =
    UpcomingMatchesSnapshot(
      savedAtEpochMillis = now,
      hasFavorites = true,
      matches = matches,
      theme = WidgetTheme(0, 0, 0, 0, 0, 0, false),
      results = results,
    )

  private fun upcoming(id: String, start: Long?) =
    UpcomingWidgetMatch(id = id, event = "Champions", team1 = "Sentinels", team2 = "Paper Rex", startTimeEpochMillis = start)

  private fun result(id: String, start: Long?) =
    upcoming(id, start).copy(status = "COMPLETED", score1 = 2, score2 = 1)
}
