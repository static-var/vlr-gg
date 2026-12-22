/*
 * Copyright (c) 2022-2026 Shreyansh Lodha
 * SPDX-License-Identifier: MIT
 */
package dev.staticvar.vlr.remotesource.common

/** Centralized endpoint path constants. */
object ApiPaths {
  const val ASK = "/api/v1/ask/"
  const val EVENTS = "/api/v1/events/"
  fun event(id: String) = "/api/v1/events/$id"
  fun teamWidget(id: String) = "/api/v1/widgets/teams/$id"
  fun eventWidget(id: String) = "/api/v1/widgets/events/$id"

  const val MATCHES = "/api/v1/matches/"
  fun match(id: String) = "/api/v1/matches/$id"

  fun player(id: String) = "/api/v1/player/$id"
  fun team(id: String) = "/api/v1/team/$id"
  const val RANKINGS = "/api/v2/rankings/"
  fun teamRankingProfile(id: String) = "/api/v2/rankings/teams/$id"
  fun favoriteMatches(clientId: String) = "/api/v1/favorites/$clientId/matches"
  fun standings(year: Int) = "/api/v1/standings/$year"
  const val VERSION = "/api/v1/version/"
}
