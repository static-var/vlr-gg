/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal class TeamWidgetRulesTest {
  private val now = Instant.fromEpochSeconds(1792152000)
  private val own = WidgetSideResponse("2", "Sentinels", "SEN", null, 1)
  private val opponent = WidgetSideResponse("1", "FNATIC", "FNC", null, 1)
  private val profile = TeamWidgetResponse(
    teamId = "2",
    name = "Sentinels",
    code = "SEN",
    rank = 4,
    region = "Americas",
    regionRank = 1,
    recent = listOf(
      result("1", "2026-10-15", "624", "Paper Rex", "PRX", 2, 1, true),
      result("2", "2026-10-12", "8185", "DRX", "DRX", 2, 0, true),
      result("3", "2026-10-09", "3", "G2 Esports", "G2", 1, 2, false),
      result("4", "2026-10-05", "1", "FNATIC", "FNC", 2, 1, true),
      result("5", "2026-09-28", "4", "LOUD", "LOUD", 2, 0, true),
    ),
  )

  @Test
  fun `invalid live side falls back to the next fixture`() {
    for (side in listOf(1, 2, null)) {
      val live = preview().copy(status = "live", side = side)
      val next = preview(now).copy(status = "tbd", teams = listOf(own, WidgetSideResponse()))
      val hero = assertIs<TeamState.Upcoming>(profile.copy(live = live, next = next).content("2").state)
      assertEquals(now, hero.fixture.start)
      assertNull(hero.fixture.opponent)
    }
  }

  @Test
  fun `mapping keeps selected team perspective and picks in either side order`() {
    for (side in 0..1) {
      val content = live(side)
      assertEquals(
        listOf(FormMark.Win, FormMark.Win, FormMark.Loss, FormMark.Win, FormMark.Win, FormMark.Live),
        content.form,
      )
      val state = assertIs<TeamState.Live>(content.state)
      assertEquals("1–1", state.score?.text)
      assertEquals("FNATIC", state.fixture.opponent?.name)
      assertEquals("Upper final", state.fixture.stage)
      assertEquals(WidgetSeriesFormat.Bo3, state.fixture.format)
      assertEquals(
        listOf(WidgetMapStatus.Won, WidgetMapStatus.Lost, WidgetMapStatus.Live, WidgetMapStatus.Next),
        state.maps.map {
          it.status
        },
      )
      assertEquals(listOf("13–8", "9–13", "7–5", null), state.maps.map { it.score?.text })
      assertEquals(
        listOf(
          WidgetMapPick.Team("SEN"),
          WidgetMapPick.Opponent("FNC"),
          WidgetMapPick.Decider,
          WidgetMapPick.Decider,
        ),
        state.maps.map { it.pick },
      )
      assertEquals(listOf("1", "2", "3", "4", "5"), content.history.map { it.id })
      assertEquals(4, content.header.rank)
    }
  }

  @Test
  fun `history uses first five API results and form left pads oldest to newest`() {
    data class Case(val count: Int, val expected: List<FormMark>)
    val cases = listOf(
      Case(0, List(5) { FormMark.Empty }),
      Case(1, listOf(FormMark.Empty, FormMark.Empty, FormMark.Empty, FormMark.Empty, FormMark.Win)),
      Case(3, listOf(FormMark.Empty, FormMark.Empty, FormMark.Loss, FormMark.Win, FormMark.Win)),
      Case(6, listOf(FormMark.Win, FormMark.Win, FormMark.Loss, FormMark.Win, FormMark.Win)),
    )
    val extra = profile.recent + profile.recent.first().copy(vlrMatchId = "6")
    for (case in cases) {
      val content = profile.copy(recent = extra.take(case.count)).content("2")
      assertEquals(case.expected, content.form)
      assertEquals(minOf(case.count, 5), content.history.size)
    }
    val last = assertIs<TeamState.Idle>(profile.content("2").state).latest
    assertEquals("1", last?.id)
    assertEquals(LocalDate(2026, 10, 15), last?.day)
    assertEquals("2–1", last?.score?.text)
  }

  @Test
  fun `missing and negative scores do not produce live or recent score pairs`() {
    for ((team, other) in listOf(null to 1, 2 to null, -1 to 1, 2 to -1)) {
      val teams = listOf(own.copy(score = team), opponent.copy(score = other))
      val match = preview().copy(status = "live", teams = teams)
      val recent = profile.recent.first().copy(teams = teams)
      val content = profile.copy(live = match, recent = listOf(recent)).content("2")
      assertNull(assertIs<TeamState.Live>(content.state).score)
      assertNull(content.history.first().score)
    }
  }

  @Test
  fun `redaction removes every result score and map and retains a live mark`() {
    val hidden = TeamWidgetRules.hide(live())
    assertEquals(List(5) { NeutralFormMark.Neutral } + NeutralFormMark.Live, hidden.form)
    assertEquals(listOf("1", "2", "3", "4", "5"), hidden.history.map { it.id })
    assertEquals(listOf("1", "2", "3", "4"), TeamWidgetRules.history(hidden).map { it.id })
    assertEquals("FNATIC", assertIs<HiddenTeamState.Live>(hidden.state).fixture.opponent?.name)
    val idle = TeamWidgetRules.hide(profile.content("2"))
    assertEquals(
      NeutralTeamResult("1", LocalDate(2026, 10, 15), WidgetTeam("624", "Paper Rex", "PRX")),
      assertIs<HiddenTeamState.Idle>(idle.state).latest,
    )
    assertEquals(listOf("2", "3", "4", "5"), TeamWidgetRules.history(idle).map { it.id })
    assertIs<HiddenTeamState.Upcoming>(TeamWidgetRules.hide(profile.copy(next = preview()).content("2")).state)
    assertNull(
      assertIs<HiddenTeamState.Idle>(
        TeamWidgetRules.hide(profile.copy(recent = emptyList()).content("2")).state,
      ).latest,
    )
  }

  @Test
  fun `history yields maps for live content and drops the idle hero result`() {
    val live = live()
    assertEquals(emptyList(), TeamWidgetRules.history(live))
    val state = assertIs<TeamState.Live>(live.state)
    assertEquals(
      listOf("1", "2", "3", "4"),
      TeamWidgetRules.history(live.copy(state = state.copy(maps = emptyList()))).map {
        it.id
      },
    )
    assertEquals(
      listOf("1", "2", "3", "4"),
      TeamWidgetRules.history(profile.copy(next = preview()).content("2")).map {
        it.id
      },
    )
    assertEquals(
      listOf("2", "3", "4", "5"),
      TeamWidgetRules.history(profile.content("2")).map {
        it.id
      },
    )
  }

  @Test
  fun `cached live and upcoming content expire strictly after their limits`() {
    val fixture = TeamFixture("100", null, now, "Masters", "Final", WidgetSeriesFormat.Bo3)
    val last = TeamResult("99", LocalDate(2026, 10, 15), WidgetTeam("1", "FNATIC"), ResultKind.Win, WidgetScore(2, 1))
    val live =
      TeamContent(
        TeamHeader(WidgetTeam("2", "Sentinels"), null, null, null),
        listOf(FormMark.Win, FormMark.Live),
        listOf(last),
        TeamState.Live(fixture, WidgetScore(1, 0), emptyList()),
      )
    val idle = live.copy(form = listOf(FormMark.Win), state = TeamState.Idle(last))
    assertEquals(live, TeamWidgetRules.expire(live, now, now + 10800.seconds))
    assertEquals(idle, TeamWidgetRules.expire(live, now, now + 10801.seconds))
    val upcoming = live.copy(form = listOf(FormMark.Win), state = TeamState.Upcoming(fixture))
    assertEquals(upcoming, TeamWidgetRules.expire(upcoming, now, now + 21600.seconds))
    assertEquals(idle, TeamWidgetRules.expire(upcoming, now, now + 21601.seconds))
    val unknown = upcoming.copy(state = TeamState.Upcoming(fixture.copy(start = null)))
    assertEquals(unknown, TeamWidgetRules.expire(unknown, now, now + 100000.seconds))
    assertEquals(idle, TeamWidgetRules.expire(idle, now, now + 100000.seconds))
  }

  @Test
  fun `refresh intervals follow live placeholder upcoming and idle states`() {
    val idle = profile.content("2")
    assertEquals(now + 900.seconds, TeamWidgetRules.refreshAt(null, now))
    assertEquals(now + 900.seconds, TeamWidgetRules.refreshAt(live(), now))
    assertEquals(now + 7200.seconds, TeamWidgetRules.refreshAt(idle, now))
    for ((offset, interval) in listOf(-1 to 300, 0 to 300, 60 to 60, 86400 to 1800, 86401 to 7200, null to 7200)) {
      val upcoming = profile.copy(next = preview(offset?.let { now + it.seconds })).content("2")
      assertEquals(now + interval.seconds, TeamWidgetRules.refreshAt(upcoming, now), offset.toString())
    }
  }

  @Test
  fun `render boundaries include kickoff changes and offline expiry only while future`() {
    val fixture = TeamFixture("100", null, now, "Masters", "Final", WidgetSeriesFormat.Bo3)
    val base = profile.content("2")
    val live = base.copy(state = TeamState.Live(fixture, null, emptyList()))
    val fetchAfter = now + 900.seconds
    assertEquals(now + 10801.seconds, TeamWidgetRules.renderAt(live, now, true, now, TimeZone.UTC, fetchAfter))
    assertEquals(now + 10801.seconds, TeamWidgetRules.renderAt(live, now, false, now, TimeZone.UTC, fetchAfter))
    assertNull(TeamWidgetRules.renderAt(live, now, true, now + 10801.seconds, TimeZone.UTC, fetchAfter))
    val upcoming = base.copy(state = TeamState.Upcoming(fixture))
    assertEquals(now + 21601.seconds, TeamWidgetRules.renderAt(upcoming, now, true, now, TimeZone.UTC, fetchAfter))
    val tomorrow = upcoming.copy(state = TeamState.Upcoming(fixture.copy(start = now + 86400.seconds)))
    assertEquals(
      Instant.fromEpochSeconds(1792195200),
      TeamWidgetRules.renderAt(tomorrow, now, false, now, TimeZone.UTC, fetchAfter),
    )
    assertNull(TeamWidgetRules.renderAt(base, now, true, now, TimeZone.UTC, fetchAfter))
  }

  @Test
  fun `logo sources use only the opponent and history shown by either size`() {
    val recent = profile.recent.mapIndexed { index, row ->
      row.copy(teams = listOf(own, row.teams.last().copy(img = "history-$index")))
    }
    val next = preview().copy(teams = listOf(own, opponent.copy(img = "opponent")))
    val value = profile.copy(logo = "own", recent = recent, next = next).content("2")
    assertEquals(
      listOf("own", "opponent", "history-0", "history-1", "history-2", "history-3"),
      TeamWidgetRules.logoSources(value),
    )
    assertEquals(
      listOf("own", "opponent", "history-0", "history-1", "history-2", "history-3"),
      TeamWidgetRules.logoSources(TeamWidgetRules.hide(value)),
    )
    val idle = value.copy(state = TeamState.Idle(value.history.first()))
    assertEquals(
      listOf("own", "history-0", "history-1", "history-2", "history-3", "history-4"),
      TeamWidgetRules.logoSources(idle),
    )
  }

  private fun preview(start: Instant? = null) = WidgetMatchResponse(
    vlrMatchId = "100",
    startTime = start?.toString(),
    status = "upcoming",
    tournament = "Masters London",
    stage = "Upper final",
    bestOf = 3,
    teams = listOf(own, opponent),
    side = 0,
  )

  private fun live(side: Int = 0): TeamContent {
    fun <T> ordered(first: T, second: T) = if (side == 0) listOf(first, second) else listOf(second, first)
    val match = preview().copy(
      status = "live",
      side = side,
      teams = ordered(own, opponent),
      maps = listOf(
        WidgetMapResponse(1, "Haven", "completed", ordered(13, 8), winner = side, pickedBy = side),
        WidgetMapResponse(2, "Lotus", "completed", ordered(9, 13), winner = 1 - side, pickedBy = 1 - side),
        WidgetMapResponse(3, "Ascent", "live", ordered(7, 5), decider = true),
        WidgetMapResponse(4, "Split", "upcoming", decider = true),
      ),
    )
    return profile.copy(live = match).content("2")
  }

  private fun result(
    id: String,
    day: String,
    opponentId: String,
    name: String,
    tag: String,
    teamScore: Int,
    opponentScore: Int,
    won: Boolean,
  ) = WidgetMatchResponse(
    vlrMatchId = id,
    day = day,
    status = "completed",
    teams = listOf(own.copy(score = teamScore), WidgetSideResponse(opponentId, name, tag, score = opponentScore)),
    side = 0,
    won = won,
  )
}
