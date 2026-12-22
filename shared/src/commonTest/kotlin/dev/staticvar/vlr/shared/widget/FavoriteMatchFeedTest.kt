/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget

import dev.staticvar.vlr.shared.widget.favorite.FavoriteWidgetRemote
import dev.staticvar.vlr.shared.widget.favorite.WidgetTestResponse
import dev.staticvar.vlr.shared.widget.favorite.widgetTestClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FavoriteMatchFeedTest {
  private val paths = mutableListOf<String>()
  private val client = widgetTestClient { path, auth, _ ->
    assertEquals("test-token", auth)
    paths += path
    val sides = """[{"name":"A","score":1,"img":"https://example.org/a"},{"name":"B","vlr_team_id":"2","score":0}]"""
    val row = """"vlr_match_id":"123","teams":$sides,"best_of":3"""
    WidgetTestResponse(
      when (path) {
        "/api/v1/widgets/teams/2" -> """{"team_id":"2","name":"B","live":{$row,"status":"ongoing","side":1}}"""
        "/api/v1/widgets/events/3" -> """{"event_id":"3","name":"Cup","status":"ongoing","upcoming":[
          {$row,"status":"upcoming"},{"id":"42","teams":[],"status":"upcoming"},
          {"vlr_match_id":"456","teams":[],"status":"upcoming","start_time":"2099-01-01T10:00:00Z"}]}"""
        "/api/v1/widgets/events/4" -> """{"event_id":"4","name":"Cup","status":"completed","recent":[{$row,"status":"completed"}]}"""
        "/api/v1/widgets/events/5" -> """{"event_id":"5","name":"Cup","status":"ongoing","live":[{"vlr_match_id":"123","teams":[],"status":"live"}]}"""
        "/api/v1/widgets/events/6" -> """{"event_id":"6","name":"Cup","status":"upcoming","upcoming":[{"teams":[],"status":"tbd"}]}"""
        "/api/v1/widgets/events/7" -> """{"event_id":"7","name":"Cup","status":"upcoming"}"""
        else -> """{"team_id":"12","name":"Wrong team"}"""
      },
    )
  }
  private val remote = FavoriteWidgetRemote(client, Json { ignoreUnknownKeys = true })

  @Test
  fun liveTeamMatchOverridesDuplicateEventFixtureAndRetainsSideOrder() = runTest {
    val ids = WidgetFavorites(teamIds = listOf("2", "2"), eventIds = listOf("3"))
    val matches = requireNotNull(remote.matchFeed(ids)).matches
    assertEquals(listOf("/api/v1/widgets/events/3", "/api/v1/widgets/teams/2"), paths.sorted())
    assertEquals(listOf("123", "456"), matches.map { it.id })
    val live = matches.first()
    assertEquals("LIVE", live.status)
    assertEquals("BO3", live.format)
    assertEquals("https://example.org/a", live.team1Logo)
    assertEquals("2", live.team2Id)
    assertEquals(1, live.score1)
    assertEquals(null, favoriteWidgetMatches(matches, 0, true).first().score1)
    assertEquals("Cup", matches.last().event)
  }

  @Test
  fun preferFinalStatusThenPopulatedSidesForDuplicateMatches() = runTest {
    val ids = WidgetFavorites(teamIds = listOf("2"), eventIds = listOf("4"))
    val resolved = requireNotNull(remote.matchFeed(ids)).matches
    assertEquals("LIVE", favoriteWidgetMatches(resolved, 20, false).single().status)
    val live = requireNotNull(remote.matchFeed(ids.copy(eventIds = listOf("5")))).matches.single()
    assertEquals("A", live.team1)
    assertEquals(1, live.score1)
  }

  @Test
  fun expiredKickoffsCanDateFinalsButCannotHideRescheduledMatches() {
    val old = UpcomingWidgetMatch("1", "Cup", "A", "B", startTimeEpochMillis = 10, status = "UPCOMING")
    val later = old.copy(startTimeEpochMillis = 30)
    val final = old.copy(status = "COMPLETED", startTimeEpochMillis = null)
    val live = old.copy(status = "LIVE")
    assertEquals(live, listOf(live, later.copy(status = "COMPLETED")).resolveMatchRows(20).single())
    assertEquals(final.copy(startTimeEpochMillis = 10), listOf(live, final).resolveMatchRows(20).single())
    assertEquals(later, listOf(later, final).resolveMatchRows(20).single())
    val known = old.copy(startTimeEpochMillis = null)
    assertEquals(emptyList(), listOf(known, old).resolveMatchRows(20))
    assertEquals(listOf(known), listOf(known).resolveMatchRows(20))
    assertEquals(later, listOf(known, old, later.copy(team2 = "TBD")).resolveMatchRows(20).single())
    assertEquals(later, listOf(old, later).resolveMatchRows(20).single())
    assertEquals(final.copy(startTimeEpochMillis = 10), listOf(old, later, final).resolveMatchRows(20).single())
  }

  @Test
  fun onlyUnusableRowsTriggerFallback() = runTest {
    val mixed = requireNotNull(remote.matchFeed(WidgetFavorites(teamIds = listOf("2"), eventIds = listOf("6"))))
    assertEquals(false, mixed.complete)
    assertEquals("123", mixed.matches.single().id)
    val valid = requireNotNull(remote.matchFeed(WidgetFavorites(teamIds = listOf("2"), eventIds = listOf("7"))))
    assertEquals(true, valid.complete)
    assertEquals("123", valid.matches.single().id)
    assertNull(remote.matchFeed(WidgetFavorites(eventIds = listOf("6"))))
    assertEquals(EntityMatchFeed(emptyList(), true), remote.matchFeed(WidgetFavorites(eventIds = listOf("7"))))
  }

  @Test
  fun useCombinedFeedForUnsupportedSelectionsAndWrongResponses() = runTest {
    assertNull(remote.matchFeed(WidgetFavorites(playerIds = listOf("1"), teamIds = listOf("2"))))
    assertNull(remote.matchFeed(WidgetFavorites(matchIds = listOf("1"))))
    assertNull(remote.matchFeed(WidgetFavorites(teamIds = List(5) { (it + 1).toString() })))
    assertNull(remote.matchFeed(WidgetFavorites(eventIds = listOf("bad"))))
    assertEquals(emptyList(), paths)
    assertNull(remote.matchFeed(WidgetFavorites(teamIds = listOf("11"))))
    assertEquals(listOf("/api/v1/widgets/teams/11"), paths)
  }
}
