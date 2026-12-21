/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.shared.widget.favorite

import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal object TeamWidgetRules {
  fun expire(content: TeamContent, fetchedAt: Instant, now: Instant): TeamContent {
    val expired = when (val state = content.state) {
      is TeamState.Live -> now - fetchedAt > 10800.seconds
      is TeamState.Upcoming -> state.fixture.start?.let { now - it > 21600.seconds } ?: false
      is TeamState.Idle -> false
    }
    if (!expired) return content
    return content.copy(
      form = content.form.let { if (it.lastOrNull() == FormMark.Live) it.dropLast(1) else it },
      state = TeamState.Idle(content.history.firstOrNull()),
    )
  }

  fun hide(content: TeamContent): HiddenTeamContent = HiddenTeamContent(
    header = content.header,
    form = content.form.map { if (it == FormMark.Live) NeutralFormMark.Live else NeutralFormMark.Neutral },
    history = content.history.map { it.neutral() },
    state = when (val state = content.state) {
      is TeamState.Upcoming -> HiddenTeamState.Upcoming(state.fixture)
      is TeamState.Live -> HiddenTeamState.Live(state.fixture)
      is TeamState.Idle -> HiddenTeamState.Idle(state.latest?.neutral())
    },
  )

  fun history(content: TeamContent): List<TeamResult> = when (val state = content.state) {
    is TeamState.Live -> if (state.maps.isNotEmpty()) emptyList() else content.history.take(4)
    is TeamState.Idle -> content.history.drop(1).take(4)
    is TeamState.Upcoming -> content.history.take(4)
  }

  fun history(content: HiddenTeamContent): List<NeutralTeamResult> = when (content.state) {
    is HiddenTeamState.Idle -> content.history.drop(1).take(4)
    else -> content.history.take(4)
  }

  fun logoSources(content: TeamContent): List<String> {
    val opponent = when (val state = content.state) {
      is TeamState.Idle -> state.latest?.opponent
      is TeamState.Live -> state.fixture.opponent
      is TeamState.Upcoming -> state.fixture.opponent
    }
    return (
      listOf(content.header.team.logo, opponent?.logo) + history(content).map {
        it.opponent.logo
      }
      ).filterNotNull()
  }

  fun logoSources(content: HiddenTeamContent): List<String> {
    val opponent = when (val state = content.state) {
      is HiddenTeamState.Idle -> state.latest?.opponent
      is HiddenTeamState.Live -> state.fixture.opponent
      is HiddenTeamState.Upcoming -> state.fixture.opponent
    }
    return (
      listOf(content.header.team.logo, opponent?.logo) + history(content).map {
        it.opponent.logo
      }
      ).filterNotNull()
  }

  fun refreshAt(content: TeamContent?, now: Instant): Instant = when (val state = content?.state) {
    null, is TeamState.Live -> now + 900.seconds
    is TeamState.Upcoming -> WidgetTemporalRules.scheduled(state.fixture.start, now, 300.seconds)
    is TeamState.Idle -> now + 7200.seconds
  }

  fun renderAt(
    content: TeamContent,
    fetchedAt: Instant,
    cachedFallback: Boolean,
    now: Instant,
    zone: TimeZone,
    fallbackAt: Instant,
  ): Instant? {
    val kickoff = (content.state as? TeamState.Upcoming)?.fixture?.start
    val limit = when (val state = content.state) {
      is TeamState.Live -> fetchedAt + 10801.seconds
      is TeamState.Upcoming -> state.fixture.start?.plus(21601.seconds)
      is TeamState.Idle -> null
    }
    val expiry = limit?.let { if (cachedFallback) it else maxOf(it, fallbackAt) }
    return (WidgetTemporalRules.kickoffDates(kickoff, now, zone) + listOfNotNull(expiry)).filter {
      it > now
    }.minOrNull()
  }

  private fun TeamResult.neutral(): NeutralTeamResult = NeutralTeamResult(id, day, opponent)
}
